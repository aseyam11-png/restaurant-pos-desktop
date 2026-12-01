package com.restaurantpos.localapi.settings;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.catalog.CatalogDtos.*;
import com.restaurantpos.localapi.catalog.CatalogService;
import com.restaurantpos.localapi.cash.CashShiftDtos.OpenShiftRequest;
import com.restaurantpos.localapi.cash.CashShiftService;
import com.restaurantpos.localapi.orders.OrderDtos.*;
import com.restaurantpos.localapi.orders.OrderService;
import com.restaurantpos.localapi.settings.StoreSettingsDtos.UpdateStoreSettingsRequest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "pos.security.local-token=integration-test-token")
@Transactional
class StoreSettingsIntegrationTest {
    @Autowired private StoreSettingsService settings;
    @Autowired private CatalogService catalog;
    @Autowired private OrderService orders;
    @Autowired private CashShiftService cashShifts;

    @Test
    void storeIdentityCurrencyAndTaxRateArePersisted() {
        var initial = settings.get();
        assertEquals("ILS", initial.currency());
        assertEquals(new BigDecimal("0.00"), initial.taxRatePercent());

        var updated = settings.update(new UpdateStoreSettingsRequest(
            "SAR", new BigDecimal("7.50"), "مطعم الاختبار", "أهلاً وسهلاً"
        ));
        assertEquals("SAR", updated.currency());
        assertEquals(new BigDecimal("7.50"), updated.taxRatePercent());
        assertEquals("مطعم الاختبار", updated.businessName());
        assertEquals("أهلاً وسهلاً", updated.receiptFooter());
    }

    @Test
    void orderUsesTheCurrentStoreCurrencyAndTaxRate() {
        settings.update(new UpdateStoreSettingsRequest(
            "SAR", new BigDecimal("7.50"), "Restaurant", "Thank you"
        ));
        var category = catalog.createCategory(new CreateCategoryRequest("SAR-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "SAR item", "piece", PricingMode.FIXED,
            new BigDecimal("4.00"), false
        ));

        var order = orders.createOrder("sar-order-" + UUID.randomUUID(), new CreateOrderRequest(
            "SAR customer", OrderType.TAKEAWAY,
            List.of(new OrderLineRequest(product.id(), BigDecimal.ONE, null)),
            BigDecimal.ZERO, BigDecimal.ZERO, "SAR", List.of()
        ));
        assertEquals("SAR", order.currency());
        assertEquals(new BigDecimal("0.30"), order.taxAmount());
        assertEquals(new BigDecimal("4.30"), order.total());

        assertThrows(PosException.class, () ->
            orders.createOrder("wrong-currency-" + UUID.randomUUID(), new CreateOrderRequest(
                "Wrong currency", OrderType.TAKEAWAY,
                List.of(new OrderLineRequest(product.id(), BigDecimal.ONE, null)),
                BigDecimal.ZERO, BigDecimal.ZERO, "ILS", List.of()
            ))
        );
    }

    @Test
    void currencyCannotChangeAfterOpeningACashShift() {
        var shift = cashShifts.open(new OpenShiftRequest(new BigDecimal("20.00"), "Untrusted label"));
        assertEquals("ILS", shift.currency());

        assertThrows(PosException.class, () ->
            settings.update(new UpdateStoreSettingsRequest(
                "SAR", new BigDecimal("0.00"), "Restaurant", "Thank you"
            ))
        );
        assertEquals("ILS", settings.get().currency());
    }

    @Test
    void currencyCannotChangeAfterAFinancialTransactionExists() {
        var category = catalog.createCategory(new CreateCategoryRequest("Settings-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Settings item", "piece", PricingMode.FIXED,
            new BigDecimal("4.00"), false
        ));
        orders.createOrder("settings-lock-" + UUID.randomUUID(), new CreateOrderRequest(
            "Settings customer", OrderType.TAKEAWAY,
            List.of(new OrderLineRequest(product.id(), BigDecimal.ONE, null)),
            BigDecimal.ZERO, BigDecimal.ZERO, "ILS", List.of()
        ));

        assertThrows(PosException.class, () ->
            settings.update(new UpdateStoreSettingsRequest(
                "SAR", new BigDecimal("0.00"), "Restaurant", "Thank you"
            ))
        );
        assertEquals("ILS", settings.get().currency());
    }

    @Test
    void taxRateCannotExceedOneHundredPercent() {
        assertThrows(PosException.class, () -> settings.update(new UpdateStoreSettingsRequest(
            "ILS", new BigDecimal("100.01"), "Restaurant", "Thank you"
        )));
    }
}
