package com.restaurantpos.localapi.orders;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.auth.CurrentActor;
import com.restaurantpos.localapi.inventory.InventoryValuationService;
import com.restaurantpos.localapi.orders.SalesReturnDtos.CreateSalesReturnRequest;
import com.restaurantpos.localapi.orders.SalesReturnDtos.ReturnDisposition;
import com.restaurantpos.localapi.orders.SalesReturnDtos.SalesReturnLineRequest;
import com.restaurantpos.localapi.orders.SalesReturnDtos.SalesReturnLineView;
import com.restaurantpos.localapi.orders.SalesReturnDtos.SalesReturnResult;
import com.restaurantpos.localapi.orders.SalesReturnDtos.SalesReturnView;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SalesReturnService {
    private final JdbcTemplate jdbc;
    private final InventoryValuationService valuation;
    private final OrderService orders;

    public SalesReturnService(
        JdbcTemplate jdbc,
        InventoryValuationService valuation,
        OrderService orders
    ) {
        this.jdbc = jdbc;
        this.valuation = valuation;
        this.orders = orders;
    }

    @Transactional
    public SalesReturnResult returnAndRefund(
        UUID orderId,
        String idempotencyKey,
        CreateSalesReturnRequest request
    ) {
        requireManager();
        validateCommand(idempotencyKey, request);
        String reason = request.reason().trim();
        String requestHash = hash(orderId, request);

        ExistingReturn replay = findByIdempotencyKey(idempotencyKey);
        if (replay != null) {
            if (!orderId.equals(replay.orderId()) || !requestHash.equals(replay.requestHash())) {
                throw PosException.conflict(
                    "IDEMPOTENCY_KEY_REUSED",
                    "This return idempotency key was already used with a different request."
                );
            }
            return new SalesReturnResult(getReturn(replay.id()), orders.getOrder(orderId));
        }

        ReturnOrderHeader order = jdbc.query(
            "SELECT preparation_status, payment_status, subtotal, discount_amount, tax_amount FROM orders WHERE id = ? FOR UPDATE",
            rs -> rs.next()
                ? new ReturnOrderHeader(
                    rs.getString("preparation_status"),
                    rs.getString("payment_status"),
                    rs.getBigDecimal("subtotal"),
                    rs.getBigDecimal("discount_amount"),
                    rs.getBigDecimal("tax_amount")
                )
                : null,
            orderId
        );
        if (order == null) throw PosException.notFound("Order was not found.");

        // Recheck after taking the order lock so a concurrent replay observes the
        // first transaction's committed return rather than reporting a false conflict.
        ExistingReturn committedReplay = findByIdempotencyKey(idempotencyKey);
        if (committedReplay != null) {
            if (!orderId.equals(committedReplay.orderId()) || !requestHash.equals(committedReplay.requestHash())) {
                throw PosException.conflict(
                    "IDEMPOTENCY_KEY_REUSED",
                    "This return idempotency key was already used with a different request."
                );
            }
            return new SalesReturnResult(getReturn(committedReplay.id()), orders.getOrder(orderId));
        }

        if (!"DELIVERED".equals(order.preparationStatus())) {
            throw PosException.conflict(
                "ORDER_NOT_RETURNABLE",
                "A customer sales return with stock disposition is available only after delivery. For a ready but not yet handed-off order, refund confirmed payments and then cancel it."
            );
        }
        if ("REFUNDED".equals(order.paymentStatus())) {
            throw PosException.conflict("ORDER_ALREADY_REFUNDED", "This order has already been refunded.");
        }

        Long externalPayments = jdbc.queryForObject(
            """
            SELECT COUNT(*)
            FROM payments
            WHERE order_id = ? AND status = 'CONFIRMED'
              AND method IN ('WALLET', 'BANK_CARD')
            """,
            Long.class,
            orderId
        );
        boolean hasExternalPayments = externalPayments != null && externalPayments > 0;
        if (hasExternalPayments && !request.externalRefundsConfirmed()) {
            throw PosException.conflict(
                "EXTERNAL_REFUND_CONFIRMATION_REQUIRED",
                "Complete and verify the wallet/card refund outside the POS, then confirm it before posting the sales return."
            );
        }
        if (!hasExternalPayments && request.externalRefundsConfirmed()) {
            throw PosException.badRequest(
                "UNEXPECTED_EXTERNAL_REFUND_CONFIRMATION",
                "This order has no confirmed wallet/card payments to attest."
            );
        }

        SalesReturnView existingForOrder = findByOrder(orderId);
        if (existingForOrder != null) {
            throw PosException.conflict("ORDER_ALREADY_RETURNED", "A full return has already been recorded for this order.");
        }

        List<SoldStockLine> soldLines = jdbc.query("""
            SELECT id, product_id, product_name_snapshot, unit_snapshot, quantity,
                   stock_tracked_snapshot, stock_tracking_snapshot_known, inventory_cost_value
            FROM order_lines
            WHERE order_id = ?
            ORDER BY id
            FOR UPDATE
            """,
            (rs, row) -> new SoldStockLine(
                rs.getObject("id", UUID.class),
                rs.getObject("product_id", UUID.class),
                rs.getString("product_name_snapshot"),
                rs.getString("unit_snapshot"),
                rs.getBigDecimal("quantity"),
                rs.getBoolean("stock_tracked_snapshot"),
                rs.getBoolean("stock_tracking_snapshot_known"),
                rs.getBigDecimal("inventory_cost_value")
            ),
            orderId
        );

        if (soldLines.stream().anyMatch(line -> !line.stockSnapshotKnown())) {
            throw PosException.conflict(
                "RETURN_STOCK_SNAPSHOT_UNKNOWN",
                "This historical order does not contain a reliable stock-tracking snapshot for every item. Reconcile the order's historical stock state before returning it."
            );
        }

        Map<UUID, ReturnDisposition> dispositions = requestedDispositions(request.lines());
        Set<UUID> expectedLineIds = new HashSet<>();
        soldLines.forEach(line -> expectedLineIds.add(line.orderLineId()));
        if (!expectedLineIds.equals(dispositions.keySet())) {
            throw PosException.badRequest(
                "RETURN_LINES_MISMATCH",
                "Select a return disposition exactly once for every item in the order. This endpoint records a full-order return."
            );
        }

        for (SoldStockLine line : soldLines) {
            ReturnDisposition disposition = dispositions.get(line.orderLineId());
            if (line.stockTracked() && disposition == ReturnDisposition.NOT_TRACKED) {
                throw PosException.badRequest(
                    "INVALID_RETURN_DISPOSITION",
                    "Stock-tracked items must be marked RESTOCK or WRITE_OFF."
                );
            }
            if (!line.stockTracked() && disposition != ReturnDisposition.NOT_TRACKED) {
                throw PosException.badRequest(
                    "INVALID_RETURN_DISPOSITION",
                    "Items that were not stock-tracked at sale time must use NOT_TRACKED."
                );
            }
        }

        UUID returnId = UUID.randomUUID();
        int inserted = jdbc.update("""
            INSERT INTO sales_returns(
                id, order_id, idempotency_key, request_hash, reason,
                sales_reversed_before_tax, tax_reversed,
                external_refunds_confirmed, external_refunds_confirmed_by, external_refunds_confirmed_at,
                created_by
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, CASE WHEN ? THEN ? ELSE NULL END, CASE WHEN ? THEN now() ELSE NULL END, ?)
            ON CONFLICT DO NOTHING
            """,
            returnId, orderId, idempotencyKey, requestHash, reason,
            order.subtotal().subtract(order.discountAmount()).setScale(2),
            order.taxAmount().setScale(2),
            request.externalRefundsConfirmed(),
            request.externalRefundsConfirmed(),
            CurrentActor.name(),
            request.externalRefundsConfirmed(),
            CurrentActor.name()
        );
        if (inserted == 0) {
            ExistingReturn concurrent = findByIdempotencyKey(idempotencyKey);
            if (concurrent != null && orderId.equals(concurrent.orderId()) && requestHash.equals(concurrent.requestHash())) {
                return new SalesReturnResult(getReturn(concurrent.id()), orders.getOrder(orderId));
            }
            throw PosException.conflict("ORDER_ALREADY_RETURNED", "A return was recorded concurrently for this order.");
        }

        for (SoldStockLine line : soldLines) {
            ReturnDisposition disposition = dispositions.get(line.orderLineId());
            if (disposition == ReturnDisposition.RESTOCK) {
                if (line.inventoryCostValue() == null) {
                    throw PosException.conflict(
                        "RETURN_COST_UNAVAILABLE",
                        "The original cost of '" + line.productName() + "' is unknown. Revalue the historical stock before restocking this item."
                    );
                }
                valuation.restoreCustomerReturn(
                    line.productId(), line.quantity(), line.inventoryCostValue(),
                    returnId, reason, CurrentActor.name()
                );
            }

            jdbc.update("""
                INSERT INTO sales_return_lines(
                    id, return_id, order_line_id, product_id, product_name_snapshot,
                    unit_snapshot, quantity, stock_tracked_snapshot, disposition, inventory_cost_value
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(), returnId, line.orderLineId(), line.productId(),
                line.productName(), line.unit(), line.quantity(), line.stockTracked(), disposition.name(),
                line.inventoryCostValue()
            );
        }

        OrderDtos.OrderView refundedOrder = orders.refundOrderForSalesReturn(orderId, reason);
        jdbc.update("""
            INSERT INTO audit_events(id, aggregate_type, aggregate_id, event_type, actor, reason, payload)
            VALUES (?, 'SALES_RETURN', ?, 'SALES_RETURN_POSTED', ?, ?, '{}'::jsonb)
            """,
            UUID.randomUUID(), returnId, CurrentActor.name(), reason
        );
        String payload = "{\"eventVersion\":1,\"returnId\":\"" + returnId + "\",\"orderId\":\"" + orderId + "\"}";
        jdbc.update("""
            INSERT INTO outbox_events(id, aggregate_type, aggregate_id, event_type, payload)
            VALUES (?, 'SALES_RETURN', ?, 'SALES_RETURN_POSTED', CAST(? AS jsonb))
            """,
            UUID.randomUUID(), returnId, payload
        );

        return new SalesReturnResult(getReturn(returnId), refundedOrder);
    }

    @Transactional(readOnly = true)
    public SalesReturnView getReturn(UUID returnId) {
        ReturnHeader header = jdbc.query("""
            SELECT id, return_no, order_id, reason, sales_reversed_before_tax, tax_reversed,
                   external_refunds_confirmed, external_refunds_confirmed_by, external_refunds_confirmed_at,
                   created_by, created_at
            FROM sales_returns WHERE id = ?
            """,
            rs -> rs.next() ? new ReturnHeader(
                rs.getObject("id", UUID.class),
                rs.getLong("return_no"),
                rs.getObject("order_id", UUID.class),
                rs.getString("reason"),
                rs.getBigDecimal("sales_reversed_before_tax"),
                rs.getBigDecimal("tax_reversed"),
                rs.getBoolean("external_refunds_confirmed"),
                rs.getString("external_refunds_confirmed_by"),
                rs.getObject("external_refunds_confirmed_at", java.time.OffsetDateTime.class),
                rs.getString("created_by"),
                rs.getObject("created_at", java.time.OffsetDateTime.class)
            ) : null,
            returnId
        );
        if (header == null) throw PosException.notFound("Sales return was not found.");

        List<SalesReturnLineView> lines = jdbc.query("""
            SELECT order_line_id, product_id, product_name_snapshot, unit_snapshot,
                   quantity, stock_tracked_snapshot AS stock_tracked, disposition, inventory_cost_value
            FROM sales_return_lines
            WHERE return_id = ?
            ORDER BY order_line_id
            """,
            (rs, row) -> new SalesReturnLineView(
                rs.getObject("order_line_id", UUID.class),
                rs.getObject("product_id", UUID.class),
                rs.getString("product_name_snapshot"),
                rs.getString("unit_snapshot"),
                rs.getBigDecimal("quantity"),
                rs.getBoolean("stock_tracked"),
                ReturnDisposition.valueOf(rs.getString("disposition")),
                rs.getBigDecimal("inventory_cost_value")
            ),
            returnId
        );
        return new SalesReturnView(
            header.id(), header.returnNumber(), header.orderId(), header.reason(),
            header.salesReversedBeforeTax(), header.taxReversed(),
            header.externalRefundsConfirmed(), header.externalRefundsConfirmedBy(), header.externalRefundsConfirmedAt(),
            header.createdBy(), header.createdAt(), lines
        );
    }

    private ExistingReturn findByIdempotencyKey(String key) {
        return jdbc.query("""
            SELECT id, order_id, request_hash
            FROM sales_returns
            WHERE idempotency_key = ?
            """,
            rs -> rs.next() ? new ExistingReturn(
                rs.getObject("id", UUID.class),
                rs.getObject("order_id", UUID.class),
                rs.getString("request_hash")
            ) : null,
            key
        );
    }

    @Transactional(readOnly = true)
    public SalesReturnView findByOrder(UUID orderId) {
        UUID id = jdbc.query(
            "SELECT id FROM sales_returns WHERE order_id = ?",
            rs -> rs.next() ? rs.getObject(1, UUID.class) : null,
            orderId
        );
        return id == null ? null : getReturn(id);
    }

    private static Map<UUID, ReturnDisposition> requestedDispositions(List<SalesReturnLineRequest> lines) {
        Map<UUID, ReturnDisposition> result = new HashMap<>();
        for (SalesReturnLineRequest line : lines) {
            if (line == null || line.orderLineId() == null || line.disposition() == null) {
                throw PosException.badRequest("INVALID_RETURN_LINE", "Each returned item needs an order line and disposition.");
            }
            if (result.putIfAbsent(line.orderLineId(), line.disposition()) != null) {
                throw PosException.badRequest("DUPLICATE_RETURN_LINE", "An order line can appear only once in a full return.");
            }
        }
        return result;
    }

    private static void validateCommand(String key, CreateSalesReturnRequest request) {
        if (key == null || key.isBlank() || key.length() > 128) {
            throw PosException.badRequest("IDEMPOTENCY_KEY_REQUIRED", "A return Idempotency-Key of at most 128 characters is required.");
        }
        if (request == null || request.reason() == null || request.reason().isBlank() || request.reason().length() > 240 || request.lines() == null || request.lines().size() > 100) {
            throw PosException.badRequest("INVALID_SALES_RETURN", "Return reason and a valid list of stock dispositions are required.");
        }
    }

    private static void requireManager() {
        String role = CurrentActor.role();
        if (!"SYSTEM".equals(role) && !"OWNER".equals(role) && !"MANAGER".equals(role)) {
            throw PosException.forbidden("Only the owner or a manager can process a full customer return.");
        }
    }

    private static String hash(UUID orderId, CreateSalesReturnRequest request) {
        try {
            String canonical = orderId + "|" + request.reason().trim() + "|" + request.externalRefundsConfirmed() + "|" + request.lines();
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException("SHA-256 is unavailable.", error);
        }
    }

    private record ExistingReturn(UUID id, UUID orderId, String requestHash) {}
    private record ReturnOrderHeader(
        String preparationStatus,
        String paymentStatus,
        java.math.BigDecimal subtotal,
        java.math.BigDecimal discountAmount,
        java.math.BigDecimal taxAmount
    ) {}
    private record SoldStockLine(
        UUID orderLineId,
        UUID productId,
        String productName,
        String unit,
        java.math.BigDecimal quantity,
        boolean stockTracked,
        boolean stockSnapshotKnown,
        java.math.BigDecimal inventoryCostValue
    ) {}
    private record ReturnHeader(
        UUID id,
        long returnNumber,
        UUID orderId,
        String reason,
        java.math.BigDecimal salesReversedBeforeTax,
        java.math.BigDecimal taxReversed,
        boolean externalRefundsConfirmed,
        String externalRefundsConfirmedBy,
        java.time.OffsetDateTime externalRefundsConfirmedAt,
        String createdBy,
        java.time.OffsetDateTime createdAt
    ) {}
}
