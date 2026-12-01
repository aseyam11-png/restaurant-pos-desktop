package com.restaurantpos.localapi.operations;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.auth.AuthDtos.BootstrapRequest;
import com.restaurantpos.localapi.auth.AuthService;
import com.restaurantpos.localapi.auth.CurrentActor;
import com.restaurantpos.localapi.cash.CashShiftDtos.*;
import com.restaurantpos.localapi.cash.CashShiftService;
import com.restaurantpos.localapi.catalog.CatalogDtos.*;
import com.restaurantpos.localapi.catalog.CatalogService;
import com.restaurantpos.localapi.expenses.ExpenseDtos.CreateExpenseRequest;
import com.restaurantpos.localapi.expenses.ExpenseService;
import com.restaurantpos.localapi.inventory.InventoryDtos.*;
import com.restaurantpos.localapi.inventory.InventoryService;
import com.restaurantpos.localapi.orders.OrderDtos.PaymentMethod;
import com.restaurantpos.localapi.purchases.PurchaseDtos.*;
import com.restaurantpos.localapi.purchases.PurchaseService;
import com.restaurantpos.localapi.purchases.SupplierPaymentDtos.RecordPaymentRequest;
import com.restaurantpos.localapi.purchases.SupplierPaymentService;
import com.restaurantpos.localapi.suppliers.SupplierDtos.CreateSupplierRequest;
import com.restaurantpos.localapi.suppliers.SupplierService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "pos.security.local-token=integration-test-token")
@Transactional
class OperationsIntegrationTest {
    @Autowired private AuthService auth;
    @Autowired private CashShiftService cashShifts;
    @Autowired private CatalogService catalog;
    @Autowired private InventoryService inventory;
    @Autowired private SupplierService suppliers;
    @Autowired private PurchaseService purchases;
    @Autowired private SupplierPaymentService supplierPayments;
    @Autowired private ExpenseService expenses;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void cashShiftReconcilesOpeningAndManualMovementsAndPreventsNegativeCash() {
        CashShiftView opened = cashShifts.open(new OpenShiftRequest(new BigDecimal("50.00"), "Owner"));
        assertEquals(new BigDecimal("50.00"), opened.expectedCash());

        cashShifts.addManualMovement(new ManualMovementRequest(
            ManualMovementType.CASH_OUT, new BigDecimal("20.00"), "Small cash expense", "Cashier"
        ));
        cashShifts.addManualMovement(new ManualMovementRequest(
            ManualMovementType.CASH_IN, new BigDecimal("5.00"), "Cash correction", "Cashier"
        ));

        CashShiftView active = cashShifts.active();
        assertEquals(new BigDecimal("35.00"), active.expectedCash());
        assertThrows(PosException.class, () ->
            cashShifts.addManualMovement(new ManualMovementRequest(
                ManualMovementType.CASH_OUT, new BigDecimal("36.00"), "Overdraw", "Cashier"
            ))
        );
        assertEquals(new BigDecimal("35.00"), cashShifts.active().expectedCash());

        CashShiftView closed = cashShifts.close(opened.id(), new CloseShiftRequest(new BigDecimal("35.00"), "Owner"));
        assertEquals("CLOSED", closed.status());
        assertEquals(new BigDecimal("0.00"), closed.variance());
    }

    @Test
    void inventoryLedgerPreventsNegativeStock() {
        var category = catalog.createCategory(new CreateCategoryRequest("Inventory-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Stock product", "piece", PricingMode.FIXED,
            new BigDecimal("4.00"), true
        ));

        inventory.recordMovement(new RecordMovementRequest(
            product.id(), MovementType.RECEIPT, new BigDecimal("3.500"), "Opening receipt", "Owner", new BigDecimal("2.00")
        ));
        inventory.recordMovement(new RecordMovementRequest(
            product.id(), MovementType.WASTE, new BigDecimal("-1.000"), "Damaged goods", "Manager", null
        ));

        var balance = inventory.listBalances(null, false, 10).stream()
            .filter(row -> row.productId().equals(product.id()))
            .findFirst().orElseThrow();
        assertEquals(new BigDecimal("2.500"), balance.quantityOnHand());

        assertThrows(PosException.class, () -> inventory.recordMovement(new RecordMovementRequest(
            product.id(), MovementType.WASTE, new BigDecimal("-3.000"), "Excess waste", "Manager", null
        )));
        var unchanged = inventory.listBalances(null, false, 10).stream()
            .filter(row -> row.productId().equals(product.id()))
            .findFirst().orElseThrow();
        assertEquals(new BigDecimal("2.500"), unchanged.quantityOnHand());

        assertThrows(PosException.class, () -> inventory.recordMovement(new RecordMovementRequest(
            product.id(), MovementType.RECEIPT, new BigDecimal("1.000"),
            "Uncosted receipt must fail", "Owner", null
        )));

    }

