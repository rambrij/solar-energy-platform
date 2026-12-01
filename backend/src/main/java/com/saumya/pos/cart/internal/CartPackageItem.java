package com.saumya.pos.cart.internal;

import jakarta.persistence.*;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Objects;

@Entity
@Table(name="cart_package_items")
public class CartPackageItem {
    @Embeddable
    public static class Key implements Serializable {
        @Column(name="tenant_id") private long tenantId;
        @Column(name="cart_id",length=36) private String cartId;
        @Column(name="package_id") private long packageId;
        public Key() {}
        public Key(long tenant,String cart,long solarPackage){tenantId=tenant;cartId=cart;packageId=solarPackage;}
        public long tenantId(){return tenantId;}
        public long packageId(){return packageId;}
        @Override public boolean equals(Object value){return value instanceof Key key&&tenantId==key.tenantId&&packageId==key.packageId&&Objects.equals(cartId,key.cartId);}
        @Override public int hashCode(){return Objects.hash(tenantId,cartId,packageId);}
    }
    @EmbeddedId private Key id;
    @Column(nullable=false) private int quantity;
    @Column(name="package_version_snapshot",nullable=false) private long packageVersionSnapshot;
    @Column(name="package_sku_snapshot",nullable=false,length=80) private String packageSkuSnapshot;
    @Column(name="package_name_snapshot",nullable=false,length=160) private String packageNameSnapshot;
    @Column(name="package_price_snapshot",nullable=false,precision=19,scale=2) private BigDecimal packagePriceSnapshot;
    @Column(name="tax_rate_snapshot",nullable=false,precision=5,scale=2) private BigDecimal taxRateSnapshot;
    protected CartPackageItem() {}
    public CartPackageItem(Key id,int quantity,long version,String sku,String name,BigDecimal price,BigDecimal taxRate){
        this.id=id;this.quantity=quantity;this.packageVersionSnapshot=version;this.packageSkuSnapshot=sku;
        this.packageNameSnapshot=name;this.packagePriceSnapshot=price;this.taxRateSnapshot=taxRate;
    }
    public long packageId(){return id.packageId();}
    public int quantity(){return quantity;}
    public void quantity(int value){quantity=value;}
    public long packageVersionSnapshot(){return packageVersionSnapshot;}
    public String packageSkuSnapshot(){return packageSkuSnapshot;}
    public String packageNameSnapshot(){return packageNameSnapshot;}
    public BigDecimal packagePriceSnapshot(){return packagePriceSnapshot;}
    public BigDecimal taxRateSnapshot(){return taxRateSnapshot;}
    public void refreshSnapshot(long version,String sku,String name,BigDecimal price,BigDecimal taxRate){
        packageVersionSnapshot=version;packageSkuSnapshot=sku;packageNameSnapshot=name;
        packagePriceSnapshot=price;taxRateSnapshot=taxRate;
    }
}
