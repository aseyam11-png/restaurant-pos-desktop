package com.restaurantpos.localapi.orders;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.catalog.CatalogDtos.CreateCategoryRequest;
import com.restaurantpos.localapi.catalog.CatalogDtos.CreateProductRequest;
import com.restaurantpos.localapi.catalog.CatalogDtos.PricingMode;
import com.restaurantpos.localapi.catalog.CatalogService;
import com.restaurantpos.localapi.cash.CashShiftService;
import com.restaurantpos.localapi.cash.CashShiftDtos.OpenShiftRequest;
import com.restaurantpos.localapi.inventory.InventoryDtos.*;
import com.restaurantpos.localapi.inventory.InventoryService;
import com.restaurantpos.localapi.orders.OrderDtos.*;
import com.restaurantpos.localapi.orders.SalesReturnService;
import com.restaurantpos.localapi.orders.SalesReturnDtos.CreateSalesReturnRequest;
import com.restaurantpos.localapi.orders.SalesReturnDtos.ReturnDisposition;
import com.restaurantpos.localapi.orders.SalesReturnDtos.SalesReturnLineRequest;
import com.restaurantpos.localapi.purchases.PurchaseDtos.CreatePurchaseRequest;
import com.restaurantpos.localapi.purchases.PurchaseDtos.PurchaseLineRequest;
import com.restaurantpos.localapi.purchases.PurchaseService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "pos.security.local-token=integration-test-token")
@Transactional
class OrderFlowIntegrationTest {
    @Autowired private CatalogService catalog;
    @Autowired private OrderService orders;
    @Autowired private SalesReturnService salesReturns;
    @Autowired private CashShiftService cashShifts;
    @Autowired private InventoryService inventory;
    @Autowired private PurchaseService purchases;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void walletOrderIsIdempotentAndSenderPhoneIsNotInOrderView() {
        var category = catalog.createCategory(new CreateCategoryRequest("Test-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Integration product", "piece", PricingMode.FIXED,
            new BigDecimal("10.00"), false
        ));
        var request = new CreateOrderRequest(
            "Integration customer", OrderType.TAKEAWAY,
            List.of(new OrderLineRequest(product.id(), new BigDecimal("1"), null)),
            BigDecimal.ZERO, BigDecimal.ZERO, "ILS",
            List.of(new PaymentRequest(PaymentMethod.WALLET, new BigDecimal("10.00"), "0591234567"))
        );

        OrderView first = orders.createOrder("integration-" + UUID.randomUUID(), request);
        assertEquals(new BigDecimal("10.00"), first.total());
        assertEquals(PaymentStatus.PENDING_CONFIRMATION, first.paymentStatus());
        assertEquals(1, first.lines().size());
        assertEquals(1, first.payments().size());

        String storedSender = jdbc.queryForObject(
            "SELECT sender_phone FROM payments WHERE order_id = ?", String.class, first.id()
        );
        assertEquals("0591234567", storedSender);
        assertFalse(first.toString().contains(storedSender));
        var customerDocument = orders.customerDocument(first.id());
        assertFalse(customerDocument.toString().contains(storedSender));
        assertEquals("Integration customer", customerDocument.customerName());
        assertEquals(1, customerDocument.lines().size());
        assertFalse(customerDocument.toString().contains(Long.toString(product.productNumber())));

        String idempotencyKey = "replay-" + UUID.randomUUID();
        OrderView original = orders.createOrder(idempotencyKey, request);
        OrderView replay = orders.createOrder(idempotencyKey, request);
        assertEquals(original.id(), replay.id());

        CreateOrderRequest changedRequest = new CreateOrderRequest(
            "Different customer", request.orderType(), request.lines(),
            request.discountAmount(), request.taxAmount(), request.currency(), request.payments()
        );
        assertThrows(PosException.class, () -> orders.createOrder(idempotencyKey, changedRequest));

        OrderView paid = orders.confirmPayment(first.id(), first.payments().get(0).id(), "Integration owner");
        assertEquals(PaymentStatus.PAID, paid.paymentStatus());
        assertThrows(PosException.class, () -> orders.cancelOrder(first.id(), "Test cancellation"));
    }

