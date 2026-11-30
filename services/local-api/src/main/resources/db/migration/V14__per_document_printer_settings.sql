CREATE TABLE printer_settings (
    document_type VARCHAR(32) PRIMARY KEY
        CHECK (document_type IN ('CUSTOMER_ORDER', 'KITCHEN_TICKET')),
    printer_name VARCHAR(240) NOT NULL,
    paper_width_mm SMALLINT NOT NULL CHECK (paper_width_mm IN (58, 80)),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by VARCHAR(80) NOT NULL DEFAULT 'SYSTEM'
);
