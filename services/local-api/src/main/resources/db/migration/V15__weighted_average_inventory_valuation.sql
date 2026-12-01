-- Introduce perpetual weighted-average inventory valuation.
-- Historical positive balances stay unvalued (NULL) until an explicit stocktake assigns a cost.
ALTER TABLE inventory_balances
    ADD COLUMN average_unit_cost NUMERIC(16,6),
    ADD COLUMN inventory_value NUMERIC(18,4);

UPDATE inventory_balances
SET inventory_value = 0
WHERE quantity_on_hand = 0;

ALTER TABLE inventory_balances
    ADD CONSTRAINT ck_inventory_average_cost_nonnegative
        CHECK (average_unit_cost IS NULL OR average_unit_cost >= 0),
    ADD CONSTRAINT ck_inventory_value_nonnegative
        CHECK (inventory_value IS NULL OR inventory_value >= 0);

ALTER TABLE inventory_movements
    ADD COLUMN unit_cost_snapshot NUMERIC(16,6),
    ADD COLUMN cost_value NUMERIC(18,4),
    ADD CONSTRAINT ck_inventory_movement_cost_nonnegative
        CHECK (
            (unit_cost_snapshot IS NULL OR unit_cost_snapshot >= 0)
            AND (cost_value IS NULL OR cost_value >= 0)
        );

ALTER TABLE purchase_lines
    ADD COLUMN discount_allocated NUMERIC(14,2) NOT NULL DEFAULT 0,
    ADD COLUMN net_unit_cost NUMERIC(16,6),
    ADD CONSTRAINT ck_purchase_line_discount_nonnegative
        CHECK (discount_allocated >= 0),
    ADD CONSTRAINT ck_purchase_line_net_cost_nonnegative
        CHECK (net_unit_cost IS NULL OR net_unit_cost >= 0);

ALTER TABLE order_lines
    ADD COLUMN unit_cost_snapshot NUMERIC(16,6),
    ADD COLUMN cogs_amount NUMERIC(14,2),
    ADD COLUMN inventory_cost_value NUMERIC(18,4),
    ADD CONSTRAINT ck_order_line_cost_snapshot
        CHECK (
            (unit_cost_snapshot IS NULL AND cogs_amount IS NULL AND inventory_cost_value IS NULL)
            OR (
                unit_cost_snapshot IS NOT NULL AND unit_cost_snapshot >= 0
                AND cogs_amount IS NOT NULL AND cogs_amount >= 0
                AND inventory_cost_value IS NOT NULL AND inventory_cost_value >= 0
            )
        );

CREATE INDEX ix_order_lines_cogs ON order_lines(order_id, cogs_amount);

-- Auditable opening-stock and inventory revaluation events.
CREATE TABLE inventory_valuation_events (
    id UUID PRIMARY KEY,
    product_id UUID NOT NULL REFERENCES products(id) ON DELETE RESTRICT,
    quantity_snapshot NUMERIC(14,3) NOT NULL CHECK (quantity_snapshot >= 0),
    previous_inventory_value NUMERIC(18,4),
    next_inventory_value NUMERIC(18,4) NOT NULL CHECK (next_inventory_value >= 0),
    previous_average_unit_cost NUMERIC(16,6),
    next_average_unit_cost NUMERIC(16,6),
    reason VARCHAR(240) NOT NULL,
    created_by VARCHAR(80) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_inventory_valuation_costs_nonnegative CHECK (
        (previous_inventory_value IS NULL OR previous_inventory_value >= 0)
        AND (previous_average_unit_cost IS NULL OR previous_average_unit_cost >= 0)
        AND (next_average_unit_cost IS NULL OR next_average_unit_cost >= 0)
    ),
    CONSTRAINT ck_inventory_valuation_zero_quantity CHECK (
        quantity_snapshot > 0 OR (next_inventory_value = 0 AND next_average_unit_cost IS NULL)
    )
);
CREATE INDEX ix_inventory_valuation_product_created
    ON inventory_valuation_events(product_id, created_at DESC);
