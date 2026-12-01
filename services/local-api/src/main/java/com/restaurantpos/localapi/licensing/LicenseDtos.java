package com.restaurantpos.localapi.licensing;

import java.time.OffsetDateTime;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class LicenseDtos {
    private LicenseDtos() {}

    public record LicenseEnvelope(String payloadBase64, String signatureBase64) {}

    public record InstallLicenseRequest(
        @NotBlank @Size(max = 65536) String envelopeJson
    ) {}

    public record LicensePayload(
        String licenseId,
        String customerName,
        String plan,
        String issuedAt,
        String expiresAt,
        List<String> features
    ) {}

    public record LicenseStatus(
        String state,
        String licenseId,
        String customerName,
        String plan,
        OffsetDateTime expiresAt,
        List<String> features,
        String message,
        boolean enforcementRequired
    ) {}
}
