package com.restaurantpos.localapi.licensing;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.licensing.LicenseDtos.*;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import tools.jackson.databind.ObjectMapper;

@Service
public class LicenseService {
    private static final int MAX_LICENSE_BYTES = 64 * 1024;
    private static final Set<PosixFilePermission> OWNER_ONLY_FILE = PosixFilePermissions.fromString("rw-------");

    private final ObjectMapper mapper;
    private final String publicKeyBase64;
    private final String licenseFile;
    private final boolean enforce;

    public LicenseService(
        ObjectMapper mapper,
        @Value("${pos.license.public-key:}") String publicKeyBase64,
        @Value("${pos.license.file:}") String licenseFile,
        @Value("${pos.license.enforce:false}") boolean enforce
    ) {
        this.mapper = mapper;
        this.publicKeyBase64 = publicKeyBase64 == null ? "" : publicKeyBase64.trim();
        this.licenseFile = licenseFile == null ? "" : licenseFile.trim();
        this.enforce = enforce;
    }

    public boolean enforcementRequired() {
        return enforce;
    }

    public LicenseStatus status() {
        if (publicKeyBase64.isBlank() || licenseFile.isBlank()) {
            return unconfigured("No vendor public key or signed license file is configured.");
        }

        try {
            Path path = Path.of(licenseFile);
            if (!Files.isRegularFile(path) || Files.size(path) > MAX_LICENSE_BYTES) {
                return invalid("The configured license file is missing or exceeds the permitted size.");
            }
            return verifyEnvelope(Files.readAllBytes(path));
        } catch (Exception exception) {
            return invalid("License file could not be verified.");
        }
    }

    /**
     * Verifies the complete replacement before writing anything. The temporary file
     * is created beside the configured license file and atomically moved into place,
     * so a failed or interrupted renewal leaves the previous file untouched.
     */
    public synchronized LicenseStatus installSignedLicense(String envelopeJson) {
        if (envelopeJson == null || envelopeJson.isBlank()
            || envelopeJson.getBytes(StandardCharsets.UTF_8).length > MAX_LICENSE_BYTES) {
            throw PosException.badRequest(
                "INVALID_LICENSE_FILE",
                "The signed license envelope must contain 1 to 65536 UTF-8 bytes."
            );
        }
        if (publicKeyBase64.isBlank() || licenseFile.isBlank()) {
            throw new PosException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "LICENSE_ISSUER_NOT_CONFIGURED",
                "License issuer is not configured",
                "The vendor public key and license destination must be configured in this build."
            );
        }

        byte[] bytes = envelopeJson.getBytes(StandardCharsets.UTF_8);
        LicenseStatus candidate = verifyEnvelope(bytes);
        if (!"VALID".equals(candidate.state())) {
            throw PosException.badRequest(
                "LICENSE_SIGNATURE_INVALID",
                "The replacement license failed signature or validity checks. The existing license was not changed."
            );
        }

        Path destination = Path.of(licenseFile).toAbsolutePath().normalize();
        Path parent = destination.getParent();
        if (parent == null) {
            throw PosException.badRequest("INVALID_LICENSE_PATH", "The configured license destination is invalid.");
        }

        Path temporary = parent.resolve(destination.getFileName() + ".tmp-" + UUID.randomUUID());
        try {
            Files.createDirectories(parent);
            Files.write(
                temporary,
                bytes,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE
            );
            setOwnerOnlyPermissions(temporary);

            try {
                Files.move(
                    temporary,
                    destination,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                );
            } catch (AtomicMoveNotSupportedException | FileAlreadyExistsException unsupported) {
                // Some Windows file systems do not support ATOMIC_MOVE. The temporary
                // file is still on the same volume and the replace is attempted only
                // after signature verification and a complete write.
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException exception) {
            throw new PosException(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "LICENSE_INSTALL_FAILED",
                "License installation failed",
                "The signed license could not be saved. The previous license was retained where the file system permits."
            );
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException ignored) {
                // The active file is already committed or the temporary file is unusable.
            }
        }

