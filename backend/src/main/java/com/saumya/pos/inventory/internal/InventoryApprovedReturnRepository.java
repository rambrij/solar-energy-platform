package com.saumya.pos.inventory.internal;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
/** Read-only approval and owner-session lookup scoped by tenant, branch and return identifier. */
public interface InventoryApprovedReturnRepository extends Repository<InventoryApprovedReturn, String> {
    interface ApprovedLine {
        String getRequester();
        String getSessionId();
        int getQuantity();
    }
    boolean existsByTenantIdAndBranchIdAndIdAndState(long tenantId,long branchId,String id,String state);
    @Query(value="""
        SELECT r.requester AS requester,r.session_id AS sessionId,i.quantity AS quantity
        FROM pos_returns r
        JOIN pos_return_items i ON i.tenant_id=r.tenant_id AND i.return_id=r.id AND i.order_id=r.order_id
        WHERE r.tenant_id=?1 AND r.branch_id=?2 AND r.id=?3 AND r.state='APPROVED' AND i.product_id=?4
        """,nativeQuery=true)
    Optional<ApprovedLine> approvedLine(long tenantId,long branchId,String id,long productId);
}
