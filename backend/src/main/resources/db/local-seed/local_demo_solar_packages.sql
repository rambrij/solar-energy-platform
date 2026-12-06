-- Local-profile demo catalogue only. Packages remain owned by the selected Saumya vendor tenant.
-- All rows use stable IDs/SKUs and repeatable upserts; this script never seeds other tenants.
-- Prices and the configured tax rate are illustrative demo data, not a supplier quotation or tax ruling.
START TRANSACTION;

CREATE TEMPORARY TABLE demo_solar_check (valid BOOLEAN NOT NULL CHECK(valid=TRUE));
CREATE TEMPORARY TABLE demo_solar_products (
  id BIGINT PRIMARY KEY, tenant_id BIGINT NOT NULL, sku VARCHAR(80) NOT NULL, barcode VARCHAR(80) NOT NULL,
  name VARCHAR(160) NOT NULL, brand VARCHAR(120) NOT NULL, price DECIMAL(19,2) NOT NULL,
  tax_rate DECIMAL(5,2) NOT NULL, published BOOLEAN NOT NULL, category_id BIGINT NOT NULL
);
INSERT INTO demo_solar_products VALUES
(951001,910001,'SOL-TATA-PANEL-550','SLR951001','Tata Power Solar 550Wp N-Type TOPCon Solar Module','Tata Power Solar',8800,5,TRUE,910201),
(951002,910001,'SOL-ADANI-PANEL-620','SLR951002','Adani Solar 620Wp N-Type TOPCon Solar Module','Adani Solar',10300,5,TRUE,910201),
(951003,910001,'SOL-WAAREE-PANEL-550','SLR951003','Waaree 550Wp 144-Cell Dual-Glass Mono PERC Bifacial Solar Module','Waaree',8900,5,TRUE,910201),
(951004,910001,'SOL-LIVGUARD-PANEL-550','SLR951004','Livguard Solar 550Wp Mono-PERC Halfcut Solar Module','Livguard Solar',8800,5,TRUE,910201),
(951005,910001,'SOL-MICROTEK-PANEL-550','SLR951005','Microtek Solar 550Wp PV Module (illustrative; exact model to be confirmed)','Microtek Solar',8800,5,TRUE,910201),
(951101,910001,'SOL-GROWATT-MIN-3000-01','SLR951101','Growatt MIN 3000TL-X 3kW On-Grid String Inverter','Growatt',45000,18,TRUE,910202),
(951102,910001,'SOL-GROWATT-MIN-5000-01','SLR951102','Growatt MIN 5000TL-X 5kW On-Grid String Inverter','Growatt',65000,18,TRUE,910202),
(951103,910001,'SOL-GROWATT-SPF-3000-01','SLR951103','Growatt SPF 3000 ES 3kW Off-Grid Inverter (48V battery bus)','Growatt',65000,18,TRUE,910202),
(951104,910001,'SOL-GROWATT-SPF-5000-01','SLR951104','Growatt SPF 5000 ES 5kW Off-Grid Inverter (48V battery bus)','Growatt',97000,18,TRUE,910202),
(951105,910001,'SOL-GROWATT-SPH-3000-01','SLR951105','Growatt SPH 3000TL BL-UP 3kW Hybrid Inverter (48V battery bus)','Growatt',95000,18,TRUE,910202),
(951106,910001,'SOL-GROWATT-SPH-5000-01','SLR951106','Growatt SPH 5000TL BL-UP 5kW Hybrid Inverter (48V battery bus)','Growatt',145000,18,TRUE,910202),
(951201,910001,'SOL-GROWATT-AXE-LV-5KWH-01','SLR951201','Growatt AXE LV 5.0L 48V LiFePO4 Battery Module (5kWh)','Growatt',48000,18,TRUE,910208),
(951107,910001,'SOL-GROWATT-MIN-3000-02','SLR951107','Growatt MIN 3000TL-X 3kW On-Grid String Inverter','Growatt',45000,18,TRUE,910202),
(951108,910001,'SOL-GROWATT-MIN-5000-02','SLR951108','Growatt MIN 5000TL-X 5kW On-Grid String Inverter','Growatt',65000,18,TRUE,910202),
(951109,910001,'SOL-GROWATT-SPF-3000-02','SLR951109','Growatt SPF 3000 ES 3kW Off-Grid Inverter (48V battery bus)','Growatt',65000,18,TRUE,910202),
(951110,910001,'SOL-GROWATT-SPF-5000-02','SLR951110','Growatt SPF 5000 ES 5kW Off-Grid Inverter (48V battery bus)','Growatt',97000,18,TRUE,910202),
(951111,910001,'SOL-GROWATT-SPH-3000-02','SLR951111','Growatt SPH 3000TL BL-UP 3kW Hybrid Inverter (48V battery bus)','Growatt',95000,18,TRUE,910202),
(951112,910001,'SOL-GROWATT-SPH-5000-02','SLR951112','Growatt SPH 5000TL BL-UP 5kW Hybrid Inverter (48V battery bus)','Growatt',145000,18,TRUE,910202),
(951202,910001,'SOL-GROWATT-AXE-LV-5KWH-02','SLR951202','Growatt AXE LV 5.0L 48V LiFePO4 Battery Module (5kWh)','Growatt',48000,18,TRUE,910208),
(951113,910001,'SOL-GROWATT-MIN-3000-03','SLR951113','Growatt MIN 3000TL-X 3kW On-Grid String Inverter','Growatt',45000,18,TRUE,910202),
(951114,910001,'SOL-GROWATT-MIN-5000-03','SLR951114','Growatt MIN 5000TL-X 5kW On-Grid String Inverter','Growatt',65000,18,TRUE,910202),
(951115,910001,'SOL-GROWATT-SPF-3000-03','SLR951115','Growatt SPF 3000 ES 3kW Off-Grid Inverter (48V battery bus)','Growatt',65000,18,TRUE,910202),
(951116,910001,'SOL-GROWATT-SPF-5000-03','SLR951116','Growatt SPF 5000 ES 5kW Off-Grid Inverter (48V battery bus)','Growatt',97000,18,TRUE,910202),
(951117,910001,'SOL-GROWATT-SPH-3000-03','SLR951117','Growatt SPH 3000TL BL-UP 3kW Hybrid Inverter (48V battery bus)','Growatt',95000,18,TRUE,910202),
(951118,910001,'SOL-GROWATT-SPH-5000-03','SLR951118','Growatt SPH 5000TL BL-UP 5kW Hybrid Inverter (48V battery bus)','Growatt',145000,18,TRUE,910202),
(951203,910001,'SOL-GROWATT-AXE-LV-5KWH-03','SLR951203','Growatt AXE LV 5.0L 48V LiFePO4 Battery Module (5kWh)','Growatt',48000,18,TRUE,910208),
(951119,910001,'SOL-GROWATT-MIN-3000-04','SLR951119','Growatt MIN 3000TL-X 3kW On-Grid String Inverter','Growatt',45000,18,TRUE,910202),
(951120,910001,'SOL-GROWATT-MIN-5000-04','SLR951120','Growatt MIN 5000TL-X 5kW On-Grid String Inverter','Growatt',65000,18,TRUE,910202),
(951121,910001,'SOL-GROWATT-SPF-3000-04','SLR951121','Growatt SPF 3000 ES 3kW Off-Grid Inverter (48V battery bus)','Growatt',65000,18,TRUE,910202),
(951122,910001,'SOL-GROWATT-SPF-5000-04','SLR951122','Growatt SPF 5000 ES 5kW Off-Grid Inverter (48V battery bus)','Growatt',97000,18,TRUE,910202),
(951123,910001,'SOL-GROWATT-SPH-3000-04','SLR951123','Growatt SPH 3000TL BL-UP 3kW Hybrid Inverter (48V battery bus)','Growatt',95000,18,TRUE,910202),
(951124,910001,'SOL-GROWATT-SPH-5000-04','SLR951124','Growatt SPH 5000TL BL-UP 5kW Hybrid Inverter (48V battery bus)','Growatt',145000,18,TRUE,910202),
(951204,910001,'SOL-GROWATT-AXE-LV-5KWH-04','SLR951204','Growatt AXE LV 5.0L 48V LiFePO4 Battery Module (5kWh)','Growatt',48000,18,TRUE,910208),
(951125,910001,'SOL-GROWATT-MIN-3000-05','SLR951125','Growatt MIN 3000TL-X 3kW On-Grid String Inverter','Growatt',45000,18,TRUE,910202),
(951126,910001,'SOL-GROWATT-MIN-5000-05','SLR951126','Growatt MIN 5000TL-X 5kW On-Grid String Inverter','Growatt',65000,18,TRUE,910202),
(951127,910001,'SOL-GROWATT-SPF-3000-05','SLR951127','Growatt SPF 3000 ES 3kW Off-Grid Inverter (48V battery bus)','Growatt',65000,18,TRUE,910202),
(951128,910001,'SOL-GROWATT-SPF-5000-05','SLR951128','Growatt SPF 5000 ES 5kW Off-Grid Inverter (48V battery bus)','Growatt',97000,18,TRUE,910202),
(951129,910001,'SOL-GROWATT-SPH-3000-05','SLR951129','Growatt SPH 3000TL BL-UP 3kW Hybrid Inverter (48V battery bus)','Growatt',95000,18,TRUE,910202),
(951130,910001,'SOL-GROWATT-SPH-5000-05','SLR951130','Growatt SPH 5000TL BL-UP 5kW Hybrid Inverter (48V battery bus)','Growatt',145000,18,TRUE,910202),
(951205,910001,'SOL-GROWATT-AXE-LV-5KWH-05','SLR951205','Growatt AXE LV 5.0L 48V LiFePO4 Battery Module (5kWh)','Growatt',48000,18,TRUE,910208),
(951301,910001,'SOL-AC-CABLE-6SQMM','SLR951301','6mm² AC Copper Cable Roll, 100m, Solar Installation Rated','Generic',6200,18,TRUE,910205),
(951302,910001,'SOL-LIGHTNING-SPD-KIT','SLR951302','Type-II AC/DC Lightning Arrester and Surge Protection Kit','Generic',4200,18,TRUE,910206),
(951303,910001,'SOL-INSTALL-ACCESSORY-KIT','SLR951303','Solar Installation Accessories Kit: Lugs, Glands, Labels and Fasteners','Generic',6500,18,TRUE,910206),
(951304,910001,'SOL-ACDB-1PH-5KW','SLR951304','Single-Phase ACDB up to 5kW with MCB and Type-II SPD','Generic',5800,18,TRUE,910204);

