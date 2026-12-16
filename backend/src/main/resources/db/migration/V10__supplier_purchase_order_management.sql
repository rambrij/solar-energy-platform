-- Supplier and purchase-order domain. Purchase orders are procurement intent only;
-- existing stock balances change solely through an accepted inventory receipt.
ALTER TABLE inventory_receipts
  ADD COLUMN location_type VARCHAR(16) NOT NULL DEFAULT 'BRANCH';
ALTER TABLE inventory_receipts
  ADD COLUMN warehouse_id BIGINT NULL;
ALTER TABLE inventory_receipts
  ADD CONSTRAINT fk_inventory_receipts_warehouse
    FOREIGN KEY (tenant_id,branch_id,warehouse_id)
    REFERENCES warehouses (tenant_id,branch_id,id);
ALTER TABLE inventory_receipts
  ADD CONSTRAINT chk_inventory_receipt_location CHECK (
    (location_type='BRANCH' AND warehouse_id IS NULL)
    OR (location_type='WAREHOUSE' AND warehouse_id IS NOT NULL)
  );

CREATE INDEX ix_inventory_receipts_warehouse
  ON inventory_receipts (tenant_id,branch_id,warehouse_id,created_at,id);
CREATE UNIQUE INDEX uk_inventory_receipts_reference_product
  ON inventory_receipts (tenant_id,branch_id,id,product_id);

CREATE TABLE suppliers (
  id VARCHAR(36) NOT NULL,
  tenant_id BIGINT NOT NULL,
  name VARCHAR(180) NOT NULL,
  contact_name VARCHAR(120) NULL,
  email VARCHAR(254) NULL,
  phone VARCHAR(40) NULL,
  address_line1 VARCHAR(180) NULL,
  address_line2 VARCHAR(180) NULL,
  city VARCHAR(100) NULL,
  region VARCHAR(100) NULL,
  postal_code VARCHAR(30) NULL,
  country_code CHAR(2) NULL,
  tax_identifier_type VARCHAR(16) NULL,
  tax_identifier_value VARCHAR(64) NULL,
  payment_terms VARCHAR(100) NULL,
  internal_notes VARCHAR(2000) NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
  version BIGINT NOT NULL DEFAULT 0,
  created_by VARCHAR(100) NOT NULL,
  updated_by VARCHAR(100) NOT NULL,
  created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uk_suppliers_tenant_id (tenant_id,id),
  UNIQUE KEY uk_suppliers_tenant_tax_id (tenant_id,tax_identifier_type,tax_identifier_value),
  KEY ix_suppliers_directory (tenant_id,status,name,id),
  KEY ix_suppliers_contact_search (tenant_id,email,phone),
  CONSTRAINT fk_suppliers_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  CONSTRAINT fk_suppliers_created_by FOREIGN KEY (tenant_id,created_by) REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_suppliers_updated_by FOREIGN KEY (tenant_id,updated_by) REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_suppliers_name CHECK (CHAR_LENGTH(TRIM(name)) BETWEEN 1 AND 180),
  CONSTRAINT chk_suppliers_status CHECK (status IN ('ACTIVE','INACTIVE')),
  CONSTRAINT chk_suppliers_tax_pair CHECK (
    (tax_identifier_type IS NULL AND tax_identifier_value IS NULL)
    OR (tax_identifier_type IS NOT NULL AND tax_identifier_value IS NOT NULL)
  ),
  CONSTRAINT chk_suppliers_tax_type CHECK (
    tax_identifier_type IS NULL OR tax_identifier_type IN ('GSTIN','PAN','VAT','OTHER')
  )
);

