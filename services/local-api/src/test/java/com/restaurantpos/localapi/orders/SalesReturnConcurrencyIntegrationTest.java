package com.restaurantpos.localapi.orders;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.auth.AuthDtos.*;
import com.restaurantpos.localapi.auth.AuthService;
import com.restaurantpos.localapi.auth.CurrentActor;
import com.restaurantpos.localapi.catalog.CatalogDtos.*;
import com.restaurantpos.localapi.catalog.CatalogService;
import com.restaurantpos.localapi.inventory.InventoryDtos.*;
import com.restaurantpos.localapi.inventory.InventoryService;
import com.restaurantpos.localapi.orders.OrderDtos.*;
import com.restaurantpos.localapi.orders.SalesReturnDtos.*;
import com.restaurantpos.localapi.settings.StoreSettingsService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "pos.security.local-token=return-concurrency-test-token")
class SalesReturnConcurrencyIntegrationTest {
    private static final int RETRY_COUNT = 2;

    @Autowired private AuthService auth;
    @Autowired private CatalogService catalog;
    @Autowired private InventoryService inventory;
    @Autowired private OrderService orders;
    @Autowired private SalesReturnService salesReturns;
    @Autowired private StoreSettingsService settings;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void concurrentSameKeyReturnRestocksAndRefundsExactlyOnce() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String username = "return_mgr_" + suffix;
        UUID managerId = null;
        UUID categoryId = null;
        UUID productId = null;
        UUID orderId = null;
        ExecutorService pool = Executors.newFixedThreadPool(RETRY_COUNT);

