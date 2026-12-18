package com.saumya.pos.checkout.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import java.io.Serializable;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.Subselect;

/** Read-only scope for historical sales, including closed register sessions. */
@Entity
@Immutable
@IdClass(PosOrderHistoryAccess.Key.class)
@Subselect("""
    SELECT p.id AS session_id,p.tenant_id,p.branch_id,p.cashier,viewer.username AS viewer_username
    FROM pos_sessions p
    JOIN employee_register_assignments owner
      ON owner.tenant_id=p.tenant_id AND owner.branch_id=p.branch_id
     AND owner.register_id=p.register_id AND owner.username=p.cashier AND owner.active=TRUE
    JOIN employee_register_assignments viewer
      ON viewer.tenant_id=p.tenant_id AND viewer.branch_id=p.branch_id
     AND viewer.register_id=p.register_id AND viewer.active=TRUE
    """)
public class PosOrderHistoryAccess {
    @Id @Column(name="session_id") private String session;
    @Id @Column(name="viewer_username") private String viewer;
    @Column(name="tenant_id") private long tenant;
    @Column(name="branch_id") private long branch;
    private String cashier;

    protected PosOrderHistoryAccess() {}

    public record Key(String session,String viewer) implements Serializable {}
}
