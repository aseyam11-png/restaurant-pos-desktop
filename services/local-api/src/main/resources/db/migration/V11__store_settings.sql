CREATE TABLE store_settings (
    setting_key VARCHAR(80) PRIMARY KEY,
    setting_value VARCHAR(500) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO store_settings(setting_key, setting_value) VALUES
    ('currency', 'ILS'),
    ('tax_rate_percent', '0.00'),
    ('business_name', 'Restaurant'),
    ('receipt_footer', 'Thank you');
