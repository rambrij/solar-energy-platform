package com.saumya.pos.shared;

/** Minimal audit-writing boundary shared by platform-owned modules. */
public interface PlatformAuditPort {
    void record(String actor,String action,String resourceType,String resourceId,Long tenantId,String reason,String correlationId);

    /** Store immutable before/after snapshots for a state-changing operation. */
    default void recordChange(String actor,String action,String resourceType,String resourceId,Long tenantId,
        String reason,String correlationId,String beforeState,String afterState){
        record(actor,action,resourceType,resourceId,tenantId,reason,correlationId);
    }
}