CREATE TEMPORARY TABLE demo_solar_categories (
  id BIGINT PRIMARY KEY, tenant_id BIGINT NOT NULL, name VARCHAR(120) NOT NULL, slug VARCHAR(100) NOT NULL
);
INSERT INTO demo_solar_categories VALUES (910208,910001,'Solar Batteries & Storage','solar-batteries-storage');
INSERT INTO demo_solar_check
SELECT NOT EXISTS(SELECT 1 FROM demo_solar_categories d JOIN catalog_categories c
  ON c.id=d.id OR (c.tenant_id=d.tenant_id AND c.slug=d.slug)
  WHERE c.id<>d.id OR c.tenant_id<>d.tenant_id OR c.slug<>d.slug);
INSERT INTO catalog_categories(id,tenant_id,name,slug)
SELECT d.id,d.tenant_id,d.name,d.slug FROM demo_solar_categories d
WHERE NOT EXISTS(SELECT 1 FROM catalog_categories c WHERE c.id=d.id);

-- Fail closed if a demo identifier would collide with another tenant or a different SKU/barcode.
INSERT INTO demo_solar_check
SELECT NOT EXISTS(SELECT 1 FROM demo_solar_products d JOIN products p
  ON p.id=d.id OR (p.tenant_id=d.tenant_id AND (p.sku=d.sku OR p.barcode=d.barcode))
  WHERE p.tenant_id<>d.tenant_id
    OR (p.id=d.id AND NOT (p.sku<=>d.sku AND p.barcode<=>d.barcode))
    OR (p.id<>d.id AND (p.sku=d.sku OR p.barcode=d.barcode)));

INSERT INTO products(id,tenant_id,sku,barcode,name,brand,price,tax_rate,published)
SELECT d.id,d.tenant_id,d.sku,d.barcode,d.name,d.brand,d.price,d.tax_rate,d.published
FROM demo_solar_products d WHERE NOT EXISTS(SELECT 1 FROM products p WHERE p.id=d.id);
UPDATE products p JOIN demo_solar_products d ON p.id=d.id AND p.tenant_id=d.tenant_id
SET p.sku=d.sku,p.barcode=d.barcode,p.name=d.name,p.brand=d.brand,p.price=d.price,
    p.tax_rate=d.tax_rate,p.published=d.published,p.version=p.version+1
WHERE NOT (p.sku<=>d.sku AND p.barcode<=>d.barcode AND p.name<=>d.name AND p.brand<=>d.brand
       AND p.price<=>d.price AND p.tax_rate<=>d.tax_rate AND p.published<=>d.published);

UPDATE product_categories pc JOIN demo_solar_products d
 ON pc.tenant_id=d.tenant_id AND pc.product_id=d.id
SET pc.category_id=d.category_id WHERE pc.category_id<>d.category_id;
INSERT INTO product_categories(tenant_id,product_id,category_id)
SELECT d.tenant_id,d.id,d.category_id FROM demo_solar_products d
WHERE NOT EXISTS(SELECT 1 FROM product_categories pc WHERE pc.tenant_id=d.tenant_id AND pc.product_id=d.id);

-- Add stock through the same auditable receipt ledger used by the current local catalogue.
INSERT INTO inventory(tenant_id,branch_id,product_id,quantity,reserved)
SELECT d.tenant_id,d.tenant_id,d.id,0,0 FROM demo_solar_products d
WHERE NOT EXISTS(SELECT 1 FROM inventory i WHERE i.tenant_id=d.tenant_id AND i.branch_id=d.tenant_id AND i.product_id=d.id);
CREATE TEMPORARY TABLE demo_solar_receipts (
  tenant_id BIGINT NOT NULL, branch_id BIGINT NOT NULL, product_id BIGINT NOT NULL,
  quantity INT NOT NULL, available_after INT NOT NULL, command_key VARCHAR(80) NOT NULL,
  PRIMARY KEY(tenant_id,branch_id,product_id)
);
INSERT INTO demo_solar_receipts
SELECT i.tenant_id,i.branch_id,i.product_id,100-(i.quantity-i.reserved),100,
       CONCAT('local-demo-solar-package-v1-',i.product_id)
FROM inventory i JOIN demo_solar_products d ON d.tenant_id=i.tenant_id AND d.id=i.product_id
WHERE i.quantity-i.reserved<100 AND NOT EXISTS(SELECT 1 FROM inventory_receipts r
  WHERE r.tenant_id=i.tenant_id AND r.branch_id=i.branch_id
    AND r.command_key=CONCAT('local-demo-solar-package-v1-',i.product_id));
UPDATE inventory i JOIN demo_solar_receipts r
 ON r.tenant_id=i.tenant_id AND r.branch_id=i.branch_id AND r.product_id=i.product_id
SET i.quantity=i.quantity+r.quantity;
INSERT INTO inventory_receipts(id,tenant_id,branch_id,product_id,quantity,actor,reason,command_key,available_after,created_at)
SELECT UUID(),tenant_id,branch_id,product_id,quantity,'local-demo-seed',
 'Opening stock for local demo solar package components',command_key,available_after,CURRENT_TIMESTAMP
FROM demo_solar_receipts;
INSERT INTO catalog_stock(tenant_id,branch_id,product_id,available)
SELECT i.tenant_id,i.branch_id,i.product_id,i.quantity-i.reserved FROM inventory i
JOIN demo_solar_products d ON d.tenant_id=i.tenant_id AND d.id=i.product_id
WHERE NOT EXISTS(SELECT 1 FROM catalog_stock s WHERE s.tenant_id=i.tenant_id AND s.branch_id=i.branch_id AND s.product_id=i.product_id);
UPDATE catalog_stock s JOIN inventory i ON s.tenant_id=i.tenant_id AND s.branch_id=i.branch_id AND s.product_id=i.product_id
JOIN demo_solar_products d ON d.tenant_id=i.tenant_id AND d.id=i.product_id
SET s.available=i.quantity-i.reserved;

