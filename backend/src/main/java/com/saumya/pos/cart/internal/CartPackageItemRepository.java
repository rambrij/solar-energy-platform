package com.saumya.pos.cart.internal;

import java.util.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface CartPackageItemRepository extends JpaRepository<CartPackageItem,CartPackageItem.Key> {
    @Query("select i from CartPackageItem i where i.id.tenantId=:tenant and i.id.cartId=:cart order by i.id.packageId")
    List<CartPackageItem> items(@Param("tenant") long tenant,String cart);
    @Query("select i from CartPackageItem i where i.id.tenantId=:tenant and i.id.cartId=:cart and i.id.packageId=:packageId")
    Optional<CartPackageItem> item(@Param("tenant") long tenant,String cart,@Param("packageId") long packageId);
}
