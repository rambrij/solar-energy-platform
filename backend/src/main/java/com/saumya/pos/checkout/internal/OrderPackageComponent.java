package com.saumya.pos.checkout.internal;

import jakarta.persistence.*;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Objects;

@Entity
@Table(name="order_package_components")
public class OrderPackageComponent {
    @Embeddable
    public static class Key implements Serializable {
        @Column(name="tenant_id") private long tenantId;
        @Column(name="order_id",length=36) private String orderId;
        @Column(name="package_id") private long packageId;
        @Column(name="product_id") private long productId;
        public Key() {}
        public Key(long tenant,String order,long solarPackage,long product){tenantId=tenant;orderId=order;packageId=solarPackage;productId=product;}
        public long productId(){return productId;} public long packageId(){return packageId;}
        @Override public boolean equals(Object v){return v instanceof Key k&&tenantId==k.tenantId&&packageId==k.packageId&&productId==k.productId&&Objects.equals(orderId,k.orderId);}
        @Override public int hashCode(){return Objects.hash(tenantId,orderId,packageId,productId);}
    }
    @EmbeddedId private Key id;
    @Column(name="component_role",nullable=false,length=32) private String componentRole;
    @Column(name="product_sku_snapshot",nullable=false,length=80) private String productSkuSnapshot;
    @Column(name="product_name_snapshot",nullable=false,length=160) private String productNameSnapshot;
    @Column(name="quantity_per_package",nullable=false) private int quantityPerPackage;
    @Column(name="unit_price_snapshot",nullable=false,precision=19,scale=2) private BigDecimal unitPriceSnapshot;
    @Column(name="tax_rate_snapshot",nullable=false,precision=5,scale=2) private BigDecimal taxRateSnapshot;
    @Column(name="rated_power_watts",precision=10,scale=2) private BigDecimal ratedPowerWatts;
    @Column(name="max_pv_array_watts",precision=10,scale=2) private BigDecimal maxPvArrayWatts;
    @Column(name="battery_bus_voltage_v") private Integer batteryBusVoltageV;
    @Column(name="nominal_capacity_wh",precision=12,scale=2) private BigDecimal nominalCapacityWh;
    @Column(name="datasheet_url",length=512) private String datasheetUrl;
    protected OrderPackageComponent() {}
    public OrderPackageComponent(long tenant,String order,long packageId,long productId,String role,String sku,String name,
            int quantity,BigDecimal price,BigDecimal taxRate,BigDecimal ratedPowerWatts,BigDecimal maxPvArrayWatts,
            Integer batteryBusVoltageV,BigDecimal nominalCapacityWh,String datasheetUrl){
        id=new Key(tenant,order,packageId,productId);componentRole=role;productSkuSnapshot=sku;productNameSnapshot=name;
        quantityPerPackage=quantity;unitPriceSnapshot=price;taxRateSnapshot=taxRate;this.ratedPowerWatts=ratedPowerWatts;
        this.maxPvArrayWatts=maxPvArrayWatts;this.batteryBusVoltageV=batteryBusVoltageV;
        this.nominalCapacityWh=nominalCapacityWh;this.datasheetUrl=datasheetUrl;
    }
    public long packageId(){return id.packageId();} public long productId(){return id.productId();}
    public String componentRole(){return componentRole;} public String productSkuSnapshot(){return productSkuSnapshot;}
    public String productNameSnapshot(){return productNameSnapshot;} public int quantityPerPackage(){return quantityPerPackage;}
    public BigDecimal unitPriceSnapshot(){return unitPriceSnapshot;} public BigDecimal taxRateSnapshot(){return taxRateSnapshot;}
    public BigDecimal ratedPowerWatts(){return ratedPowerWatts;} public BigDecimal maxPvArrayWatts(){return maxPvArrayWatts;}
    public Integer batteryBusVoltageV(){return batteryBusVoltageV;} public BigDecimal nominalCapacityWh(){return nominalCapacityWh;}
    public String datasheetUrl(){return datasheetUrl;}
}
