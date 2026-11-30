package com.restaurantpos.localapi.licensing;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LicenseServiceTest {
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

        byte[] tampered = Arrays.copyOf(payload, payload.length);
        tampered[3] = 'X';
        assertFalse(LicenseService.verifyEd25519(pair.getPublic().getEncoded(), tampered, signature));
        assertFalse(LicenseService.verifyEd25519(pair.getPublic().getEncoded(), payload, new byte[] {1, 2, 3}));
    }
}