CREATE TABLE supplier_products (
  tenant_id BIGINT NOT NULL,
  supplier_id VARCHAR(36) NOT NULL,
  product_id BIGINT NOT NULL,
  supplier_sku VARCHAR(100) NULL,
  preferred BOOLEAN NOT NULL DEFAULT FALSE,
  active BOOLEAN NOT NULL DEFAULT TRUE,
  created_by VARCHAR(100) NOT NULL,
  updated_by VARCHAR(100) NOT NULL,
  created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (tenant_id,supplier_id,product_id),
  UNIQUE KEY uk_supplier_products_sku (tenant_id,supplier_id,supplier_sku),
  KEY ix_supplier_products_product (tenant_id,product_id,active,supplier_id),
  CONSTRAINT fk_supplier_products_supplier FOREIGN KEY (tenant_id,supplier_id)
    REFERENCES suppliers(tenant_id,id),
  CONSTRAINT fk_supplier_products_product FOREIGN KEY (tenant_id,product_id)
    REFERENCES products(tenant_id,id),
  CONSTRAINT fk_supplier_products_created_by FOREIGN KEY (tenant_id,created_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_supplier_products_updated_by FOREIGN KEY (tenant_id,updated_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_supplier_products_sku CHECK (supplier_sku IS NULL OR CHAR_LENGTH(TRIM(supplier_sku)) BETWEEN 1 AND 100)
);

CREATE TABLE supplier_audit_events (
  id VARCHAR(36) NOT NULL,
  tenant_id BIGINT NOT NULL,
  supplier_id VARCHAR(36) NOT NULL,
  actor_username VARCHAR(100) NOT NULL,
  event_type VARCHAR(32) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  before_state TEXT NULL,
  after_state TEXT NOT NULL,
  occurred_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_supplier_audit_timeline (tenant_id,supplier_id,occurred_at,id),
  CONSTRAINT fk_supplier_audit_supplier FOREIGN KEY (tenant_id,supplier_id)
    REFERENCES suppliers(tenant_id,id),
  CONSTRAINT fk_supplier_audit_actor FOREIGN KEY (tenant_id,actor_username)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_supplier_audit_type CHECK (
    event_type IN ('CREATED','UPDATED','ACTIVATED','DEACTIVATED','PRODUCT_MAPPED','PRODUCT_UPDATED')
  )
);

CREATE TABLE purchase_orders (
  id VARCHAR(36) NOT NULL,
  tenant_id BIGINT NOT NULL,
  branch_id BIGINT NOT NULL,
  po_number VARCHAR(40) NOT NULL,
  supplier_id VARCHAR(36) NOT NULL,
  destination_type VARCHAR(16) NOT NULL,
  warehouse_id BIGINT NULL,
  currency CHAR(3) NOT NULL,
  expected_delivery_date DATE NULL,
  notes VARCHAR(2000) NULL,
  status VARCHAR(24) NOT NULL DEFAULT 'DRAFT',
  created_by VARCHAR(100) NOT NULL,
  submitted_by VARCHAR(100) NULL,
  approved_by VARCHAR(100) NULL,
  ordered_by VARCHAR(100) NULL,
  cancelled_by VARCHAR(100) NULL,
  cancellation_reason VARCHAR(500) NULL,
  created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  submitted_at TIMESTAMP(6) NULL,
  approved_at TIMESTAMP(6) NULL,
  ordered_at TIMESTAMP(6) NULL,
  cancelled_at TIMESTAMP(6) NULL,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_purchase_orders_tenant_id (tenant_id,id),
  UNIQUE KEY uk_purchase_orders_tenant_branch_id (tenant_id,branch_id,id),
  UNIQUE KEY uk_purchase_orders_tenant_number (tenant_id,po_number),
  KEY ix_purchase_orders_branch_status (tenant_id,branch_id,status,created_at,id),
  KEY ix_purchase_orders_supplier (tenant_id,supplier_id,status,created_at,id),
  CONSTRAINT fk_purchase_orders_branch FOREIGN KEY (tenant_id,branch_id)
    REFERENCES branches(tenant_id,id),
  CONSTRAINT fk_purchase_orders_supplier FOREIGN KEY (tenant_id,supplier_id)
    REFERENCES suppliers(tenant_id,id),
  CONSTRAINT fk_purchase_orders_warehouse FOREIGN KEY (tenant_id,branch_id,warehouse_id)
    REFERENCES warehouses(tenant_id,branch_id,id),
  CONSTRAINT fk_purchase_orders_created_by FOREIGN KEY (tenant_id,created_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_purchase_orders_submitted_by FOREIGN KEY (tenant_id,submitted_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_purchase_orders_approved_by FOREIGN KEY (tenant_id,approved_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_purchase_orders_ordered_by FOREIGN KEY (tenant_id,ordered_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_purchase_orders_cancelled_by FOREIGN KEY (tenant_id,cancelled_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_purchase_orders_destination CHECK (
    (destination_type='BRANCH' AND warehouse_id IS NULL)
    OR (destination_type='WAREHOUSE' AND warehouse_id IS NOT NULL)
  ),
  CONSTRAINT chk_purchase_orders_status CHECK (
    status IN ('DRAFT','SUBMITTED','APPROVED','ORDERED','PARTIALLY_RECEIVED','CLOSED','CANCELLED')
  ),
  CONSTRAINT chk_purchase_orders_currency CHECK (CHAR_LENGTH(currency)=3 AND currency=UPPER(currency)),
  CONSTRAINT chk_purchase_orders_cancellation CHECK (
    (status='CANCELLED' AND cancelled_by IS NOT NULL AND cancellation_reason IS NOT NULL)
    OR (status<>'CANCELLED' AND cancelled_by IS NULL AND cancellation_reason IS NULL)
  )
);

CREATE TABLE purchase_order_items (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  purchase_order_id VARCHAR(36) NOT NULL,
  product_id BIGINT NOT NULL,
  product_sku VARCHAR(100) NOT NULL,
  product_name VARCHAR(180) NOT NULL,
  supplier_sku VARCHAR(100) NULL,
  ordered_quantity INT NOT NULL,
  received_quantity INT NOT NULL DEFAULT 0,
  unit_price DECIMAL(19,2) NOT NULL,
  notes VARCHAR(500) NULL,
  created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uk_purchase_order_items_tenant_id (tenant_id,id),
  UNIQUE KEY uk_purchase_order_items_order_id_product (tenant_id,purchase_order_id,id,product_id),
  UNIQUE KEY uk_purchase_order_items_order_product (tenant_id,purchase_order_id,product_id),
  KEY ix_purchase_order_items_product (tenant_id,product_id,purchase_order_id),
  CONSTRAINT fk_purchase_order_items_order FOREIGN KEY (tenant_id,purchase_order_id)
    REFERENCES purchase_orders(tenant_id,id),
  CONSTRAINT fk_purchase_order_items_product FOREIGN KEY (tenant_id,product_id)
    REFERENCES products(tenant_id,id),
  CONSTRAINT chk_purchase_order_items_quantity CHECK (
    ordered_quantity BETWEEN 1 AND 1000000
    AND received_quantity BETWEEN 0 AND ordered_quantity
  ),
  CONSTRAINT chk_purchase_order_items_price CHECK (unit_price >= 0)
);

CREATE TABLE purchase_order_audit_events (
  id VARCHAR(36) NOT NULL,
  tenant_id BIGINT NOT NULL,
  purchase_order_id VARCHAR(36) NOT NULL,
  actor_username VARCHAR(100) NOT NULL,
  event_type VARCHAR(32) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  before_state TEXT NULL,
  after_state TEXT NOT NULL,
  occurred_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_purchase_order_audit_timeline (tenant_id,purchase_order_id,occurred_at,id),
  CONSTRAINT fk_purchase_order_audit_order FOREIGN KEY (tenant_id,purchase_order_id)
    REFERENCES purchase_orders(tenant_id,id),
  CONSTRAINT fk_purchase_order_audit_actor FOREIGN KEY (tenant_id,actor_username)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_purchase_order_audit_type CHECK (
    event_type IN ('CREATED','UPDATED','SUBMITTED','APPROVED','ORDERED','RECEIPT_ACCEPTED',
      'PARTIALLY_RECEIVED','CLOSED','CANCELLED')
  )
);

CREATE TABLE purchase_order_receipt_allocations (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  branch_id BIGINT NOT NULL,
  purchase_order_id VARCHAR(36) NOT NULL,
  purchase_order_item_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  inventory_receipt_id VARCHAR(36) NOT NULL,
  quantity INT NOT NULL,
  command_key VARCHAR(80) NOT NULL,
  command_hash CHAR(64) NOT NULL,
  received_by VARCHAR(100) NOT NULL,
  received_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uk_po_receipt_allocations_tenant_id (tenant_id,id),
  UNIQUE KEY uk_po_receipt_allocations_command (tenant_id,purchase_order_id,command_key),
  UNIQUE KEY uk_po_receipt_allocations_receipt (tenant_id,branch_id,inventory_receipt_id),
  KEY ix_po_receipt_allocations_item (tenant_id,purchase_order_id,purchase_order_item_id,received_at,id),
  CONSTRAINT fk_po_receipt_allocations_order FOREIGN KEY (tenant_id,branch_id,purchase_order_id)
    REFERENCES purchase_orders(tenant_id,branch_id,id),
  CONSTRAINT fk_po_receipt_allocations_item FOREIGN KEY (
    tenant_id,purchase_order_id,purchase_order_item_id,product_id
  ) REFERENCES purchase_order_items(tenant_id,purchase_order_id,id,product_id),
  CONSTRAINT fk_po_receipt_allocations_inventory_receipt FOREIGN KEY (
    tenant_id,branch_id,inventory_receipt_id,product_id
  ) REFERENCES inventory_receipts(tenant_id,branch_id,id,product_id),
  CONSTRAINT fk_po_receipt_allocations_actor FOREIGN KEY (tenant_id,received_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_po_receipt_allocations_quantity CHECK (quantity BETWEEN 1 AND 1000000)
);

-- The permission catalogue is the canonical assignable allow-list. No financial
-- settlement or supplier payout permissions are introduced.
INSERT INTO vendor_permission_catalogue(permission) VALUES
  ('PURCHASE_ORDER_APPROVE'),
  ('PURCHASE_ORDER_CANCEL'),
  ('PURCHASE_ORDER_CREATE'),
  ('PURCHASE_ORDER_ORDER'),
  ('PURCHASE_ORDER_RECEIVE'),
  ('PURCHASE_ORDER_SUBMIT'),
  ('PURCHASE_ORDER_UPDATE'),
  ('PURCHASE_ORDER_VIEW'),
  ('SUPPLIER_MANAGE'),
  ('SUPPLIER_VIEW');

-- Existing standard roles receive only the procurement actions approved for
-- their workflow: inventory staff prepare/submit; operations staff check/order.
INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
SELECT r.tenant_id,r.id,p.permission,r.created_by
FROM vendor_roles r
JOIN (
  SELECT 'SUPPLIER_VIEW' permission UNION ALL SELECT 'SUPPLIER_MANAGE'
  UNION ALL SELECT 'PURCHASE_ORDER_VIEW' UNION ALL SELECT 'PURCHASE_ORDER_CREATE'
  UNION ALL SELECT 'PURCHASE_ORDER_UPDATE' UNION ALL SELECT 'PURCHASE_ORDER_SUBMIT'
  UNION ALL SELECT 'PURCHASE_ORDER_APPROVE' UNION ALL SELECT 'PURCHASE_ORDER_ORDER'
  UNION ALL SELECT 'PURCHASE_ORDER_RECEIVE' UNION ALL SELECT 'PURCHASE_ORDER_CANCEL'
) p
WHERE r.template_key='VENDOR_ADMIN'
  AND NOT EXISTS (SELECT 1 FROM vendor_role_permissions x
    WHERE x.tenant_id=r.tenant_id AND x.role_id=r.id AND x.permission=p.permission);

INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
SELECT r.tenant_id,r.id,p.permission,r.created_by
FROM vendor_roles r
JOIN (
  SELECT 'SUPPLIER_VIEW' permission UNION ALL SELECT 'SUPPLIER_MANAGE'
  UNION ALL SELECT 'PURCHASE_ORDER_VIEW' UNION ALL SELECT 'PURCHASE_ORDER_CREATE'
  UNION ALL SELECT 'PURCHASE_ORDER_UPDATE' UNION ALL SELECT 'PURCHASE_ORDER_SUBMIT'
  UNION ALL SELECT 'PURCHASE_ORDER_RECEIVE' UNION ALL SELECT 'PURCHASE_ORDER_CANCEL'
) p
WHERE r.template_key='INVENTORY_MANAGER'
  AND NOT EXISTS (SELECT 1 FROM vendor_role_permissions x
    WHERE x.tenant_id=r.tenant_id AND x.role_id=r.id AND x.permission=p.permission);

INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
SELECT r.tenant_id,r.id,p.permission,r.created_by
FROM vendor_roles r
JOIN (
  SELECT 'SUPPLIER_VIEW' permission UNION ALL SELECT 'PURCHASE_ORDER_VIEW'
  UNION ALL SELECT 'PURCHASE_ORDER_APPROVE' UNION ALL SELECT 'PURCHASE_ORDER_ORDER'
  UNION ALL SELECT 'PURCHASE_ORDER_CANCEL'
) p
WHERE r.template_key='OPERATIONS_MANAGER'
  AND NOT EXISTS (SELECT 1 FROM vendor_role_permissions x
    WHERE x.tenant_id=r.tenant_id AND x.role_id=r.id AND x.permission=p.permission);

-- Audit and accepted receipt allocations are append-only. Corrections require a
-- compensating business record; prior evidence is never rewritten or deleted.
/*!80000 CREATE TRIGGER trg_supplier_audit_events_no_update BEFORE UPDATE ON supplier_audit_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Supplier audit events are immutable' */;
/*!80000 CREATE TRIGGER trg_supplier_audit_events_no_delete BEFORE DELETE ON supplier_audit_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Supplier audit events cannot be deleted' */;
/*!80000 CREATE TRIGGER trg_purchase_order_audit_events_no_update BEFORE UPDATE ON purchase_order_audit_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Purchase order audit events are immutable' */;
/*!80000 CREATE TRIGGER trg_purchase_order_audit_events_no_delete BEFORE DELETE ON purchase_order_audit_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Purchase order audit events cannot be deleted' */;
/*!80000 CREATE TRIGGER trg_purchase_order_receipt_allocations_no_update BEFORE UPDATE ON purchase_order_receipt_allocations FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Purchase order receipt allocations are immutable' */;
/*!80000 CREATE TRIGGER trg_purchase_order_receipt_allocations_no_delete BEFORE DELETE ON purchase_order_receipt_allocations FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Purchase order receipt allocations cannot be deleted' */;
