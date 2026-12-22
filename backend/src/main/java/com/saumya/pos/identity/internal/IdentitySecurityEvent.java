package com.saumya.pos.identity.internal;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.Set;

@Entity
@Table(name="identity_security_audit_events",indexes={
 @Index(name="ix_identity_security_subject_time",columnList="subject_username,occurred_at,id"),
 @Index(name="ix_identity_security_actor_time",columnList="actor_username,occurred_at,id"),
 @Index(name="ix_identity_security_tenant_time",columnList="tenant_id,occurred_at,id")
})
public class IdentitySecurityEvent {
 private static final Set<String> ACTOR_TYPES=Set.of("SYSTEM","CUSTOMER","VENDOR","PLATFORM");
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
 @Column(name="actor_username",length=100) private String actorUsername;
 @Column(name="subject_username",nullable=false,length=100) private String subjectUsername;
 @Column(name="actor_type",nullable=false,length=16) private String actorType;
 @Column(nullable=false,length=64) private String action;
 @Column(name="revoked_refresh_token_count",nullable=false) private int revokedRefreshTokenCount;
 @Column(name="tenant_id") private Long tenantId;
 @Column(name="resource_type",length=40) private String resourceType;
 @Column(name="resource_id",length=120) private String resourceId;
 @Column(nullable=false,length=20) private String outcome;
 @Column(length=500) private String reason;
 @Column(name="occurred_at",nullable=false) private Instant occurredAt;
 protected IdentitySecurityEvent(){}
 public IdentitySecurityEvent(String actorUsername,String subjectUsername,String actorType,String action,int count,
     Long tenantId,String resourceType,String resourceId,String reason,Instant occurredAt){
  if((actorUsername==null&&!"SYSTEM".equals(actorType))||(actorUsername!=null&&actorUsername.isBlank())||
     subjectUsername==null||subjectUsername.isBlank()||!ACTOR_TYPES.contains(actorType)||
     action==null||!action.matches("[A-Z0-9_]{1,64}")||count<0||
     (tenantId!=null&&tenantId<=0)||occurredAt==null)
   throw new IllegalArgumentException("Invalid identity security audit event");
  this.actorUsername=actorUsername;this.subjectUsername=subjectUsername;this.actorType=actorType;this.action=action;
  this.revokedRefreshTokenCount=count;this.tenantId=tenantId;this.resourceType=resourceType;this.resourceId=resourceId;
  this.reason=reason;this.outcome="SUCCESS";this.occurredAt=occurredAt;
 }
 public Long id(){return id;} public String actorUsername(){return actorUsername;} public String subjectUsername(){return subjectUsername;}
 public String actorType(){return actorType;} public String action(){return action;} public int revokedRefreshTokenCount(){return revokedRefreshTokenCount;}
 public Long tenantId(){return tenantId;} public String resourceType(){return resourceType;} public String resourceId(){return resourceId;}
 public String outcome(){return outcome;} public String reason(){return reason;} public Instant occurredAt(){return occurredAt;}
}
