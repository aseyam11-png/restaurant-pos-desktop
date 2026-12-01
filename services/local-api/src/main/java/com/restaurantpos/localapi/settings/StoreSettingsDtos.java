package com.restaurantpos.localapi.settings;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class StoreSettingsDtos {
    private StoreSettingsDtos() {}

    public record StoreSettingsView(
        String currency,
        BigDecimal taxRatePercent,
        String businessName,
        String receiptFooter
    ) {}

    public record UpdateStoreSettingsRequest(
        @NotBlank @Pattern(regexp = "[A-Za-z]{3}") String currency,
        @NotNull @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal taxRatePercent,
        @NotBlank @Size(min = 2, max = 120) String businessName,
        @NotNull @Size(max = 240) String receiptFooter
    ) {}
}
