package com.saumya.pos.catalog.internal;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import jakarta.persistence.LockModeType;

public interface ProductImageRepository extends JpaRepository<ProductImage,String> {
    List<ProductImage> findByTenantIdAndProductIdAndDeletedAtIsNullOrderByCreatedAtDesc(
        long tenantId,long productId);
    @Query("""
        select image from ProductImage image
        where image.tenantId=:tenant and image.productId in :products and image.deletedAt is null
          and not exists (
            select newer.id from ProductImage newer
            where newer.tenantId=image.tenantId and newer.productId=image.productId
              and newer.deletedAt is null and (newer.createdAt>image.createdAt
                or (newer.createdAt=image.createdAt and newer.id>image.id)))
        """)
    List<ProductImage> covers(long tenant, Collection<Long> products);

    Optional<ProductImage> findByTenantIdAndProductIdAndId(long tenantId,long productId,String id);

    Optional<ProductImage> findByTenantIdAndProductIdAndIdAndDeletedAtIsNull(
        long tenantId,long productId,String id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from ProductImage i where i.tenantId=:tenant and i.productId=:product and i.id=:id and i.deletedAt is null")
    Optional<ProductImage> locked(long tenant,long product,String id);
}
