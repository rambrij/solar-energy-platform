ALTER TABLE pos_audit ADD COLUMN branch_id BIGINT NULL;
ALTER TABLE pos_audit ADD COLUMN session_id VARCHAR(36) NULL;
ALTER TABLE pos_audit ADD COLUMN terminal_reference VARCHAR(80) NULL;
ALTER TABLE pos_audit ADD COLUMN amount DECIMAL(19,2) NULL;
ALTER TABLE pos_audit ADD COLUMN reason VARCHAR(250) NOT NULL DEFAULT '';
ALTER TABLE pos_audit ADD COLUMN correlation_id VARCHAR(100) NULL;
ALTER TABLE pos_audit ADD COLUMN before_state TEXT NULL;
ALTER TABLE pos_audit ADD COLUMN after_state TEXT NULL;

CREATE INDEX ix_pos_audit_evidence
  ON pos_audit (tenant_id, branch_id, session_id, action, created_at, id);

CREATE TABLE pos_document_records (
  id VARCHAR(36) NOT NULL,
  tenant_id BIGINT NOT NULL,
  branch_id BIGINT NOT NULL,
  order_id VARCHAR(36) NOT NULL,
  document_type VARCHAR(16) NOT NULL,
  document_number VARCHAR(100) NOT NULL,
  original_document_id VARCHAR(36) NULL,
  issued_by VARCHAR(100) NOT NULL,
  issued_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  status VARCHAR(16) NOT NULL DEFAULT 'ISSUED',
  PRIMARY KEY (id),
  UNIQUE KEY uk_pos_document_tenant_id (tenant_id, id),
  UNIQUE KEY uk_pos_document_number (tenant_id, branch_id, document_type, document_number),
  UNIQUE KEY uk_pos_document_order_type (tenant_id, order_id, document_type),
  KEY ix_pos_document_order (tenant_id, branch_id, order_id, issued_at, id),
  CONSTRAINT fk_pos_document_order FOREIGN KEY (tenant_id, branch_id, order_id)
    REFERENCES orders (tenant_id, branch_id, id),
  CONSTRAINT fk_pos_document_actor FOREIGN KEY (tenant_id, branch_id, issued_by)
    REFERENCES employees (tenant_id, branch_id, username),
  CONSTRAINT fk_pos_document_original FOREIGN KEY (tenant_id, original_document_id)
    REFERENCES pos_document_records (tenant_id, id),
  CONSTRAINT chk_pos_document_type CHECK (document_type IN ('RECEIPT','TAX_INVOICE','CREDIT_NOTE')),
  CONSTRAINT chk_pos_document_status CHECK (status IN ('ISSUED','VOID')),
  CONSTRAINT chk_pos_document_number CHECK (CHAR_LENGTH(TRIM(document_number)) > 0)
);

CREATE TABLE pos_credit_notes (
  id VARCHAR(36) NOT NULL,
  tenant_id BIGINT NOT NULL,
  branch_id BIGINT NOT NULL,
  order_id VARCHAR(36) NOT NULL,
  document_id VARCHAR(36) NOT NULL,
  original_invoice_id VARCHAR(36) NULL,
  amount DECIMAL(19,2) NOT NULL,
  reason VARCHAR(250) NOT NULL,
  issued_by VARCHAR(100) NOT NULL,
  issued_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uk_pos_credit_note_document (tenant_id, document_id),
  KEY ix_pos_credit_note_order (tenant_id, branch_id, order_id, issued_at, id),
  CONSTRAINT fk_pos_credit_note_document FOREIGN KEY (tenant_id, document_id)
    REFERENCES pos_document_records (tenant_id, id),
  CONSTRAINT fk_pos_credit_note_order FOREIGN KEY (tenant_id, branch_id, order_id)
    REFERENCES orders (tenant_id, branch_id, id),
  CONSTRAINT fk_pos_credit_note_invoice FOREIGN KEY (tenant_id, original_invoice_id)
    REFERENCES pos_document_records (tenant_id, id),
  CONSTRAINT fk_pos_credit_note_actor FOREIGN KEY (tenant_id, branch_id, issued_by)
    REFERENCES employees (tenant_id, branch_id, username),
  CONSTRAINT chk_pos_credit_note_amount CHECK (amount > 0),
  CONSTRAINT chk_pos_credit_note_reason CHECK (CHAR_LENGTH(TRIM(reason)) > 0)
);

/*!80000 CREATE TRIGGER trg_pos_audit_no_update BEFORE UPDATE ON pos_audit FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'POS audit events are immutable' */;
/*!80000 CREATE TRIGGER trg_pos_audit_no_delete BEFORE DELETE ON pos_audit FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'POS audit events cannot be deleted' */;
/*!80000 CREATE TRIGGER trg_pos_document_records_no_update BEFORE UPDATE ON pos_document_records FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'POS document records are immutable' */;
/*!80000 CREATE TRIGGER trg_pos_document_records_no_delete BEFORE DELETE ON pos_document_records FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'POS document records cannot be deleted' */;
/*!80000 CREATE TRIGGER trg_pos_credit_notes_no_update BEFORE UPDATE ON pos_credit_notes FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'POS credit notes are immutable' */;
/*!80000 CREATE TRIGGER trg_pos_credit_notes_no_delete BEFORE DELETE ON pos_credit_notes FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'POS credit notes cannot be deleted' */;
