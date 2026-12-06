package com.saumya.pos.catalog.internal;

import jakarta.persistence.*;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Objects;

@Entity
@Table(name="solar_package_items")
public class SolarPackageItem {
    @Embeddable
    public static class Key implements Serializable {
        @Column(name="tenant_id") private long tenantId;
        @Column(name="package_id") private long packageId;
        @Column(name="product_id") private long productId;
        public Key() {}
        public Key(long tenant,long packageId,long productId){this.tenantId=tenant;this.packageId=packageId;this.productId=productId;}
        public long tenantId(){return tenantId;} public long packageId(){return packageId;} public long productId(){return productId;}
        @Override public boolean equals(Object other){return other instanceof Key k&&tenantId==k.tenantId&&packageId==k.packageId&&productId==k.productId;}
        @Override public int hashCode(){return Objects.hash(tenantId,packageId,productId);}
    }
    @EmbeddedId private Key id;
    @Column(nullable=false) private int quantity;
    @Column(name="component_role",nullable=false,length=32) private String componentRole;
    @Column(name="product_sku_snapshot",nullable=false,length=80) private String productSkuSnapshot;
    @Column(name="product_name_snapshot",nullable=false,length=160) private String productNameSnapshot;
    @Column(name="unit_price_snapshot",nullable=false,precision=19,scale=2) private BigDecimal unitPriceSnapshot;
    @Column(name="tax_rate_snapshot",nullable=false,precision=5,scale=2) private BigDecimal taxRateSnapshot;
    @Column(name="rated_power_watts",precision=10,scale=2) private BigDecimal ratedPowerWatts;
    @Column(name="max_pv_array_watts",precision=10,scale=2) private BigDecimal maxPvArrayWatts;
    @Column(name="battery_bus_voltage_v") private Integer batteryBusVoltageV;
    @Column(name="nominal_capacity_wh",precision=12,scale=2) private BigDecimal nominalCapacityWh;
    @Column(name="datasheet_url",length=512) private String datasheetUrl;

    protected SolarPackageItem() {}
    public SolarPackageItem(long tenant,long packageId,long productId,int quantity,String componentRole,
            String sku,String name,BigDecimal unitPrice,BigDecimal taxRate) {
        this(tenant,packageId,productId,quantity,componentRole,sku,name,unitPrice,taxRate,null,null,null,null,null);
    }
    public SolarPackageItem(long tenant,long packageId,long productId,int quantity,String componentRole,
            String sku,String name,BigDecimal unitPrice,BigDecimal taxRate,BigDecimal ratedPowerWatts,
            BigDecimal maxPvArrayWatts,Integer batteryBusVoltageV,BigDecimal nominalCapacityWh,String datasheetUrl) {
        this.id=new Key(tenant,packageId,productId);this.quantity=quantity;this.componentRole=componentRole;
        this.productSkuSnapshot=sku;this.productNameSnapshot=name;this.unitPriceSnapshot=unitPrice;
        this.taxRateSnapshot=taxRate;this.ratedPowerWatts=ratedPowerWatts;this.maxPvArrayWatts=maxPvArrayWatts;
        this.batteryBusVoltageV=batteryBusVoltageV;this.nominalCapacityWh=nominalCapacityWh;this.datasheetUrl=datasheetUrl;
    }
    public Key id(){return id;} public int quantity(){return quantity;} public String componentRole(){return componentRole;}
    public String productSkuSnapshot(){return productSkuSnapshot;} public String productNameSnapshot(){return productNameSnapshot;}
    public BigDecimal unitPriceSnapshot(){return unitPriceSnapshot;} public BigDecimal taxRateSnapshot(){return taxRateSnapshot;}
    public BigDecimal ratedPowerWatts(){return ratedPowerWatts;} public BigDecimal maxPvArrayWatts(){return maxPvArrayWatts;}
    public Integer batteryBusVoltageV(){return batteryBusVoltageV;} public BigDecimal nominalCapacityWh(){return nominalCapacityWh;}
    public String datasheetUrl(){return datasheetUrl;}
}
