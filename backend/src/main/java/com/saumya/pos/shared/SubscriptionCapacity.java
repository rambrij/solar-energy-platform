package com.saumya.pos.shared;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

/** Quota checks called inside the same transaction as a tenant-scoped allocation. */
public final class SubscriptionCapacity {
    private SubscriptionCapacity() {}

    public enum Resource {
        STAFF("active staff accounts"),
        WAREHOUSES("warehouses");

        private final String label;

        Resource(String label) {
            this.label = label;
        }
    }

    public static void checkEntitlement(JdbcTemplate db, long tenant, Resource resource) {
        lockTenant(db, tenant);
        var limits=switch(resource){
            case STAFF -> db.query("""
                SELECT v.max_users FROM tenant_subscriptions s
                JOIN subscription_plans p ON p.id=s.plan_id
                JOIN subscription_plan_versions v ON v.plan_id=p.id AND v.version=p.current_version AND p.active=TRUE
                WHERE s.tenant_id=? ORDER BY s.created_at DESC,s.id DESC LIMIT 1
                """,(rs,row)->rs.getLong(1),tenant);
            case WAREHOUSES -> db.query("""
                SELECT v.max_warehouses FROM tenant_subscriptions s
                JOIN subscription_plans p ON p.id=s.plan_id
                JOIN subscription_plan_versions v ON v.plan_id=p.id AND v.version=p.current_version AND p.active=TRUE
                WHERE s.tenant_id=? ORDER BY s.created_at DESC,s.id DESC LIMIT 1
                """,(rs,row)->rs.getLong(1),tenant);
        };
        if (limits.isEmpty() || limits.getFirst() < 1) throw limitReached(resource);

        // A locking read sees allocations committed by the previous holder of the tenant lock,
        // even when the caller already performed snapshot reads in a repeatable-read transaction.
        long offset=limits.getFirst()-1;
        var atLimit=switch(resource){
            case STAFF -> db.queryForList("""
                SELECT username FROM employees WHERE tenant_id=? AND enabled=TRUE
                ORDER BY username LIMIT 1 OFFSET ? FOR UPDATE
                """,String.class,tenant,offset);
            case WAREHOUSES -> db.queryForList("""
                SELECT id FROM warehouses WHERE tenant_id=?
                ORDER BY id LIMIT 1 OFFSET ? FOR UPDATE
                """,String.class,tenant,offset);
        };
        if(!atLimit.isEmpty())throw limitReached(resource);
    }

    public static void lockTenant(JdbcTemplate db, long tenant) {
        db.queryForObject("SELECT id FROM tenants WHERE id=? FOR UPDATE", Long.class, tenant);
    }

    private static DomainProblem limitReached(Resource resource) {
        return new DomainProblem(HttpStatus.FORBIDDEN, "PLAN_LIMIT_REACHED",
            "Upgrade to unlock more " + resource.label + ".");
    }
}
