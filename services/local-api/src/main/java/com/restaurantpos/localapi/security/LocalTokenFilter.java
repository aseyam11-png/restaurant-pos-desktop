package com.restaurantpos.localapi.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import com.restaurantpos.localapi.auth.AuthDtos.CurrentUser;
import com.restaurantpos.localapi.auth.AuthService;
import com.restaurantpos.localapi.auth.CurrentActor;
import com.restaurantpos.localapi.licensing.LicenseService;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class LocalTokenFilter extends OncePerRequestFilter {
    private final String configuredToken;
    private final AuthService authService;
    private final LicenseService licenseService;

    public LocalTokenFilter(
        @Value("${pos.security.local-token:}") String configuredToken,
        AuthService authService,
        LicenseService licenseService
    ) {
        this.configuredToken = configuredToken == null ? "" : configuredToken.trim();
        this.authService = authService;
        this.licenseService = licenseService;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return "OPTIONS".equalsIgnoreCase(request.getMethod())
            || path.equals("/actuator/health")
            || path.startsWith("/actuator/health/");
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        if (configuredToken.isBlank()) {
            writeError(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                "LOCAL_API_NOT_CONFIGURED", "Local API access token is not configured.");
            return;
        }

        String supplied = request.getHeader("X-POS-Local-Token");
        if (supplied == null || !MessageDigest.isEqual(
            configuredToken.getBytes(StandardCharsets.UTF_8),
            supplied.getBytes(StandardCharsets.UTF_8)
        )) {
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED,
                "LOCAL_API_UNAUTHORIZED", "A valid local API token is required.");
            return;
        }

        String path = request.getRequestURI();
        if (isPublicLocalEndpoint(request.getMethod(), path)) {
            CurrentActor.clear();
            filterChain.doFilter(request, response);
            return;
        }

        boolean licenseInstall = "POST".equalsIgnoreCase(request.getMethod())
            && "/api/v1/license/install".equals(path);
        if (licenseService.enforcementRequired()
            && !licenseInstall
            && !"VALID".equals(licenseService.status().state())) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN,
                "LICENSE_REQUIRED", "A valid signed license is required to use this feature.");
            return;
        }

        String rawToken = bearerToken(request.getHeader("Authorization"));
        CurrentUser user = authService.authenticate(rawToken);
        if (user == null) {
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED,
                "AUTHENTICATION_REQUIRED", "A valid local user session is required.");
            return;
        }

        if (user.mustChangePassword() && !allowedDuringForcedPasswordChange(path)) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN,
                "PASSWORD_CHANGE_REQUIRED", "Change the temporary password before using the application.");
            return;
        }

        if ("CASHIER".equals(user.role()) && requiresManager(path, request.getMethod())) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN,
                "INSUFFICIENT_ROLE", "This operation requires an owner or manager account.");
            return;
        }

        CurrentActor.clear();
        CurrentActor.set(user);
        try {
            filterChain.doFilter(request, response);
        } finally {
            CurrentActor.clear();
        }
    }

    private static boolean isPublicLocalEndpoint(String method, String path) {
        return ("GET".equalsIgnoreCase(method) && (
                "/api/v1/auth/setup-status".equals(path)
                || "/api/v1/license/status".equals(path)
            ))
            || ("POST".equalsIgnoreCase(method) && (
                "/api/v1/auth/bootstrap".equals(path) || "/api/v1/auth/login".equals(path)
            ));
    }

    private static boolean allowedDuringForcedPasswordChange(String path) {
        return "/api/v1/auth/me".equals(path)
            || "/api/v1/auth/change-password".equals(path)
            || "/api/v1/auth/logout".equals(path);
    }

    private static String bearerToken(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) return null;
        return authorization.substring(7).trim();
    }

    private static boolean requiresManager(String path, String method) {
        boolean write = !"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method);
        if (path.equals("/api/v1/users") || path.startsWith("/api/v1/users/")) return true;
        if (write && "/api/v1/license/install".equals(path)) return true;
        if (path.startsWith("/api/v1/catalog") && write) return true;
        if (path.startsWith("/api/v1/purchases")
            || path.startsWith("/api/v1/settings")
            || path.startsWith("/api/v1/expenses")
            || path.startsWith("/api/v1/reports")
            || path.startsWith("/api/v1/suppliers")) return true;
        if (path.startsWith("/api/v1/inventory") && write) return true;
        if ("/api/v1/cash-shifts/movements".equals(path)) return true;
        if (path.matches("/api/v1/cash-shifts/[^/]+/close")) return true;
        // Financially sensitive order actions must be authorized by the API,
        // not merely hidden by the desktop navigation.
        if (write && (
            path.matches("/api/v1/orders/[^/]+/cancel")
            || path.matches("/api/v1/orders/[^/]+/refund")
            || path.matches("/api/v1/orders/[^/]+/payments/[^/]+/confirm")
        )) return true;
        if (path.startsWith("/api/v1/delivery/riders") && write) return true;
        if (("/api/v1/dining/zones".equals(path) || "/api/v1/dining/tables".equals(path)) && write) return true;
        return false;
    }

    private static void writeError(
        HttpServletResponse response, int status, String code, String message
    ) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader("Cache-Control", "no-store");
        String title = switch (status) {
            case HttpServletResponse.SC_FORBIDDEN -> "Forbidden";
            case HttpServletResponse.SC_SERVICE_UNAVAILABLE -> "Service unavailable";
            default -> "Unauthorized";
        };
        response.getWriter().write(
            "{\"type\":\"about:blank\",\"title\":\"" + jsonString(title)
                + "\",\"status\":" + status
                + ",\"code\":\"" + jsonString(code)
                + "\",\"detail\":\"" + jsonString(message) + "\"}"
        );
    }

    private static String jsonString(String value) {
        StringBuilder escaped = new StringBuilder(value.length() + 2);
        escaped.append('"');
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\b' -> escaped.append("\\b");
                case '\f' -> escaped.append("\\f");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (character < 0x20) {
                        escaped.append(String.format("\\u%04x", (int) character));
                    } else {
                        escaped.append(character);
                    }
                }
            }
        }
        return escaped.append('"').toString();
    }
}
