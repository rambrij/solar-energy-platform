ALTER TABLE orders ADD COLUMN exchange_return_id VARCHAR(36);
ALTER TABLE orders ADD COLUMN exchange_return_value DECIMAL(19,2);
ALTER TABLE orders ADD CONSTRAINT chk_exchange_hold CHECK (
    (exchange_return_id IS NULL AND exchange_return_value IS NULL)
    OR (sales_channel = 'IN_STORE' AND exchange_return_id IS NOT NULL
        AND exchange_return_value IS NOT NULL AND exchange_return_value > 0)
);
CREATE INDEX ix_orders_exchange_hold ON orders (tenant_id, branch_id, exchange_return_id, status);
