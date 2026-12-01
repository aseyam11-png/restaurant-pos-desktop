package com.restaurantpos.localapi.inventory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

import com.restaurantpos.localapi.api.PosException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns the stock quantity/value pair. Callers must already hold the product row
 * FOR UPDATE so purchases, manual movements, and orders use the same lock order.
 */
@Service
public class InventoryValuationService {
    private static final BigDecimal ZERO_VALUE = new BigDecimal("0.0000");
    private final JdbcTemplate jdbc;

    public InventoryValuationService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public CostSnapshot receive(
        UUID productId,
        BigDecimal quantity,
        BigDecimal receiptValue,
        String movementType,
        String referenceType,
        UUID referenceId,
        String reason,
        String actor
    ) {
        if (quantity == null || quantity.signum() <= 0 || receiptValue == null || receiptValue.signum() < 0) {
            throw PosException.badRequest("INVALID_INVENTORY_VALUATION", "Receipt quantity and value must be valid non-negative amounts.");
        }
        Balance balance = lockBalance(productId);
        if (balance.quantity().signum() > 0 && balance.inventoryValue() == null) {
            throw PosException.conflict(
                "INVENTORY_REVALUATION_REQUIRED",
                "This product has historical stock without a known value. Complete a stocktake before posting another valued receipt."
            );
        }

        BigDecimal priorValue = balance.inventoryValue() == null ? ZERO_VALUE : balance.inventoryValue();
        BigDecimal newQuantity = balance.quantity().add(quantity).setScale(3, RoundingMode.UNNECESSARY);
        BigDecimal newValue = priorValue.add(receiptValue).setScale(4, RoundingMode.HALF_UP);
        BigDecimal unitCost = receiptValue.divide(quantity, 6, RoundingMode.HALF_UP);
        BigDecimal averageCost = newValue.divide(newQuantity, 6, RoundingMode.HALF_UP);

        jdbc.update("""
            UPDATE inventory_balances
            SET quantity_on_hand = ?, inventory_value = ?, average_unit_cost = ?, updated_at = now()
            WHERE product_id = ?
            """, newQuantity, newValue, averageCost, productId);

        recordMovement(
            productId, movementType, quantity, unitCost, receiptValue,
            referenceType, referenceId, reason, actor
        );
        return new CostSnapshot(unitCost, receiptValue, receiptValue.setScale(2, RoundingMode.HALF_UP));
    }

    @Transactional
    public CostSnapshot consumeSale(UUID productId, BigDecimal quantity, UUID orderId, String actor) {
        return consume(
            productId, quantity, "SALE", "ORDER", orderId,
            "Order accepted", actor
        );
    }

    @Transactional
    public CostSnapshot consumeManual(
        UUID productId,
        BigDecimal quantity,
        String movementType,
        String referenceType,
        UUID referenceId,
        String reason,
        String actor
    ) {
        return consume(productId, quantity, movementType, referenceType, referenceId, reason, actor);
    }

    private CostSnapshot consume(
        UUID productId,
        BigDecimal quantity,
        String movementType,
        String referenceType,
        UUID referenceId,
        String reason,
        String actor
    ) {
        if (quantity == null || quantity.signum() <= 0) {
            throw PosException.badRequest("INVALID_INVENTORY_QUANTITY", "Consumed quantity must be greater than zero.");
        }
        Balance balance = lockBalance(productId);
        if (balance.quantity().compareTo(quantity) < 0) {
            throw PosException.conflict("INSUFFICIENT_STOCK", "This movement would make available stock negative.");
        }
        if (balance.averageUnitCost() == null || balance.inventoryValue() == null) {
            throw PosException.conflict(
                "INVENTORY_COST_UNAVAILABLE",
                "This stock has no reliable cost. Record a costed receipt or complete a stocktake before consuming it."
            );
        }

        BigDecimal rawCost = balance.averageUnitCost().multiply(quantity).setScale(4, RoundingMode.HALF_UP);
        BigDecimal costValue = rawCost.min(balance.inventoryValue()).setScale(4, RoundingMode.UNNECESSARY);
        BigDecimal newQuantity = balance.quantity().subtract(quantity).setScale(3, RoundingMode.UNNECESSARY);
        BigDecimal newValue = newQuantity.signum() == 0
            ? ZERO_VALUE
            : balance.inventoryValue().subtract(costValue).setScale(4, RoundingMode.HALF_UP);
        if (newValue.signum() < 0) {
            throw PosException.conflict("INVENTORY_VALUE_INCONSISTENT", "The inventory value is inconsistent with its weighted-average cost.");
        }

        jdbc.update("""
            UPDATE inventory_balances
            SET quantity_on_hand = ?, inventory_value = ?, updated_at = now()
            WHERE product_id = ?
            """, newQuantity, newValue, productId);

        recordMovement(
            productId, movementType, quantity.negate(), balance.averageUnitCost(), costValue,
            referenceType, referenceId, reason, actor
        );
        return new CostSnapshot(
            balance.averageUnitCost(),
            costValue,
            costValue.setScale(2, RoundingMode.HALF_UP)
        );
    }