        return status();
    }

    private LicenseStatus verifyEnvelope(byte[] envelopeBytes) {
        if (envelopeBytes == null || envelopeBytes.length == 0 || envelopeBytes.length > MAX_LICENSE_BYTES) {
            return invalid("License envelope is empty or exceeds the permitted size.");
        }
        try {
            LicenseEnvelope envelope = mapper.readValue(envelopeBytes, LicenseEnvelope.class);
            if (envelope.payloadBase64() == null || envelope.signatureBase64() == null
                || envelope.payloadBase64().length() > MAX_LICENSE_BYTES
                || envelope.signatureBase64().length() > 1024) {
                return invalid("License envelope is incomplete or too large.");
            }

            byte[] payloadBytes = Base64.getDecoder().decode(envelope.payloadBase64());
            byte[] signatureBytes = Base64.getDecoder().decode(envelope.signatureBase64());
            byte[] publicKeyBytes = Base64.getDecoder().decode(publicKeyBase64);
            if (!verifyEd25519(publicKeyBytes, payloadBytes, signatureBytes)) {
                return invalid("License signature verification failed.");
            }

            LicensePayload payload = mapper.readValue(payloadBytes, LicensePayload.class);
            if (payload.licenseId() == null || payload.licenseId().isBlank()
                || payload.customerName() == null || payload.customerName().isBlank()
                || payload.plan() == null || payload.plan().isBlank()
                || payload.issuedAt() == null || payload.expiresAt() == null) {
                return invalid("Signed license payload is incomplete.");
            }
            OffsetDateTime issuedAt = OffsetDateTime.parse(payload.issuedAt());
            OffsetDateTime expiresAt = OffsetDateTime.parse(payload.expiresAt());
            OffsetDateTime now = OffsetDateTime.now();
            if (!expiresAt.isAfter(issuedAt) || issuedAt.isAfter(now.plusMinutes(5))) {
                return invalid("License validity dates are invalid.");
            }
            if (!expiresAt.isAfter(now)) {
                return new LicenseStatus(
                    "EXPIRED", payload.licenseId(), payload.customerName(), payload.plan(),
                    expiresAt, safeFeatures(payload.features()), "The signed license has expired.", enforce
                );
            }
            return new LicenseStatus(
                "VALID", payload.licenseId(), payload.customerName(), payload.plan(),
                expiresAt, safeFeatures(payload.features()), "The signed license is valid.", enforce
            );
        } catch (Exception exception) {
            return invalid("License file could not be verified.");
        }
    }

    public void assertLicensed() {
        if (!enforce) return;
        LicenseStatus current = status();
        if (!"VALID".equals(current.state())) {
            throw new PosException(
                HttpStatus.FORBIDDEN,
                "LICENSE_REQUIRED",
                "License required",
                "A valid signed Restaurant POS license is required before using this feature."
            );
        }
    }

    public static boolean verifyEd25519(byte[] publicKeyDer, byte[] payload, byte[] signatureBytes) {
        try {
            var key = KeyFactory.getInstance("Ed25519")
                .generatePublic(new X509EncodedKeySpec(publicKeyDer));
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(payload);
            return verifier.verify(signatureBytes);
        } catch (Exception exception) {
            return false;
        }
    }

    private static void setOwnerOnlyPermissions(Path file) throws IOException {
        try {
            Files.setPosixFilePermissions(file, OWNER_ONLY_FILE);
        } catch (UnsupportedOperationException ignored) {
            // Windows applies its inherited per-user application-data ACL to this file.
        }
    }

    private LicenseStatus unconfigured(String message) {
        return new LicenseStatus("UNCONFIGURED", null, null, null, null, List.of(), message, enforce);
    }

    private LicenseStatus invalid(String message) {
        return new LicenseStatus("INVALID", null, null, null, null, List.of(), message, enforce);
    }

    private static List<String> safeFeatures(List<String> features) {
        if (features == null) return List.of();
        return features.stream().filter(value -> value != null && value.length() <= 80).limit(100).toList();
    }
}