CREATE TEMPORARY TABLE demo_solar_packages (
  id BIGINT PRIMARY KEY, tenant_id BIGINT NOT NULL, sku VARCHAR(80) NOT NULL, name VARCHAR(160) NOT NULL,
  brand VARCHAR(120) NOT NULL, system_type VARCHAR(16) NOT NULL, battery_included BOOLEAN NOT NULL,
  warranty_summary VARCHAR(1000) NOT NULL, technical_specifications VARCHAR(4000) NOT NULL,
  description VARCHAR(2000) NOT NULL, system_capacity_kw DECIMAL(8,3) NOT NULL,
  package_price DECIMAL(19,2) NOT NULL, tax_rate DECIMAL(5,2) NOT NULL, published BOOLEAN NOT NULL
);
INSERT INTO demo_solar_packages VALUES
(961001,910001,'SOL-TATA-3KW-ON','Tata Power Solar 3 kW ON-GRID Solar Package','Tata Power Solar','ON_GRID',FALSE,'Tata Power Solar module performance coverage is subject to the exact panel series warranty card. System-level, inverter, battery, balance-of-system and workmanship coverage are separate; the vendor must attach the current model- and serial-specific certificates.','PV array: 6 × 550Wp = 3300Wp DC using Tata Power Solar N-type TOPCon modules. AC conversion: 3kW single-phase on grid inverter/PCU. No battery bank; grid-connected string inverter. Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 3kW on grid inverter equipment, protection, wiring and mounting accessories. No battery is included. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',3,198500,5,TRUE),
(961002,910001,'SOL-TATA-3KW-OFF','Tata Power Solar 3 kW OFF-GRID Solar Package','Tata Power Solar','OFF_GRID',TRUE,'Tata Power Solar module performance coverage is subject to the exact panel series warranty card. System-level, inverter, battery, balance-of-system and workmanship coverage are separate; the vendor must attach the current model- and serial-specific certificates.','PV array: 6 × 550Wp = 3300Wp DC using Tata Power Solar N-type TOPCon modules. AC conversion: 3kW single-phase off grid inverter/PCU. 2 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (10kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 3kW off grid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 10kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',3,305000,5,TRUE),
(961003,910001,'SOL-TATA-3KW-HYB','Tata Power Solar 3 kW HYBRID Solar Package','Tata Power Solar','HYBRID',TRUE,'Tata Power Solar module performance coverage is subject to the exact panel series warranty card. System-level, inverter, battery, balance-of-system and workmanship coverage are separate; the vendor must attach the current model- and serial-specific certificates.','PV array: 6 × 550Wp = 3300Wp DC using Tata Power Solar N-type TOPCon modules. AC conversion: 3kW single-phase hybrid inverter/PCU. 2 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (10kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 3kW hybrid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 10kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',3,458000,5,TRUE),
(961004,910001,'SOL-TATA-5KW-ON','Tata Power Solar 5 kW ON-GRID Solar Package','Tata Power Solar','ON_GRID',FALSE,'Tata Power Solar module performance coverage is subject to the exact panel series warranty card. System-level, inverter, battery, balance-of-system and workmanship coverage are separate; the vendor must attach the current model- and serial-specific certificates.','PV array: 9 × 550Wp = 4950Wp DC using Tata Power Solar N-type TOPCon modules. AC conversion: 5kW single-phase on grid inverter/PCU. No battery bank; grid-connected string inverter. Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 5kW on grid inverter equipment, protection, wiring and mounting accessories. No battery is included. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',5,720000,5,TRUE),
(961005,910001,'SOL-TATA-5KW-OFF','Tata Power Solar 5 kW OFF-GRID Solar Package','Tata Power Solar','OFF_GRID',TRUE,'Tata Power Solar module performance coverage is subject to the exact panel series warranty card. System-level, inverter, battery, balance-of-system and workmanship coverage are separate; the vendor must attach the current model- and serial-specific certificates.','PV array: 9 × 550Wp = 4950Wp DC using Tata Power Solar N-type TOPCon modules. AC conversion: 5kW single-phase off grid inverter/PCU. 3 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (15kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 5kW off grid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 15kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',5,495000,5,TRUE),
(961006,910001,'SOL-TATA-5KW-HYB','Tata Power Solar 5 kW HYBRID Solar Package','Tata Power Solar','HYBRID',TRUE,'Tata Power Solar module performance coverage is subject to the exact panel series warranty card. System-level, inverter, battery, balance-of-system and workmanship coverage are separate; the vendor must attach the current model- and serial-specific certificates.','PV array: 9 × 550Wp = 4950Wp DC using Tata Power Solar N-type TOPCon modules. AC conversion: 5kW single-phase hybrid inverter/PCU. 3 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (15kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 5kW hybrid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 15kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',5,765000,5,TRUE),
(961007,910001,'SOL-ADANI-3KW-ON','Adani Solar 3 kW ON-GRID Solar Package','Adani Solar','ON_GRID',FALSE,'Eligible Adani TOPCon module series may carry long-term output warranties; product warranty duration is series-specific. Inverter, battery, balance-of-system and workmanship coverages are separate and must be evidenced by the exact model warranty cards.','PV array: 5 × 620Wp = 3100Wp DC using Adani Solar N-type TOPCon modules. AC conversion: 3kW single-phase on grid inverter/PCU. No battery bank; grid-connected string inverter. Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 3kW on grid inverter equipment, protection, wiring and mounting accessories. No battery is included. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',3,193500,5,TRUE),
(961008,910001,'SOL-ADANI-3KW-OFF','Adani Solar 3 kW OFF-GRID Solar Package','Adani Solar','OFF_GRID',TRUE,'Eligible Adani TOPCon module series may carry long-term output warranties; product warranty duration is series-specific. Inverter, battery, balance-of-system and workmanship coverages are separate and must be evidenced by the exact model warranty cards.','PV array: 5 × 620Wp = 3100Wp DC using Adani Solar N-type TOPCon modules. AC conversion: 3kW single-phase off grid inverter/PCU. 2 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (10kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 3kW off grid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 10kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',3,298000,5,TRUE),
(961009,910001,'SOL-ADANI-3KW-HYB','Adani Solar 3 kW HYBRID Solar Package','Adani Solar','HYBRID',TRUE,'Eligible Adani TOPCon module series may carry long-term output warranties; product warranty duration is series-specific. Inverter, battery, balance-of-system and workmanship coverages are separate and must be evidenced by the exact model warranty cards.','PV array: 5 × 620Wp = 3100Wp DC using Adani Solar N-type TOPCon modules. AC conversion: 3kW single-phase hybrid inverter/PCU. 2 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (10kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 3kW hybrid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 10kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',3,447000,5,TRUE),
(961010,910001,'SOL-ADANI-5KW-ON','Adani Solar 5 kW ON-GRID Solar Package','Adani Solar','ON_GRID',FALSE,'Eligible Adani TOPCon module series may carry long-term output warranties; product warranty duration is series-specific. Inverter, battery, balance-of-system and workmanship coverages are separate and must be evidenced by the exact model warranty cards.','PV array: 8 × 620Wp = 4960Wp DC using Adani Solar N-type TOPCon modules. AC conversion: 5kW single-phase on grid inverter/PCU. No battery bank; grid-connected string inverter. Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 5kW on grid inverter equipment, protection, wiring and mounting accessories. No battery is included. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',5,705000,5,TRUE),
(961011,910001,'SOL-ADANI-5KW-OFF','Adani Solar 5 kW OFF-GRID Solar Package','Adani Solar','OFF_GRID',TRUE,'Eligible Adani TOPCon module series may carry long-term output warranties; product warranty duration is series-specific. Inverter, battery, balance-of-system and workmanship coverages are separate and must be evidenced by the exact model warranty cards.','PV array: 8 × 620Wp = 4960Wp DC using Adani Solar N-type TOPCon modules. AC conversion: 5kW single-phase off grid inverter/PCU. 3 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (15kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 5kW off grid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 15kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',5,485000,5,TRUE),
(961012,910001,'SOL-ADANI-5KW-HYB','Adani Solar 5 kW HYBRID Solar Package','Adani Solar','HYBRID',TRUE,'Eligible Adani TOPCon module series may carry long-term output warranties; product warranty duration is series-specific. Inverter, battery, balance-of-system and workmanship coverages are separate and must be evidenced by the exact model warranty cards.','PV array: 8 × 620Wp = 4960Wp DC using Adani Solar N-type TOPCon modules. AC conversion: 5kW single-phase hybrid inverter/PCU. 3 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (15kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 5kW hybrid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 15kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',5,748000,5,TRUE),
(961013,910001,'SOL-WAAREE-3KW-ON','Waaree 3 kW ON-GRID Solar Package','Waaree','ON_GRID',FALSE,'Waaree 550Wp Mono-PERC module listing states a 12-year product warranty and 27-year power-output warranty; Growatt inverter and AXE LV battery warranties are separate and model-specific. Confirm the exact serial-linked warranty cards before supply.','PV array: 6 × 550Wp = 3300Wp DC using Waaree Mono-PERC bifacial modules. AC conversion: 3kW single-phase on grid inverter/PCU. No battery bank; grid-connected string inverter. Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 3kW on grid inverter equipment, protection, wiring and mounting accessories. No battery is included. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',3,189500,5,TRUE),
(961014,910001,'SOL-WAAREE-3KW-OFF','Waaree 3 kW OFF-GRID Solar Package','Waaree','OFF_GRID',TRUE,'Waaree 550Wp Mono-PERC module listing states a 12-year product warranty and 27-year power-output warranty; Growatt inverter and AXE LV battery warranties are separate and model-specific. Confirm the exact serial-linked warranty cards before supply.','PV array: 6 × 550Wp = 3300Wp DC using Waaree Mono-PERC bifacial modules. AC conversion: 3kW single-phase off grid inverter/PCU. 2 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (10kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 3kW off grid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 10kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',3,292000,5,TRUE),
(961015,910001,'SOL-WAAREE-3KW-HYB','Waaree 3 kW HYBRID Solar Package','Waaree','HYBRID',TRUE,'Waaree 550Wp Mono-PERC module listing states a 12-year product warranty and 27-year power-output warranty; Growatt inverter and AXE LV battery warranties are separate and model-specific. Confirm the exact serial-linked warranty cards before supply.','PV array: 6 × 550Wp = 3300Wp DC using Waaree Mono-PERC bifacial modules. AC conversion: 3kW single-phase hybrid inverter/PCU. 2 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (10kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 3kW hybrid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 10kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',3,438000,5,TRUE),
(961016,910001,'SOL-WAAREE-5KW-ON','Waaree 5 kW ON-GRID Solar Package','Waaree','ON_GRID',FALSE,'Waaree 550Wp Mono-PERC module listing states a 12-year product warranty and 27-year power-output warranty; Growatt inverter and AXE LV battery warranties are separate and model-specific. Confirm the exact serial-linked warranty cards before supply.','PV array: 9 × 550Wp = 4950Wp DC using Waaree Mono-PERC bifacial modules. AC conversion: 5kW single-phase on grid inverter/PCU. No battery bank; grid-connected string inverter. Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 5kW on grid inverter equipment, protection, wiring and mounting accessories. No battery is included. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',5,690000,5,TRUE),
(961017,910001,'SOL-WAAREE-5KW-OFF','Waaree 5 kW OFF-GRID Solar Package','Waaree','OFF_GRID',TRUE,'Waaree 550Wp Mono-PERC module listing states a 12-year product warranty and 27-year power-output warranty; Growatt inverter and AXE LV battery warranties are separate and model-specific. Confirm the exact serial-linked warranty cards before supply.','PV array: 9 × 550Wp = 4950Wp DC using Waaree Mono-PERC bifacial modules. AC conversion: 5kW single-phase off grid inverter/PCU. 3 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (15kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 5kW off grid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 15kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',5,478000,5,TRUE),
(961018,910001,'SOL-WAAREE-5KW-HYB','Waaree 5 kW HYBRID Solar Package','Waaree','HYBRID',TRUE,'Waaree 550Wp Mono-PERC module listing states a 12-year product warranty and 27-year power-output warranty; Growatt inverter and AXE LV battery warranties are separate and model-specific. Confirm the exact serial-linked warranty cards before supply.','PV array: 9 × 550Wp = 4950Wp DC using Waaree Mono-PERC bifacial modules. AC conversion: 5kW single-phase hybrid inverter/PCU. 3 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (15kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 5kW hybrid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 15kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',5,735000,5,TRUE),
(961019,910001,'SOL-LIVGUARD-3KW-ON','Livguard Solar 3 kW ON-GRID Solar Package','Livguard Solar','ON_GRID',FALSE,'Livguard panel warranty is model-specific; Growatt inverter and AXE LV battery warranties are separate. Supply must include the exact serial-linked OEM warranty cards and the vendor''s separate installation/workmanship terms; no combined warranty is implied.','PV array: 6 × 550Wp = 3300Wp DC using Livguard Solar Mono-PERC halfcut modules. AC conversion: 3kW single-phase on grid inverter/PCU. No battery bank; grid-connected string inverter. Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 3kW on grid inverter equipment, protection, wiring and mounting accessories. No battery is included. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',3,186000,5,TRUE),
(961020,910001,'SOL-LIVGUARD-3KW-OFF','Livguard Solar 3 kW OFF-GRID Solar Package','Livguard Solar','OFF_GRID',TRUE,'Livguard panel warranty is model-specific; Growatt inverter and AXE LV battery warranties are separate. Supply must include the exact serial-linked OEM warranty cards and the vendor''s separate installation/workmanship terms; no combined warranty is implied.','PV array: 6 × 550Wp = 3300Wp DC using Livguard Solar Mono-PERC halfcut modules. AC conversion: 3kW single-phase off grid inverter/PCU. 2 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (10kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 3kW off grid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 10kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',3,286000,5,TRUE),
(961021,910001,'SOL-LIVGUARD-3KW-HYB','Livguard Solar 3 kW HYBRID Solar Package','Livguard Solar','HYBRID',TRUE,'Livguard panel warranty is model-specific; Growatt inverter and AXE LV battery warranties are separate. Supply must include the exact serial-linked OEM warranty cards and the vendor''s separate installation/workmanship terms; no combined warranty is implied.','PV array: 6 × 550Wp = 3300Wp DC using Livguard Solar Mono-PERC halfcut modules. AC conversion: 3kW single-phase hybrid inverter/PCU. 2 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (10kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 3kW hybrid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 10kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',3,428000,5,TRUE),
(961022,910001,'SOL-LIVGUARD-5KW-ON','Livguard Solar 5 kW ON-GRID Solar Package','Livguard Solar','ON_GRID',FALSE,'Livguard panel warranty is model-specific; Growatt inverter and AXE LV battery warranties are separate. Supply must include the exact serial-linked OEM warranty cards and the vendor''s separate installation/workmanship terms; no combined warranty is implied.','PV array: 9 × 550Wp = 4950Wp DC using Livguard Solar Mono-PERC halfcut modules. AC conversion: 5kW single-phase on grid inverter/PCU. No battery bank; grid-connected string inverter. Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 5kW on grid inverter equipment, protection, wiring and mounting accessories. No battery is included. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',5,676000,5,TRUE),
(961023,910001,'SOL-LIVGUARD-5KW-OFF','Livguard Solar 5 kW OFF-GRID Solar Package','Livguard Solar','OFF_GRID',TRUE,'Livguard panel warranty is model-specific; Growatt inverter and AXE LV battery warranties are separate. Supply must include the exact serial-linked OEM warranty cards and the vendor''s separate installation/workmanship terms; no combined warranty is implied.','PV array: 9 × 550Wp = 4950Wp DC using Livguard Solar Mono-PERC halfcut modules. AC conversion: 5kW single-phase off grid inverter/PCU. 3 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (15kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 5kW off grid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 15kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',5,468000,5,TRUE),
(961024,910001,'SOL-LIVGUARD-5KW-HYB','Livguard Solar 5 kW HYBRID Solar Package','Livguard Solar','HYBRID',TRUE,'Livguard panel warranty is model-specific; Growatt inverter and AXE LV battery warranties are separate. Supply must include the exact serial-linked OEM warranty cards and the vendor''s separate installation/workmanship terms; no combined warranty is implied.','PV array: 9 × 550Wp = 4950Wp DC using Livguard Solar Mono-PERC halfcut modules. AC conversion: 5kW single-phase hybrid inverter/PCU. 3 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (15kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 5kW hybrid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 15kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',5,720000,5,TRUE),
(961025,910001,'SOL-MICROTEK-3KW-ON','Microtek Solar 3 kW ON-GRID Solar Package','Microtek Solar','ON_GRID',FALSE,'Microtek 550Wp panel entry is illustrative and its exact model warranty must be confirmed before quotation. Growatt inverter and AXE LV battery warranties are separate; attach exact serial-linked OEM warranty cards and vendor installation/workmanship terms.','PV array: 6 × 550Wp = 3300Wp DC using Microtek Solar 550Wp PV modules (illustrative; verify the exact model and datasheet before quotation). AC conversion: 3kW single-phase on grid inverter/PCU. No battery bank; grid-connected string inverter. Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 3kW on grid inverter equipment, protection, wiring and mounting accessories. No battery is included. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',3,188000,5,TRUE),
(961026,910001,'SOL-MICROTEK-3KW-OFF','Microtek Solar 3 kW OFF-GRID Solar Package','Microtek Solar','OFF_GRID',TRUE,'Microtek 550Wp panel entry is illustrative and its exact model warranty must be confirmed before quotation. Growatt inverter and AXE LV battery warranties are separate; attach exact serial-linked OEM warranty cards and vendor installation/workmanship terms.','PV array: 6 × 550Wp = 3300Wp DC using Microtek Solar 550Wp PV modules (illustrative; verify the exact model and datasheet before quotation). AC conversion: 3kW single-phase off grid inverter/PCU. 2 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (10kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 3kW off grid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 10kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',3,289000,5,TRUE),
(961027,910001,'SOL-MICROTEK-3KW-HYB','Microtek Solar 3 kW HYBRID Solar Package','Microtek Solar','HYBRID',TRUE,'Microtek 550Wp panel entry is illustrative and its exact model warranty must be confirmed before quotation. Growatt inverter and AXE LV battery warranties are separate; attach exact serial-linked OEM warranty cards and vendor installation/workmanship terms.','PV array: 6 × 550Wp = 3300Wp DC using Microtek Solar 550Wp PV modules (illustrative; verify the exact model and datasheet before quotation). AC conversion: 3kW single-phase hybrid inverter/PCU. 2 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (10kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 3kW hybrid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 10kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',3,432000,5,TRUE),
(961028,910001,'SOL-MICROTEK-5KW-ON','Microtek Solar 5 kW ON-GRID Solar Package','Microtek Solar','ON_GRID',FALSE,'Microtek 550Wp panel entry is illustrative and its exact model warranty must be confirmed before quotation. Growatt inverter and AXE LV battery warranties are separate; attach exact serial-linked OEM warranty cards and vendor installation/workmanship terms.','PV array: 9 × 550Wp = 4950Wp DC using Microtek Solar 550Wp PV modules (illustrative; verify the exact model and datasheet before quotation). AC conversion: 5kW single-phase on grid inverter/PCU. No battery bank; grid-connected string inverter. Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 5kW on grid inverter equipment, protection, wiring and mounting accessories. No battery is included. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',5,681000,5,TRUE),
(961029,910001,'SOL-MICROTEK-5KW-OFF','Microtek Solar 5 kW OFF-GRID Solar Package','Microtek Solar','OFF_GRID',TRUE,'Microtek 550Wp panel entry is illustrative and its exact model warranty must be confirmed before quotation. Growatt inverter and AXE LV battery warranties are separate; attach exact serial-linked OEM warranty cards and vendor installation/workmanship terms.','PV array: 9 × 550Wp = 4950Wp DC using Microtek Solar 550Wp PV modules (illustrative; verify the exact model and datasheet before quotation). AC conversion: 5kW single-phase off grid inverter/PCU. 3 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (15kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 5kW off grid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 15kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',5,472000,5,TRUE),
(961030,910001,'SOL-MICROTEK-5KW-HYB','Microtek Solar 5 kW HYBRID Solar Package','Microtek Solar','HYBRID',TRUE,'Microtek 550Wp panel entry is illustrative and its exact model warranty must be confirmed before quotation. Growatt inverter and AXE LV battery warranties are separate; attach exact serial-linked OEM warranty cards and vendor installation/workmanship terms.','PV array: 9 × 550Wp = 4950Wp DC using Microtek Solar 550Wp PV modules (illustrative; verify the exact model and datasheet before quotation). AC conversion: 5kW single-phase hybrid inverter/PCU. 3 × Growatt AXE LV 5.0L 48V LiFePO4 battery modules (15kWh nominal storage; confirm exact inverter/battery compatibility and BMS configuration). Protection and balance of system: single-phase ACDB with MCB and Type-II SPD; 2-string DCDB; 6mm² solar DC cable and 6mm² AC copper cable; MC4-compatible connectors; earthing kit; Type-II lightning/surge protection; fixed rooftop mounting structure; installation lugs, glands, labels and fasteners. Confirm string voltage, MPPT window, conductor run lengths, earthing resistance, roof structure and local utility requirements during site survey.','Indicative local-demo package price before tax. Includes listed PV modules, 5kW hybrid inverter equipment, protection, wiring and mounting accessories. Includes a nominal 15kWh 48V LiFePO4 battery bank. Installation consumables are included; civil/roof repairs, extended cable runs, utility approvals and net-metering charges are excluded unless itemized in the final vendor quotation. Final design must be checked against site load, panel layout and the exact equipment datasheets.',5,728000,5,TRUE);

