-- Require an explicit manager attestation before electronic payment refunds are
-- posted locally. The POS does not initiate wallet or bank-card transfers.
ALTER TABLE sales_returns
    ADD COLUMN external_refunds_confirmed BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN external_refunds_confirmed_by VARCHAR(80),
    ADD COLUMN external_refunds_confirmed_at TIMESTAMPTZ,
    ADD CONSTRAINT ck_sales_return_external_refund_attestation CHECK (
        (external_refunds_confirmed = TRUE
            AND external_refunds_confirmed_by IS NOT NULL
            AND external_refunds_confirmed_at IS NOT NULL)
        OR
        (external_refunds_confirmed = FALSE
            AND external_refunds_confirmed_by IS NULL
            AND external_refunds_confirmed_at IS NULL)
    );
