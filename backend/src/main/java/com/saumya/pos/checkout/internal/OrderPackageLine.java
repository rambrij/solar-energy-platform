package com.saumya.pos.checkout.internal;

import jakarta.persistence.*;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Objects;

@Entity
@Table(name="order_package_lines")
public class OrderPackageLine {
    @Embeddable
    public static class Key implements Serializable {
        @Column(name="tenant_id") private long tenantId;
        @Column(name="order_id",length=36) private String orderId;
        @Column(name="package_id") private long packageId;
        public Key() {}
        public Key(long tenant,String order,long solarPackage){tenantId=tenant;orderId=order;packageId=solarPackage;}
        public long tenantId(){return tenantId;} public String orderId(){return orderId;} public long packageId(){return packageId;}
        @Override public boolean equals(Object v){return v instanceof Key k&&tenantId==k.tenantId&&packageId==k.packageId&&Objects.equals(orderId,k.orderId);}
        @Override public int hashCode(){return Objects.hash(tenantId,orderId,packageId);}
    }
    @EmbeddedId private Key id;
    @Column(name="package_version",nullable=false) private long packageVersion;
    @Column(nullable=false,length=80) private String sku;
    @Column(nullable=false,length=160) private String name;
    @Column(nullable=false,length=120) private String brand;
    @Column(name="system_type",nullable=false,length=16) private String systemType;
    @Column(name="battery_included",nullable=false) private boolean batteryIncluded;
    @Column(name="warranty_summary",nullable=false,length=1000) private String warrantySummary;
    @Column(name="technical_specifications",nullable=false,length=4000) private String technicalSpecifications;
    @Column(length=2000) private String description;
    @Column(name="system_capacity_kw",nullable=false,precision=8,scale=3) private BigDecimal systemCapacityKw;
    @Column(nullable=false) private int quantity;
    @Column(name="unit_price",nullable=false,precision=19,scale=2) private BigDecimal unitPrice;
    @Column(name="tax_rate",nullable=false,precision=5,scale=2) private BigDecimal taxRate;
    @Column(nullable=false,precision=19,scale=2) private BigDecimal tax;
    @Column(nullable=false,precision=19,scale=2) private BigDecimal total;
    protected OrderPackageLine() {}
    public OrderPackageLine(long tenant,String order,long packageId,long packageVersion,String sku,String name,String brand,
            String systemType,boolean batteryIncluded,String warrantySummary,String technicalSpecifications,String description,
            BigDecimal capacity,int quantity,BigDecimal unitPrice,BigDecimal taxRate,BigDecimal tax,BigDecimal total){
        id=new Key(tenant,order,packageId);this.packageVersion=packageVersion;this.sku=sku;this.name=name;this.brand=brand;
        this.systemType=systemType;this.batteryIncluded=batteryIncluded;this.warrantySummary=warrantySummary;
        this.technicalSpecifications=technicalSpecifications;this.description=description;this.systemCapacityKw=capacity;
        this.quantity=quantity;this.unitPrice=unitPrice;this.taxRate=taxRate;this.tax=tax;this.total=total;
    }
    public long packageId(){return id.packageId();} public long packageVersion(){return packageVersion;}
    public String sku(){return sku;} public String name(){return name;} public String brand(){return brand;}
    public String systemType(){return systemType;} public boolean batteryIncluded(){return batteryIncluded;}
    public String warrantySummary(){return warrantySummary;} public String technicalSpecifications(){return technicalSpecifications;}
    public String description(){return description;} public BigDecimal systemCapacityKw(){return systemCapacityKw;}
    public int quantity(){return quantity;} public BigDecimal unitPrice(){return unitPrice;}
    public BigDecimal taxRate(){return taxRate;} public BigDecimal tax(){return tax;} public BigDecimal total(){return total;}
}
