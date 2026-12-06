package com.saumya.pos.checkout.internal;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderPackageLineRepository extends JpaRepository<OrderPackageLine,OrderPackageLine.Key> {
    List<OrderPackageLine> findByIdTenantIdAndIdOrderIdOrderByIdPackageId(long tenantId,String orderId);
}
