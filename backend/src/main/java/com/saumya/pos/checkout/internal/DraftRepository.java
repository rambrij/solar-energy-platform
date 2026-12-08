package com.saumya.pos.checkout.internal;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.*;
import org.springframework.data.jpa.repository.*;
public interface DraftRepository extends JpaRepository<DraftOrder,String>, JpaSpecificationExecutor<DraftOrder> {
    Optional<DraftOrder> findByTenantIdAndId(long tenant,String id);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select d from DraftOrder d where d.customerId=:customer and d.id=:id") Optional<DraftOrder> lockLinkedCustomer(long customer,String id);
    Optional<DraftOrder> findByTenantIdAndKey(long tenant,String key);
    Optional<DraftOrder> findByCustomerIdAndKey(long customer,String key);
    boolean existsByTenantIdAndDraftOwner(long tenant,String owner);
    List<DraftOrder> findTop20ByCustomerIdAndChannelOrderByExpiresAtDesc(long customer,String channel);
    List<DraftOrder> findTop20ByTenantIdAndBranchIdAndCashierAndSessionIdAndExpiresAtIsNotNullOrderByExpiresAtDesc(long tenant,long branch,String cashier,String session);
    List<DraftOrder> findTop100ByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(String status,Instant time);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select d from DraftOrder d where d.tenantId=:tenant and d.id=:id")
    Optional<DraftOrder> lock(long tenant,String id);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select d from DraftOrder d where d.customerId=:customer and d.id=:id and d.channel='ONLINE'")
    Optional<DraftOrder> lockCustomer(long customer,String id);
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query(value = """
        SELECT d.*
        FROM orders d
        JOIN pos_sessions s
          ON s.tenant_id=d.tenant_id
         AND s.branch_id=d.branch_id
         AND s.cashier=d.cashier
         AND s.id=d.session_id
        JOIN employee_register_assignments a
          ON a.tenant_id=s.tenant_id
         AND a.branch_id=s.branch_id
         AND a.username=s.cashier
         AND a.register_id=s.register_id
         AND a.active=TRUE
        WHERE d.tenant_id=:tenant
          AND d.branch_id=:branch
          AND d.cashier=:cashier
          AND d.sales_channel='IN_STORE'
          AND d.expires_at IS NOT NULL
          AND d.id=:id
        """, nativeQuery = true)
    Optional<DraftOrder> recoverPos(long tenant,long branch,String cashier,String id);
    @Lock(LockModeType.PESSIMISTIC_READ) @Query("select d from DraftOrder d where d.customerId=:customer and d.channel='ONLINE' and d.expiresAt is not null and d.id=:id")
    Optional<DraftOrder> recoverCustomer(long customer,String id);
}
