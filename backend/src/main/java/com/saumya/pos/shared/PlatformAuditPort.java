package com.saumya.pos.shared;

/** Minimal audit-writing boundary shared by platform-owned modules. */
public interface PlatformAuditPort {
    /** Persist an audit event, optionally carrying immutable state snapshots. */
    void record(String actor,String action,String resourceType,String resourceId,Long tenantId,String reason,
        String correlationId,String beforeState,String afterState);

    /** Backwards-compatible metadata-only audit entry. */
    default void record(String actor,String action,String resourceType,String resourceId,Long tenantId,
        String reason,String correlationId){
        record(actor,action,resourceType,resourceId,tenantId,reason,correlationId,null,null);
    }

    /** Store immutable before/after snapshots for a state-changing operation. */
    default void recordChange(String actor,String action,String resourceType,String resourceId,Long tenantId,
        String reason,String correlationId,String beforeState,String afterState){
        record(actor,action,resourceType,resourceId,tenantId,reason,correlationId,beforeState,afterState);
    }
}
