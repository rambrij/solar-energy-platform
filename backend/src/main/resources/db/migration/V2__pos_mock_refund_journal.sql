ALTER TABLE pos_cash_refunds ADD COLUMN refund_method VARCHAR(8) NOT NULL DEFAULT 'CASH';
ALTER TABLE pos_cash_refunds ADD COLUMN original_payment_attempt VARCHAR(36);
ALTER TABLE pos_cash_refunds ADD CONSTRAINT chk_pos_refund_method CHECK (
    (refund_method = 'CASH' AND original_payment_attempt IS NULL)
    OR (refund_method IN ('CARD', 'UPI') AND original_payment_attempt IS NOT NULL)
);