INSERT INTO demo_solar_check
SELECT NOT EXISTS(SELECT 1 FROM demo_solar_packages d JOIN solar_packages p
 ON p.id=d.id OR (p.tenant_id=d.tenant_id AND p.sku=d.sku)
 WHERE p.tenant_id<>d.tenant_id OR (p.id=d.id AND p.sku<>d.sku) OR (p.id<>d.id AND p.sku=d.sku));

INSERT INTO solar_packages(id,tenant_id,sku,name,brand,system_type,battery_included,warranty_summary,
 technical_specifications,description,system_capacity_kw,package_price,tax_rate,published)
SELECT d.id,d.tenant_id,d.sku,d.name,d.brand,d.system_type,d.battery_included,d.warranty_summary,
 d.technical_specifications,d.description,d.system_capacity_kw,d.package_price,d.tax_rate,d.published
FROM demo_solar_packages d WHERE NOT EXISTS(SELECT 1 FROM solar_packages p WHERE p.id=d.id);
UPDATE solar_packages p JOIN demo_solar_packages d ON p.id=d.id AND p.tenant_id=d.tenant_id
SET p.sku=d.sku,p.name=d.name,p.brand=d.brand,p.system_type=d.system_type,p.battery_included=d.battery_included,
 p.warranty_summary=d.warranty_summary,p.technical_specifications=d.technical_specifications,
 p.description=d.description,p.system_capacity_kw=d.system_capacity_kw,p.package_price=d.package_price,
 p.tax_rate=d.tax_rate,p.published=d.published,p.version=p.version+1
