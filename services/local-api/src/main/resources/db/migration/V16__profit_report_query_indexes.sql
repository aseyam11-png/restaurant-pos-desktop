-- Support date-scoped profit reports without full scans as ledgers grow.
CREATE INDEX ix_inventory_movements_created_type_negative
    ON inventory_movements(created_at, movement_type)
    WHERE quantity_delta < 0;

CREATE INDEX ix_payment_refunds_created_order
    ON payment_refunds(created_at, order_id);

CREATE INDEX ix_expenses_incurred_created
    ON expenses(incurred_at, created_at);
