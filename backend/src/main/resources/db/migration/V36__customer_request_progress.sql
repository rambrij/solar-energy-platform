ALTER TABLE site_surveys ADD COLUMN customer_confirmed_at TIMESTAMP NULL;
ALTER TABLE site_surveys ADD COLUMN customer_summary VARCHAR(2000) NULL;

CREATE TABLE marketplace_enquiry_status_events (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  enquiry_id BIGINT NOT NULL,
  status VARCHAR(20) NOT NULL,
  occurred_at TIMESTAMP NOT NULL,
  KEY ix_enquiry_status_events_owner (tenant_id,enquiry_id,id),
  CONSTRAINT fk_enquiry_status_event_owner FOREIGN KEY (tenant_id,enquiry_id)
    REFERENCES marketplace_enquiries(tenant_id,id) ON DELETE CASCADE
);