WHERE NOT (p.sku<=>d.sku AND p.name<=>d.name AND p.brand<=>d.brand AND p.system_type<=>d.system_type
 AND p.battery_included<=>d.battery_included AND p.warranty_summary<=>d.warranty_summary
 AND p.technical_specifications<=>d.technical_specifications AND p.description<=>d.description
 AND p.system_capacity_kw<=>d.system_capacity_kw AND p.package_price<=>d.package_price
 AND p.tax_rate<=>d.tax_rate AND p.published<=>d.published);

CREATE TEMPORARY TABLE demo_solar_package_components (
 tenant_id BIGINT NOT NULL,package_id BIGINT NOT NULL,product_id BIGINT NOT NULL,
 quantity INT NOT NULL,component_role VARCHAR(32) NOT NULL,
 PRIMARY KEY(tenant_id,package_id,product_id)
);
INSERT INTO demo_solar_package_components VALUES
(910001,961001,951001,6,'PANEL'),
(910001,961001,951101,1,'ON_GRID_INVERTER'),
(910001,961001,951304,1,'ACDB'),
(910001,961001,910308,1,'DCDB'),
(910001,961001,910309,1,'DC_CABLE'),
(910001,961001,951301,1,'AC_CABLE'),
(910001,961001,910310,2,'MC4_CONNECTOR'),
(910001,961001,910311,1,'EARTHING_KIT'),
(910001,961001,951302,1,'LIGHTNING_ARRESTER'),
(910001,961001,910317,1,'MOUNTING_STRUCTURE'),
(910001,961001,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961002,951001,6,'PANEL'),
(910001,961002,951103,1,'OFF_GRID_PCU'),
(910001,961002,951201,2,'BATTERY'),
(910001,961002,951304,1,'ACDB'),
(910001,961002,910308,1,'DCDB'),
(910001,961002,910309,1,'DC_CABLE'),
(910001,961002,951301,1,'AC_CABLE'),
(910001,961002,910310,2,'MC4_CONNECTOR'),
(910001,961002,910311,1,'EARTHING_KIT'),
(910001,961002,951302,1,'LIGHTNING_ARRESTER'),
(910001,961002,910317,1,'MOUNTING_STRUCTURE'),
(910001,961002,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961003,951001,6,'PANEL'),
(910001,961003,951105,1,'HYBRID_INVERTER'),
(910001,961003,951201,2,'BATTERY'),
(910001,961003,951304,1,'ACDB'),
(910001,961003,910308,1,'DCDB'),
(910001,961003,910309,1,'DC_CABLE'),
(910001,961003,951301,1,'AC_CABLE'),
(910001,961003,910310,2,'MC4_CONNECTOR'),
(910001,961003,910311,1,'EARTHING_KIT'),
(910001,961003,951302,1,'LIGHTNING_ARRESTER'),
(910001,961003,910317,1,'MOUNTING_STRUCTURE'),
(910001,961003,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961004,951001,9,'PANEL'),
(910001,961004,951102,1,'ON_GRID_INVERTER'),
(910001,961004,951304,1,'ACDB'),
(910001,961004,910308,1,'DCDB'),
(910001,961004,910309,1,'DC_CABLE'),
(910001,961004,951301,1,'AC_CABLE'),
(910001,961004,910310,3,'MC4_CONNECTOR'),
(910001,961004,910311,1,'EARTHING_KIT'),
(910001,961004,951302,1,'LIGHTNING_ARRESTER'),
(910001,961004,910317,1,'MOUNTING_STRUCTURE'),
(910001,961004,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961005,951001,9,'PANEL'),
(910001,961005,951104,1,'OFF_GRID_PCU'),
(910001,961005,951201,3,'BATTERY'),
(910001,961005,951304,1,'ACDB'),
(910001,961005,910308,1,'DCDB'),
(910001,961005,910309,1,'DC_CABLE'),
(910001,961005,951301,1,'AC_CABLE'),
(910001,961005,910310,3,'MC4_CONNECTOR'),
(910001,961005,910311,1,'EARTHING_KIT'),
(910001,961005,951302,1,'LIGHTNING_ARRESTER'),
(910001,961005,910317,1,'MOUNTING_STRUCTURE'),
(910001,961005,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961006,951001,9,'PANEL'),
(910001,961006,951106,1,'HYBRID_INVERTER'),
(910001,961006,951201,3,'BATTERY'),
(910001,961006,951304,1,'ACDB'),
(910001,961006,910308,1,'DCDB'),
(910001,961006,910309,1,'DC_CABLE'),
(910001,961006,951301,1,'AC_CABLE'),
(910001,961006,910310,3,'MC4_CONNECTOR'),
(910001,961006,910311,1,'EARTHING_KIT'),
(910001,961006,951302,1,'LIGHTNING_ARRESTER'),
(910001,961006,910317,1,'MOUNTING_STRUCTURE'),
(910001,961006,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961007,951002,5,'PANEL'),
(910001,961007,951107,1,'ON_GRID_INVERTER'),
(910001,961007,951304,1,'ACDB'),
(910001,961007,910308,1,'DCDB'),
(910001,961007,910309,1,'DC_CABLE'),
(910001,961007,951301,1,'AC_CABLE'),
(910001,961007,910310,2,'MC4_CONNECTOR'),
(910001,961007,910311,1,'EARTHING_KIT'),
(910001,961007,951302,1,'LIGHTNING_ARRESTER'),
(910001,961007,910317,1,'MOUNTING_STRUCTURE'),
(910001,961007,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961008,951002,5,'PANEL'),
(910001,961008,951109,1,'OFF_GRID_PCU'),
(910001,961008,951202,2,'BATTERY'),
(910001,961008,951304,1,'ACDB'),
(910001,961008,910308,1,'DCDB'),
(910001,961008,910309,1,'DC_CABLE'),
(910001,961008,951301,1,'AC_CABLE'),
(910001,961008,910310,2,'MC4_CONNECTOR'),
(910001,961008,910311,1,'EARTHING_KIT'),
(910001,961008,951302,1,'LIGHTNING_ARRESTER'),
(910001,961008,910317,1,'MOUNTING_STRUCTURE'),
(910001,961008,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961009,951002,5,'PANEL'),
(910001,961009,951111,1,'HYBRID_INVERTER'),
(910001,961009,951202,2,'BATTERY'),
(910001,961009,951304,1,'ACDB'),
(910001,961009,910308,1,'DCDB'),
(910001,961009,910309,1,'DC_CABLE'),
(910001,961009,951301,1,'AC_CABLE'),
(910001,961009,910310,2,'MC4_CONNECTOR'),
(910001,961009,910311,1,'EARTHING_KIT'),
(910001,961009,951302,1,'LIGHTNING_ARRESTER'),
(910001,961009,910317,1,'MOUNTING_STRUCTURE'),
(910001,961009,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961010,951002,8,'PANEL'),
(910001,961010,951108,1,'ON_GRID_INVERTER'),
(910001,961010,951304,1,'ACDB'),
(910001,961010,910308,1,'DCDB'),
(910001,961010,910309,1,'DC_CABLE'),
(910001,961010,951301,1,'AC_CABLE'),
(910001,961010,910310,3,'MC4_CONNECTOR'),
(910001,961010,910311,1,'EARTHING_KIT'),
(910001,961010,951302,1,'LIGHTNING_ARRESTER'),
(910001,961010,910317,1,'MOUNTING_STRUCTURE'),
(910001,961010,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961011,951002,8,'PANEL'),
(910001,961011,951110,1,'OFF_GRID_PCU'),
(910001,961011,951202,3,'BATTERY'),
(910001,961011,951304,1,'ACDB'),
(910001,961011,910308,1,'DCDB'),
(910001,961011,910309,1,'DC_CABLE'),
(910001,961011,951301,1,'AC_CABLE'),
(910001,961011,910310,3,'MC4_CONNECTOR'),
(910001,961011,910311,1,'EARTHING_KIT'),
(910001,961011,951302,1,'LIGHTNING_ARRESTER'),
(910001,961011,910317,1,'MOUNTING_STRUCTURE'),
(910001,961011,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961012,951002,8,'PANEL'),
(910001,961012,951112,1,'HYBRID_INVERTER'),
(910001,961012,951202,3,'BATTERY'),
(910001,961012,951304,1,'ACDB'),
(910001,961012,910308,1,'DCDB'),
(910001,961012,910309,1,'DC_CABLE'),
(910001,961012,951301,1,'AC_CABLE'),
(910001,961012,910310,3,'MC4_CONNECTOR'),
(910001,961012,910311,1,'EARTHING_KIT'),
(910001,961012,951302,1,'LIGHTNING_ARRESTER'),
(910001,961012,910317,1,'MOUNTING_STRUCTURE'),
(910001,961012,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961013,951003,6,'PANEL'),
(910001,961013,951113,1,'ON_GRID_INVERTER'),
(910001,961013,951304,1,'ACDB'),
(910001,961013,910308,1,'DCDB'),
(910001,961013,910309,1,'DC_CABLE'),
(910001,961013,951301,1,'AC_CABLE'),
(910001,961013,910310,2,'MC4_CONNECTOR'),
(910001,961013,910311,1,'EARTHING_KIT'),
(910001,961013,951302,1,'LIGHTNING_ARRESTER'),
(910001,961013,910317,1,'MOUNTING_STRUCTURE'),
(910001,961013,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961014,951003,6,'PANEL'),
(910001,961014,951115,1,'OFF_GRID_PCU'),
(910001,961014,951203,2,'BATTERY'),
(910001,961014,951304,1,'ACDB'),
(910001,961014,910308,1,'DCDB'),
(910001,961014,910309,1,'DC_CABLE'),
(910001,961014,951301,1,'AC_CABLE'),
(910001,961014,910310,2,'MC4_CONNECTOR'),
(910001,961014,910311,1,'EARTHING_KIT'),
(910001,961014,951302,1,'LIGHTNING_ARRESTER'),
(910001,961014,910317,1,'MOUNTING_STRUCTURE'),
(910001,961014,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961015,951003,6,'PANEL'),
(910001,961015,951117,1,'HYBRID_INVERTER'),
(910001,961015,951203,2,'BATTERY'),
(910001,961015,951304,1,'ACDB'),
(910001,961015,910308,1,'DCDB'),
(910001,961015,910309,1,'DC_CABLE'),
(910001,961015,951301,1,'AC_CABLE'),
(910001,961015,910310,2,'MC4_CONNECTOR'),
(910001,961015,910311,1,'EARTHING_KIT'),
(910001,961015,951302,1,'LIGHTNING_ARRESTER'),
(910001,961015,910317,1,'MOUNTING_STRUCTURE'),
(910001,961015,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961016,951003,9,'PANEL'),
(910001,961016,951114,1,'ON_GRID_INVERTER'),
(910001,961016,951304,1,'ACDB'),
(910001,961016,910308,1,'DCDB'),
(910001,961016,910309,1,'DC_CABLE'),
(910001,961016,951301,1,'AC_CABLE'),
(910001,961016,910310,3,'MC4_CONNECTOR'),
(910001,961016,910311,1,'EARTHING_KIT'),
(910001,961016,951302,1,'LIGHTNING_ARRESTER'),
(910001,961016,910317,1,'MOUNTING_STRUCTURE'),
(910001,961016,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961017,951003,9,'PANEL'),
(910001,961017,951116,1,'OFF_GRID_PCU'),
(910001,961017,951203,3,'BATTERY'),
(910001,961017,951304,1,'ACDB'),
(910001,961017,910308,1,'DCDB'),
(910001,961017,910309,1,'DC_CABLE'),
(910001,961017,951301,1,'AC_CABLE'),
(910001,961017,910310,3,'MC4_CONNECTOR'),
(910001,961017,910311,1,'EARTHING_KIT'),
(910001,961017,951302,1,'LIGHTNING_ARRESTER'),
(910001,961017,910317,1,'MOUNTING_STRUCTURE'),
(910001,961017,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961018,951003,9,'PANEL'),
(910001,961018,951118,1,'HYBRID_INVERTER'),
(910001,961018,951203,3,'BATTERY'),
(910001,961018,951304,1,'ACDB'),
(910001,961018,910308,1,'DCDB'),
(910001,961018,910309,1,'DC_CABLE'),
(910001,961018,951301,1,'AC_CABLE'),
(910001,961018,910310,3,'MC4_CONNECTOR'),
(910001,961018,910311,1,'EARTHING_KIT'),
(910001,961018,951302,1,'LIGHTNING_ARRESTER'),
(910001,961018,910317,1,'MOUNTING_STRUCTURE'),
(910001,961018,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961019,951004,6,'PANEL'),
(910001,961019,951119,1,'ON_GRID_INVERTER'),
(910001,961019,951304,1,'ACDB'),
(910001,961019,910308,1,'DCDB'),
(910001,961019,910309,1,'DC_CABLE'),
(910001,961019,951301,1,'AC_CABLE'),
(910001,961019,910310,2,'MC4_CONNECTOR'),
(910001,961019,910311,1,'EARTHING_KIT'),
(910001,961019,951302,1,'LIGHTNING_ARRESTER'),
(910001,961019,910317,1,'MOUNTING_STRUCTURE'),
(910001,961019,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961020,951004,6,'PANEL'),
(910001,961020,951121,1,'OFF_GRID_PCU'),
(910001,961020,951204,2,'BATTERY'),
(910001,961020,951304,1,'ACDB'),
(910001,961020,910308,1,'DCDB'),
(910001,961020,910309,1,'DC_CABLE'),
(910001,961020,951301,1,'AC_CABLE'),
(910001,961020,910310,2,'MC4_CONNECTOR'),
(910001,961020,910311,1,'EARTHING_KIT'),
(910001,961020,951302,1,'LIGHTNING_ARRESTER'),
(910001,961020,910317,1,'MOUNTING_STRUCTURE'),
(910001,961020,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961021,951004,6,'PANEL'),
(910001,961021,951123,1,'HYBRID_INVERTER'),
(910001,961021,951204,2,'BATTERY'),
(910001,961021,951304,1,'ACDB'),
(910001,961021,910308,1,'DCDB'),
(910001,961021,910309,1,'DC_CABLE'),
(910001,961021,951301,1,'AC_CABLE'),
(910001,961021,910310,2,'MC4_CONNECTOR'),
(910001,961021,910311,1,'EARTHING_KIT'),
(910001,961021,951302,1,'LIGHTNING_ARRESTER'),
(910001,961021,910317,1,'MOUNTING_STRUCTURE'),
(910001,961021,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961022,951004,9,'PANEL'),
(910001,961022,951120,1,'ON_GRID_INVERTER'),
(910001,961022,951304,1,'ACDB'),
(910001,961022,910308,1,'DCDB'),
(910001,961022,910309,1,'DC_CABLE'),
(910001,961022,951301,1,'AC_CABLE'),
(910001,961022,910310,3,'MC4_CONNECTOR'),
(910001,961022,910311,1,'EARTHING_KIT'),
(910001,961022,951302,1,'LIGHTNING_ARRESTER'),
(910001,961022,910317,1,'MOUNTING_STRUCTURE'),
(910001,961022,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961023,951004,9,'PANEL'),
(910001,961023,951122,1,'OFF_GRID_PCU'),
(910001,961023,951204,3,'BATTERY'),
(910001,961023,951304,1,'ACDB'),
(910001,961023,910308,1,'DCDB'),
(910001,961023,910309,1,'DC_CABLE'),
(910001,961023,951301,1,'AC_CABLE'),
(910001,961023,910310,3,'MC4_CONNECTOR'),
(910001,961023,910311,1,'EARTHING_KIT'),
(910001,961023,951302,1,'LIGHTNING_ARRESTER'),
(910001,961023,910317,1,'MOUNTING_STRUCTURE'),
(910001,961023,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961024,951004,9,'PANEL'),
(910001,961024,951124,1,'HYBRID_INVERTER'),
(910001,961024,951204,3,'BATTERY'),
(910001,961024,951304,1,'ACDB'),
(910001,961024,910308,1,'DCDB'),
(910001,961024,910309,1,'DC_CABLE'),
(910001,961024,951301,1,'AC_CABLE'),
(910001,961024,910310,3,'MC4_CONNECTOR'),
(910001,961024,910311,1,'EARTHING_KIT'),
(910001,961024,951302,1,'LIGHTNING_ARRESTER'),
(910001,961024,910317,1,'MOUNTING_STRUCTURE'),
(910001,961024,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961025,951005,6,'PANEL'),
(910001,961025,951125,1,'ON_GRID_INVERTER'),
(910001,961025,951304,1,'ACDB'),
(910001,961025,910308,1,'DCDB'),
(910001,961025,910309,1,'DC_CABLE'),
(910001,961025,951301,1,'AC_CABLE'),
(910001,961025,910310,2,'MC4_CONNECTOR'),
(910001,961025,910311,1,'EARTHING_KIT'),
(910001,961025,951302,1,'LIGHTNING_ARRESTER'),
(910001,961025,910317,1,'MOUNTING_STRUCTURE'),
(910001,961025,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961026,951005,6,'PANEL'),
(910001,961026,951127,1,'OFF_GRID_PCU'),
(910001,961026,951205,2,'BATTERY'),
(910001,961026,951304,1,'ACDB'),
(910001,961026,910308,1,'DCDB'),
(910001,961026,910309,1,'DC_CABLE'),
(910001,961026,951301,1,'AC_CABLE'),
(910001,961026,910310,2,'MC4_CONNECTOR'),
(910001,961026,910311,1,'EARTHING_KIT'),
(910001,961026,951302,1,'LIGHTNING_ARRESTER'),
(910001,961026,910317,1,'MOUNTING_STRUCTURE'),
(910001,961026,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961027,951005,6,'PANEL'),
(910001,961027,951129,1,'HYBRID_INVERTER'),
(910001,961027,951205,2,'BATTERY'),
(910001,961027,951304,1,'ACDB'),
(910001,961027,910308,1,'DCDB'),
(910001,961027,910309,1,'DC_CABLE'),
(910001,961027,951301,1,'AC_CABLE'),
(910001,961027,910310,2,'MC4_CONNECTOR'),
(910001,961027,910311,1,'EARTHING_KIT'),
(910001,961027,951302,1,'LIGHTNING_ARRESTER'),
(910001,961027,910317,1,'MOUNTING_STRUCTURE'),
(910001,961027,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961028,951005,9,'PANEL'),
(910001,961028,951126,1,'ON_GRID_INVERTER'),
(910001,961028,951304,1,'ACDB'),
(910001,961028,910308,1,'DCDB'),
(910001,961028,910309,1,'DC_CABLE'),
(910001,961028,951301,1,'AC_CABLE'),
(910001,961028,910310,3,'MC4_CONNECTOR'),
(910001,961028,910311,1,'EARTHING_KIT'),
(910001,961028,951302,1,'LIGHTNING_ARRESTER'),
(910001,961028,910317,1,'MOUNTING_STRUCTURE'),
(910001,961028,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961029,951005,9,'PANEL'),
(910001,961029,951128,1,'OFF_GRID_PCU'),
(910001,961029,951205,3,'BATTERY'),
(910001,961029,951304,1,'ACDB'),
(910001,961029,910308,1,'DCDB'),
(910001,961029,910309,1,'DC_CABLE'),
(910001,961029,951301,1,'AC_CABLE'),
(910001,961029,910310,3,'MC4_CONNECTOR'),
(910001,961029,910311,1,'EARTHING_KIT'),
(910001,961029,951302,1,'LIGHTNING_ARRESTER'),
(910001,961029,910317,1,'MOUNTING_STRUCTURE'),
(910001,961029,951303,1,'INSTALLATION_ACCESSORY'),
(910001,961030,951005,9,'PANEL'),
(910001,961030,951130,1,'HYBRID_INVERTER'),
(910001,961030,951205,3,'BATTERY'),
(910001,961030,951304,1,'ACDB'),
(910001,961030,910308,1,'DCDB'),
(910001,961030,910309,1,'DC_CABLE'),
(910001,961030,951301,1,'AC_CABLE'),
(910001,961030,910310,3,'MC4_CONNECTOR'),
(910001,961030,910311,1,'EARTHING_KIT'),
(910001,961030,951302,1,'LIGHTNING_ARRESTER'),
(910001,961030,910317,1,'MOUNTING_STRUCTURE'),
(910001,961030,951303,1,'INSTALLATION_ACCESSORY');
CREATE TEMPORARY TABLE demo_solar_component_specs (
  product_id BIGINT PRIMARY KEY,
  rated_power_watts DECIMAL(10,2) NULL,
  max_pv_array_watts DECIMAL(10,2) NULL,
  battery_bus_voltage_v SMALLINT NULL,
  nominal_capacity_wh DECIMAL(12,2) NULL,
  datasheet_url VARCHAR(512) NULL
);
INSERT INTO demo_solar_component_specs VALUES
(951001,550,NULL,NULL,NULL,'https://www.tatapowersolar.com/wp-content/themes/tpsolar/assets/pdf/TP540HG10B-%28Glass-Glass%29.pdf'),
(951002,620,NULL,NULL,NULL,'https://www.adanisolar.com/product-topcon-shine-series'),
(951003,550,NULL,NULL,NULL,'https://shop.waaree.com/waaree-550wp-144cells-44-volts-framed-dual-glass-mono-perc-bifacial-solar-module/'),
(951004,550,NULL,NULL,NULL,'https://solculator.livguardsolar.com/media/LGSolarPanelDataSheet2023.pdf'),
(951005,550,NULL,NULL,NULL,'https://www.microtekdirect.com/'),
(951101,3000,4200,NULL,NULL,'https://au.growatt.com/upload/file/MIN_2500_6000_TL_X.pdf'),
(951102,5000,7000,NULL,NULL,'https://au.growatt.com/upload/file/MIN_2500_6000_TL_X.pdf'),
(951103,3000,3600,48,NULL,'https://us.growatt.com/products/spf-3000-5000-es'),
(951104,5000,6000,48,NULL,'https://us.growatt.com/products/spf-3000-5000-es'),
(951105,3000,6000,48,NULL,'https://en.growatt.com/products/sph-3000-6000tl-bl-up'),
(951106,5000,11600,48,NULL,'https://en.growatt.com/products/sph-3000-6000tl-bl-up'),
(951107,3000,4200,NULL,NULL,'https://au.growatt.com/upload/file/MIN_2500_6000_TL_X.pdf'),
(951108,5000,7000,NULL,NULL,'https://au.growatt.com/upload/file/MIN_2500_6000_TL_X.pdf'),
(951109,3000,3600,48,NULL,'https://us.growatt.com/products/spf-3000-5000-es'),
(951110,5000,6000,48,NULL,'https://us.growatt.com/products/spf-3000-5000-es'),
(951111,3000,6000,48,NULL,'https://en.growatt.com/products/sph-3000-6000tl-bl-up'),
(951112,5000,11600,48,NULL,'https://en.growatt.com/products/sph-3000-6000tl-bl-up'),
(951113,3000,4200,NULL,NULL,'https://au.growatt.com/upload/file/MIN_2500_6000_TL_X.pdf'),
(951114,5000,7000,NULL,NULL,'https://au.growatt.com/upload/file/MIN_2500_6000_TL_X.pdf'),
(951115,3000,3600,48,NULL,'https://us.growatt.com/products/spf-3000-5000-es'),
(951116,5000,6000,48,NULL,'https://us.growatt.com/products/spf-3000-5000-es'),
(951117,3000,6000,48,NULL,'https://en.growatt.com/products/sph-3000-6000tl-bl-up'),
(951118,5000,11600,48,NULL,'https://en.growatt.com/products/sph-3000-6000tl-bl-up'),
(951119,3000,4200,NULL,NULL,'https://au.growatt.com/upload/file/MIN_2500_6000_TL_X.pdf'),
(951120,5000,7000,NULL,NULL,'https://au.growatt.com/upload/file/MIN_2500_6000_TL_X.pdf'),
(951121,3000,3600,48,NULL,'https://us.growatt.com/products/spf-3000-5000-es'),
(951122,5000,6000,48,NULL,'https://us.growatt.com/products/spf-3000-5000-es'),
(951123,3000,6000,48,NULL,'https://en.growatt.com/products/sph-3000-6000tl-bl-up'),
(951124,5000,11600,48,NULL,'https://en.growatt.com/products/sph-3000-6000tl-bl-up'),
(951125,3000,4200,NULL,NULL,'https://au.growatt.com/upload/file/MIN_2500_6000_TL_X.pdf'),
(951126,5000,7000,NULL,NULL,'https://au.growatt.com/upload/file/MIN_2500_6000_TL_X.pdf'),
(951127,3000,3600,48,NULL,'https://us.growatt.com/products/spf-3000-5000-es'),
(951128,5000,6000,48,NULL,'https://us.growatt.com/products/spf-3000-5000-es'),
(951129,3000,6000,48,NULL,'https://en.growatt.com/products/sph-3000-6000tl-bl-up'),
(951130,5000,11600,48,NULL,'https://en.growatt.com/products/sph-3000-6000tl-bl-up'),
(951201,NULL,NULL,48,5000,'https://en.growatt.com/products/axe-lv-battery'),
(951202,NULL,NULL,48,5000,'https://en.growatt.com/products/axe-lv-battery'),
(951203,NULL,NULL,48,5000,'https://en.growatt.com/products/axe-lv-battery'),
(951204,NULL,NULL,48,5000,'https://en.growatt.com/products/axe-lv-battery'),
(951205,NULL,NULL,48,5000,'https://en.growatt.com/products/axe-lv-battery');

