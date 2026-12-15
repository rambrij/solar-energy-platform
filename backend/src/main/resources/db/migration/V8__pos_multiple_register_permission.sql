INSERT INTO vendor_permission_catalogue(permission) VALUES ('POS_SESSION_OPEN_MULTIPLE');

CREATE INDEX ix_pos_sessions_cashier_state ON pos_sessions (tenant_id,cashier,state);