    @Test
    void newOrderQueuesCustomerAndKitchenTicketsAndCancelsOnlyUndispatchedJobs() {
        var category = catalog.createCategory(new CreateCategoryRequest("Print-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Kitchen test item", "piece", PricingMode.FIXED,
            new BigDecimal("8.00"), false
        ));
        OrderView order = orders.createOrder("print-flow-" + UUID.randomUUID(), new CreateOrderRequest(
            "Print customer", OrderType.TAKEAWAY,
            List.of(new OrderLineRequest(product.id(), BigDecimal.ONE, null)),
            BigDecimal.ZERO, BigDecimal.ZERO, "ILS", List.of()
        ));

        Long customerJobs = jdbc.queryForObject(
            "SELECT COUNT(*) FROM print_jobs WHERE order_id = ? AND document_type = 'CUSTOMER_ORDER' AND status = 'QUEUED'",
            Long.class, order.id()
        );
        Long kitchenJobs = jdbc.queryForObject(
            "SELECT COUNT(*) FROM print_jobs WHERE order_id = ? AND document_type = 'KITCHEN_TICKET' AND status = 'QUEUED'",
            Long.class, order.id()
        );
        assertEquals(1L, customerJobs);
        assertEquals(1L, kitchenJobs);

        jdbc.update("""
            UPDATE print_jobs SET status = 'DISPATCHED'
            WHERE order_id = ? AND document_type = 'CUSTOMER_ORDER'
            """, order.id());
        OrderView cancelled = orders.cancelOrder(order.id(), "Cancelled after customer ticket dispatch");
        assertEquals(PreparationStatus.CANCELLED, cancelled.preparationStatus());

        String customerStatus = jdbc.queryForObject(
            "SELECT status FROM print_jobs WHERE order_id = ? AND document_type = 'CUSTOMER_ORDER'",
            String.class, order.id()
        );
        String kitchenStatus = jdbc.queryForObject(
            "SELECT status FROM print_jobs WHERE order_id = ? AND document_type = 'KITCHEN_TICKET'",
            String.class, order.id()
        );
        assertEquals("DISPATCHED", customerStatus);
        assertEquals("CANCELLED", kitchenStatus);

        Long cancellationEvents = jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_events WHERE aggregate_id = ? AND event_type = 'ORDER_CANCELLED'",
            Long.class, order.id()
        );
        assertEquals(1L, cancellationEvents);
    }

    @Test
    void preparationTransitionsAreOrderedAndAudited() {
        var category = catalog.createCategory(new CreateCategoryRequest("Flow-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Flow product", "piece", PricingMode.FIXED,
            new BigDecimal("3.50"), false
        ));
        OrderView order = orders.createOrder("flow-" + UUID.randomUUID(), new CreateOrderRequest(
            "Flow customer", OrderType.DINE_IN,
            List.of(new OrderLineRequest(product.id(), new BigDecimal("2"), null)),
            BigDecimal.ZERO, BigDecimal.ZERO, "ILS", List.of()
        ));

        assertEquals(PreparationStatus.IN_PREPARATION,
            orders.changePreparationStatus(order.id(), PreparationStatus.IN_PREPARATION).preparationStatus());
        assertEquals(PreparationStatus.READY,
            orders.changePreparationStatus(order.id(), PreparationStatus.READY).preparationStatus());
        assertEquals(PreparationStatus.DELIVERED,
            orders.changePreparationStatus(order.id(), PreparationStatus.DELIVERED).preparationStatus());

        assertThrows(PosException.class, () ->
            orders.changePreparationStatus(order.id(), PreparationStatus.IN_PREPARATION)
        );
        assertThrows(PosException.class, () -> orders.cancelOrder(order.id(), "Too late"));
        Long events = jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_events WHERE aggregate_id = ?", Long.class, order.id()
        );
        assertEquals(4L, events);
    }

    @Test
    void additionalPaymentsAreIdempotentBoundedAndUpdateCashLedger() {
        cashShifts.open(new OpenShiftRequest(BigDecimal.ZERO, "Owner"));
        var category = catalog.createCategory(new CreateCategoryRequest("AddPayment-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Deferred payment product", "piece", PricingMode.FIXED,
            new BigDecimal("20.00"), false
        ));
        OrderView order = orders.createOrder("deferred-order-" + UUID.randomUUID(), new CreateOrderRequest(
            "Deferred customer", OrderType.DINE_IN,
            List.of(new OrderLineRequest(product.id(), BigDecimal.ONE, null)),
            BigDecimal.ZERO, BigDecimal.ZERO, "ILS", List.of()
        ));
        assertEquals(PaymentStatus.UNPAID, order.paymentStatus());

        String cashKey = "add-cash-" + UUID.randomUUID();
        PaymentRequest cashPayment = new PaymentRequest(PaymentMethod.CASH, new BigDecimal("5.00"), null);
        OrderView partial = orders.addPayment(order.id(), cashKey, cashPayment);
        assertEquals(PaymentStatus.PARTIALLY_PAID, partial.paymentStatus());
        assertEquals(new BigDecimal("5.00"), cashShifts.active().expectedCash());

        OrderView replay = orders.addPayment(order.id(), cashKey, cashPayment);
        assertEquals(1, replay.payments().size());
        assertEquals(new BigDecimal("5.00"), cashShifts.active().expectedCash());

        assertThrows(PosException.class, () -> orders.addPayment(
            order.id(), cashKey, new PaymentRequest(PaymentMethod.CASH, new BigDecimal("6.00"), null)
        ));

        String walletKey = "add-wallet-" + UUID.randomUUID();
        OrderView awaitingWallet = orders.addPayment(
            order.id(), walletKey,
            new PaymentRequest(PaymentMethod.WALLET, new BigDecimal("15.00"), "0591234567")
        );
        assertEquals(PaymentStatus.PENDING_CONFIRMATION, awaitingWallet.paymentStatus());
        var pending = awaitingWallet.payments().stream()
            .filter(payment -> payment.status() == IndividualPaymentStatus.PENDING_CONFIRMATION)
            .findFirst().orElseThrow();
        OrderView paid = orders.confirmPayment(order.id(), pending.id(), "Owner");
        assertEquals(PaymentStatus.PAID, paid.paymentStatus());
        assertEquals(new BigDecimal("5.00"), cashShifts.active().expectedCash());

        assertThrows(PosException.class, () -> orders.addPayment(
            order.id(), "overpay-" + UUID.randomUUID(),
            new PaymentRequest(PaymentMethod.CASH, new BigDecimal("0.01"), null)
        ));
    }
    @Test
    void refundIsAuditedIdempotentAndCanBeFollowedByCancellation() {
        cashShifts.open(new OpenShiftRequest(BigDecimal.ZERO, "Owner"));
        var category = catalog.createCategory(new CreateCategoryRequest("Refund-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Refund product", "piece", PricingMode.FIXED,
            new BigDecimal("12.50"), false
        ));
        OrderView order = orders.createOrder("refund-" + UUID.randomUUID(), new CreateOrderRequest(
            "Refund customer", OrderType.TAKEAWAY,
            List.of(new OrderLineRequest(product.id(), new BigDecimal("2"), null)),
            BigDecimal.ZERO, BigDecimal.ZERO, "ILS",
            List.of(new PaymentRequest(PaymentMethod.CASH, new BigDecimal("25.00"), null))
        ));
        assertEquals(PaymentStatus.PAID, order.paymentStatus());

        OrderView refunded = orders.refundOrder(order.id(), "Customer returned order", "Owner");
        assertEquals(PaymentStatus.REFUNDED, refunded.paymentStatus());
        assertEquals(IndividualPaymentStatus.REFUNDED, refunded.payments().get(0).status());

        OrderView repeatedRefund = orders.refundOrder(order.id(), "Duplicate request", "Owner");
        assertEquals(PaymentStatus.REFUNDED, repeatedRefund.paymentStatus());
        Long refundCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM payment_refunds WHERE order_id = ?", Long.class, order.id()
        );
        assertEquals(1L, refundCount);

        OrderView cancelled = orders.cancelOrder(order.id(), "Order closed after refund");
        assertEquals(PreparationStatus.CANCELLED, cancelled.preparationStatus());
        assertEquals(PaymentStatus.REFUNDED, cancelled.paymentStatus());
        assertEquals(IndividualPaymentStatus.REFUNDED, cancelled.payments().get(0).status());
    }

    @Test
    void cancellingPendingWalletPaymentVoidsPaymentWithoutLeakingSenderPhone() {
        var category = catalog.createCategory(new CreateCategoryRequest("Void-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Void product", "piece", PricingMode.FIXED,
            new BigDecimal("4.00"), false
        ));
        OrderView order = orders.createOrder("void-" + UUID.randomUUID(), new CreateOrderRequest(
            "Void customer", OrderType.DELIVERY,
            List.of(new OrderLineRequest(product.id(), new BigDecimal("1"), null)),
            BigDecimal.ZERO, BigDecimal.ZERO, "ILS",
            List.of(new PaymentRequest(PaymentMethod.WALLET, new BigDecimal("4.00"), "0597654321"))
        ));

        OrderView cancelled = orders.cancelOrder(order.id(), "Wallet transfer not received");
        assertEquals(PreparationStatus.CANCELLED, cancelled.preparationStatus());
        assertEquals(IndividualPaymentStatus.VOIDED, cancelled.payments().get(0).status());
        assertFalse(cancelled.toString().contains("0597654321"));
    }
    @Test
    void cancellationDuringPreparationRestoresTrackedStockValueAndVoidsPendingPayment() {
        var category = catalog.createCategory(new CreateCategoryRequest("PrepCancel-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Preparation cancellation stock", "piece", PricingMode.FIXED,
            new BigDecimal("8.00"), true
        ));
        inventory.recordMovement(new RecordMovementRequest(
            product.id(), MovementType.RECEIPT, new BigDecimal("5.000"),
            "Opening stock", "Owner", new BigDecimal("2.00")
        ));

        OrderView order = orders.createOrder("preparation-cancel-" + UUID.randomUUID(), new CreateOrderRequest(
            "Preparation customer", OrderType.TAKEAWAY,
            List.of(new OrderLineRequest(product.id(), new BigDecimal("2.000"), null)),
            BigDecimal.ZERO, BigDecimal.ZERO, "ILS",
            List.of(new PaymentRequest(PaymentMethod.WALLET, new BigDecimal("16.00"), "0591234567"))
        ));
        assertEquals(new BigDecimal("3.000"), inventory.listBalances("Preparation cancellation stock", false, 10).get(0).quantityOnHand());
        assertEquals(new BigDecimal("6.0000"), inventory.listBalances("Preparation cancellation stock", false, 10).get(0).inventoryValue());

        orders.changePreparationStatus(order.id(), PreparationStatus.IN_PREPARATION);
        OrderView cancelled = orders.cancelOrder(order.id(), "Cancelled after preparation started");

        assertEquals(PreparationStatus.CANCELLED, cancelled.preparationStatus());
        assertEquals(IndividualPaymentStatus.VOIDED, cancelled.payments().get(0).status());
        var balance = inventory.listBalances("Preparation cancellation stock", false, 10).get(0);
        assertEquals(new BigDecimal("5.000"), balance.quantityOnHand());
        assertEquals(new BigDecimal("10.0000"), balance.inventoryValue());
        assertEquals(new BigDecimal("2.000000"), balance.averageUnitCost());
        assertTrue(inventory.listMovements(product.id(), 20).stream()
            .anyMatch(movement -> movement.movementType().equals("CANCEL_RETURN")));
        assertFalse(cancelled.toString().contains("0591234567"));
    }

    @Test
    void cashSaleRefundAndPrePreparationCancellationReconcileCashAndInventory() {
        cashShifts.open(new OpenShiftRequest(new BigDecimal("100.00"), "Owner"));
        var category = catalog.createCategory(new CreateCategoryRequest("StockSale-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Tracked product", "piece", PricingMode.FIXED,
            new BigDecimal("5.00"), true
        ));
        inventory.recordMovement(new RecordMovementRequest(
            product.id(), MovementType.RECEIPT, new BigDecimal("5.000"), "Opening stock", "Owner", new BigDecimal("2.00")
        ));

        OrderView order = orders.createOrder("stock-sale-" + UUID.randomUUID(), new CreateOrderRequest(
            "Stock customer", OrderType.TAKEAWAY,
            List.of(new OrderLineRequest(product.id(), new BigDecimal("2.000"), null)),
            BigDecimal.ZERO, BigDecimal.ZERO, "ILS",
            List.of(new PaymentRequest(PaymentMethod.CASH, new BigDecimal("10.00"), null))
        ));

        assertEquals(PaymentStatus.PAID, order.paymentStatus());
        assertEquals(new BigDecimal("110.00"), cashShifts.active().expectedCash());
        assertEquals(new BigDecimal("3.000"), inventory.listBalances("Tracked product", false, 10).get(0).quantityOnHand());
        assertEquals(new BigDecimal("2.000000"), inventory.listBalances("Tracked product", false, 10).get(0).averageUnitCost());
        assertEquals(new BigDecimal("6.0000"), inventory.listBalances("Tracked product", false, 10).get(0).inventoryValue());
        assertEquals(new BigDecimal("4.00"), jdbc.queryForObject("SELECT cogs_amount FROM order_lines WHERE order_id = ?", BigDecimal.class, order.id()));

        OrderView refunded = orders.refundOrder(order.id(), "Customer return", "Owner");
        assertEquals(PaymentStatus.REFUNDED, refunded.paymentStatus());
        assertEquals(new BigDecimal("100.00"), cashShifts.active().expectedCash());

        OrderView cancelled = orders.cancelOrder(order.id(), "Returned before preparation");
        assertEquals(PreparationStatus.CANCELLED, cancelled.preparationStatus());
        assertEquals(PaymentStatus.REFUNDED, cancelled.paymentStatus());
        assertEquals(new BigDecimal("5.000"), inventory.listBalances("Tracked product", false, 10).get(0).quantityOnHand());
        assertEquals(new BigDecimal("10.0000"), inventory.listBalances("Tracked product", false, 10).get(0).inventoryValue());
    }

    @Test
    void legacyCancellationUsesRecordedSaleMovementNotCurrentProductTrackingFlag() {
        var category = catalog.createCategory(new CreateCategoryRequest("LegacyCancel-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Legacy tracked stock", "piece", PricingMode.FIXED,
            new BigDecimal("9.00"), true
        ));
        inventory.recordMovement(new RecordMovementRequest(
            product.id(), MovementType.RECEIPT, new BigDecimal("5.000"),
            "Opening stock", "Owner", new BigDecimal("2.00")
        ));

        OrderView order = orders.createOrder("legacy-cancel-" + UUID.randomUUID(), new CreateOrderRequest(
            "Legacy cancel customer", OrderType.TAKEAWAY,
            List.of(new OrderLineRequest(product.id(), new BigDecimal("2.000"), null)),
            BigDecimal.ZERO, BigDecimal.ZERO, "ILS", List.of()
        ));
        assertEquals(new BigDecimal("3.000"), inventory.listBalances("Legacy tracked stock", false, 10).get(0).quantityOnHand());

        // Simulate an old order whose historical snapshot is unavailable and whose
        // product was later changed to non-stock-tracked.
        jdbc.update(
            "UPDATE order_lines SET stock_tracked_snapshot = FALSE, stock_tracking_snapshot_known = FALSE WHERE order_id = ?",
            order.id()
        );
        jdbc.update("UPDATE products SET stock_tracked = FALSE WHERE id = ?", product.id());

        orders.cancelOrder(order.id(), "Legacy order cancellation");

        assertEquals(new BigDecimal("5.000"), jdbc.queryForObject(
            "SELECT quantity_on_hand FROM inventory_balances WHERE product_id = ?",
            BigDecimal.class, product.id()
        ));
        assertEquals(new BigDecimal("10.0000"), jdbc.queryForObject(
            "SELECT inventory_value FROM inventory_balances WHERE product_id = ?",
            BigDecimal.class, product.id()
        ));
        assertEquals(new BigDecimal("2.000000"), jdbc.queryForObject(
            "SELECT average_unit_cost FROM inventory_balances WHERE product_id = ?",
            BigDecimal.class, product.id()
        ));
        assertEquals(1L, jdbc.queryForObject(
            "SELECT COUNT(*) FROM inventory_movements WHERE reference_type = 'ORDER' AND reference_id = ? AND movement_type = 'CANCEL_RETURN'",
            Long.class, order.id()
        ));
    }

    @Test
    void readyButUndeliveredPaidOrderCanBeRefundedThenCancelledWithoutDoubleRestock() {
        cashShifts.open(new OpenShiftRequest(new BigDecimal("100.00"), "Owner"));
        var category = catalog.createCategory(new CreateCategoryRequest("ReadyRefund-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Ready refund stock", "piece", PricingMode.FIXED,
            new BigDecimal("12.00"), true
        ));
        inventory.recordMovement(new RecordMovementRequest(
            product.id(), MovementType.RECEIPT, new BigDecimal("4.000"),
            "Opening stock", "Owner", new BigDecimal("3.00")
        ));

        OrderView order = orders.createOrder("ready-refund-" + UUID.randomUUID(), new CreateOrderRequest(
            "Ready refund customer", OrderType.TAKEAWAY,
            List.of(new OrderLineRequest(product.id(), new BigDecimal("2.000"), null)),
            BigDecimal.ZERO, BigDecimal.ZERO, "ILS",
            List.of(new PaymentRequest(PaymentMethod.CASH, new BigDecimal("24.00"), null))
        ));
        orders.changePreparationStatus(order.id(), PreparationStatus.IN_PREPARATION);
        orders.changePreparationStatus(order.id(), PreparationStatus.READY);

        OrderView refunded = orders.refundOrder(order.id(), "Customer refused before handoff", "Owner");
        assertEquals(PaymentStatus.REFUNDED, refunded.paymentStatus());
        assertEquals(new BigDecimal("100.00"), cashShifts.active().expectedCash());

        OrderView cancelled = orders.cancelOrder(order.id(), "Cancelled after refund before handoff");
        assertEquals(PreparationStatus.CANCELLED, cancelled.preparationStatus());
        assertEquals(PaymentStatus.REFUNDED, cancelled.paymentStatus());
        var balance = inventory.listBalances("Ready refund stock", false, 10).get(0);
        assertEquals(new BigDecimal("4.000"), balance.quantityOnHand());
        assertEquals(new BigDecimal("12.0000"), balance.inventoryValue());
        assertEquals(new BigDecimal("3.000000"), balance.averageUnitCost());
        assertEquals(0L, jdbc.queryForObject(
            "SELECT COUNT(*) FROM sales_returns WHERE order_id = ?", Long.class, order.id()
        ));
    }

    @Test
    void fullSalesReturnRestocksOnlySaleableLinesAndIsIdempotent() {
        cashShifts.open(new OpenShiftRequest(new BigDecimal("100.00"), "Owner"));
        var category = catalog.createCategory(new CreateCategoryRequest("SalesReturn-" + UUID.randomUUID(), 0));
        var saleable = catalog.createProduct(new CreateProductRequest(
            category.id(), "Returned saleable item", "piece", PricingMode.FIXED,
            new BigDecimal("10.00"), true
        ));
        var damaged = catalog.createProduct(new CreateProductRequest(
            category.id(), "Returned damaged item", "piece", PricingMode.FIXED,
            new BigDecimal("20.00"), true
        ));
        var untracked = catalog.createProduct(new CreateProductRequest(
            category.id(), "Returned untracked item", "piece", PricingMode.FIXED,
            new BigDecimal("5.00"), false
        ));
        inventory.recordMovement(new RecordMovementRequest(
            saleable.id(), MovementType.RECEIPT, new BigDecimal("5.000"),
            "Opening stock", "Owner", new BigDecimal("2.00")
        ));
        inventory.recordMovement(new RecordMovementRequest(
            damaged.id(), MovementType.RECEIPT, new BigDecimal("5.000"),
            "Opening stock", "Owner", new BigDecimal("3.00")
        ));

        OrderView order = orders.createOrder("sales-return-" + UUID.randomUUID(), new CreateOrderRequest(
            "Return customer", OrderType.TAKEAWAY,
            List.of(
                new OrderLineRequest(saleable.id(), BigDecimal.ONE, null),
                new OrderLineRequest(damaged.id(), BigDecimal.ONE, null),
                new OrderLineRequest(untracked.id(), BigDecimal.ONE, null)
            ),
            BigDecimal.ZERO, BigDecimal.ZERO, "ILS",
            List.of(new PaymentRequest(PaymentMethod.CASH, new BigDecimal("10.00"), null))
        ));
        orders.changePreparationStatus(order.id(), PreparationStatus.IN_PREPARATION);
        orders.changePreparationStatus(order.id(), PreparationStatus.READY);
        orders.changePreparationStatus(order.id(), PreparationStatus.DELIVERED);

        UUID saleableLineId = order.lines().stream()
            .filter(line -> line.productId().equals(saleable.id()))
            .findFirst().orElseThrow().id();
        UUID damagedLineId = order.lines().stream()
            .filter(line -> line.productId().equals(damaged.id()))
            .findFirst().orElseThrow().id();
        UUID untrackedLineId = order.lines().stream()
            .filter(line -> line.productId().equals(untracked.id()))
            .findFirst().orElseThrow().id();
        String key = "full-sales-return-" + UUID.randomUUID();
        CreateSalesReturnRequest request = new CreateSalesReturnRequest(
            "Customer returned the complete order",
            false,
            List.of(
                new SalesReturnLineRequest(saleableLineId, ReturnDisposition.RESTOCK),
                new SalesReturnLineRequest(damagedLineId, ReturnDisposition.WRITE_OFF),
                new SalesReturnLineRequest(untrackedLineId, ReturnDisposition.NOT_TRACKED)
            )
        );

        var returned = salesReturns.returnAndRefund(order.id(), key, request);
        assertEquals(PaymentStatus.REFUNDED, returned.order().paymentStatus());
        assertEquals(3, returned.salesReturn().lines().size());
        assertEquals(new BigDecimal("35.00"), returned.salesReturn().salesReversedBeforeTax());
        assertEquals(ReturnDisposition.NOT_TRACKED, returned.salesReturn().lines().stream()
            .filter(line -> line.orderLineId().equals(untrackedLineId)).findFirst().orElseThrow().disposition());
        assertEquals(new BigDecimal("100.00"), cashShifts.active().expectedCash());
        assertThrows(PosException.class, () -> orders.refundOrder(order.id(), "Bypass sales return", "Owner"));

        var saleableBalance = inventory.listBalances("Returned saleable item", false, 10).get(0);
        assertEquals(new BigDecimal("5.000"), saleableBalance.quantityOnHand());
        assertEquals(new BigDecimal("10.0000"), saleableBalance.inventoryValue());
        assertEquals(new BigDecimal("2.000000"), saleableBalance.averageUnitCost());

        var damagedBalance = inventory.listBalances("Returned damaged item", false, 10).get(0);
        assertEquals(new BigDecimal("4.000"), damagedBalance.quantityOnHand());
        assertEquals(new BigDecimal("12.0000"), damagedBalance.inventoryValue());

        assertEquals(1L, jdbc.queryForObject(
            "SELECT COUNT(*) FROM payment_refunds WHERE order_id = ?", Long.class, order.id()
        ));
        assertEquals(1L, jdbc.queryForObject(
            "SELECT COUNT(*) FROM sales_returns WHERE order_id = ?", Long.class, order.id()
        ));
        assertEquals(1L, jdbc.queryForObject(
            "SELECT COUNT(*) FROM inventory_movements WHERE reference_type = 'SALES_RETURN' AND reference_id = ?",
            Long.class, returned.salesReturn().id()
        ));
        assertEquals(new BigDecimal("2.0000"), jdbc.queryForObject(
            "SELECT SUM(inventory_cost_value) FROM sales_return_lines WHERE return_id = ? AND disposition = 'RESTOCK'",
            BigDecimal.class, returned.salesReturn().id()
        ));

        var replay = salesReturns.returnAndRefund(order.id(), key, request);
        assertEquals(returned.salesReturn().id(), replay.salesReturn().id());
        assertEquals(1L, jdbc.queryForObject(
            "SELECT COUNT(*) FROM payment_refunds WHERE order_id = ?", Long.class, order.id()
        ));
        assertEquals(new BigDecimal("100.00"), cashShifts.active().expectedCash());
    }

    @Test
    void electronicSalesReturnRequiresExternalRefundAttestationAndRecordsItOnce() {
        var category = catalog.createCategory(new CreateCategoryRequest("ExternalReturn-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Electronic refund item", "piece", PricingMode.FIXED,
            new BigDecimal("25.00"), false
        ));
        OrderView order = orders.createOrder("external-return-" + UUID.randomUUID(), new CreateOrderRequest(
            "Electronic return customer",
            OrderType.TAKEAWAY,
            List.of(new OrderLineRequest(product.id(), BigDecimal.ONE, null)),
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            "ILS",
            List.of(new PaymentRequest(PaymentMethod.WALLET, new BigDecimal("25.00"), "0591111222"))
        ));

        var paymentId = order.payments().get(0).id();
        orders.confirmPayment(order.id(), paymentId, "Manager");
        orders.changePreparationStatus(order.id(), PreparationStatus.IN_PREPARATION);
        orders.changePreparationStatus(order.id(), PreparationStatus.READY);
        orders.changePreparationStatus(order.id(), PreparationStatus.DELIVERED);

        String key = "external-return-" + UUID.randomUUID();
        var notAttested = new CreateSalesReturnRequest(
            "Wallet refund test",
            false,
            List.of(new SalesReturnLineRequest(order.lines().get(0).id(), ReturnDisposition.NOT_TRACKED))
        );
        assertThrows(PosException.class, () -> salesReturns.returnAndRefund(order.id(), key, notAttested));
        assertEquals(0L, jdbc.queryForObject(
            "SELECT COUNT(*) FROM sales_returns WHERE order_id = ?", Long.class, order.id()
        ));
        assertEquals("CONFIRMED", jdbc.queryForObject(
            "SELECT status FROM payments WHERE id = ?", String.class, paymentId
        ));

        var attested = new CreateSalesReturnRequest(
            "Wallet refund test",
            true,
            List.of(new SalesReturnLineRequest(order.lines().get(0).id(), ReturnDisposition.NOT_TRACKED))
        );
        var result = salesReturns.returnAndRefund(order.id(), key, attested);

        assertTrue(result.salesReturn().externalRefundsConfirmed());
        assertNotNull(result.salesReturn().externalRefundsConfirmedBy());
        assertNotNull(result.salesReturn().externalRefundsConfirmedAt());
        assertEquals(PaymentStatus.REFUNDED, result.order().paymentStatus());
        assertEquals(1L, jdbc.queryForObject(
            "SELECT COUNT(*) FROM payment_refunds WHERE order_id = ?", Long.class, order.id()
        ));
        assertEquals(1L, jdbc.queryForObject(
            "SELECT COUNT(*) FROM sales_returns WHERE order_id = ?", Long.class, order.id()
        ));
        assertFalse(result.order().toString().contains("0591111222"));

        var replay = salesReturns.returnAndRefund(order.id(), key, attested);
        assertEquals(result.salesReturn().id(), replay.salesReturn().id());
        assertEquals(1L, jdbc.queryForObject(
            "SELECT COUNT(*) FROM payment_refunds WHERE order_id = ?", Long.class, order.id()
        ));
    }

    @Test
    void weightedAverageCostIncludesPurchaseDiscountAndIsRestoredOnCancellation() {
        var category = catalog.createCategory(new CreateCategoryRequest("Valuation-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Valued item", "piece", PricingMode.FIXED,
            new BigDecimal("12.00"), true
        ));

        purchases.create("valuation-purchase-one-" + UUID.randomUUID(), new CreatePurchaseRequest(
            null,
            List.of(new PurchaseLineRequest(product.id(), new BigDecimal("2.000"), new BigDecimal("10.00"))),
            new BigDecimal("2.00"), BigDecimal.ZERO, null, "ILS", "Owner", java.time.OffsetDateTime.now()
        ));
        purchases.create("valuation-purchase-two-" + UUID.randomUUID(), new CreatePurchaseRequest(
            null,
            List.of(new PurchaseLineRequest(product.id(), new BigDecimal("2.000"), new BigDecimal("4.00"))),
            BigDecimal.ZERO, BigDecimal.ZERO, null, "ILS", "Owner", java.time.OffsetDateTime.now()
        ));

        var afterPurchases = inventory.listBalances("Valued item", false, 10).get(0);
        assertEquals(new BigDecimal("4.000"), afterPurchases.quantityOnHand());
        assertEquals(new BigDecimal("6.500000"), afterPurchases.averageUnitCost());
        assertEquals(new BigDecimal("26.0000"), afterPurchases.inventoryValue());
        assertTrue(inventory.listMovements(product.id(), 20).stream()
            .anyMatch(movement -> movement.movementType().equals("PURCHASE")));


        OrderView order = orders.createOrder("valuation-sale-" + UUID.randomUUID(), new CreateOrderRequest(
            "Valuation customer", OrderType.TAKEAWAY,
            List.of(new OrderLineRequest(product.id(), BigDecimal.ONE, null)),
            BigDecimal.ZERO, BigDecimal.ZERO, "ILS", List.of()
        ));

        assertEquals(new BigDecimal("6.500000"),
            jdbc.queryForObject("SELECT unit_cost_snapshot FROM order_lines WHERE order_id = ?", BigDecimal.class, order.id()));
        assertEquals(new BigDecimal("6.50"),
            jdbc.queryForObject("SELECT cogs_amount FROM order_lines WHERE order_id = ?", BigDecimal.class, order.id()));
        var afterSale = inventory.listBalances("Valued item", false, 10).get(0);
        assertEquals(new BigDecimal("3.000"), afterSale.quantityOnHand());
        assertEquals(new BigDecimal("19.5000"), afterSale.inventoryValue());
        assertTrue(inventory.listMovements(product.id(), 20).stream()
            .anyMatch(movement -> movement.movementType().equals("SALE")));


        orders.cancelOrder(order.id(), "Pre-preparation cancellation");
        var afterCancellation = inventory.listBalances("Valued item", false, 10).get(0);
        assertEquals(new BigDecimal("4.000"), afterCancellation.quantityOnHand());
        assertEquals(new BigDecimal("26.0000"), afterCancellation.inventoryValue());
        assertEquals(new BigDecimal("6.500000"), afterCancellation.averageUnitCost());
        assertTrue(inventory.listMovements(product.id(), 20).stream()
            .anyMatch(movement -> movement.movementType().equals("CANCEL_RETURN")));

    }

    @Test
    void orderTaxIsCalculatedByServerFromStoreRateAfterDiscount() {
        jdbc.update("UPDATE store_settings SET setting_value = '7.50' WHERE setting_key = 'tax_rate_percent'");
        var category = catalog.createCategory(new CreateCategoryRequest("Tax-" + UUID.randomUUID(), 0));
        var product = catalog.createProduct(new CreateProductRequest(
            category.id(), "Taxable item", "piece", PricingMode.FIXED, new BigDecimal("10.00"), false
        ));

        OrderView order = orders.createOrder("tax-" + UUID.randomUUID(), new CreateOrderRequest(
            "Tax customer", OrderType.TAKEAWAY,
            List.of(new OrderLineRequest(product.id(), BigDecimal.ONE, null)),
            new BigDecimal("1.00"), BigDecimal.ZERO, "ILS", List.of()
        ));

        assertEquals(new BigDecimal("9.00"), order.subtotal().subtract(order.discountAmount()));
        assertEquals(new BigDecimal("0.68"), order.taxAmount());
        assertEquals(new BigDecimal("9.68"), order.total());

        assertThrows(PosException.class, () -> orders.createOrder("tax-forged-" + UUID.randomUUID(),
            new CreateOrderRequest(
                "Forged tax", OrderType.TAKEAWAY,
                List.of(new OrderLineRequest(product.id(), BigDecimal.ONE, null)),
                BigDecimal.ZERO, new BigDecimal("0.01"), "ILS", List.of()
            )
        ));
    }

}