INSERT INTO demo_solar_check
SELECT NOT EXISTS(SELECT 1 FROM demo_solar_package_components c
 JOIN demo_solar_packages p ON p.tenant_id=c.tenant_id AND p.id=c.package_id
 JOIN products d ON d.tenant_id=c.tenant_id AND d.id=c.product_id
 WHERE c.quantity<1 OR c.component_role NOT IN ('PANEL','ON_GRID_INVERTER','OFF_GRID_PCU','HYBRID_INVERTER',
 'BATTERY','ACDB','DCDB','DC_CABLE','AC_CABLE','MC4_CONNECTOR','EARTHING_KIT','LIGHTNING_ARRESTER',
 'MOUNTING_STRUCTURE','INSTALLATION_ACCESSORY'));

UPDATE solar_package_items i JOIN demo_solar_package_components c
 ON i.tenant_id=c.tenant_id AND i.package_id=c.package_id AND i.product_id=c.product_id
JOIN products d ON d.tenant_id=c.tenant_id AND d.id=c.product_id
LEFT JOIN demo_solar_component_specs spec ON spec.product_id=c.product_id
SET i.quantity=c.quantity,i.component_role=c.component_role,i.product_sku_snapshot=d.sku,
 i.product_name_snapshot=d.name,i.unit_price_snapshot=d.price,i.tax_rate_snapshot=d.tax_rate,
 i.rated_power_watts=spec.rated_power_watts,i.max_pv_array_watts=spec.max_pv_array_watts,
 i.battery_bus_voltage_v=spec.battery_bus_voltage_v,i.nominal_capacity_wh=spec.nominal_capacity_wh,
 i.datasheet_url=spec.datasheet_url
