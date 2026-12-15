ALTER TABLE orders ADD CONSTRAINT chk_sale_payment_method_exchange CHECK (
    payment_method IN ('CASH','MOCK_UPI','MOCK_CARD','UPI','CARD','SPLIT')
    OR (payment_method = 'EXCHANGE' AND payment_mode = 'MOCK'
        AND sales_channel = 'IN_STORE' AND status = 'PAID'
        AND exchange_return_id IS NOT NULL AND exchange_return_value > 0)
);

ALTER TABLE orders ADD CONSTRAINT chk_sale_cash_amount_exchange CHECK (
    status <> 'PAID' OR sales_channel = 'ONLINE'
    OR (payment_method = 'CASH' AND cash_received - change_given = total)
    OR (payment_method IN ('UPI','CARD','EXCHANGE') AND cash_received = 0 AND change_given = 0)
    OR (payment_method = 'SPLIT' AND cash_received >= change_given AND cash_received - change_given <= total)
);

ALTER TABLE orders DROP CONSTRAINT chk_sale_cash_amount;
ALTER TABLE orders DROP CONSTRAINT chk_sale_payment_method;
