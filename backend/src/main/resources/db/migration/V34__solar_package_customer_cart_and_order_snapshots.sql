CREATE TABLE cart_package_items (
  tenant_id BIGINT NOT NULL,
  cart_id VARCHAR(36) NOT NULL,
  package_id BIGINT NOT NULL,
  quantity INT NOT NULL,
  package_version_snapshot BIGINT NOT NULL,
  package_sku_snapshot VARCHAR(80) NOT NULL,
  package_name_snapshot VARCHAR(160) NOT NULL,
  package_price_snapshot DECIMAL(19,2) NOT NULL,
  tax_rate_snapshot DECIMAL(5,2) NOT NULL,
  PRIMARY KEY (tenant_id,cart_id,package_id),
  KEY ix_cart_package_package (tenant_id,package_id),
  CONSTRAINT fk_cart_package_cart FOREIGN KEY (tenant_id,cart_id)
    REFERENCES carts(tenant_id,id),
  CONSTRAINT fk_cart_package_package FOREIGN KEY (tenant_id,package_id)
    REFERENCES solar_packages(tenant_id,id),
  CONSTRAINT chk_cart_package_quantity CHECK (quantity > 0 AND quantity <= 10000),
  CONSTRAINT chk_cart_package_price CHECK (package_price_snapshot >= 0),
  CONSTRAINT chk_cart_package_tax CHECK (tax_rate_snapshot >= 0 AND tax_rate_snapshot <= 100)
);

CREATE TABLE order_package_lines (
  tenant_id BIGINT NOT NULL,
  order_id VARCHAR(36) NOT NULL,
  package_id BIGINT NOT NULL,
  package_version BIGINT NOT NULL,
  sku VARCHAR(80) NOT NULL,
  name VARCHAR(160) NOT NULL,
  brand VARCHAR(120) NOT NULL,
  system_type VARCHAR(16) NOT NULL,
  battery_included BOOLEAN NOT NULL,
  warranty_summary VARCHAR(1000) NOT NULL,
  technical_specifications VARCHAR(4000) NOT NULL,
  description VARCHAR(2000) NULL,
  system_capacity_kw DECIMAL(8,3) NOT NULL,
  quantity INT NOT NULL,
  unit_price DECIMAL(19,2) NOT NULL,
  tax_rate DECIMAL(5,2) NOT NULL,
  tax DECIMAL(19,2) NOT NULL,
  total DECIMAL(19,2) NOT NULL,
  PRIMARY KEY (tenant_id,order_id,package_id),
  KEY ix_order_package_id (tenant_id,package_id),
  CONSTRAINT fk_order_package_order FOREIGN KEY (tenant_id,order_id)
    REFERENCES orders(tenant_id,id),
  CONSTRAINT fk_order_package_catalogue FOREIGN KEY (tenant_id,package_id)
    REFERENCES solar_packages(tenant_id,id),
  CONSTRAINT chk_order_package_type CHECK (system_type IN ('ON_GRID','OFF_GRID','HYBRID')),
  CONSTRAINT chk_order_package_quantity CHECK (quantity > 0 AND quantity <= 10000),
  CONSTRAINT chk_order_package_price CHECK (unit_price >= 0 AND tax_rate >= 0 AND tax_rate <= 100 AND tax >= 0 AND total >= 0)
);

CREATE TABLE order_package_components (
  tenant_id BIGINT NOT NULL,
  order_id VARCHAR(36) NOT NULL,
  package_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  component_role VARCHAR(32) NOT NULL,
  product_sku_snapshot VARCHAR(80) NOT NULL,
  product_name_snapshot VARCHAR(160) NOT NULL,
  quantity_per_package INT NOT NULL,
  unit_price_snapshot DECIMAL(19,2) NOT NULL,
  tax_rate_snapshot DECIMAL(5,2) NOT NULL,
  rated_power_watts DECIMAL(10,2) NULL,
  max_pv_array_watts DECIMAL(10,2) NULL,
  battery_bus_voltage_v INT NULL,
  nominal_capacity_wh DECIMAL(12,2) NULL,
  datasheet_url VARCHAR(512) NULL,
  PRIMARY KEY (tenant_id,order_id,package_id,product_id),
  KEY ix_order_package_component_product (tenant_id,product_id),
  CONSTRAINT fk_order_package_component_line FOREIGN KEY (tenant_id,order_id,package_id)
    REFERENCES order_package_lines(tenant_id,order_id,package_id),
  CONSTRAINT fk_order_package_component_product FOREIGN KEY (tenant_id,product_id)
    REFERENCES products(tenant_id,id),
  CONSTRAINT chk_order_package_component_quantity CHECK (quantity_per_package > 0),
  CONSTRAINT chk_order_package_component_electrical CHECK (
    (rated_power_watts IS NULL OR rated_power_watts > 0) AND
    (max_pv_array_watts IS NULL OR max_pv_array_watts > 0) AND
    (battery_bus_voltage_v IS NULL OR battery_bus_voltage_v > 0) AND
    (nominal_capacity_wh IS NULL OR nominal_capacity_wh > 0) AND
    (datasheet_url IS NULL OR datasheet_url LIKE 'https://%')
  )
);
