package com.saumya.pos.checkout.internal;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderPackageComponentRepository extends JpaRepository<OrderPackageComponent,OrderPackageComponent.Key> {
    List<OrderPackageComponent> findByIdTenantIdAndIdOrderIdOrderByIdPackageIdAscIdProductIdAsc(long tenantId,String orderId);
}
