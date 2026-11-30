ALTER TABLE solar_packages
  ADD COLUMN brand VARCHAR(120) NOT NULL DEFAULT 'Unspecified' AFTER name,
  ADD COLUMN system_type VARCHAR(16) NOT NULL DEFAULT 'ON_GRID' AFTER brand,
  ADD COLUMN battery_included BOOLEAN NOT NULL DEFAULT FALSE AFTER system_type,
  ADD COLUMN warranty_summary VARCHAR(1000) NOT NULL DEFAULT 'Warranty terms are model-specific; check the supplied manufacturer certificates.' AFTER battery_included,
  ADD COLUMN technical_specifications VARCHAR(4000) NOT NULL DEFAULT '' AFTER warranty_summary,
  ADD CONSTRAINT chk_solar_package_system_type CHECK (system_type IN ('ON_GRID','OFF_GRID','HYBRID')),
  ADD CONSTRAINT chk_solar_package_battery_topology CHECK (
    (system_type='ON_GRID' AND battery_included=FALSE) OR
    (system_type IN ('OFF_GRID','HYBRID') AND battery_included=TRUE)
  );

ALTER TABLE solar_package_items
  ADD COLUMN component_role VARCHAR(32) NOT NULL DEFAULT 'ACCESSORY' AFTER quantity,
  ADD CONSTRAINT chk_solar_package_component_role CHECK (component_role IN (
    'PANEL','ON_GRID_INVERTER','OFF_GRID_PCU','HYBRID_INVERTER','BATTERY','ACDB','DCDB',
    'DC_CABLE','AC_CABLE','MC4_CONNECTOR','EARTHING_KIT','LIGHTNING_ARRESTER',
    'MOUNTING_STRUCTURE','INSTALLATION_ACCESSORY','ACCESSORY'
  ));