    @Test
    void openingStockValuationIsAuditedAndRejectsStaleQuantity() {
        var category = catalog.createCategory(new CreateCategoryRequest("Revalue-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Opening stock item", "piece", PricingMode.FIXED,
            new BigDecimal("15.00"), true
        ));
        inventory.recordMovement(new RecordMovementRequest(
            product.id(), MovementType.RECEIPT, new BigDecimal("4.000"),
            "Opening count", "Owner", new BigDecimal("2.00")
        ));

        var owner = auth.bootstrap(new BootstrapRequest(
            "revalue_owner_" + UUID.randomUUID().toString().substring(0, 8),
            "Inventory Owner",
            "A-Strong-Password-2026"
        ));
        CurrentActor.set(auth.authenticate(owner.accessToken()));
        try {
            var valued = inventory.revalueStock(new RevalueStockRequest(
                product.id(), new BigDecimal("4.000"), new BigDecimal("30.00"),
                "Opening stocktake valuation"
            ));
            assertEquals(new BigDecimal("7.500000"), valued.averageUnitCost());
            assertEquals(new BigDecimal("30.0000"), valued.inventoryValue());

            assertThrows(PosException.class, () -> inventory.revalueStock(new RevalueStockRequest(
                product.id(), new BigDecimal("3.000"), new BigDecimal("20.00"),
                "Stale quantity valuation"
            )));
        } finally {
            CurrentActor.clear();
        }

        Long events = jdbc.queryForObject(
            "SELECT COUNT(*) FROM inventory_valuation_events WHERE product_id = ?",
            Long.class, product.id()
        );
        assertEquals(1L, events);
        Long audits = jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_events WHERE aggregate_id = ? AND event_type = 'INVENTORY_VALUATION_RECORDED'",
            Long.class, product.id()
        );
        assertEquals(1L, audits);
    }

    @Test
    void emptyTrackedProductHasKnownZeroInventoryValueWithoutOpeningCost() {
        var category = catalog.createCategory(new CreateCategoryRequest("Empty-stock-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Empty tracked product", "piece", PricingMode.FIXED,
            new BigDecimal("4.00"), true
        ));

        var balance = inventory.listBalances("Empty tracked product", false, 10).get(0);
        assertEquals(new BigDecimal("0.000"), balance.quantityOnHand());
        assertTrue(balance.costValued());
        assertEquals(new BigDecimal("0.0000"), balance.inventoryValue());
        assertNull(balance.averageUnitCost());
    }

    @Test
    void purchaseIsIdempotentAndPostsOneStockMovement() {
        var supplier = suppliers.create(new CreateSupplierRequest(
            "Supplier-" + UUID.randomUUID(), "0590000000", null, "Test supplier"
        ));
        var category = catalog.createCategory(new CreateCategoryRequest("Purchase-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Purchased product", "box", PricingMode.FIXED,
            new BigDecimal("8.00"), true
        ));
        var request = new CreatePurchaseRequest(
            supplier.id(),
            List.of(new PurchaseLineRequest(product.id(), new BigDecimal("5.000"), new BigDecimal("2.00"))),
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            null,
            "ILS",
            "Owner",
            OffsetDateTime.now()
        );
        String key = "purchase-" + UUID.randomUUID();
        PurchaseView first = purchases.create(key, request);
        PurchaseView replay = purchases.create(key, request);

        assertEquals(first.id(), replay.id());
        assertEquals(new BigDecimal("10.00"), first.total());
        assertEquals(new BigDecimal("10.00"), first.dueAmount());

        var balance = inventory.listBalances("Purchased product", false, 10).stream()
            .filter(row -> row.productId().equals(product.id()))
            .findFirst().orElseThrow();
        assertEquals(new BigDecimal("5.000"), balance.quantityOnHand());

        Long movements = jdbc.queryForObject(
            "SELECT COUNT(*) FROM inventory_movements WHERE reference_type = 'PURCHASE' AND reference_id = ?",
            Long.class,
            first.id()
        );
        assertEquals(1L, movements);
    }

    @Test
    void purchaseDiscountAllocationNeverExceedsTheInvoiceDiscount() {
        var category = catalog.createCategory(new CreateCategoryRequest("Discount-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Discount allocation item", "piece", PricingMode.FIXED,
            new BigDecimal("3.00"), true
        ));
        List<PurchaseLineRequest> lines = java.util.stream.IntStream.range(0, 6)
            .mapToObj(i -> new PurchaseLineRequest(product.id(), BigDecimal.ONE, new BigDecimal("1.00")))
            .toList();
        PurchaseView purchase = purchases.create("discount-purchase-" + UUID.randomUUID(),
            new CreatePurchaseRequest(
                null, lines, new BigDecimal("0.04"), BigDecimal.ZERO, null, "ILS", "Owner",
                OffsetDateTime.now()
            )
        );

        assertEquals(new BigDecimal("5.96"), purchase.total());
        assertEquals(new BigDecimal("0.04"), jdbc.queryForObject(
            "SELECT SUM(discount_allocated) FROM purchase_lines WHERE purchase_id = ?",
            BigDecimal.class, purchase.id()
        ));
        assertEquals(new BigDecimal("5.9600"), inventory.listBalances("Discount allocation item", false, 10)
            .get(0).inventoryValue());
    }

    @Test
    void cashExpenseIsIdempotentAndReconcilesAgainstShift() {
        CashShiftView shift = cashShifts.open(new OpenShiftRequest(new BigDecimal("30.00"), "Owner"));
        var request = new CreateExpenseRequest(
            "Utilities", "Shop electricity", new BigDecimal("12.50"),
            PaymentMethod.CASH, OffsetDateTime.now(), "Owner"
        );
        String key = "expense-" + UUID.randomUUID();
        var first = expenses.create(key, request);
        var replay = expenses.create(key, request);

        assertEquals(first.id(), replay.id());
        assertEquals(shift.id(), first.cashShiftId());
        assertEquals(new BigDecimal("17.50"), cashShifts.active().expectedCash());

        Long movements = jdbc.queryForObject(
            "SELECT COUNT(*) FROM cash_movements WHERE shift_id = ? AND reference_type = 'EXPENSE' AND reference_id = ?",
            Long.class,
            shift.id(),
            first.id()
        );
        assertEquals(1L, movements);
    }
    @Test
    void expenseListSupportsDeterministicOffsetPagination() {
        OffsetDateTime now = OffsetDateTime.now();
        expenses.create("expense-page-new-" + UUID.randomUUID(), new CreateExpenseRequest(
            "Utilities", "Later expense", new BigDecimal("5.00"),
            PaymentMethod.BANK_CARD, now, "Owner"
        ));
        var earlier = expenses.create("expense-page-old-" + UUID.randomUUID(), new CreateExpenseRequest(
            "Utilities", "Earlier expense", new BigDecimal("7.00"),
            PaymentMethod.WALLET, now.minusMinutes(1), "Owner"
        ));

        var beforeSnapshot = expenses.list(now.minusDays(1), now.plusDays(1), 10, 0, now.minusSeconds(5));
        assertTrue(beforeSnapshot.isEmpty());

        var secondPage = expenses.list(now.minusDays(1), now.plusDays(1), 1, 1, now.plusSeconds(5));

        assertEquals(1, secondPage.size());
        assertEquals(earlier.id(), secondPage.get(0).id());
    }

    @Test
    void supplierPaymentsSettleOutstandingBalanceIdempotently() {
        var category = catalog.createCategory(new CreateCategoryRequest("SupplierPay-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Supplier pay product", "pack", PricingMode.FIXED,
            new BigDecimal("10.00"), true
        ));
        PurchaseView purchase = purchases.create("supplier-pay-purchase-" + UUID.randomUUID(),
            new CreatePurchaseRequest(
                null,
                List.of(new PurchaseLineRequest(product.id(), new BigDecimal("1.000"), new BigDecimal("10.00"))),
                BigDecimal.ZERO, BigDecimal.ZERO, null, "ILS", "Owner", OffsetDateTime.now()
            )
        );
        assertEquals("UNPAID", purchase.paymentStatus());
        assertEquals(new BigDecimal("10.00"), purchase.dueAmount());

        String firstKey = "supplier-payment-" + UUID.randomUUID();
        var first = supplierPayments.record(
            purchase.id(), firstKey,
            new RecordPaymentRequest(new BigDecimal("3.00"), PaymentMethod.BANK_CARD, "Owner")
        );
        var replay = supplierPayments.record(
            purchase.id(), firstKey,
            new RecordPaymentRequest(new BigDecimal("3.00"), PaymentMethod.BANK_CARD, "Owner")
        );
        assertEquals(first.id(), replay.id());
        assertEquals(new BigDecimal("3.00"), first.purchasePaidTotal());
        assertEquals(new BigDecimal("7.00"), first.purchaseDueTotal());
        assertEquals("PARTIALLY_PAID", first.purchasePaymentStatus());

        var finalPayment = supplierPayments.record(
            purchase.id(), "supplier-payment-final-" + UUID.randomUUID(),
            new RecordPaymentRequest(new BigDecimal("7.00"), PaymentMethod.WALLET, "Owner")
        );
        assertEquals(new BigDecimal("10.00"), finalPayment.purchasePaidTotal());
        assertEquals(new BigDecimal("0.00"), finalPayment.purchaseDueTotal());
        assertEquals("PAID", finalPayment.purchasePaymentStatus());
        assertEquals(2, supplierPayments.list(purchase.id()).size());

        assertThrows(PosException.class, () -> supplierPayments.record(
            purchase.id(), "supplier-payment-over-" + UUID.randomUUID(),
            new RecordPaymentRequest(new BigDecimal("0.01"), PaymentMethod.BANK_CARD, "Owner")
        ));
    }

}
