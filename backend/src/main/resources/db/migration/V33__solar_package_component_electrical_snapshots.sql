ALTER TABLE solar_package_items ADD COLUMN rated_power_watts DECIMAL(10,2) NULL;
ALTER TABLE solar_package_items ADD COLUMN max_pv_array_watts DECIMAL(10,2) NULL;
ALTER TABLE solar_package_items ADD COLUMN battery_bus_voltage_v SMALLINT NULL;
ALTER TABLE solar_package_items ADD COLUMN nominal_capacity_wh DECIMAL(12,2) NULL;
ALTER TABLE solar_package_items ADD COLUMN datasheet_url VARCHAR(512) NULL;

ALTER TABLE solar_package_items
  ADD CONSTRAINT chk_solar_package_item_electrical_values
  CHECK (
    (rated_power_watts IS NULL OR rated_power_watts > 0) AND
    (max_pv_array_watts IS NULL OR max_pv_array_watts > 0) AND
    (battery_bus_voltage_v IS NULL OR battery_bus_voltage_v > 0) AND
    (nominal_capacity_wh IS NULL OR nominal_capacity_wh > 0) AND
    (datasheet_url IS NULL OR datasheet_url LIKE 'https://%')
  );
