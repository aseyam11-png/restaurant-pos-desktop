package com.restaurantpos.localapi.concurrency;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.restaurantpos.localapi.auth.AuthDtos.*;
import com.restaurantpos.localapi.auth.AuthService;
import com.restaurantpos.localapi.auth.CurrentActor;
import com.restaurantpos.localapi.catalog.CatalogDtos.*;
import com.restaurantpos.localapi.catalog.CatalogService;
import com.restaurantpos.localapi.orders.OrderDtos.*;
import com.restaurantpos.localapi.orders.OrderService;
import com.restaurantpos.localapi.settings.StoreSettingsService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "pos.security.local-token=concurrency-test-token")
class MultiCashierConcurrencyIntegrationTest {
    private static final int CASHIER_COUNT = 8;

    @Autowired private AuthService auth;
    @Autowired private CatalogService catalog;
    @Autowired private OrderService orders;
    @Autowired private StoreSettingsService settings;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void concurrentCashiersCreateIndependentOrdersAndRetriesAreIdempotent() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        List<CurrentUser> actors = new ArrayList<>();
        List<UUID> userIds = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(CASHIER_COUNT);
        try {
            for (int i = 0; i < CASHIER_COUNT; i++) {
                String username = "cashier_" + suffix + "_" + i;
                StaffView staff = auth.createStaff(new CreateStaffRequest(
                    username, "Concurrent Cashier " + i, "Temporary-Password-2026", StaffRole.CASHIER
                ));
                userIds.add(staff.userId());
                AuthSession first = auth.login(new LoginRequest(username, "Temporary-Password-2026"));
                AuthSession changed = auth.changePassword(first.accessToken(), new ChangePasswordRequest(
                    "Temporary-Password-2026", "New-Password-2026!"
                ));
                CurrentUser actor = auth.authenticate(changed.accessToken());
                assertNotNull(actor);
                actors.add(actor);
            }

            CategoryView category = catalog.createCategory(new CreateCategoryRequest("Concurrency " + suffix, 0));
            ProductView product = catalog.createProduct(new CreateProductRequest(
                category.id(), "Concurrency item " + suffix, "piece", PricingMode.FIXED,
                new BigDecimal("3.50"), false
            ));
            String currency = settings.get().currency();
            CountDownLatch ready = new CountDownLatch(CASHIER_COUNT);
            CountDownLatch start = new CountDownLatch(1);
            List<CompletableFuture<OrderView>> concurrentOrders = new ArrayList<>();

            for (int i = 0; i < CASHIER_COUNT; i++) {
                final int index = i;
                concurrentOrders.add(CompletableFuture.supplyAsync(() -> {
                    ready.countDown();
                    awaitStart(start);
                    CurrentActor.set(actors.get(index));
                    try {
                        return orders.createOrder("cashier-order-" + suffix + "-" + index, request(
                            product.id(), currency, "Cashier customer " + suffix + "-" + index
                        ));
                    } finally {
                        CurrentActor.clear();
                    }
                }, pool));
            }

            assertTrue(ready.await(15, TimeUnit.SECONDS), "All cashier workers must reach the start barrier.");
            start.countDown();
            List<OrderView> created = concurrentOrders.stream()
                .map(future -> future.orTimeout(30, TimeUnit.SECONDS).join())
                .toList();
            assertEquals(CASHIER_COUNT, created.stream().map(OrderView::id).distinct().count());

            for (int i = 0; i < created.size(); i++) {
                String actorName = jdbc.queryForObject(
                    "SELECT actor FROM audit_events WHERE aggregate_id = ? AND event_type = 'ORDER_CREATED'",
                    String.class, created.get(i).id()
                );
                assertEquals(actors.get(i).displayName(), actorName);
            }

            String retryKey = "same-request-retry-" + suffix;
            CreateOrderRequest retryRequest = request(product.id(), currency, "Retry customer " + suffix);
            CountDownLatch retryReady = new CountDownLatch(CASHIER_COUNT);
            CountDownLatch retryStart = new CountDownLatch(1);
            List<CompletableFuture<OrderView>> retries = new ArrayList<>();
            for (int i = 0; i < CASHIER_COUNT; i++) {
                final CurrentUser actor = actors.get(i);
                retries.add(CompletableFuture.supplyAsync(() -> {
                    retryReady.countDown();
                    awaitStart(retryStart);
                    CurrentActor.set(actor);
                    try {
                        return orders.createOrder(retryKey, retryRequest);
                    } finally {
                        CurrentActor.clear();
                    }
                }, pool));
            }
            assertTrue(retryReady.await(15, TimeUnit.SECONDS), "All retry workers must reach the start barrier.");
            retryStart.countDown();
            List<OrderView> retryResults = retries.stream()
                .map(future -> future.orTimeout(30, TimeUnit.SECONDS).join())
                .toList();
            assertEquals(1, retryResults.stream().map(OrderView::id).distinct().count(),
                "Concurrent retries with the same key and payload must resolve to one order.");
            Integer retryRows = jdbc.queryForObject(
                "SELECT count(*) FROM orders WHERE customer_name = ?", Integer.class, "Retry customer " + suffix
            );
            assertEquals(1, retryRows);
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
            // This test is intentionally not transactional because worker threads
            // use independent transactions. Remove every fixture it committed so later
            // store-settings tests begin with no financial transactions.
            List<UUID> fixtureOrderIds = jdbc.query(
                """
                SELECT id FROM orders
                WHERE customer_name LIKE ? OR customer_name = ?
                """,
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                "Cashier customer " + suffix + "-%",
                "Retry customer " + suffix
            );
            for (UUID orderId : fixtureOrderIds) {
                jdbc.update("DELETE FROM print_jobs WHERE order_id = ?", orderId);
                jdbc.update("DELETE FROM order_lines WHERE order_id = ?", orderId);
                jdbc.update("DELETE FROM payment_refunds WHERE order_id = ?", orderId);
                jdbc.update("DELETE FROM payments WHERE order_id = ?", orderId);
                jdbc.update("DELETE FROM order_idempotency WHERE order_id = ?", orderId);
                jdbc.update("DELETE FROM audit_events WHERE aggregate_id = ?", orderId);
                jdbc.update("DELETE FROM outbox_events WHERE aggregate_id = ?", orderId);
                jdbc.update("DELETE FROM orders WHERE id = ?", orderId);
            }
            jdbc.update("DELETE FROM products WHERE name = ?", "Concurrency item " + suffix);
            jdbc.update("DELETE FROM categories WHERE name = ?", "Concurrency " + suffix);

            for (UUID userId : userIds) {
                jdbc.update("DELETE FROM user_sessions WHERE user_id = ?", userId);
                jdbc.update("DELETE FROM local_users WHERE id = ?", userId);
            }
        }
    }

    private static CreateOrderRequest request(UUID productId, String currency, String customerName) {
        return new CreateOrderRequest(customerName, OrderType.TAKEAWAY,
            List.of(new OrderLineRequest(productId, BigDecimal.ONE, null)),
            BigDecimal.ZERO, BigDecimal.ZERO, currency, List.of());
    }

    private static void awaitStart(CountDownLatch start) {
        try {
            if (!start.await(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Concurrent test start barrier timed out.");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Concurrent test worker was interrupted.", exception);
        }
    }
}