WHERE NOT(i.quantity<=>c.quantity AND i.component_role<=>c.component_role
 AND i.product_sku_snapshot<=>d.sku AND i.product_name_snapshot<=>d.name
 AND i.unit_price_snapshot<=>d.price AND i.tax_rate_snapshot<=>d.tax_rate
 AND i.rated_power_watts<=>spec.rated_power_watts AND i.max_pv_array_watts<=>spec.max_pv_array_watts
 AND i.battery_bus_voltage_v<=>spec.battery_bus_voltage_v AND i.nominal_capacity_wh<=>spec.nominal_capacity_wh
 AND i.datasheet_url<=>spec.datasheet_url);
INSERT INTO solar_package_items(tenant_id,package_id,product_id,quantity,component_role,
 product_sku_snapshot,product_name_snapshot,unit_price_snapshot,tax_rate_snapshot,
 rated_power_watts,max_pv_array_watts,battery_bus_voltage_v,nominal_capacity_wh,datasheet_url)
SELECT c.tenant_id,c.package_id,c.product_id,c.quantity,c.component_role,d.sku,d.name,d.price,d.tax_rate,
 spec.rated_power_watts,spec.max_pv_array_watts,spec.battery_bus_voltage_v,spec.nominal_capacity_wh,spec.datasheet_url
FROM demo_solar_package_components c JOIN products d
 ON d.tenant_id=c.tenant_id AND d.id=c.product_id
LEFT JOIN demo_solar_component_specs spec ON spec.product_id=c.product_id
WHERE NOT EXISTS(SELECT 1 FROM solar_package_items i
 WHERE i.tenant_id=c.tenant_id AND i.package_id=c.package_id AND i.product_id=c.product_id);

UPDATE catalog_sequences SET next_id=GREATEST(next_id,952000) WHERE name='PRODUCT';
UPDATE catalog_sequences SET next_id=GREATEST(next_id,962000) WHERE name='SOLAR_PACKAGE';

DROP TEMPORARY TABLE demo_solar_component_specs;
DROP TEMPORARY TABLE demo_solar_package_components;
DROP TEMPORARY TABLE demo_solar_packages;
DROP TEMPORARY TABLE demo_solar_receipts;
DROP TEMPORARY TABLE demo_solar_categories;
DROP TEMPORARY TABLE demo_solar_products;
DROP TEMPORARY TABLE demo_solar_check;
COMMIT;
