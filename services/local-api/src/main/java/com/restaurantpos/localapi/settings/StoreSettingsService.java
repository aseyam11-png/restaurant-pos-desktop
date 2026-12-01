package com.restaurantpos.localapi.settings;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.settings.StoreSettingsDtos.StoreSettingsView;
import com.restaurantpos.localapi.settings.StoreSettingsDtos.UpdateStoreSettingsRequest;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StoreSettingsService {
    private final JdbcTemplate jdbc;

    public StoreSettingsService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public StoreSettingsView get() {
        Map<String, String> values = jdbc.query(
            "SELECT setting_key, setting_value FROM store_settings",
            rs -> {
                Map<String, String> result = new HashMap<>();
                while (rs.next()) result.put(rs.getString("setting_key"), rs.getString("setting_value"));
                return result;
            }
        );
        return new StoreSettingsView(
            values.getOrDefault("currency", "ILS").trim().toUpperCase(Locale.ROOT),
            new BigDecimal(values.getOrDefault("tax_rate_percent", "0.00")).setScale(2, RoundingMode.UNNECESSARY),
            values.getOrDefault("business_name", "Restaurant"),
            values.getOrDefault("receipt_footer", "Thank you")
        );
    }

    @Transactional
    public StoreSettingsView update(UpdateStoreSettingsRequest request) {
        if (request == null || request.currency() == null || request.taxRatePercent() == null
            || request.businessName() == null || request.receiptFooter() == null) {
            throw PosException.badRequest("INVALID_STORE_SETTINGS", "All store settings fields are required.");
        }

        String currency = request.currency().trim().toUpperCase(Locale.ROOT);
        if (!currency.matches("[A-Z]{3}")) {
            throw PosException.badRequest("INVALID_CURRENCY", "Currency must be a three-letter code.");
        }
        BigDecimal taxRate = request.taxRatePercent();
        if (taxRate.signum() < 0 || taxRate.compareTo(new BigDecimal("100.00")) > 0
            || taxRate.scale() > 2 || taxRate.precision() > 5) {
            throw PosException.badRequest("INVALID_TAX_RATE", "Tax rate must be between 0 and 100 percent with at most two decimal places.");
        }
        String businessName = request.businessName().trim();
        String receiptFooter = request.receiptFooter().trim();
        if (businessName.length() < 2 || businessName.length() > 120 || receiptFooter.length() > 240) {
            throw PosException.badRequest("INVALID_STORE_SETTINGS", "Store name or receipt footer is outside the allowed length.");
        }

        String currentCurrency = jdbc.query(
            "SELECT setting_value FROM store_settings WHERE setting_key = 'currency' FOR UPDATE",
            rs -> rs.next() ? rs.getString(1).trim() : "ILS"
        );
        if (!currentCurrency.equalsIgnoreCase(currency)) {
            Boolean hasTransactions = jdbc.query("""
                SELECT
                    EXISTS (SELECT 1 FROM orders)
                    OR EXISTS (SELECT 1 FROM purchases)
                    OR EXISTS (SELECT 1 FROM expenses)
                    OR EXISTS (SELECT 1 FROM cash_shifts)
                """,
                rs -> rs.next() && rs.getBoolean(1)
            );
            if (Boolean.TRUE.equals(hasTransactions)) {
                throw PosException.conflict(
                    "CURRENCY_LOCKED_BY_TRANSACTIONS",
                    "Store currency cannot change after a financial transaction has been recorded."
                );
            }
        }

        save("currency", currency);
        save("tax_rate_percent", taxRate.setScale(2, RoundingMode.UNNECESSARY).toPlainString());
        save("business_name", businessName);
        save("receipt_footer", receiptFooter);
        return get();
    }

    private void save(String key, String value) {
        jdbc.update("""
            INSERT INTO store_settings(setting_key, setting_value, updated_at)
            VALUES (?, ?, now())
            ON CONFLICT (setting_key)
            DO UPDATE SET setting_value = EXCLUDED.setting_value, updated_at = now()
            """, key, value);
    }
}
