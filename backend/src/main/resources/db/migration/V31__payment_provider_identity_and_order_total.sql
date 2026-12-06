ALTER TABLE vendor_payment_attempts
  ADD COLUMN order_total decimal(19,2) NOT NULL DEFAULT 0.00;
ALTER TABLE vendor_payment_attempts
  ADD COLUMN provider_key varchar(40) NULL;
ALTER TABLE vendor_payment_attempts
  ADD COLUMN checkout_url varchar(2048) NULL;

UPDATE vendor_payment_attempts
SET order_total = (
  SELECT o.total
  FROM orders o
  WHERE o.tenant_id = vendor_payment_attempts.tenant_id
    AND o.id = vendor_payment_attempts.order_id
);

UPDATE vendor_payment_attempts
SET provider_key = 'MOCK'
WHERE payment_mode = 'MOCK';

ALTER TABLE vendor_payment_attempts
  ADD CONSTRAINT chk_tender_order_total CHECK (order_total >= amount);

ALTER TABLE vendor_payment_attempts
  ADD CONSTRAINT chk_tender_provider_key CHECK (
    (payment_mode = 'MOCK' AND provider_key = 'MOCK')
    OR (payment_mode = 'LIVE' AND provider_key IS NOT NULL AND LENGTH(TRIM(provider_key)) > 0)
    OR (payment_mode IN ('CASH','TERMINAL') AND provider_key IS NULL)
  );
