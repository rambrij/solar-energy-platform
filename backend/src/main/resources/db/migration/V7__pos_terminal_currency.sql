-- Preserve the currency observed at terminal initiation. Historical currency is unknown.
ALTER TABLE vendor_payment_attempts ADD COLUMN currency VARCHAR(3) NULL;
