package com.restaurantpos.localapi.licensing;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.UUID;

import com.restaurantpos.localapi.api.PosException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

class LicenseServiceTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void verifiesTheExactSignedPayloadAndRejectsTampering() throws Exception {
        var generator = KeyPairGenerator.getInstance("Ed25519");
        var pair = generator.generateKeyPair();
        byte[] payload = """
            {"licenseId":"test-1","customerName":"Test Shop","plan":"PERPETUAL"}
            """.getBytes(StandardCharsets.UTF_8);

        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(pair.getPrivate());
        signer.update(payload);
        byte[] signature = signer.sign();

        assertTrue(LicenseService.verifyEd25519(pair.getPublic().getEncoded(), payload, signature));

        byte[] tampered = payload.clone();
        tampered[3] = 'X';
        assertFalse(LicenseService.verifyEd25519(pair.getPublic().getEncoded(), tampered, signature));
        assertFalse(LicenseService.verifyEd25519(pair.getPublic().getEncoded(), payload, new byte[] {1, 2, 3}));
    }

    @Test
    void installsOnlyValidSignedLicenseAndPreservesPreviousFileOnFailure() throws Exception {
        var generator = KeyPairGenerator.getInstance("Ed25519");
        var pair = generator.generateKeyPair();
        String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        Path licensePath = temporaryDirectory.resolve("license.json");
        LicenseService service = new LicenseService(
            new ObjectMapper(),
            publicKey,
            licensePath.toString(),
            true
        );

        String validEnvelope = signedEnvelope(pair, "valid-" + UUID.randomUUID());
        var installed = service.installSignedLicense(validEnvelope);
        assertEquals("VALID", installed.state());
        assertTrue(installed.enforcementRequired());
        assertEquals(validEnvelope, Files.readString(licensePath, StandardCharsets.UTF_8));
        assertEquals("VALID", service.status().state());

        byte[] original = Files.readAllBytes(licensePath);
        LicenseDtos.LicenseEnvelope parsed = new ObjectMapper().readValue(
            validEnvelope, LicenseDtos.LicenseEnvelope.class
        );
        String invalidEnvelope = """
            {"payloadBase64":"%s","signatureBase64":"%s"}
            """.formatted(
                parsed.payloadBase64(),
                Base64.getEncoder().encodeToString(new byte[] {1, 2, 3})
            ).trim();
        assertThrows(PosException.class, () -> service.installSignedLicense(invalidEnvelope));
        assertArrayEquals(original, Files.readAllBytes(licensePath));
        try (var files = Files.list(temporaryDirectory)) {
            assertEquals(1L, files.count(), "failed install must not leave a temporary license file");
        }
    }

    @Test
    void rejectsOversizedOrUnconfiguredLicenseInstall() throws Exception {
        Path licensePath = temporaryDirectory.resolve("license.json");
        LicenseService unconfigured = new LicenseService(new ObjectMapper(), "", licensePath.toString(), true);

        assertThrows(PosException.class, () -> unconfigured.installSignedLicense("{\"payloadBase64\":\"x\"}"));
        assertThrows(PosException.class, () -> new LicenseService(
            new ObjectMapper(),
            Base64.getEncoder().encodeToString(KeyPairGenerator.getInstance("Ed25519").generateKeyPair().getPublic().getEncoded()),
            licensePath.toString(),
            true
        ).installSignedLicense("x".repeat(65_537)));
        assertFalse(Files.exists(licensePath));
    }

    private static String signedEnvelope(
        java.security.KeyPair pair,
        String licenseId
    ) throws Exception {
        OffsetDateTime now = OffsetDateTime.now().minusMinutes(1);
        String payload = """
            {"licenseId":"%s","customerName":"Test Shop","plan":"SUBSCRIPTION","issuedAt":"%s","expiresAt":"%s","features":["POS","REPORTS"]}
            """.formatted(
                licenseId,
                now,
                now.plusDays(365)
            );
        byte[] payloadBytes = payload.getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(pair.getPrivate());
        signer.update(payloadBytes);
        String payloadBase64 = Base64.getEncoder().encodeToString(payloadBytes);
        String signatureBase64 = Base64.getEncoder().encodeToString(signer.sign());
        return """
            {"payloadBase64":"%s","signatureBase64":"%s"}
            """.formatted(payloadBase64, signatureBase64).trim();
    }
}
