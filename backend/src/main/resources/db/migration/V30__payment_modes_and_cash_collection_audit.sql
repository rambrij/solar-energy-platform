ALTER TABLE orders
  ADD COLUMN payment_mode varchar(12) NOT NULL DEFAULT 'CASH';

ALTER TABLE vendor_payment_attempts
  ADD COLUMN payment_mode varchar(12) NOT NULL DEFAULT 'MOCK';
ALTER TABLE vendor_payment_attempts
  ADD COLUMN collected_by varchar(100) NULL;
ALTER TABLE vendor_payment_attempts
  ADD COLUMN collected_at timestamp(6) NULL;

UPDATE vendor_payment_attempts
SET payment_mode = CASE
  WHEN origin='POS_CASH' THEN 'CASH'
  WHEN origin='POS_TERMINAL' THEN 'TERMINAL'
  ELSE 'MOCK'
END;

UPDATE orders SET payment_mode='MOCK'
WHERE payment_method LIKE 'MOCK\_%' ESCAPE '\\';
UPDATE orders SET payment_method=SUBSTRING(payment_method,6)
WHERE payment_method LIKE 'MOCK\_%' ESCAPE '\\';
UPDATE orders SET payment_mode='TERMINAL'
WHERE sales_channel='IN_STORE' AND payment_method IN ('UPI','CARD');
UPDATE orders SET payment_mode='MIXED'
WHERE payment_method='SPLIT';

ALTER TABLE vendor_payment_attempts
  ADD CONSTRAINT chk_vendor_payment_mode
  CHECK (payment_mode IN ('CASH','MOCK','LIVE','TERMINAL'));

ALTER TABLE orders
  ADD CONSTRAINT chk_order_payment_mode
  CHECK (payment_mode IN ('CASH','MOCK','LIVE','TERMINAL','MIXED'));
