package com.restaurantpos.localapi.reports;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/reports")
public class ReportsController {
    private final JdbcTemplate jdbc;

    public ReportsController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private DateRange dateRange(LocalDate from, LocalDate to) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate start = from == null ? LocalDate.now(zone) : from;
        LocalDate end = to == null ? start : to;
        if (end.isBefore(start) || end.isAfter(start.plusDays(366))) {
            throw new IllegalArgumentException("Invalid reporting date range.");
        }
        return new DateRange(
            start,
            end,
            start.atStartOfDay(zone).toOffsetDateTime(),
            end.plusDays(1).atStartOfDay(zone).toOffsetDateTime(),
            zone.getId()
        );
    }

    @GetMapping("/sales/summary")
    public SalesSummary salesSummary(
        @RequestParam(required = false) LocalDate from,
        @RequestParam(required = false) LocalDate to,
        @RequestParam(required = false) OffsetDateTime asOf
    ) {
        DateRange range = dateRange(from, to);
        LocalDate start = range.start();
        LocalDate end = range.end();
        OffsetDateTime startAt = range.startAt();
        OffsetDateTime endAt = range.endAt();
        OffsetDateTime snapshotAt = asOf == null ? OffsetDateTime.now() : asOf;

        SummaryRow totals = jdbc.query(
            """
            SELECT
              COUNT(*) FILTER (WHERE preparation_status <> 'CANCELLED') AS completed_count,
              COUNT(*) FILTER (WHERE preparation_status = 'CANCELLED') AS cancelled_count,
              COALESCE(SUM(total) FILTER (WHERE preparation_status <> 'CANCELLED'), 0) AS order_value
            FROM orders
            WHERE created_at >= ? AND created_at < ? AND created_at <= ?
            """,
            rs -> rs.next() ? new SummaryRow(
                rs.getLong("completed_count"),
                rs.getLong("cancelled_count"),
                rs.getBigDecimal("order_value")
            ) : new SummaryRow(0, 0, BigDecimal.ZERO),
            startAt,
            endAt,
            snapshotAt
        );

        PaymentTotals payments = jdbc.query(
            """
            SELECT
              COALESCE(SUM(p.amount) FILTER (WHERE p.status = 'CONFIRMED'), 0) AS collected,
              COALESCE(SUM(p.amount) FILTER (WHERE p.status = 'PENDING_CONFIRMATION'), 0) AS pending,
              COALESCE(SUM(p.amount) FILTER (WHERE p.status = 'REFUNDED'), 0) AS refunded
            FROM payments p
            JOIN orders o ON o.id = p.order_id
            WHERE o.created_at >= ? AND o.created_at < ?
              AND o.created_at <= ? AND p.created_at <= ?
            """,
            rs -> rs.next() ? new PaymentTotals(
                rs.getBigDecimal("collected"),
                rs.getBigDecimal("pending"),
                rs.getBigDecimal("refunded")
            ) : new PaymentTotals(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
            startAt,
            endAt,
            snapshotAt,
            snapshotAt
        );

        return new SalesSummary(
            start,
            end,
            totals.orderCount(),
            totals.cancelledCount(),
            totals.orderValue(),
            payments.collected(),
            payments.pending(),
            payments.refunded(),
            totals.orderValue().subtract(payments.refunded()),
            range.timeZone()
        );
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @GetMapping("/sales/profit")
    public ProfitSummary profitSummary(
        @RequestParam(required = false) LocalDate from,
        @RequestParam(required = false) LocalDate to,
        @RequestParam(required = false) OffsetDateTime asOf
    ) {
        DateRange range = dateRange(from, to);
        OffsetDateTime snapshotAt = asOf == null ? OffsetDateTime.now() : asOf;
        ProfitTotals totals = jdbc.query(
            """
            SELECT
              COUNT(*) AS sold_lines,
              COUNT(*) FILTER (WHERE ol.cogs_amount IS NULL) AS uncosted_lines,
              COALESCE(SUM(
                ol.line_total - CASE
                  WHEN o.subtotal > 0 THEN (o.discount_amount * ol.line_total / o.subtotal)
                  ELSE 0
                END
              ), 0) AS sales_after_discount,
              COALESCE(SUM(ol.cogs_amount), 0) AS original_cogs_amount,
              COALESCE(SUM(
                CASE WHEN sales_returns.id IS NOT NULL THEN ROUND(sales_return_lines.inventory_cost_value, 2) ELSE 0 END
              ), 0) AS restocked_return_cost
            FROM order_lines ol
            JOIN orders o ON o.id = ol.order_id
            LEFT JOIN sales_return_lines
              ON sales_return_lines.order_line_id = ol.id
             AND sales_return_lines.disposition = 'RESTOCK'
            LEFT JOIN sales_returns
              ON sales_returns.id = sales_return_lines.return_id
             AND sales_returns.created_at <= ?
            WHERE o.created_at >= ? AND o.created_at < ?
              AND o.created_at <= ?
              AND o.preparation_status <> 'CANCELLED'
            """,
            rs -> rs.next() ? new ProfitTotals(
                rs.getLong("sold_lines"),
                rs.getLong("uncosted_lines"),
                rs.getBigDecimal("sales_after_discount"),
                rs.getBigDecimal("original_cogs_amount"),
                rs.getBigDecimal("restocked_return_cost")
            ) : new ProfitTotals(0, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
            snapshotAt, range.startAt(), range.endAt(), snapshotAt
        );

        RefundTotals refunds = jdbc.query(
            """
            WITH refund_values AS (
              SELECT
                sr.order_id,
                sr.sales_reversed_before_tax,
                sr.tax_reversed
              FROM sales_returns sr
              JOIN orders o ON o.id = sr.order_id
              WHERE o.created_at >= ? AND o.created_at < ?
                AND o.created_at <= ? AND sr.created_at <= ?
              UNION ALL
              SELECT
                o.id AS order_id,
                SUM(
                  pr.amount * CASE
                    WHEN o.total > 0 THEN (o.subtotal - o.discount_amount) / o.total
                    ELSE 0
                  END
                ) AS sales_reversed_before_tax,
                SUM(
                  pr.amount * CASE
                    WHEN o.total > 0 THEN o.tax_amount / o.total
                    ELSE 0
                  END
                ) AS tax_reversed
              FROM payment_refunds pr
              JOIN orders o ON o.id = pr.order_id
              WHERE o.created_at >= ? AND o.created_at < ?
                AND o.created_at <= ? AND pr.created_at <= ?
                AND o.preparation_status <> 'CANCELLED'
                AND NOT EXISTS (SELECT 1 FROM sales_returns sr WHERE sr.order_id = o.id)
              GROUP BY o.id, o.total, o.subtotal, o.discount_amount, o.tax_amount
            )
            SELECT
              COALESCE(SUM(rv.sales_reversed_before_tax), 0) AS refunded_sales_before_tax,
              COALESCE(SUM(rv.tax_reversed), 0) AS refunded_tax
            FROM refund_values rv
            """,
            rs -> rs.next()
                ? new RefundTotals(
                    rs.getBigDecimal("refunded_sales_before_tax"),
                    rs.getBigDecimal("refunded_tax")
                )
                : new RefundTotals(BigDecimal.ZERO, BigDecimal.ZERO),
            range.startAt(), range.endAt(), snapshotAt, snapshotAt,
            range.startAt(), range.endAt(), snapshotAt, snapshotAt
        );

        InventoryLossTotals inventoryLoss = jdbc.query(
            """
            SELECT
              COUNT(*) FILTER (WHERE cost_value IS NULL) AS uncosted_losses,
              COALESCE(SUM(cost_value), 0) AS inventory_loss_value
            FROM inventory_movements
            WHERE created_at >= ? AND created_at < ? AND created_at <= ?
              AND movement_type IN ('WASTE', 'CONSUMPTION', 'ADJUSTMENT')
              AND quantity_delta < 0
            """,
            rs -> rs.next() ? new InventoryLossTotals(
                rs.getLong("uncosted_losses"),
                rs.getBigDecimal("inventory_loss_value")
            ) : new InventoryLossTotals(0, BigDecimal.ZERO),
            range.startAt(), range.endAt(), snapshotAt
        );

        BigDecimal recordedExpenses = jdbc.query(
            """
            SELECT COALESCE(SUM(amount), 0)
            FROM expenses
            WHERE incurred_at >= ? AND incurred_at < ? AND created_at <= ?
            """,
            rs -> rs.next() ? rs.getBigDecimal(1) : BigDecimal.ZERO,
            range.startAt(), range.endAt(), snapshotAt
        );

        InventoryTotals inventory = jdbc.query(
            """
            SELECT
              COUNT(*) FILTER (WHERE b.quantity_on_hand > 0 AND b.inventory_value IS NULL) AS unvalued_stock_items,
              COALESCE(SUM(b.inventory_value), 0) AS inventory_value
            FROM inventory_balances b
            JOIN products p ON p.id = b.product_id
            WHERE p.stock_tracked = TRUE
            """,
            rs -> rs.next() ? new InventoryTotals(
                rs.getLong("unvalued_stock_items"),
                rs.getBigDecimal("inventory_value")
            ) : new InventoryTotals(0, BigDecimal.ZERO)
        );

        boolean salesCostComplete = totals.uncostedLines() == 0;
        boolean inventoryLossCostComplete = inventoryLoss.uncostedLosses() == 0;
        BigDecimal netCogs = salesCostComplete
            ? totals.cogsAmount().subtract(totals.restockedReturnCost()).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP)
            : null;
        BigDecimal grossProfit = salesCostComplete
            ? totals.salesAfterDiscount().subtract(totals.cogsAmount()).setScale(2, RoundingMode.HALF_UP)
            : null;
        BigDecimal margin = grossProfit == null || totals.salesAfterDiscount().signum() == 0
            ? null
            : grossProfit.multiply(new BigDecimal("100"))
                .divide(totals.salesAfterDiscount(), 2, RoundingMode.HALF_UP);
        BigDecimal netSalesAfterRefunds = totals.salesAfterDiscount()
            .subtract(refunds.refundedSalesBeforeTax()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal grossProfitAfterRefunds = salesCostComplete
            ? netSalesAfterRefunds.subtract(netCogs).setScale(2, RoundingMode.HALF_UP)
            : null;
        BigDecimal inventoryLossValue = inventoryLossCostComplete
            ? inventoryLoss.inventoryLossValue().setScale(2, RoundingMode.HALF_UP)
            : null;
        BigDecimal resultAfterInventoryLosses = salesCostComplete && inventoryLossCostComplete
            ? grossProfitAfterRefunds.subtract(inventoryLossValue).setScale(2, RoundingMode.HALF_UP)
            : null;
        BigDecimal operatingResultBeforeTax = resultAfterInventoryLosses == null
            ? null
            : resultAfterInventoryLosses.subtract(recordedExpenses).setScale(2, RoundingMode.HALF_UP);

        return new ProfitSummary(
            range.start(), range.end(), snapshotAt,
            totals.soldLines(), totals.uncostedLines(), salesCostComplete,
            totals.salesAfterDiscount().setScale(2, RoundingMode.HALF_UP),
            salesCostComplete ? totals.cogsAmount().setScale(2, RoundingMode.HALF_UP) : null,
            grossProfit, margin,
            totals.restockedReturnCost().setScale(2, RoundingMode.HALF_UP),
            netCogs,
            refunds.refundedSalesBeforeTax().setScale(2, RoundingMode.HALF_UP),
            refunds.refundedTax().setScale(2, RoundingMode.HALF_UP),
            netSalesAfterRefunds,
            grossProfitAfterRefunds,
            inventoryLossCostComplete,
            inventoryLoss.uncostedLosses(),
            inventoryLossValue,
            resultAfterInventoryLosses,
            recordedExpenses.setScale(2, RoundingMode.HALF_UP),
            operatingResultBeforeTax,
            inventory.unvaluedStockItems() == 0,
            inventory.unvaluedStockItems(),
            inventory.unvaluedStockItems() == 0
                ? inventory.inventoryValue().setScale(2, RoundingMode.HALF_UP)
                : null
        );
    }

    @GetMapping("/sales/products")
    public List<ProductSalesRow> productSales(
        @RequestParam(required = false) LocalDate from,
        @RequestParam(required = false) LocalDate to,
        @RequestParam(defaultValue = "50") int limit,
        @RequestParam(defaultValue = "0") int offset,
        @RequestParam(required = false) OffsetDateTime asOf
    ) {
        DateRange range = dateRange(from, to);
        int safeLimit = Math.max(1, Math.min(limit, 500));
        int safeOffset = safeOffset(offset);
        OffsetDateTime snapshotAt = asOf == null ? OffsetDateTime.now() : asOf;
        return jdbc.query(
            """
            SELECT l.product_id, l.product_no_snapshot, l.product_name_snapshot,
                   SUM(l.quantity) AS quantity_sold, SUM(l.line_total) AS gross_value
            FROM order_lines l
            JOIN orders o ON o.id = l.order_id
            WHERE o.created_at >= ? AND o.created_at < ?
              AND o.preparation_status <> 'CANCELLED'
              AND o.created_at <= ?
            GROUP BY l.product_id, l.product_no_snapshot, l.product_name_snapshot
            ORDER BY quantity_sold DESC, gross_value DESC, l.product_id ASC
            LIMIT ? OFFSET ?
            """,
            (rs, row) -> new ProductSalesRow(
                rs.getObject("product_id", UUID.class),
                rs.getLong("product_no_snapshot"),
                rs.getString("product_name_snapshot"),
                rs.getBigDecimal("quantity_sold"),
                rs.getBigDecimal("gross_value")
            ),
            range.startAt(),
            range.endAt(),
            snapshotAt,
            safeLimit,
            safeOffset
        );
    }

    @GetMapping("/sales/payment-methods")
    public List<PaymentMethodSummary> paymentMethods(
        @RequestParam(required = false) LocalDate from,
        @RequestParam(required = false) LocalDate to,
        @RequestParam(required = false) OffsetDateTime asOf
    ) {
        DateRange range = dateRange(from, to);
        LocalDate start = range.start();
        LocalDate end = range.end();
        OffsetDateTime startAt = range.startAt();
        OffsetDateTime endAt = range.endAt();
        OffsetDateTime snapshotAt = asOf == null ? OffsetDateTime.now() : asOf;
        return jdbc.query(
            """
            SELECT p.method,
              COUNT(*) AS payment_count,
              COALESCE(SUM(p.amount) FILTER (WHERE p.status = 'CONFIRMED'), 0) AS confirmed_amount,
              COALESCE(SUM(p.amount) FILTER (WHERE p.status = 'PENDING_CONFIRMATION'), 0) AS pending_amount,
              COALESCE(SUM(p.amount) FILTER (WHERE p.status = 'REFUNDED'), 0) AS refunded_amount
            FROM payments p
            JOIN orders o ON o.id = p.order_id
            WHERE o.created_at >= ? AND o.created_at < ?
              AND o.created_at <= ? AND p.created_at <= ?
            GROUP BY p.method
            ORDER BY p.method
            """,
            (rs, row) -> new PaymentMethodSummary(
                rs.getString("method"),
                rs.getLong("payment_count"),
                rs.getBigDecimal("confirmed_amount"),
                rs.getBigDecimal("pending_amount"),
                rs.getBigDecimal("refunded_amount")
            ),
            startAt, endAt, snapshotAt, snapshotAt
        );
    }

    @GetMapping("/cash-shifts")
    public List<CashShiftRow> cashShifts(
        @RequestParam(required = false) LocalDate from,
        @RequestParam(required = false) LocalDate to,
        @RequestParam(defaultValue = "100") int limit,
        @RequestParam(defaultValue = "0") int offset,
        @RequestParam(required = false) OffsetDateTime asOf
    ) {
        DateRange range = dateRange(from, to);
        LocalDate start = range.start();
        LocalDate end = range.end();
        int safeLimit = Math.max(1, Math.min(limit, 5000));
        int safeOffset = safeOffset(offset);
        OffsetDateTime snapshotAt = asOf == null ? OffsetDateTime.now() : asOf;
        return jdbc.query(
            """
            SELECT id, shift_no, status, currency, opening_cash, expected_cash,
                   counted_cash, variance, opened_at, closed_at
            FROM cash_shifts
            WHERE opened_at >= ? AND opened_at < ? AND opened_at <= ?
            ORDER BY opened_at DESC, id DESC
            LIMIT ? OFFSET ?
            """,
            (rs, row) -> new CashShiftRow(
                rs.getObject("id", UUID.class),
                rs.getLong("shift_no"),
                rs.getString("status"),
                rs.getString("currency").trim(),
                rs.getBigDecimal("opening_cash"),
                rs.getBigDecimal("expected_cash"),
                rs.getBigDecimal("counted_cash"),
                rs.getBigDecimal("variance"),
                rs.getObject("opened_at", OffsetDateTime.class),
                rs.getObject("closed_at", OffsetDateTime.class)
            ),
            range.startAt(),
            range.endAt(),
            snapshotAt,
            safeLimit,
            safeOffset
        );
    }

    @GetMapping("/purchases")
    public List<PurchaseReportRow> purchases(
        @RequestParam(required = false) LocalDate from,
        @RequestParam(required = false) LocalDate to,
        @RequestParam(defaultValue = "5000") int limit,
        @RequestParam(defaultValue = "0") int offset,
        @RequestParam(required = false) OffsetDateTime asOf
    ) {
        DateRange range = dateRange(from, to);
        int safeLimit = Math.max(1, Math.min(limit, 5000));
        int safeOffset = safeOffset(offset);
        OffsetDateTime snapshotAt = asOf == null ? OffsetDateTime.now() : asOf;
        return jdbc.query(
            """
            SELECT id, purchase_no, supplier_id, status, payment_status,
                   total, paid_amount, due_amount, currency, purchased_at, created_by
            FROM purchases
            WHERE purchased_at >= ? AND purchased_at < ? AND created_at <= ?
            ORDER BY purchased_at DESC, purchase_no DESC
            LIMIT ? OFFSET ?
            """,
            (rs, row) -> new PurchaseReportRow(
                rs.getObject("id", UUID.class),
                rs.getLong("purchase_no"),
                rs.getObject("supplier_id", UUID.class),
                rs.getString("status"),
                rs.getString("payment_status"),
                rs.getBigDecimal("total"),
                rs.getBigDecimal("paid_amount"),
                rs.getBigDecimal("due_amount"),
                rs.getString("currency").trim(),
                rs.getObject("purchased_at", OffsetDateTime.class),
                rs.getString("created_by")
            ),
            range.startAt(),
            range.endAt(),
            snapshotAt,
            safeLimit,
            safeOffset
        );
    }

    public record ProfitSummary(
        LocalDate from,
        LocalDate to,
        OffsetDateTime asOf,
        long soldLines,
        long uncostedSalesLines,
        boolean salesCostComplete,
        BigDecimal salesAfterDiscountBeforeTax,
        BigDecimal costOfGoodsSold,
        BigDecimal grossProfitBeforeRefunds,
        BigDecimal grossMarginPercent,
        BigDecimal restockedReturnCost,
        BigDecimal netCostOfGoodsSold,
        BigDecimal refundedSalesBeforeTax,
        BigDecimal refundedTax,
        BigDecimal netSalesAfterRefundsBeforeTax,
        BigDecimal grossProfitAfterRefundsBeforeTax,
        boolean inventoryLossCostComplete,
        long uncostedInventoryLosses,
        BigDecimal inventoryLossValue,
        BigDecimal profitAfterInventoryLossesBeforeTax,
        BigDecimal recordedOperatingExpenses,
        BigDecimal operatingResultBeforeTax,
        boolean inventoryValuationComplete,
        long unvaluedStockItems,
        BigDecimal inventoryValue
    ) {}

    private record ProfitTotals(long soldLines, long uncostedLines, BigDecimal salesAfterDiscount, BigDecimal cogsAmount, BigDecimal restockedReturnCost) {}
    private record RefundTotals(BigDecimal refundedSalesBeforeTax, BigDecimal refundedTax) {}
    private record InventoryLossTotals(long uncostedLosses, BigDecimal inventoryLossValue) {}
    private record InventoryTotals(long unvaluedStockItems, BigDecimal inventoryValue) {}

    private static int safeOffset(int requested) {
        return Math.max(0, Math.min(requested, 1_000_000));
    }

    public record PaymentMethodSummary(
        String method, long paymentCount, BigDecimal confirmedAmount,
        BigDecimal pendingAmount, BigDecimal refundedAmount
    ) {}

    public record PurchaseReportRow(
        UUID id, long purchaseNumber, UUID supplierId, String status,
        String paymentStatus, BigDecimal total, BigDecimal paidAmount,
        BigDecimal dueAmount, String currency, OffsetDateTime purchasedAt,
        String createdBy
    ) {}

    public record CashShiftRow(
        UUID id, long shiftNumber, String status, String currency,
        BigDecimal openingCash, BigDecimal expectedCash, BigDecimal countedCash,
        BigDecimal variance, OffsetDateTime openedAt, OffsetDateTime closedAt
    ) {}

    public record SalesSummary(
        LocalDate from,
        LocalDate to,
        long orders,
        long cancelledOrders,
        BigDecimal orderValue,
        BigDecimal confirmedCollections,
        BigDecimal pendingConfirmations,
        BigDecimal refundedAmount,
        BigDecimal netSalesAfterRefunds,
        String reportingTimeZone
    ) {}

    public record ProductSalesRow(
        UUID productId,
        long productNumber,
        String productName,
        BigDecimal quantitySold,
        BigDecimal grossValue
    ) {}

    private record DateRange(
        LocalDate start,
        LocalDate end,
        OffsetDateTime startAt,
        OffsetDateTime endAt,
        String timeZone
    ) {}

    private record SummaryRow(long orderCount, long cancelledCount, BigDecimal orderValue) {}
    private record PaymentTotals(BigDecimal collected, BigDecimal pending, BigDecimal refunded) {}
}