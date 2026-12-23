-- Preserve immutable before/after snapshots for subscription-related platform changes.
ALTER TABLE platform_audit_events ADD COLUMN before_state TEXT NULL;
ALTER TABLE platform_audit_events ADD COLUMN after_state TEXT NULL;

-- Keep state snapshots and correlation on the tenant-linked lifecycle event record.
ALTER TABLE subscription_events ADD COLUMN before_state TEXT NULL;
ALTER TABLE subscription_events ADD COLUMN after_state TEXT NULL;
ALTER TABLE subscription_events ADD COLUMN correlation_id VARCHAR(100) NULL;