    @Transactional
    public void restoreCancelled(
        UUID productId,
        BigDecimal quantity,
        BigDecimal costValue,
        UUID orderId,
        String reason,
        String actor
    ) {
        if (quantity == null || quantity.signum() <= 0) {
            throw PosException.badRequest("INVALID_INVENTORY_QUANTITY", "Returned quantity must be greater than zero.");
        }
        Balance balance = lockBalance(productId);
        BigDecimal newQuantity = balance.quantity().add(quantity).setScale(3, RoundingMode.UNNECESSARY);

        BigDecimal newValue = null;
        BigDecimal newAverage = null;
        BigDecimal unitCost = null;
        if (balance.inventoryValue() != null && balance.averageUnitCost() != null) {
            // Legacy orders may not contain a cost snapshot. In that case, restore the
            // returned units at the current weighted-average cost instead of erasing
            // the value of the remaining inventory.
            BigDecimal restoredValue = costValue == null
                ? balance.averageUnitCost().multiply(quantity).setScale(4, RoundingMode.HALF_UP)
                : costValue.setScale(4, RoundingMode.HALF_UP);
            newValue = balance.inventoryValue().add(restoredValue).setScale(4, RoundingMode.HALF_UP);
            newAverage = newValue.divide(newQuantity, 6, RoundingMode.HALF_UP);
            unitCost = restoredValue.divide(quantity, 6, RoundingMode.HALF_UP);
        }

        jdbc.update("""
            UPDATE inventory_balances
            SET quantity_on_hand = ?, inventory_value = ?, average_unit_cost = ?, updated_at = now()
            WHERE product_id = ?
            """, newQuantity, newValue, newAverage, productId);

        recordMovement(
            productId, "CANCEL_RETURN", quantity, unitCost,
            costValue == null && unitCost != null ? unitCost.multiply(quantity).setScale(4, RoundingMode.HALF_UP) : costValue,
            "ORDER", orderId, reason, actor
        );
    }

    @Transactional
    public void restoreCustomerReturn(
        UUID productId,
        BigDecimal quantity,
        BigDecimal originalInventoryCost,
        UUID salesReturnId,
        String reason,
        String actor
    ) {
        if (quantity == null || quantity.signum() <= 0 || originalInventoryCost == null || originalInventoryCost.signum() < 0) {
            throw PosException.badRequest(
                "INVALID_RETURN_VALUATION",
                "A returned stock line must have a positive quantity and a known original inventory cost."
            );
        }

        Balance balance = lockBalance(productId);
        if (balance.quantity().signum() > 0 && (balance.inventoryValue() == null || balance.averageUnitCost() == null)) {
            throw PosException.conflict(
                "INVENTORY_REVALUATION_REQUIRED",
                "The remaining stock has no reliable valuation. Complete a stocktake before restocking a customer return."
            );
        }

        BigDecimal priorValue = balance.inventoryValue() == null ? ZERO_VALUE : balance.inventoryValue();
        BigDecimal newQuantity = balance.quantity().add(quantity).setScale(3, RoundingMode.UNNECESSARY);
        BigDecimal restoredValue = originalInventoryCost.setScale(4, RoundingMode.UNNECESSARY);
        BigDecimal newValue = priorValue.add(restoredValue).setScale(4, RoundingMode.HALF_UP);
        BigDecimal newAverage = newValue.divide(newQuantity, 6, RoundingMode.HALF_UP);
        BigDecimal unitCost = restoredValue.divide(quantity, 6, RoundingMode.HALF_UP);

        jdbc.update("""
            UPDATE inventory_balances
            SET quantity_on_hand = ?, inventory_value = ?, average_unit_cost = ?, updated_at = now()
            WHERE product_id = ?
            """, newQuantity, newValue, newAverage, productId);

        recordMovement(
            productId, "RETURN_RESTOCK", quantity, unitCost, restoredValue,
            "SALES_RETURN", salesReturnId, reason, actor
        );
    }

    private Balance lockBalance(UUID productId) {
        Balance balance = jdbc.query("""
            SELECT quantity_on_hand, average_unit_cost, inventory_value
            FROM inventory_balances
            WHERE product_id = ?
            FOR UPDATE
            """, rs -> rs.next()
                ? new Balance(
                    rs.getBigDecimal("quantity_on_hand"),
                    rs.getBigDecimal("average_unit_cost"),
                    rs.getBigDecimal("inventory_value")
                )
                : null,
            productId);
        if (balance == null) {
            throw PosException.conflict("INVENTORY_BALANCE_MISSING", "Inventory balance is missing for this product.");
        }
        return balance;
    }

    private void recordMovement(
        UUID productId,
        String movementType,
        BigDecimal quantityDelta,
        BigDecimal unitCost,
        BigDecimal costValue,
        String referenceType,
        UUID referenceId,
        String reason,
        String actor
    ) {
        jdbc.update("""
            INSERT INTO inventory_movements(
                id, product_id, movement_type, quantity_delta, unit_cost_snapshot,
                cost_value, reference_type, reference_id, reason, created_by
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            UUID.randomUUID(), productId, movementType, quantityDelta, unitCost,
            costValue, referenceType, referenceId, reason, actor);
    }

    public record CostSnapshot(BigDecimal unitCost, BigDecimal inventoryCostValue, BigDecimal cogsAmount) {}
    private record Balance(BigDecimal quantity, BigDecimal averageUnitCost, BigDecimal inventoryValue) {}
}
