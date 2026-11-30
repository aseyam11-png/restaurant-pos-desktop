package com.restaurantpos.localapi.licensing;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;

import com.restaurantpos.localapi.api.PosException;

import org.springframework.http.HttpStatus;
import com.restaurantpos.localapi.licensing.LicenseDtos.*;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import tools.jackson.databind.ObjectMapper;

@Service
public class LicenseService {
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
            return new LicenseStatus(
                "UNCONFIGURED", null, null, null, null, List.of(),
                "No vendor public key or signed license file is configured."
            );
        }

        try {
            byte[] envelopeBytes = Files.readAllBytes(Path.of(licenseFile));
            LicenseEnvelope envelope = mapper.readValue(envelopeBytes, LicenseEnvelope.class);
            if (envelope.payloadBase64() == null || envelope.signatureBase64() == null) {
                return invalid("License envelope is incomplete.");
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
                    expiresAt, safeFeatures(payload.features()), "The signed license has expired."
                );
            }
            return new LicenseStatus(
                "VALID", payload.licenseId(), payload.customerName(), payload.plan(),
                expiresAt, safeFeatures(payload.features()), "The signed license is valid."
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

    private static List<String> safeFeatures(List<String> features) {
        if (features == null) return List.of();
        return features.stream().filter(value -> value != null && value.length() <= 80).limit(100).toList();
    }

    private static LicenseStatus invalid(String message) {
        return new LicenseStatus("INVALID", null, null, null, null, List.of(), message);
    }
}
