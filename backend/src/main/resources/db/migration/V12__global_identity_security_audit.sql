-- Generalize the customer-only session-revocation ledger into one immutable identity security audit trail.
CREATE TABLE identity_security_audit_events (
 id BIGINT NOT NULL AUTO_INCREMENT,
 actor_username VARCHAR(100) NULL,
 subject_username VARCHAR(100) NOT NULL,
 actor_type VARCHAR(16) NOT NULL,
 action VARCHAR(64) NOT NULL,
 revoked_refresh_token_count INT NOT NULL DEFAULT 0,
 tenant_id BIGINT NULL,
 resource_type VARCHAR(40) NULL,
 resource_id VARCHAR(120) NULL,
 outcome VARCHAR(20) NOT NULL DEFAULT 'SUCCESS',
 reason VARCHAR(500) NULL,
 occurred_at TIMESTAMP(6) NOT NULL,
 PRIMARY KEY (id),
 KEY ix_identity_security_subject_time (subject_username,occurred_at,id),
 KEY ix_identity_security_actor_time (actor_username,occurred_at,id),
 KEY ix_identity_security_tenant_time (tenant_id,occurred_at,id),
 CONSTRAINT chk_identity_security_actor_type CHECK (actor_type IN ('SYSTEM','CUSTOMER','VENDOR','PLATFORM')),
 CONSTRAINT chk_identity_security_outcome CHECK (outcome IN ('SUCCESS','DENIED','FAILURE')),
 CONSTRAINT chk_identity_security_revoked_count CHECK (revoked_refresh_token_count>=0)
);
INSERT INTO identity_security_audit_events (
 actor_username,subject_username,actor_type,action,revoked_refresh_token_count,resource_type,outcome,reason,occurred_at
)
SELECT u.username,u.username,e.actor_type,e.action,e.revoked_refresh_token_count,'SESSION_FAMILY','SUCCESS',
 'Migrated from the customer session-revocation audit ledger',e.occurred_at
FROM identity_security_events e JOIN users u ON u.id=e.user_id;
-- Keep the original customer-only table for an additive compatibility period.
-- New writes use identity_security_audit_events; existing rows were copied above.
-- The new ledger intentionally has no user/tenant foreign keys, so history survives account removal.