        try {
            StaffView manager = auth.createStaff(new CreateStaffRequest(
                username, "Return Manager " + suffix, "Temporary-Password-2026", StaffRole.MANAGER
            ));
            managerId = manager.userId();
            AuthSession firstLogin = auth.login(new LoginRequest(username, "Temporary-Password-2026"));
            AuthSession changedLogin = auth.changePassword(firstLogin.accessToken(), new ChangePasswordRequest(
                "Temporary-Password-2026", "New-Password-2026!"
            ));
            CurrentUser actor = auth.authenticate(changedLogin.accessToken());
            assertNotNull(actor);
            assertEquals("MANAGER", actor.role());

            CategoryView category = catalog.createCategory(new CreateCategoryRequest("Return concurrency " + suffix, 0));
            categoryId = category.id();
            ProductView product = catalog.createProduct(new CreateProductRequest(
                category.id(), "Concurrent return item " + suffix, "piece", PricingMode.FIXED,
                new BigDecimal("20.00"), true
            ));
            productId = product.id();
            inventory.recordMovement(new RecordMovementRequest(
                product.id(), MovementType.RECEIPT, new BigDecimal("5.000"),
                "Concurrent return opening stock", "SYSTEM", new BigDecimal("4.00")
            ));

            OrderView order = orders.createOrder("return-sale-" + suffix, new CreateOrderRequest(
                "Return concurrency customer " + suffix,
                OrderType.TAKEAWAY,
                List.of(new OrderLineRequest(product.id(), BigDecimal.ONE, null)),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                settings.get().currency(),
                List.of(new PaymentRequest(PaymentMethod.WALLET, new BigDecimal("20.00"), "0590000000"))
            ));
            orderId = order.id();
            assertEquals(new BigDecimal("4.000"), inventory.listBalances("Concurrent return item " + suffix, false, 10)
                .get(0).quantityOnHand());

            orders.confirmPayment(order.id(), order.payments().get(0).id(), "Return Manager");
            orders.changePreparationStatus(order.id(), PreparationStatus.IN_PREPARATION);
            orders.changePreparationStatus(order.id(), PreparationStatus.READY);
            orders.changePreparationStatus(order.id(), PreparationStatus.DELIVERED);

            CreateSalesReturnRequest request = new CreateSalesReturnRequest(
                "Concurrent idempotent return " + suffix,
                true,
                List.of(new SalesReturnLineRequest(order.lines().get(0).id(), ReturnDisposition.RESTOCK))
            );
            String idempotencyKey = "same-return-" + suffix;
            CountDownLatch ready = new CountDownLatch(RETRY_COUNT);
            CountDownLatch start = new CountDownLatch(1);

            List<CompletableFuture<SalesReturnResult>> attempts = java.util.stream.IntStream.range(0, RETRY_COUNT)
                .mapToObj(index -> CompletableFuture.supplyAsync(() -> {
                    ready.countDown();
                    awaitStart(start);
                    CurrentActor.set(actor);
                    try {
                        return salesReturns.returnAndRefund(order.id(), idempotencyKey, request);
                    } finally {
                        CurrentActor.clear();
                    }
                }, pool))
                .toList();

            assertTrue(ready.await(15, TimeUnit.SECONDS), "Both return retries must reach the start barrier.");
            start.countDown();
            List<SalesReturnResult> results = attempts.stream()
                .map(future -> future.orTimeout(45, TimeUnit.SECONDS).join())
                .toList();

            UUID returnId = results.get(0).salesReturn().id();
            assertEquals(returnId, results.get(1).salesReturn().id(),
                "Concurrent retries with the same key and payload must return the same sales-return record.");
            assertTrue(results.stream().allMatch(result -> result.order().paymentStatus() == PaymentStatus.REFUNDED));

            assertEquals(1L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM sales_returns WHERE order_id = ?", Long.class, order.id()));
            assertEquals(1L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_refunds WHERE order_id = ?", Long.class, order.id()));
            assertEquals(1L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM inventory_movements WHERE reference_type = 'SALES_RETURN' AND reference_id = ?",
                Long.class, returnId));
            assertEquals(1L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM sales_return_lines WHERE return_id = ?", Long.class, returnId));

            var balance = inventory.listBalances("Concurrent return item " + suffix, false, 10).get(0);
            assertEquals(new BigDecimal("5.000"), balance.quantityOnHand());
            assertEquals(new BigDecimal("20.0000"), balance.inventoryValue());

            CreateSalesReturnRequest changedPayload = new CreateSalesReturnRequest(
                "Different reason", true, request.lines());
            CurrentActor.set(actor);
            try {
                assertThrows(PosException.class,
                    () -> salesReturns.returnAndRefund(order.id(), idempotencyKey, changedPayload),
                    "Reusing a return key with a different payload must be rejected.");
                assertThrows(PosException.class,
                    () -> salesReturns.returnAndRefund(order.id(), "different-key-" + suffix, request),
                    "A second key must not create a second full return for the same order.");
            } finally {
                CurrentActor.clear();
            }
            assertEquals(1L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM sales_returns WHERE order_id = ?", Long.class, order.id()));
            assertEquals(1L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_refunds WHERE order_id = ?", Long.class, order.id()));
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
            CurrentActor.clear();

            if (orderId != null) {
                List<UUID> returnIds = jdbc.query(
                    "SELECT id FROM sales_returns WHERE order_id = ?",
                    (rs, row) -> rs.getObject(1, UUID.class), orderId);
                for (UUID returnId : returnIds) {
                    jdbc.update("DELETE FROM sales_return_lines WHERE return_id = ?", returnId);
                    jdbc.update("DELETE FROM audit_events WHERE aggregate_id = ?", returnId);
                    jdbc.update("DELETE FROM outbox_events WHERE aggregate_id = ?", returnId);
                    jdbc.update("DELETE FROM sales_returns WHERE id = ?", returnId);
                }
                jdbc.update("DELETE FROM payment_refunds WHERE order_id = ?", orderId);
                jdbc.update("DELETE FROM print_jobs WHERE order_id = ?", orderId);
                jdbc.update("DELETE FROM order_lines WHERE order_id = ?", orderId);
                jdbc.update("DELETE FROM payments WHERE order_id = ?", orderId);
                jdbc.update("DELETE FROM order_idempotency WHERE order_id = ?", orderId);
                jdbc.update("DELETE FROM audit_events WHERE aggregate_id = ?", orderId);
                jdbc.update("DELETE FROM outbox_events WHERE aggregate_id = ?", orderId);
                jdbc.update("DELETE FROM orders WHERE id = ?", orderId);
            }
            if (productId != null) {
                jdbc.update("DELETE FROM inventory_movements WHERE product_id = ?", productId);
                jdbc.update("DELETE FROM inventory_balances WHERE product_id = ?", productId);
                jdbc.update("DELETE FROM products WHERE id = ?", productId);
            }
            if (categoryId != null) jdbc.update("DELETE FROM categories WHERE id = ?", categoryId);
            if (managerId != null) {
                jdbc.update("DELETE FROM user_sessions WHERE user_id = ?", managerId);
                jdbc.update("DELETE FROM local_users WHERE id = ?", managerId);
            }
        }
    }

    private static void awaitStart(CountDownLatch start) {
        try {
            if (!start.await(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Concurrent return start barrier timed out.");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Concurrent return worker was interrupted.", exception);
        }
    }
}
