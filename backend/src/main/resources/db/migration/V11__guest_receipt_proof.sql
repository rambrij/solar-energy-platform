ALTER TABLE orders ADD COLUMN guest_receipt_digest VARCHAR(64) NULL;
CREATE UNIQUE INDEX ux_orders_guest_receipt_digest ON orders(guest_receipt_digest);
