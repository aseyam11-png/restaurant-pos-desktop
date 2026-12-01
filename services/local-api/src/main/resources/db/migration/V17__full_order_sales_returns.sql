-- Full-order sales returns with explicit stock disposition and immutable cost restoration.
-- Snapshot whether each product was stock-tracked at the time of sale.
ALTER TABLE order_lines
    ADD COLUMN stock_tracked_snapshot BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN stock_tracking_snapshot_known BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT ck_order_line_stock_snapshot CHECK (
        stock_tracking_snapshot_known = TRUE OR stock_tracked_snapshot = FALSE
    );

-- A non-null cost snapshot proves that this line was stock-tracked when sold.
-- For older lines without that evidence, fail closed rather than infer the
-- historical setting from the product's mutable current configuration.
UPDATE order_lines
SET stock_tracked_snapshot = TRUE,
    stock_tracking_snapshot_known = TRUE
WHERE inventory_cost_value IS NOT NULL;

CREATE SEQUENCE sales_return_number_seq START WITH 7001 INCREMENT BY 1;

CREATE TABLE sales_returns (
    id UUID PRIMARY KEY,
    return_no BIGINT NOT NULL DEFAULT nextval('sales_return_number_seq') UNIQUE,
    order_id UUID NOT NULL UNIQUE REFERENCES orders(id) ON DELETE RESTRICT,
    idempotency_key VARCHAR(128) NOT NULL UNIQUE,
    request_hash CHAR(64) NOT NULL,
    reason VARCHAR(240) NOT NULL,
    sales_reversed_before_tax NUMERIC(14,2) NOT NULL CHECK (sales_reversed_before_tax >= 0),
    tax_reversed NUMERIC(14,2) NOT NULL CHECK (tax_reversed >= 0),
    status VARCHAR(12) NOT NULL DEFAULT 'POSTED' CHECK (status IN ('POSTED')),
    created_by VARCHAR(80) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_sales_returns_created_at ON sales_returns(created_at DESC);

CREATE TABLE sales_return_lines (
    id UUID PRIMARY KEY,
    return_id UUID NOT NULL REFERENCES sales_returns(id) ON DELETE RESTRICT,
    order_line_id UUID NOT NULL UNIQUE REFERENCES order_lines(id) ON DELETE RESTRICT,
    product_id UUID NOT NULL REFERENCES products(id) ON DELETE RESTRICT,
    product_name_snapshot VARCHAR(120) NOT NULL,
    unit_snapshot VARCHAR(24) NOT NULL,
    quantity NUMERIC(12,3) NOT NULL CHECK (quantity > 0),
    stock_tracked_snapshot BOOLEAN NOT NULL,
    disposition VARCHAR(12) NOT NULL CHECK (disposition IN ('RESTOCK', 'WRITE_OFF', 'NOT_TRACKED')),
    inventory_cost_value NUMERIC(18,4),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_sales_return_line_cost_nonnegative
        CHECK (inventory_cost_value IS NULL OR inventory_cost_value >= 0),
    CONSTRAINT ck_sales_return_restock_requires_cost
        CHECK (disposition <> 'RESTOCK' OR inventory_cost_value IS NOT NULL),
    CONSTRAINT ck_sales_return_disposition_matches_snapshot
        CHECK (
            (stock_tracked_snapshot = TRUE AND disposition IN ('RESTOCK', 'WRITE_OFF'))
            OR (stock_tracked_snapshot = FALSE AND disposition = 'NOT_TRACKED')
        )
);
CREATE INDEX ix_sales_return_lines_return ON sales_return_lines(return_id, order_line_id);

ALTER TABLE inventory_movements
    DROP CONSTRAINT IF EXISTS inventory_movements_movement_type_check;
ALTER TABLE inventory_movements
    ADD CONSTRAINT ck_inventory_movement_type
    CHECK (movement_type IN (
        'PURCHASE', 'SALE', 'CANCEL_RETURN', 'RETURN_RESTOCK',
        'RECEIPT', 'CONSUMPTION', 'WASTE', 'ADJUSTMENT'
    ));
CREATE INDEX ix_sales_return_lines_restock
    ON sales_return_lines(order_line_id, disposition)
    WHERE disposition = 'RESTOCK';
