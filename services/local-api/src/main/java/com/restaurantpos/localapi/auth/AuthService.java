package com.restaurantpos.localapi.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.auth.AuthDtos.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private static final int MAX_FAILED_LOGIN_ATTEMPTS = 5;
    private static final int LOCK_MINUTES = 15;
    private static final int MIN_PASSWORD_LENGTH = 12;
    private static final Pattern USERNAME_PATTERN = Pattern.compile("[A-Za-z0-9._-]{3,40}");

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(10);
    private final SecureRandom secureRandom = new SecureRandom();

    public AuthService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public SetupStatus setupStatus() {
        Boolean initialized = jdbc.query(
            "SELECT initialized_at IS NOT NULL FROM app_installation WHERE singleton_id = 1",
            rs -> rs.next() ? rs.getBoolean(1) : null
        );
        if (initialized == null) throw new IllegalStateException("Application installation row is missing.");
        return new SetupStatus(initialized);
    }

    @Transactional
    public AuthSession bootstrap(BootstrapRequest request) {
        validateUsernameAndPassword(request == null ? null : request.username(),
            request == null ? null : request.password());
        String displayName = requiredDisplayName(request.displayName());

        Boolean initialized = jdbc.query(
            "SELECT initialized_at IS NOT NULL FROM app_installation WHERE singleton_id = 1 FOR UPDATE",
            rs -> rs.next() ? rs.getBoolean(1) : null
        );
        if (initialized == null) throw new IllegalStateException("Application installation row is missing.");
        if (initialized) {
            throw PosException.conflict("BOOTSTRAP_ALREADY_COMPLETED", "The initial owner account has already been created.");
        }

        Integer existingUsers = jdbc.queryForObject("SELECT COUNT(*) FROM local_users", Integer.class);
        if (existingUsers != null && existingUsers > 0) {
            throw PosException.conflict("BOOTSTRAP_ALREADY_COMPLETED", "The initial owner account has already been created.");
        }

        UUID userId = UUID.randomUUID();
        String username = normalizeUsername(request.username());
        jdbc.update("""
            INSERT INTO local_users(id, username, display_name, password_hash, role, active, must_change_password)
            VALUES (?, ?, ?, ?, 'OWNER', TRUE, FALSE)
            """,
            userId, username, displayName, passwordEncoder.encode(request.password())
        );
        jdbc.update(
            "UPDATE app_installation SET initialized_at = now() WHERE singleton_id = 1 AND initialized_at IS NULL"
        );
        return createSession(userId, username, displayName, "OWNER", false);
    }

    /**
     * Failed-password counters must commit even though the caller receives an
     * authentication exception. noRollbackFor preserves the lockout state.
     */
    @Transactional(noRollbackFor = PosException.class)
    public AuthSession login(LoginRequest request) {
        if (request == null || request.username() == null || request.password() == null) {
            throw PosException.unauthorized("Invalid username or password.");
        }
        String username = normalizeUsername(request.username());
        UserLogin user = jdbc.query("""
            SELECT id, username, display_name, password_hash, role, active,
                   failed_login_attempts, locked_until, must_change_password
            FROM local_users
            WHERE lower(username) = lower(?)
            FOR UPDATE
            """,
            rs -> rs.next() ? new UserLogin(
                rs.getObject("id", UUID.class),
                rs.getString("username"),
                rs.getString("display_name"),
                rs.getString("password_hash"),
                rs.getString("role"),
                rs.getBoolean("active"),
                rs.getInt("failed_login_attempts"),
                rs.getObject("locked_until", OffsetDateTime.class),
                rs.getBoolean("must_change_password")
            ) : null,
            username
        );

        if (user == null || !user.active()) {
            throw PosException.unauthorized("Invalid username or password.");
        }

        OffsetDateTime now = OffsetDateTime.now();
        if (user.lockedUntil() != null && user.lockedUntil().isAfter(now)) {
            throw PosException.tooManyRequests("ACCOUNT_TEMPORARILY_LOCKED", "Too many failed sign-in attempts. Try again later.");
        }

        if (!passwordEncoder.matches(request.password(), user.passwordHash())) {
            jdbc.update("""
                UPDATE local_users
                SET failed_login_attempts = failed_login_attempts + 1,
                    locked_until = CASE
                        WHEN failed_login_attempts + 1 >= ? THEN now() + (? * INTERVAL '1 minute')
                        ELSE locked_until
                    END,
                    updated_at = now()
                WHERE id = ?
                """,
                MAX_FAILED_LOGIN_ATTEMPTS, LOCK_MINUTES, user.id()
            );
            throw PosException.unauthorized("Invalid username or password.");
        }

        jdbc.update("""
            UPDATE local_users
            SET failed_login_attempts = 0, locked_until = NULL, updated_at = now()
            WHERE id = ?
            """, user.id());

        return createSession(
            user.id(), user.username(), user.displayName(), user.role(), user.mustChangePassword()
        );
    }

    @Transactional(readOnly = true)
    public CurrentUser authenticate(String rawToken) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 256) return null;
        String tokenHash = sha256(rawToken);
        return jdbc.query("""
            SELECT u.id, u.username, u.display_name, u.role, s.expires_at, u.must_change_password
            FROM user_sessions s
            JOIN local_users u ON u.id = s.user_id
            WHERE s.token_hash = ?
              AND s.revoked_at IS NULL
              AND s.expires_at > now()
              AND u.active = TRUE
            """,
            rs -> rs.next() ? new CurrentUser(
                rs.getObject("id", UUID.class),
                rs.getString("username"),
                rs.getString("display_name"),
                rs.getString("role"),
                rs.getObject("expires_at", OffsetDateTime.class),
                rs.getBoolean("must_change_password")
            ) : null,
            tokenHash
        );
    }

    @Transactional
    public AuthSession changePassword(String rawToken, ChangePasswordRequest request) {
        CurrentUser user = authenticate(rawToken);
        if (user == null) throw PosException.unauthorized("A valid user session is required.");
        if (request == null || request.currentPassword() == null || request.newPassword() == null
            || request.newPassword().length() < MIN_PASSWORD_LENGTH
            || request.newPassword().length() > 128) {
            throw PosException.badRequest("INVALID_PASSWORD", "The new password must contain 12 to 128 characters.");
        }

        String currentHash = jdbc.query(
            "SELECT password_hash FROM local_users WHERE id = ? AND active = TRUE",
            rs -> rs.next() ? rs.getString(1) : null,
            user.userId()
        );
        if (currentHash == null || !passwordEncoder.matches(request.currentPassword(), currentHash)) {
            throw PosException.unauthorized("The current password is incorrect.");
        }
        if (passwordEncoder.matches(request.newPassword(), currentHash)) {
            throw PosException.badRequest("PASSWORD_UNCHANGED", "Choose a password different from the current password.");
        }

        jdbc.update("""
            UPDATE local_users
            SET password_hash = ?, must_change_password = FALSE,
                failed_login_attempts = 0, locked_until = NULL, updated_at = now()
            WHERE id = ? AND active = TRUE
            """, passwordEncoder.encode(request.newPassword()), user.userId());
        jdbc.update(
            "UPDATE user_sessions SET revoked_at = now() WHERE user_id = ? AND revoked_at IS NULL",
            user.userId()
        );
        return createSession(user.userId(), user.username(), user.displayName(), user.role(), false);
    }

    @Transactional
    public void logout(String rawToken) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 256) return;
        jdbc.update(
            "UPDATE user_sessions SET revoked_at = COALESCE(revoked_at, now()) WHERE token_hash = ?",
            sha256(rawToken)
        );
    }

    @Transactional
    public StaffView createStaff(CreateStaffRequest request) {
        if (request == null || request.role() == null) {
            throw PosException.badRequest("INVALID_STAFF", "A valid staff role is required.");
        }
        validateUsernameAndPassword(request.username(), request.temporaryPassword());
        String displayName = requiredDisplayName(request.displayName());
        String username = normalizeUsername(request.username());

        Boolean exists = jdbc.query(
            "SELECT TRUE FROM local_users WHERE lower(username) = lower(?)",
            rs -> rs.next() ? rs.getBoolean(1) : null,
            username
        );
        if (Boolean.TRUE.equals(exists)) {
            throw PosException.conflict("USERNAME_ALREADY_EXISTS", "This username is already in use.");
        }

        UUID userId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO local_users(
                id, username, display_name, password_hash, role, active, must_change_password
            )
            VALUES (?, ?, ?, ?, ?, TRUE, TRUE)
            """,
            userId, username, displayName, passwordEncoder.encode(request.temporaryPassword()), request.role().name()
        );
        return findStaff(userId);
    }

    @Transactional(readOnly = true)
    public List<StaffView> listStaff() {
        return jdbc.query("""
            SELECT id, username, display_name, role, active, must_change_password, created_at
            FROM local_users
            ORDER BY created_at, username
            """,
            (rs, row) -> new StaffView(
                rs.getObject("id", UUID.class),
                rs.getString("username"),
                rs.getString("display_name"),
                rs.getString("role"),
                rs.getBoolean("active"),
                rs.getBoolean("must_change_password"),
                rs.getObject("created_at", OffsetDateTime.class)
            )
        );
    }

    @Transactional
    public void deactivateStaff(UUID userId) {
        String role = jdbc.query(
            "SELECT role FROM local_users WHERE id = ? AND active = TRUE FOR UPDATE",
            rs -> rs.next() ? rs.getString(1) : null,
            userId
        );
        if (role == null) throw PosException.notFound("Active staff account was not found.");
        if ("OWNER".equals(role)) {
            throw PosException.conflict("OWNER_CANNOT_BE_DEACTIVATED", "The owner account cannot be deactivated through staff management.");
        }
        jdbc.update("UPDATE local_users SET active = FALSE, updated_at = now() WHERE id = ?", userId);
        jdbc.update(
            "UPDATE user_sessions SET revoked_at = now() WHERE user_id = ? AND revoked_at IS NULL",
            userId
        );
    }

    private StaffView findStaff(UUID userId) {
        return jdbc.query("""
            SELECT id, username, display_name, role, active, must_change_password, created_at
            FROM local_users WHERE id = ?
            """,
            rs -> rs.next() ? new StaffView(
                rs.getObject("id", UUID.class),
                rs.getString("username"),
                rs.getString("display_name"),
                rs.getString("role"),
                rs.getBoolean("active"),
                rs.getBoolean("must_change_password"),
                rs.getObject("created_at", OffsetDateTime.class)
            ) : null,
            userId
        );
    }

    private AuthSession createSession(
        UUID userId, String username, String displayName, String role, boolean mustChangePassword
    ) {
        byte[] tokenBytes = new byte[32];
        secureRandom.nextBytes(tokenBytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
        OffsetDateTime expiresAt = OffsetDateTime.now().plusHours(12);
        jdbc.update("""
            INSERT INTO user_sessions(id, user_id, token_hash, expires_at)
            VALUES (?, ?, ?, ?)
            """,
            UUID.randomUUID(), userId, sha256(rawToken), expiresAt
        );
        return new AuthSession(rawToken, "Bearer", expiresAt, userId, username, displayName, role, mustChangePassword);
    }

    private static String normalizeUsername(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    private static String requiredDisplayName(String displayName) {
        String value = displayName == null ? "" : displayName.trim();
        if (value.length() < 2 || value.length() > 80) {
            throw PosException.badRequest("INVALID_DISPLAY_NAME", "Display name must contain 2 to 80 characters.");
        }
        return value;
    }

    private static void validateUsernameAndPassword(String username, String password) {
        if (username == null || !USERNAME_PATTERN.matcher(username.trim()).matches()) {
            throw PosException.badRequest("INVALID_USERNAME", "Username must contain 3 to 40 letters, numbers, dots, underscores or hyphens.");
        }
        if (password == null || password.length() < MIN_PASSWORD_LENGTH || password.length() > 128) {
            throw PosException.badRequest("INVALID_PASSWORD", "Password must contain 12 to 128 characters.");
        }
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    private record UserLogin(
        UUID id, String username, String displayName, String passwordHash, String role,
        boolean active, int failedAttempts, OffsetDateTime lockedUntil, boolean mustChangePassword
    ) {}
}
