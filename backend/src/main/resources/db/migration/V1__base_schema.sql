-- Canonical, consolidated schema baseline. This file preserves the original V1-V36 migration order.
-- Apply local-only sample data separately from db/local-migration/afterMigrateApplied__local_demo.sql.


-- Consolidated in original Flyway order from V1__base_schema.sql
CREATE TABLE `catalog_sequences` (
  `name` varchar(30) NOT NULL,
  `next_id` bigint NOT NULL,
  PRIMARY KEY (`name`)
);

CREATE TABLE `identity_sequence` (
  `id` int NOT NULL,
  `next_id` bigint NOT NULL,
  PRIMARY KEY (`id`)
);

CREATE TABLE `platform_permission_catalogue` (
  `permission` varchar(80) NOT NULL,
  PRIMARY KEY (`permission`)
);

CREATE TABLE `retail_sequences` (
  `name` varchar(30) NOT NULL,
  `next_id` bigint NOT NULL,
  PRIMARY KEY (`name`)
);

CREATE TABLE `subscription_plans` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `plan_key` varchar(80) NOT NULL,
  `display_name` varchar(120) NOT NULL,
  `active` BOOLEAN NOT NULL DEFAULT 1,
  `current_version` int NOT NULL,
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `version` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `plan_key` (`plan_key`)
);

CREATE TABLE `tenant_sequences` (
  `id` int NOT NULL,
  `next_id` bigint NOT NULL,
  PRIMARY KEY (`id`)
);

CREATE TABLE `tenants` (
  `id` bigint NOT NULL,
  `name` varchar(160) NOT NULL,
  `slug` varchar(100) DEFAULT NULL,
  `online_branch_id` bigint DEFAULT NULL,
  `lifecycle_status` varchar(20) NOT NULL DEFAULT 'PENDING',
  `legal_name` varchar(180) NOT NULL DEFAULT '',
  `contact_email` varchar(100) DEFAULT NULL,
  `contact_phone` varchar(30) DEFAULT NULL,
  `tax_identifier` varchar(40) DEFAULT NULL,
  `address` varchar(500) DEFAULT NULL,
  `initial_vendor_admin_username` varchar(100) DEFAULT NULL,
  `terms_accepted_at` timestamp NULL DEFAULT NULL,
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `version` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_slug` (`slug`),
  KEY `fk_vendor_online_branch` (`id`,`online_branch_id`),
  CONSTRAINT `chk_tenant_lifecycle` CHECK ((`lifecycle_status` in ('PENDING','UNDER_REVIEW','ACTIVE','SUSPENDED','CLOSED')))
);

CREATE TABLE `users` (
  `id` bigint NOT NULL,
  `username` varchar(100) NOT NULL,
  `password_hash` varchar(200) NOT NULL,
  `enabled` BOOLEAN NOT NULL,
  `platform_mfa_secret_enc` varchar(512) DEFAULT NULL,
  `platform_mfa_enrolled_at` timestamp NULL DEFAULT NULL,
  `platform_mfa_last_counter` bigint NOT NULL DEFAULT '-1',
  `platform_mfa_failed_attempts` int NOT NULL DEFAULT '0',
  `platform_mfa_locked_until` timestamp NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `username` (`username`)
);

CREATE TABLE `vendor_permission_catalogue` (
  `permission` varchar(80) NOT NULL,
  PRIMARY KEY (`permission`)
);

CREATE TABLE `branches` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `name` varchar(160) NOT NULL,
  `invoice_required` BOOLEAN NOT NULL DEFAULT 0,
  `receipt_sequence` bigint NOT NULL DEFAULT '0',
  `pos_return_window_days` int NOT NULL DEFAULT '0',
  `cash_refunds_enabled` BOOLEAN NOT NULL DEFAULT 0,
  `manual_tender_enabled` BOOLEAN NOT NULL DEFAULT 0,
  `upi_merchant_reference` varchar(80) DEFAULT NULL,
  `card_merchant_reference` varchar(80) DEFAULT NULL,
  `split_tender_enabled` BOOLEAN NOT NULL DEFAULT 0,
  `settings_version` bigint NOT NULL DEFAULT '0',
  `currency` varchar(3) NOT NULL DEFAULT 'INR',
  `buyer_details_required` BOOLEAN NOT NULL DEFAULT 0,
  `credit_notes_enabled` BOOLEAN NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `tenant_id` (`tenant_id`,`id`),
  CONSTRAINT `branches_ibfk_1` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`),
  CONSTRAINT `branches_chk_1` CHECK (((`pos_return_window_days` >= 0) and (`pos_return_window_days` <= 365)))
);

CREATE TABLE `catalog_categories` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `name` varchar(120) NOT NULL,
  `slug` varchar(100) NOT NULL,
  `active` BOOLEAN NOT NULL DEFAULT 1,
  `version` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `catalog_categories_tenant_id` (`tenant_id`,`id`),
  UNIQUE KEY `tenant_id_2` (`tenant_id`,`slug`),
  CONSTRAINT `catalog_categories_ibfk_1` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`)
);

CREATE TABLE `catalog_change_events` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `actor` varchar(100) NOT NULL,
  `action` varchar(40) NOT NULL,
  `resource_id` bigint NOT NULL,
  `reason` varchar(250) NOT NULL,
  `before_state` text NOT NULL,
  `after_state` text NOT NULL,
  `created_at` timestamp NOT NULL,
  PRIMARY KEY (`id`),
  KEY `catalog_change_events_tenant_id` (`tenant_id`),
  CONSTRAINT `catalog_change_events_ibfk_1` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`)
);

CREATE TABLE `catalog_discount_policy` (
  `tenant_id` bigint NOT NULL,
  `maximum_percent` decimal(5,2) NOT NULL,
  PRIMARY KEY (`tenant_id`),
  CONSTRAINT `catalog_discount_policy_ibfk_1` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`),
  CONSTRAINT `catalog_discount_policy_chk_1` CHECK (((`maximum_percent` >= 0) and (`maximum_percent` <= 100)))
);

CREATE TABLE `customer_profiles` (
  `id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `display_name` varchar(120) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `user_id` (`user_id`),
  CONSTRAINT `customer_profiles_ibfk_1` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`)
);

CREATE TABLE `identity_invitations` (
  `token_hash` varchar(64) NOT NULL,
  `username` varchar(100) NOT NULL,
  `expires_at` timestamp NOT NULL,
  `created_at` timestamp NOT NULL,
  `consumed_at` timestamp NULL DEFAULT NULL,
  PRIMARY KEY (`token_hash`),
  KEY `ix_invitation_user` (`username`,`expires_at`),
  CONSTRAINT `fk_invitation_user` FOREIGN KEY (`username`) REFERENCES `users` (`username`)
);

CREATE TABLE `identity_refresh_tokens` (
  `token_hash` varchar(64) NOT NULL,
  `username` varchar(100) NOT NULL,
  `family` varchar(36) NOT NULL,
  `expires_at` timestamp NOT NULL,
  `used_at` timestamp NULL DEFAULT NULL,
  `revoked` BOOLEAN NOT NULL DEFAULT 0,
  `mfa_verified` BOOLEAN NOT NULL DEFAULT 0,
  `actor_type` varchar(16) NOT NULL DEFAULT 'UNKNOWN',
  `tenant_id` bigint DEFAULT NULL,
  `membership_id` varchar(220) DEFAULT NULL,
  PRIMARY KEY (`token_hash`),
  KEY `ix_refresh_family` (`family`,`revoked`),
  KEY `ix_refresh_actor_scope` (`username`,`actor_type`,`tenant_id`,`membership_id`,`revoked`),
  CONSTRAINT `identity_refresh_tokens_ibfk_1` FOREIGN KEY (`username`) REFERENCES `users` (`username`)
);

CREATE TABLE `platform_audit_events` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `actor_username` varchar(100) NOT NULL,
  `action` varchar(80) NOT NULL,
  `resource_type` varchar(60) NOT NULL,
  `resource_id` varchar(100) DEFAULT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `reason` varchar(500) DEFAULT NULL,
  `outcome` varchar(20) NOT NULL,
  `correlation_id` varchar(100) DEFAULT NULL,
  `occurred_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `fk_platform_audit_actor` (`actor_username`),
  KEY `ix_platform_audit_time` (`occurred_at` DESC,`id` DESC),
  KEY `ix_platform_audit_tenant_time` (`tenant_id`,`occurred_at` DESC,`id` DESC),
  CONSTRAINT `fk_platform_audit_actor` FOREIGN KEY (`actor_username`) REFERENCES `users` (`username`),
  CONSTRAINT `fk_platform_audit_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`),
  CONSTRAINT `chk_platform_audit_outcome` CHECK ((`outcome` in ('SUCCESS','DENIED','FAILURE')))
);

CREATE TABLE `platform_configuration` (
  `config_key` varchar(100) NOT NULL,
  `category` varchar(60) NOT NULL,
  `plain_value` text,
  `secret_reference` varchar(255) DEFAULT NULL,
  `is_sensitive` BOOLEAN NOT NULL DEFAULT 0,
  `updated_by` varchar(100) NOT NULL,
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `version` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`config_key`),
  KEY `fk_platform_config_actor` (`updated_by`),
  CONSTRAINT `fk_platform_config_actor` FOREIGN KEY (`updated_by`) REFERENCES `users` (`username`),
  CONSTRAINT `chk_platform_config_secret` CHECK ((((`is_sensitive` = true) and (`plain_value` is null) and (`secret_reference` is not null)) or ((`is_sensitive` = false) and (`secret_reference` is null))))
);

CREATE TABLE `platform_mfa_enrollment_tokens` (
  `token_hash` varchar(64) NOT NULL,
  `username` varchar(100) NOT NULL,
  `expires_at` timestamp NOT NULL,
  `pending_secret_enc` varchar(512) DEFAULT NULL,
  `pending_expires_at` timestamp NULL DEFAULT NULL,
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`token_hash`),
  KEY `ix_platform_mfa_token_user` (`username`,`expires_at`),
  CONSTRAINT `fk_platform_mfa_token_user` FOREIGN KEY (`username`) REFERENCES `users` (`username`)
);

CREATE TABLE `platform_support_access` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint NOT NULL,
  `actor_username` varchar(100) NOT NULL,
  `purpose` varchar(500) NOT NULL,
  `ticket_reference` varchar(120) NOT NULL,
  `granted_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `expires_at` timestamp NOT NULL,
  `revoked_at` timestamp NULL DEFAULT NULL,
  `revoked_by` varchar(100) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `fk_support_actor` (`actor_username`),
  KEY `fk_support_revoker` (`revoked_by`),
  KEY `ix_support_active` (`tenant_id`,`actor_username`,`expires_at`,`revoked_at`),
  CONSTRAINT `fk_support_actor` FOREIGN KEY (`actor_username`) REFERENCES `users` (`username`),
  CONSTRAINT `fk_support_revoker` FOREIGN KEY (`revoked_by`) REFERENCES `users` (`username`),
  CONSTRAINT `fk_support_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`),
  CONSTRAINT `chk_support_expiry` CHECK ((`expires_at` > `granted_at`))
);

CREATE TABLE `platform_user_permissions` (
  `username` varchar(100) NOT NULL,
  `permission` varchar(60) NOT NULL,
  PRIMARY KEY (`username`,`permission`),
  KEY `fk_pup_permission_catalog` (`permission`),
  CONSTRAINT `fk_pup_permission_catalog` FOREIGN KEY (`permission`) REFERENCES `platform_permission_catalogue` (`permission`),
  CONSTRAINT `platform_user_permissions_ibfk_1` FOREIGN KEY (`username`) REFERENCES `users` (`username`),
  CONSTRAINT `chk_platform_permissions_v47` CHECK ((`permission` in ('PLATFORM_TENANT_VIEW','PLATFORM_TENANT_CREATE','PLATFORM_TENANT_UPDATE','PLATFORM_TENANT_REACTIVATE','PLATFORM_TENANT_SUSPEND','PLATFORM_TENANT_CLOSE','PLATFORM_PLAN_MANAGE','PLATFORM_SUBSCRIPTION_VIEW','PLATFORM_SUBSCRIPTION_ADJUST','PLATFORM_ANALYTICS_VIEW','PLATFORM_AUDIT_VIEW','PLATFORM_SUPPORT_ACCESS','PLATFORM_CONFIG_MANAGE','PLATFORM_IDENTITY_MANAGE')))
);

CREATE TABLE `pos_audit` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `actor` varchar(100) NOT NULL,
  `action` varchar(40) NOT NULL,
  `resource_id` varchar(36) NOT NULL,
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `pos_audit_tenant_id` (`tenant_id`),
  CONSTRAINT `pos_audit_ibfk_1` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`)
);

CREATE TABLE `products` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `sku` varchar(80) NOT NULL,
  `barcode` varchar(80) DEFAULT NULL,
  `name` varchar(160) NOT NULL,
  `price` decimal(19,2) NOT NULL,
  `tax_rate` decimal(5,2) NOT NULL,
  `published` BOOLEAN NOT NULL,
  `version` bigint NOT NULL DEFAULT '0',
  `brand` varchar(120) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `products_tenant_id` (`tenant_id`,`id`),
  UNIQUE KEY `products_tenant_id_2` (`tenant_id`,`sku`),
  UNIQUE KEY `products_tenant_barcode` (`tenant_id`,`barcode`),
  CONSTRAINT `products_ibfk_1` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`),
  CONSTRAINT `products_chk_1` CHECK ((`price` >= 0)),
  CONSTRAINT `products_chk_2` CHECK (((`tax_rate` >= 0) and (`tax_rate` <= 100)))
);

CREATE TABLE `subscription_plan_versions` (
  `plan_id` bigint NOT NULL,
  `version` int NOT NULL,
  `price` decimal(19,4) NOT NULL,
  `currency` varchar(3) NOT NULL,
  `billing_interval` varchar(12) NOT NULL,
  `max_users` int NOT NULL,
  `max_storage_mb` bigint NOT NULL,
  `max_branches` int NOT NULL,
  `max_warehouses` int NOT NULL,
  `entitlements` json NOT NULL,
  `trial_eligible` boolean NOT NULL DEFAULT FALSE,
  `grace_days` int NOT NULL,
  `tax_metadata` json NOT NULL,
  `invoice_description` varchar(500) NOT NULL,
  `created_by` varchar(100) NOT NULL,
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`plan_id`,`version`),
  KEY `fk_plan_version_actor` (`created_by`),
  CONSTRAINT `fk_plan_version_actor` FOREIGN KEY (`created_by`) REFERENCES `users` (`username`),
  CONSTRAINT `fk_plan_version_plan` FOREIGN KEY (`plan_id`) REFERENCES `subscription_plans` (`id`),
  CONSTRAINT `chk_plan_interval` CHECK ((`billing_interval` in ('MONTHLY','QUARTERLY','YEARLY'))),
  CONSTRAINT `chk_plan_trial_eligible` CHECK (`trial_eligible` IN (FALSE, TRUE)),
  CONSTRAINT `chk_plan_limits` CHECK (((`price` >= 0) and (`max_users` > 0) and (`max_storage_mb` >= 0) and (`max_branches` > 0) and (`max_warehouses` >= 0) and (`grace_days` >= 0)))
);

CREATE TABLE `branch_settings_events` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `actor` varchar(100) NOT NULL,
  `reason` varchar(250) NOT NULL,
  `before_state` text NOT NULL,
  `after_state` text NOT NULL,
  `created_at` timestamp NOT NULL,
  PRIMARY KEY (`id`),
  KEY `branch_settings_events_tenant_id` (`tenant_id`,`branch_id`),
  CONSTRAINT `branch_settings_events_ibfk_1` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `branches` (`tenant_id`, `id`)
);

CREATE TABLE `carts` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `customer_id` bigint NOT NULL,
  `state` varchar(16) NOT NULL,
  `active_customer_id` bigint GENERATED ALWAYS AS ((case when (`state` = 'ACTIVE') then `customer_id` else NULL end)),
  `version` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `carts_tenant_id` (`tenant_id`,`id`),
  UNIQUE KEY `active_customer_id` (`active_customer_id`),
  KEY `customer_id` (`customer_id`),
  CONSTRAINT `carts_ibfk_1` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`),
  CONSTRAINT `carts_ibfk_2` FOREIGN KEY (`customer_id`) REFERENCES `customer_profiles` (`id`),
  CONSTRAINT `carts_chk_1` CHECK ((`state` in ('ACTIVE','ARCHIVED')))
);

CREATE TABLE `catalog_promotion_audit` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `product_id` bigint NOT NULL,
  `previous_percent` decimal(5,2) NOT NULL,
  `new_percent` decimal(5,2) NOT NULL,
  `actor` varchar(100) NOT NULL,
  `reason` varchar(250) NOT NULL,
  `created_at` timestamp NOT NULL,
  PRIMARY KEY (`id`),
  KEY `ix_promotion_history` (`tenant_id`,`product_id`,`created_at`,`id`),
  CONSTRAINT `catalog_promotion_audit_ibfk_1` FOREIGN KEY (`tenant_id`, `product_id`) REFERENCES `products` (`tenant_id`, `id`)
);

CREATE TABLE `catalog_promotions` (
  `tenant_id` bigint NOT NULL,
  `product_id` bigint NOT NULL,
  `percent` decimal(5,2) NOT NULL,
  `updated_by` varchar(100) NOT NULL,
  `reason` varchar(250) NOT NULL,
  `updated_at` timestamp NOT NULL,
  PRIMARY KEY (`tenant_id`,`product_id`),
  CONSTRAINT `catalog_promotions_ibfk_1` FOREIGN KEY (`tenant_id`, `product_id`) REFERENCES `products` (`tenant_id`, `id`),
  CONSTRAINT `catalog_promotions_chk_1` CHECK (((`percent` >= 0) and (`percent` <= 100)))
);

CREATE TABLE `employees` (
  `username` varchar(100) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `enabled` BOOLEAN NOT NULL,
  PRIMARY KEY (`username`),
  UNIQUE KEY `employees_tenant_id` (`tenant_id`,`branch_id`,`username`),
  UNIQUE KEY `uk_employee_tenant_username` (`tenant_id`,`username`),
  CONSTRAINT `employees_ibfk_1` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `branches` (`tenant_id`, `id`),
  CONSTRAINT `fk_employee_global_identity` FOREIGN KEY (`username`) REFERENCES `users` (`username`)
);

CREATE TABLE `pos_stock_locations` (
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `stock_location_id` bigint NOT NULL,
  `location_code` varchar(40) NOT NULL,
  `display_name` varchar(160) NOT NULL,
  `active` BOOLEAN NOT NULL DEFAULT 1,
  PRIMARY KEY (`tenant_id`,`branch_id`),
  UNIQUE KEY `stock_location_id` (`stock_location_id`),
  UNIQUE KEY `pos_stock_locations_tenant_id` (`tenant_id`,`branch_id`,`stock_location_id`),
  CONSTRAINT `fk_pos_stock_location_branch` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `branches` (`tenant_id`, `id`),
  CONSTRAINT `chk_pos_stock_location_branch_key` CHECK ((`stock_location_id` = `branch_id`)),
  CONSTRAINT `chk_pos_stock_location_code` CHECK ((`location_code` = 'POS_DEFAULT'))
);

CREATE TABLE `product_categories` (
  `tenant_id` bigint NOT NULL,
  `product_id` bigint NOT NULL,
  `category_id` bigint NOT NULL,
  PRIMARY KEY (`tenant_id`,`product_id`),
  KEY `product_categories_tenant_id` (`tenant_id`,`category_id`),
  CONSTRAINT `product_categories_ibfk_1` FOREIGN KEY (`tenant_id`, `product_id`) REFERENCES `products` (`tenant_id`, `id`),
  CONSTRAINT `product_categories_ibfk_2` FOREIGN KEY (`tenant_id`, `category_id`) REFERENCES `catalog_categories` (`tenant_id`, `id`)
);

CREATE TABLE `tenant_customers` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `customer_id` bigint NOT NULL,
  `consent_at` timestamp NOT NULL,
  `provenance` varchar(40) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `tenant_customers_tenant_id` (`tenant_id`,`customer_id`),
  UNIQUE KEY `tenant_customers_tenant_id_2` (`tenant_id`,`id`),
  KEY `tenant_customers_customer_id` (`customer_id`),
  CONSTRAINT `tenant_customers_ibfk_1` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`),
  CONSTRAINT `tenant_customers_ibfk_2` FOREIGN KEY (`customer_id`) REFERENCES `customer_profiles` (`id`)
);

CREATE TABLE `tenant_subscriptions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint NOT NULL,
  `plan_id` bigint NOT NULL,
  `plan_version` int NOT NULL,
  `status` varchar(30) NOT NULL,
  `billing_period_start` date NOT NULL,
  `billing_period_end` date NOT NULL,
  `grace_until` timestamp NULL DEFAULT NULL,
  `billing_anchor` date DEFAULT NULL,
  `terms_snapshot` json NOT NULL,
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `version` bigint NOT NULL DEFAULT '0',
  `active_tenant_id` bigint GENERATED ALWAYS AS ((case when (`status` in ('PENDING','ACTIVE','PAST_DUE','GRACE_PERIOD','SUSPENDED','CANCEL_AT_PERIOD_END')) then `tenant_id` else NULL end)),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_subscription_tenant_id` (`tenant_id`,`id`),
  UNIQUE KEY `uk_tenant_effective_subscription` (`active_tenant_id`),
  KEY `fk_subscription_plan_version` (`plan_id`,`plan_version`),
  KEY `ix_subscription_tenant_history` (`tenant_id`,`created_at` DESC,`id` DESC),
  KEY `ix_subscription_grace_expiry` (`status`,`grace_until`,`id`),
  KEY `ix_subscription_mock_renewal` (`status`,`billing_period_end`,`id`),
  CONSTRAINT `fk_subscription_plan_version` FOREIGN KEY (`plan_id`, `plan_version`) REFERENCES `subscription_plan_versions` (`plan_id`, `version`),
  CONSTRAINT `fk_subscription_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`),
  CONSTRAINT `chk_subscription_status` CHECK ((`status` in ('PENDING','ACTIVE','PAST_DUE','GRACE_PERIOD','SUSPENDED','CANCEL_AT_PERIOD_END','CANCELLED','EXPIRED')))
);

CREATE TABLE `cart_items` (
  `tenant_id` bigint NOT NULL,
  `cart_id` varchar(36) NOT NULL,
  `product_id` bigint NOT NULL,
  `quantity` int NOT NULL,
  PRIMARY KEY (`tenant_id`,`cart_id`,`product_id`),
  KEY `cart_items_tenant_id` (`tenant_id`,`product_id`),
  CONSTRAINT `cart_items_ibfk_1` FOREIGN KEY (`tenant_id`, `cart_id`) REFERENCES `carts` (`tenant_id`, `id`),
  CONSTRAINT `cart_items_ibfk_2` FOREIGN KEY (`tenant_id`, `product_id`) REFERENCES `products` (`tenant_id`, `id`),
  CONSTRAINT `cart_items_chk_1` CHECK (((`quantity` > 0) and (`quantity` <= 10000)))
);

CREATE TABLE `catalog_stock` (
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `product_id` bigint NOT NULL,
  `available` int NOT NULL,
  PRIMARY KEY (`tenant_id`,`branch_id`,`product_id`),
  KEY `catalog_stock_tenant_id` (`tenant_id`,`product_id`),
  KEY `ix_catalog_stock_available` (`tenant_id`,`branch_id`,`available`),
  CONSTRAINT `catalog_stock_ibfk_1` FOREIGN KEY (`tenant_id`, `product_id`) REFERENCES `products` (`tenant_id`, `id`),
  CONSTRAINT `catalog_stock_ibfk_2` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `branches` (`tenant_id`, `id`),
  CONSTRAINT `fk_catalog_stock_pos_stock_location` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `pos_stock_locations` (`tenant_id`, `branch_id`),
  CONSTRAINT `catalog_stock_chk_1` CHECK ((`available` >= 0))
);

CREATE TABLE `inventory` (
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `product_id` bigint NOT NULL,
  `quantity` int NOT NULL,
  `reserved` int NOT NULL DEFAULT '0',
  PRIMARY KEY (`tenant_id`,`branch_id`,`product_id`),
  KEY `inventory_tenant_id` (`tenant_id`,`product_id`),
  CONSTRAINT `fk_inventory_pos_stock_location` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `pos_stock_locations` (`tenant_id`, `branch_id`),
  CONSTRAINT `inventory_ibfk_1` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `branches` (`tenant_id`, `id`),
  CONSTRAINT `inventory_ibfk_2` FOREIGN KEY (`tenant_id`, `product_id`) REFERENCES `products` (`tenant_id`, `id`),
  CONSTRAINT `chk_reserved_stock` CHECK (((`reserved` >= 0) and (`reserved` <= `quantity`))),
  CONSTRAINT `inventory_chk_1` CHECK ((`quantity` >= 0))
);

CREATE TABLE `inventory_receipts` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `product_id` bigint NOT NULL,
  `quantity` int NOT NULL,
  `actor` varchar(100) NOT NULL,
  `reason` varchar(250) NOT NULL,
  `command_key` varchar(80) NOT NULL,
  `available_after` int NOT NULL,
  `created_at` timestamp NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `inventory_receipts_tenant_id` (`tenant_id`,`branch_id`,`command_key`),
  KEY `inventory_receipts_tenant_id_2` (`tenant_id`,`product_id`),
  KEY `inventory_receipts_history` (`tenant_id`,`branch_id`,`created_at`,`id`),
  CONSTRAINT `fk_inventory_receipts_pos_stock_location` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `pos_stock_locations` (`tenant_id`, `branch_id`),
  CONSTRAINT `inventory_receipts_ibfk_1` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `branches` (`tenant_id`, `id`),
  CONSTRAINT `inventory_receipts_ibfk_2` FOREIGN KEY (`tenant_id`, `product_id`) REFERENCES `products` (`tenant_id`, `id`),
  CONSTRAINT `inventory_receipts_chk_1` CHECK ((`quantity` > 0)),
  CONSTRAINT `inventory_receipts_chk_2` CHECK ((`available_after` >= 0))
);

CREATE TABLE `registers` (
  `id` bigint NOT NULL,
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `registers_tenant_id` (`tenant_id`,`branch_id`,`id`),
  CONSTRAINT `fk_registers_pos_stock_location` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `pos_stock_locations` (`tenant_id`, `branch_id`),
  CONSTRAINT `registers_ibfk_1` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `branches` (`tenant_id`, `id`)
);

CREATE TABLE `report_export_audit` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `actor` varchar(100) NOT NULL,
  `report_kind` varchar(24) NOT NULL,
  `from_date` date NOT NULL,
  `to_date` date NOT NULL,
  `channel` varchar(16) NOT NULL,
  `row_count` int NOT NULL,
  `content_sha256` varchar(64) NOT NULL,
  `reason` varchar(250) NOT NULL,
  `created_at` timestamp NOT NULL,
  PRIMARY KEY (`id`),
  KEY `report_export_audit_tenant_id` (`tenant_id`,`branch_id`,`actor`),
  KEY `ix_report_export_scope` (`tenant_id`,`branch_id`,`created_at`,`id`),
  CONSTRAINT `report_export_audit_ibfk_1` FOREIGN KEY (`tenant_id`, `branch_id`, `actor`) REFERENCES `employees` (`tenant_id`, `branch_id`, `username`),
  CONSTRAINT `report_export_audit_chk_1` CHECK ((`report_kind` in ('SALES','CASH_REFUNDS'))),
  CONSTRAINT `report_export_audit_chk_2` CHECK ((`channel` in ('ALL','ONLINE','IN_STORE','CASH_ONLY'))),
  CONSTRAINT `report_export_audit_chk_3` CHECK (((`row_count` > 0) and (`row_count` <= 5000))),
  CONSTRAINT `report_export_audit_chk_4` CHECK ((`from_date` <= `to_date`))
);

CREATE TABLE `subscription_events` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint NOT NULL,
  `subscription_id` bigint NOT NULL,
  `old_status` varchar(30) DEFAULT NULL,
  `new_status` varchar(30) NOT NULL,
  `actor_username` varchar(100) NOT NULL,
  `reason` varchar(500) NOT NULL,
  `occurred_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `fk_sub_event_subscription` (`subscription_id`),
  KEY `fk_sub_event_actor` (`actor_username`),
  KEY `fk_sub_event_subscription_owner` (`tenant_id`,`subscription_id`),
  CONSTRAINT `fk_sub_event_actor` FOREIGN KEY (`actor_username`) REFERENCES `users` (`username`),
  CONSTRAINT `fk_sub_event_subscription` FOREIGN KEY (`subscription_id`) REFERENCES `tenant_subscriptions` (`id`),
  CONSTRAINT `fk_sub_event_subscription_owner` FOREIGN KEY (`tenant_id`, `subscription_id`) REFERENCES `tenant_subscriptions` (`tenant_id`, `id`),
  CONSTRAINT `fk_sub_event_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`)
);

CREATE TABLE `subscription_invoices` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint NOT NULL,
  `subscription_id` bigint NOT NULL,
  `invoice_number` varchar(100) NOT NULL,
  `billing_period_start` date NOT NULL,
  `billing_period_end` date NOT NULL,
  `currency` varchar(3) NOT NULL,
  `plan_snapshot` json NOT NULL,
  `subtotal` decimal(19,4) NOT NULL,
  `tax_amount` decimal(19,4) NOT NULL,
  `total` decimal(19,4) NOT NULL,
  `status` varchar(20) NOT NULL,
  `due_at` timestamp NOT NULL,
  `issued_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `mock_next_attempt_at` timestamp NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `invoice_number` (`invoice_number`),
  UNIQUE KEY `uk_sub_invoice_tenant_id` (`tenant_id`,`id`),
  KEY `fk_sub_invoice_subscription` (`subscription_id`),
  KEY `ix_sub_invoice_tenant_date` (`tenant_id`,`issued_at` DESC,`id` DESC),
  KEY `ix_sub_invoice_mock_retry` (`mock_next_attempt_at`,`subscription_id`),
  KEY `fk_sub_invoice_subscription_owner` (`tenant_id`,`subscription_id`),
  CONSTRAINT `fk_sub_invoice_subscription` FOREIGN KEY (`subscription_id`) REFERENCES `tenant_subscriptions` (`id`),
  CONSTRAINT `fk_sub_invoice_subscription_owner` FOREIGN KEY (`tenant_id`, `subscription_id`) REFERENCES `tenant_subscriptions` (`tenant_id`, `id`),
  CONSTRAINT `fk_sub_invoice_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`),
  CONSTRAINT `chk_sub_invoice_status` CHECK ((`status` in ('OPEN','PAID','VOID','UNCOLLECTIBLE')))
);

CREATE TABLE `vendor_access_audit_events` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint NOT NULL,
  `actor_username` varchar(100) NOT NULL,
  `subject_username` varchar(100) DEFAULT NULL,
  `resource_type` varchar(40) NOT NULL,
  `resource_id` varchar(120) DEFAULT NULL,
  `action` varchar(60) NOT NULL,
  `reason` varchar(500) NOT NULL,
  `correlation_id` varchar(100) DEFAULT NULL,
  `occurred_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `fk_vendor_access_audit_actor` (`tenant_id`,`actor_username`),
  KEY `fk_vendor_access_audit_subject` (`tenant_id`,`subject_username`),
  KEY `ix_vendor_access_audit_tenant_time` (`tenant_id`,`occurred_at` DESC,`id` DESC),
  CONSTRAINT `fk_vendor_access_audit_actor` FOREIGN KEY (`tenant_id`, `actor_username`) REFERENCES `employees` (`tenant_id`, `username`),
  CONSTRAINT `fk_vendor_access_audit_subject` FOREIGN KEY (`tenant_id`, `subject_username`) REFERENCES `employees` (`tenant_id`, `username`),
  CONSTRAINT `fk_vendor_access_audit_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`)
);

CREATE TABLE `vendor_roles` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint NOT NULL,
  `role_key` varchar(120) NOT NULL,
  `display_name` varchar(120) NOT NULL,
  `active` BOOLEAN NOT NULL DEFAULT 1,
  `created_by` varchar(100) NOT NULL,
  `updated_by` varchar(100) NOT NULL,
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `version` bigint NOT NULL DEFAULT '0',
  `template_key` varchar(80) DEFAULT NULL,
  `template_version` int DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_vendor_role_tenant_key` (`tenant_id`,`role_key`),
  UNIQUE KEY `uk_vendor_role_tenant_id` (`tenant_id`,`id`),
  KEY `fk_vendor_role_created_by` (`tenant_id`,`created_by`),
  KEY `fk_vendor_role_updated_by` (`tenant_id`,`updated_by`),
  CONSTRAINT `fk_vendor_role_created_by` FOREIGN KEY (`tenant_id`, `created_by`) REFERENCES `employees` (`tenant_id`, `username`),
  CONSTRAINT `fk_vendor_role_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`),
  CONSTRAINT `fk_vendor_role_updated_by` FOREIGN KEY (`tenant_id`, `updated_by`) REFERENCES `employees` (`tenant_id`, `username`),
  CONSTRAINT `chk_role_template_origin` CHECK ((((`template_key` is null) and (`template_version` is null)) or ((`template_key` is not null) and (`template_version` is not null) and (`template_version` > 0))))
);

CREATE TABLE `employee_register_assignments` (
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `username` varchar(100) NOT NULL,
  `register_id` bigint NOT NULL,
  `active` BOOLEAN NOT NULL DEFAULT 1,
  `assigned_by` varchar(100) NOT NULL,
  `assigned_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `revoked_by` varchar(100) DEFAULT NULL,
  `revoked_at` timestamp NULL DEFAULT NULL,
  PRIMARY KEY (`tenant_id`,`username`,`register_id`),
  KEY `fk_employee_register_register` (`tenant_id`,`branch_id`,`register_id`),
  KEY `fk_employee_register_assigned_by` (`tenant_id`,`assigned_by`),
  KEY `fk_employee_register_revoked_by` (`tenant_id`,`revoked_by`),
  KEY `ix_employee_register_active` (`tenant_id`,`branch_id`,`username`,`active`),
  CONSTRAINT `fk_employee_register_assigned_by` FOREIGN KEY (`tenant_id`, `assigned_by`) REFERENCES `employees` (`tenant_id`, `username`),
  CONSTRAINT `fk_employee_register_employee` FOREIGN KEY (`tenant_id`, `branch_id`, `username`) REFERENCES `employees` (`tenant_id`, `branch_id`, `username`),
  CONSTRAINT `fk_employee_register_register` FOREIGN KEY (`tenant_id`, `branch_id`, `register_id`) REFERENCES `registers` (`tenant_id`, `branch_id`, `id`),
  CONSTRAINT `fk_employee_register_revoked_by` FOREIGN KEY (`tenant_id`, `revoked_by`) REFERENCES `employees` (`tenant_id`, `username`)
);

CREATE TABLE `employee_role_assignments` (
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `username` varchar(100) NOT NULL,
  `role_id` bigint NOT NULL,
  `active` BOOLEAN NOT NULL DEFAULT 1,
  `assigned_by` varchar(100) NOT NULL,
  `assigned_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `revoked_by` varchar(100) DEFAULT NULL,
  `revoked_at` timestamp NULL DEFAULT NULL,
  PRIMARY KEY (`tenant_id`,`username`,`role_id`),
  KEY `fk_employee_role_employee` (`tenant_id`,`branch_id`,`username`),
  KEY `fk_employee_role_role` (`tenant_id`,`role_id`),
  KEY `fk_employee_role_assigned_by` (`tenant_id`,`assigned_by`),
  KEY `fk_employee_role_revoked_by` (`tenant_id`,`revoked_by`),
  KEY `ix_employee_role_active` (`tenant_id`,`username`,`active`),
  CONSTRAINT `fk_employee_role_assigned_by` FOREIGN KEY (`tenant_id`, `assigned_by`) REFERENCES `employees` (`tenant_id`, `username`),
  CONSTRAINT `fk_employee_role_employee` FOREIGN KEY (`tenant_id`, `branch_id`, `username`) REFERENCES `employees` (`tenant_id`, `branch_id`, `username`),
  CONSTRAINT `fk_employee_role_revoked_by` FOREIGN KEY (`tenant_id`, `revoked_by`) REFERENCES `employees` (`tenant_id`, `username`),
  CONSTRAINT `fk_employee_role_role` FOREIGN KEY (`tenant_id`, `role_id`) REFERENCES `vendor_roles` (`tenant_id`, `id`)
);

CREATE TABLE `pos_sessions` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `cashier` varchar(100) NOT NULL,
  `register_id` bigint NOT NULL,
  `state` varchar(16) NOT NULL,
  `opening_float` decimal(19,2) NOT NULL,
  `active_register` bigint GENERATED ALWAYS AS ((case when (`state` = 'OPEN') then `register_id` else NULL end)),
  `expected_cash` decimal(19,2) DEFAULT NULL,
  `counted_cash` decimal(19,2) DEFAULT NULL,
  `closed_at` timestamp NULL DEFAULT NULL,
  `cash_variance` decimal(19,2) DEFAULT NULL,
  `variance_reason` varchar(250) DEFAULT NULL,
  `close_request_id` varchar(36) DEFAULT NULL,
  `close_requested_at` timestamp NULL DEFAULT NULL,
  `reviewed_by` varchar(100) DEFAULT NULL,
  `review_reason` varchar(250) DEFAULT NULL,
  `reviewed_at` timestamp NULL DEFAULT NULL,
  `active_register_guard` bigint GENERATED ALWAYS AS ((case when (`state` in ('OPEN','CLOSING')) then `register_id` else NULL end)),
  PRIMARY KEY (`id`),
  UNIQUE KEY `pos_sessions_tenant_id_2` (`tenant_id`,`branch_id`,`cashier`,`id`),
  UNIQUE KEY `uk_pos_session_tenant_branch_id` (`tenant_id`,`branch_id`,`id`),
  UNIQUE KEY `pos_sessions_tenant_id` (`tenant_id`,`active_register`),
  UNIQUE KEY `uk_session_open_closing_register` (`tenant_id`,`active_register_guard`),
  KEY `fk_session_reviewer` (`tenant_id`,`branch_id`,`reviewed_by`),
  KEY `ix_own_closed_shift` (`tenant_id`,`branch_id`,`cashier`,`state`,`closed_at`,`id`),
  KEY `ix_register_availability` (`tenant_id`,`branch_id`,`register_id`,`state`),
  CONSTRAINT `fk_pos_sessions_stock_location` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `pos_stock_locations` (`tenant_id`, `branch_id`),
  CONSTRAINT `fk_session_reviewer` FOREIGN KEY (`tenant_id`, `branch_id`, `reviewed_by`) REFERENCES `employees` (`tenant_id`, `branch_id`, `username`),
  CONSTRAINT `pos_sessions_ibfk_1` FOREIGN KEY (`tenant_id`, `branch_id`, `cashier`) REFERENCES `employees` (`tenant_id`, `branch_id`, `username`),
  CONSTRAINT `pos_sessions_ibfk_2` FOREIGN KEY (`tenant_id`, `branch_id`, `register_id`) REFERENCES `registers` (`tenant_id`, `branch_id`, `id`),
  CONSTRAINT `chk_session_independent_review` CHECK (((`reviewed_by` is null) or (`reviewed_by` <> `cashier`))),
  CONSTRAINT `pos_sessions_chk_1` CHECK ((`opening_float` >= 0))
);

CREATE TABLE `subscription_payments` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint NOT NULL,
  `subscription_invoice_id` bigint NOT NULL,
  `provider` varchar(60) NOT NULL,
  `platform_merchant_reference` varchar(160) NOT NULL,
  `provider_payment_reference` varchar(160) DEFAULT NULL,
  `idempotency_key` varchar(100) NOT NULL,
  `amount` decimal(19,4) NOT NULL,
  `currency` varchar(3) NOT NULL,
  `status` varchar(24) NOT NULL,
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `confirmed_at` timestamp NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `provider` (`provider`,`idempotency_key`),
  KEY `fk_sub_payment_invoice` (`subscription_invoice_id`),
  KEY `ix_sub_payment_tenant_date` (`tenant_id`,`created_at` DESC,`id` DESC),
  KEY `fk_sub_payment_invoice_owner` (`tenant_id`,`subscription_invoice_id`),
  CONSTRAINT `fk_sub_payment_invoice` FOREIGN KEY (`subscription_invoice_id`) REFERENCES `subscription_invoices` (`id`),
  CONSTRAINT `fk_sub_payment_invoice_owner` FOREIGN KEY (`tenant_id`, `subscription_invoice_id`) REFERENCES `subscription_invoices` (`tenant_id`, `id`),
  CONSTRAINT `fk_sub_payment_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`),
  CONSTRAINT `chk_sub_payment_status` CHECK ((`status` in ('CREATED','PENDING','SUCCEEDED','FAILED','CANCELLED','REFUNDED')))
);

CREATE TABLE `vendor_role_permissions` (
  `tenant_id` bigint NOT NULL,
  `role_id` bigint NOT NULL,
  `permission` varchar(80) NOT NULL,
  `created_by` varchar(100) NOT NULL,
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`tenant_id`,`role_id`,`permission`),
  KEY `fk_vendor_role_permission_actor` (`tenant_id`,`created_by`),
  KEY `fk_vrp_permission_catalog` (`permission`),
  CONSTRAINT `fk_vendor_role_permission_actor` FOREIGN KEY (`tenant_id`, `created_by`) REFERENCES `employees` (`tenant_id`, `username`),
  CONSTRAINT `fk_vendor_role_permission_role` FOREIGN KEY (`tenant_id`, `role_id`) REFERENCES `vendor_roles` (`tenant_id`, `id`),
  CONSTRAINT `fk_vrp_permission_catalog` FOREIGN KEY (`permission`) REFERENCES `vendor_permission_catalogue` (`permission`),
  CONSTRAINT `chk_vendor_role_permission_no_platform` CHECK ((not((`permission` like 'PLATFORM_%'))))
);

CREATE TABLE `orders` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint DEFAULT NULL,
  `cashier` varchar(100) DEFAULT NULL,
  `session_id` varchar(36) DEFAULT NULL,
  `customer_id` bigint DEFAULT NULL,
  `sales_channel` varchar(16) NOT NULL,
  `idempotency_key` varchar(80) NOT NULL,
  `request_hash` varchar(64) NOT NULL,
  `total` decimal(19,2) NOT NULL,
  `cash_received` decimal(19,2) DEFAULT NULL,
  `change_given` decimal(19,2) DEFAULT NULL,
  `receipt_number` bigint DEFAULT NULL,
  `tax_invoice` BOOLEAN NOT NULL,
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `status` varchar(24) NOT NULL DEFAULT 'PAID',
  `expires_at` timestamp NULL DEFAULT NULL,
  `stock_branch_id` bigint DEFAULT NULL,
  `draft_owner` varchar(80) DEFAULT NULL,
  `invoice_requested` BOOLEAN NOT NULL DEFAULT 0,
  `cancellation_reason` varchar(250) DEFAULT NULL,
  `status_changed_at` timestamp(6) NULL DEFAULT NULL,
  `receipt_seller_name` varchar(160) DEFAULT NULL,
  `receipt_outlet_name` varchar(160) DEFAULT NULL,
  `payment_method` varchar(16) NOT NULL DEFAULT 'CASH',
  `payment_reference` varchar(80) DEFAULT NULL,
  `discount_reason` varchar(250) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `orders_tenant_id` (`tenant_id`,`id`),
  UNIQUE KEY `orders_tenant_id_2` (`tenant_id`,`idempotency_key`),
  UNIQUE KEY `tenant_id_3` (`tenant_id`,`branch_id`,`receipt_number`),
  UNIQUE KEY `uk_active_draft_owner` (`tenant_id`,`draft_owner`),
  UNIQUE KEY `uk_customer_order_key` (`customer_id`,`idempotency_key`),
  UNIQUE KEY `uk_order_return_branch` (`tenant_id`,`branch_id`,`id`),
  UNIQUE KEY `uk_orders_tenant_branch_session_id` (`tenant_id`,`branch_id`,`session_id`,`id`),
  UNIQUE KEY `uk_orders_tenant_branch_cashier_session_id` (`tenant_id`,`branch_id`,`cashier`,`session_id`,`id`),
  UNIQUE KEY `uk_orders_stock_branch_id` (`tenant_id`,`stock_branch_id`,`id`),
  KEY `ix_draft_expiry` (`status`,`expires_at`),
  KEY `ix_customer_order_history` (`customer_id`,`sales_channel`,`created_at`,`id`),
  KEY `ix_branch_order_history` (`tenant_id`,`branch_id`,`sales_channel`,`created_at`,`id`),
  CONSTRAINT `fk_online_customer` FOREIGN KEY (`customer_id`) REFERENCES `customer_profiles` (`id`),
  CONSTRAINT `fk_order_stock_branch` FOREIGN KEY (`tenant_id`, `stock_branch_id`) REFERENCES `branches` (`tenant_id`, `id`),
  CONSTRAINT `fk_orders_inventory_stock_location` FOREIGN KEY (`tenant_id`, `stock_branch_id`) REFERENCES `pos_stock_locations` (`tenant_id`, `branch_id`),
  CONSTRAINT `fk_orders_pos_branch_stock_location` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `pos_stock_locations` (`tenant_id`, `branch_id`),
  CONSTRAINT `orders_ibfk_1` FOREIGN KEY (`tenant_id`, `branch_id`, `cashier`, `session_id`) REFERENCES `pos_sessions` (`tenant_id`, `branch_id`, `cashier`, `id`),
  CONSTRAINT `chk_order_channel_context` CHECK ((((`sales_channel` = 'ONLINE') and (`customer_id` is not null) and (`branch_id` is null) and (`cashier` is null) and (`session_id` is null) and (`cash_received` is null) and (`change_given` is null) and (`receipt_number` is null)) or ((`sales_channel` = 'IN_STORE') and (`branch_id` is not null) and (`cashier` is not null) and (`session_id` is not null) and ((`status` <> 'PAID') or ((`cash_received` is not null) and (`change_given` is not null) and (`receipt_number` is not null)))))),
  CONSTRAINT `chk_order_draft_state` CHECK ((`status` in ('DRAFT','PAID','CANCELLED','EXPIRED'))),
  CONSTRAINT `chk_pos_order_uses_its_branch_stock` CHECK (((`sales_channel` <> 'IN_STORE') or ((`stock_branch_id` is not null) and (`branch_id` = `stock_branch_id`)))),
  CONSTRAINT `chk_sale_cash_amount` CHECK (((`status` <> 'PAID') or (`sales_channel` = 'ONLINE') or ((`payment_method` = 'CASH') and ((`cash_received` - `change_given`) = `total`)) or ((`payment_method` in ('UPI','CARD')) and (`cash_received` = 0) and (`change_given` = 0)) or ((`payment_method` = 'SPLIT') and (`cash_received` >= `change_given`) and ((`cash_received` - `change_given`) <= `total`)))),
  CONSTRAINT `chk_sale_payment_method` CHECK ((`payment_method` in ('CASH','MOCK_UPI','MOCK_CARD','UPI','CARD','SPLIT'))),
  CONSTRAINT `chk_terminal_receipt_reference` CHECK (((`payment_method` not in ('UPI','CARD')) or ((`sales_channel` = 'IN_STORE') and (`payment_reference` is not null))))
);

CREATE TABLE `pos_cash_movements` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `cashier` varchar(100) NOT NULL,
  `session_id` varchar(36) NOT NULL,
  `movement_type` varchar(16) NOT NULL,
  `amount` decimal(19,2) NOT NULL,
  `reason` varchar(250) NOT NULL,
  `idempotency_key` varchar(80) NOT NULL,
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `pos_cash_movements_tenant_id` (`tenant_id`,`session_id`,`idempotency_key`),
  KEY `fk_cash_movement_session` (`tenant_id`,`branch_id`,`cashier`,`session_id`),
  CONSTRAINT `fk_cash_movement_session` FOREIGN KEY (`tenant_id`, `branch_id`, `cashier`, `session_id`) REFERENCES `pos_sessions` (`tenant_id`, `branch_id`, `cashier`, `id`),
  CONSTRAINT `chk_cash_movement_amount` CHECK ((`amount` > 0)),
  CONSTRAINT `chk_cash_movement_reason` CHECK ((char_length(trim(`reason`)) > 0)),
  CONSTRAINT `chk_cash_movement_type` CHECK ((`movement_type` in ('CASH_IN','CASH_OUT','SAFE_DROP')))
);

CREATE TABLE `pos_shift_reviews` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `cashier` varchar(100) NOT NULL,
  `session_id` varchar(36) NOT NULL,
  `close_request_id` varchar(36) NOT NULL,
  `reviewer` varchar(100) NOT NULL,
  `decision` varchar(24) NOT NULL,
  `reason` varchar(250) NOT NULL,
  `variance_reason` varchar(250) NOT NULL,
  `expected_cash` decimal(19,2) NOT NULL,
  `counted_cash` decimal(19,2) NOT NULL,
  `cash_variance` decimal(19,2) NOT NULL,
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `pos_shift_reviews_tenant_id` (`tenant_id`,`session_id`,`close_request_id`),
  KEY `pos_shift_reviews_tenant_id_2` (`tenant_id`,`branch_id`,`cashier`,`session_id`),
  KEY `pos_shift_reviews_tenant_id_3` (`tenant_id`,`branch_id`,`reviewer`),
  CONSTRAINT `pos_shift_reviews_ibfk_1` FOREIGN KEY (`tenant_id`, `branch_id`, `cashier`, `session_id`) REFERENCES `pos_sessions` (`tenant_id`, `branch_id`, `cashier`, `id`),
  CONSTRAINT `pos_shift_reviews_ibfk_2` FOREIGN KEY (`tenant_id`, `branch_id`, `reviewer`) REFERENCES `employees` (`tenant_id`, `branch_id`, `username`),
  CONSTRAINT `pos_shift_reviews_chk_1` CHECK ((`decision` in ('APPROVE','RETURN_FOR_CORRECTION'))),
  CONSTRAINT `pos_shift_reviews_chk_2` CHECK ((char_length(trim(`reason`)) > 0)),
  CONSTRAINT `pos_shift_reviews_chk_3` CHECK ((`reviewer` <> `cashier`))
);

CREATE TABLE `inventory_ledger` (
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `product_id` bigint NOT NULL,
  `order_id` varchar(36) NOT NULL,
  `quantity_delta` int NOT NULL,
  PRIMARY KEY (`tenant_id`,`order_id`,`product_id`),
  KEY `ix_inventory_ledger_location_owner` (`tenant_id`,`branch_id`,`product_id`),
  KEY `ix_inventory_ledger_location_order` (`tenant_id`,`branch_id`,`order_id`),
  CONSTRAINT `fk_inventory_ledger_order_stock_branch` FOREIGN KEY (`tenant_id`, `branch_id`, `order_id`) REFERENCES `orders` (`tenant_id`, `stock_branch_id`, `id`),
  CONSTRAINT `fk_inventory_ledger_pos_stock_location` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `pos_stock_locations` (`tenant_id`, `branch_id`),
  CONSTRAINT `inventory_ledger_ibfk_1` FOREIGN KEY (`tenant_id`, `order_id`) REFERENCES `orders` (`tenant_id`, `id`),
  CONSTRAINT `inventory_ledger_ibfk_2` FOREIGN KEY (`tenant_id`, `branch_id`, `product_id`) REFERENCES `inventory` (`tenant_id`, `branch_id`, `product_id`)
);

CREATE TABLE `order_buyer_snapshots` (
  `tenant_id` bigint NOT NULL,
  `order_id` varchar(36) NOT NULL,
  `name` varchar(160) DEFAULT NULL,
  `contact` varchar(160) DEFAULT NULL,
  `tax_id` varchar(80) DEFAULT NULL,
  `address` varchar(1000) DEFAULT NULL,
  `captured_at` timestamp NOT NULL,
  PRIMARY KEY (`tenant_id`,`order_id`),
  CONSTRAINT `order_buyer_snapshots_ibfk_1` FOREIGN KEY (`tenant_id`, `order_id`) REFERENCES `orders` (`tenant_id`, `id`)
);

CREATE TABLE `order_items` (
  `tenant_id` bigint NOT NULL,
  `order_id` varchar(36) NOT NULL,
  `product_id` bigint NOT NULL,
  `name` varchar(160) NOT NULL,
  `quantity` int NOT NULL,
  `price` decimal(19,2) NOT NULL,
  `tax_rate` decimal(5,2) NOT NULL,
  `tax` decimal(19,2) NOT NULL,
  `total` decimal(19,2) NOT NULL,
  `list_price` decimal(19,2) NOT NULL DEFAULT '0.00',
  `discount` decimal(19,2) NOT NULL DEFAULT '0.00',
  `discount_percent` decimal(5,2) NOT NULL DEFAULT '0.00',
  `manual_discount` decimal(19,2) NOT NULL DEFAULT '0.00',
  PRIMARY KEY (`tenant_id`,`order_id`,`product_id`),
  KEY `order_items_tenant_id` (`tenant_id`,`product_id`),
  CONSTRAINT `order_items_ibfk_1` FOREIGN KEY (`tenant_id`, `order_id`) REFERENCES `orders` (`tenant_id`, `id`),
  CONSTRAINT `order_items_ibfk_2` FOREIGN KEY (`tenant_id`, `product_id`) REFERENCES `products` (`tenant_id`, `id`),
  CONSTRAINT `chk_order_discount` CHECK (((`list_price` >= `price`) and (`discount` >= 0) and (`discount` = (((`list_price` - `price`) * `quantity`) + `manual_discount`)) and (`manual_discount` <= (`price` * `quantity`)) and (`discount_percent` >= 0) and (`discount_percent` <= 100))),
  CONSTRAINT `order_items_chk_1` CHECK ((`quantity` > 0)),
  CONSTRAINT `order_items_chk_2` CHECK ((`manual_discount` >= 0))
);

CREATE TABLE `pos_active_drafts` (
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `cashier` varchar(100) NOT NULL,
  `session_id` varchar(36) NOT NULL,
  `order_reference` varchar(36) NOT NULL,
  PRIMARY KEY (`tenant_id`,`order_reference`),
  KEY `pos_active_drafts_session` (`tenant_id`,`branch_id`,`cashier`,`session_id`),
  KEY `fk_pos_active_draft_order` (`tenant_id`,`branch_id`,`cashier`,`session_id`,`order_reference`),
  CONSTRAINT `fk_pos_active_draft_order` FOREIGN KEY (`tenant_id`, `branch_id`, `cashier`, `session_id`, `order_reference`) REFERENCES `orders` (`tenant_id`, `branch_id`, `cashier`, `session_id`, `id`),
  CONSTRAINT `pos_active_drafts_ibfk_1` FOREIGN KEY (`tenant_id`, `branch_id`, `cashier`, `session_id`) REFERENCES `pos_sessions` (`tenant_id`, `branch_id`, `cashier`, `id`)
);

CREATE TABLE `pos_customer_challenges` (
  `token_hash` varchar(64) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `order_id` varchar(36) NOT NULL,
  `expires_at` timestamp NOT NULL,
  `approved_customer_id` bigint DEFAULT NULL,
  PRIMARY KEY (`token_hash`),
  KEY `approved_customer_id` (`approved_customer_id`),
  KEY `ix_customer_challenge_order` (`tenant_id`,`order_id`),
  CONSTRAINT `pos_customer_challenges_ibfk_1` FOREIGN KEY (`tenant_id`, `order_id`) REFERENCES `orders` (`tenant_id`, `id`),
  CONSTRAINT `pos_customer_challenges_ibfk_2` FOREIGN KEY (`approved_customer_id`) REFERENCES `customer_profiles` (`id`)
);

CREATE TABLE `pos_drawer_tenders` (
  `id` varchar(80) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `session_id` varchar(36) NOT NULL,
  `order_reference` varchar(36) NOT NULL,
  `cash_received` decimal(19,2) NOT NULL,
  `change_given` decimal(19,2) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `pos_drawer_tenders_session` (`tenant_id`,`branch_id`,`session_id`),
  KEY `fk_pos_drawer_tender_order` (`tenant_id`,`branch_id`,`session_id`,`order_reference`),
  CONSTRAINT `fk_pos_drawer_tender_branch` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `branches` (`tenant_id`, `id`),
  CONSTRAINT `fk_pos_drawer_tender_order` FOREIGN KEY (`tenant_id`, `branch_id`, `session_id`, `order_reference`) REFERENCES `orders` (`tenant_id`, `branch_id`, `session_id`, `id`),
  CONSTRAINT `fk_pos_drawer_tender_session` FOREIGN KEY (`tenant_id`, `branch_id`, `session_id`) REFERENCES `pos_sessions` (`tenant_id`, `branch_id`, `id`),
  CONSTRAINT `pos_drawer_tenders_ibfk_1` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`),
  CONSTRAINT `pos_drawer_tenders_chk_1` CHECK (((`cash_received` >= 0) and (`change_given` >= 0) and (`change_given` <= `cash_received`)))
);

CREATE TABLE `pos_returns` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `order_id` varchar(36) NOT NULL,
  `requester` varchar(100) NOT NULL,
  `session_id` varchar(36) NOT NULL,
  `idempotency_key` varchar(80) NOT NULL,
  `request_hash` varchar(64) NOT NULL,
  `reason` varchar(250) NOT NULL,
  `proof` varchar(32) NOT NULL,
  `proof_note` varchar(250) NOT NULL,
  `state` varchar(16) NOT NULL,
  `created_at` timestamp NOT NULL,
  `reviewed_by` varchar(100) DEFAULT NULL,
  `review_reason` varchar(250) DEFAULT NULL,
  `reviewed_at` timestamp NULL DEFAULT NULL,
  `inspected_by` varchar(100) DEFAULT NULL,
  `inspection_hash` varchar(64) DEFAULT NULL,
  `inspected_at` timestamp NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `pos_returns_tenant_id` (`tenant_id`,`id`),
  UNIQUE KEY `pos_returns_tenant_id_2` (`tenant_id`,`branch_id`,`id`),
  UNIQUE KEY `pos_returns_tenant_id_3` (`tenant_id`,`id`,`order_id`),
  UNIQUE KEY `tenant_id_4` (`tenant_id`,`idempotency_key`),
  KEY `tenant_id_5` (`tenant_id`,`branch_id`,`order_id`),
  KEY `tenant_id_6` (`tenant_id`,`branch_id`,`requester`,`session_id`),
  KEY `ix_branch_return_queue` (`tenant_id`,`branch_id`,`state`,`created_at`,`id`),
  KEY `ix_return_queue` (`tenant_id`,`branch_id`,`created_at`,`id`),
  CONSTRAINT `pos_returns_ibfk_1` FOREIGN KEY (`tenant_id`, `branch_id`, `order_id`) REFERENCES `orders` (`tenant_id`, `branch_id`, `id`),
  CONSTRAINT `pos_returns_ibfk_2` FOREIGN KEY (`tenant_id`, `branch_id`, `requester`, `session_id`) REFERENCES `pos_sessions` (`tenant_id`, `branch_id`, `cashier`, `id`),
  CONSTRAINT `pos_returns_chk_1` CHECK ((`proof` in ('ORIGINAL_RECEIPT','ORDER_AND_ITEM_VERIFIED'))),
  CONSTRAINT `pos_returns_chk_2` CHECK ((`state` in ('REQUESTED','APPROVED','REJECTED','INSPECTED'))),
  CONSTRAINT `pos_returns_chk_3` CHECK (((`reviewed_by` is null) or (`reviewed_by` <> `requester`))),
  CONSTRAINT `pos_returns_chk_4` CHECK (((`inspected_by` is null) or (`inspected_by` <> `requester`))),
  CONSTRAINT `pos_returns_chk_5` CHECK ((((`state` = 'REQUESTED') and (`reviewed_by` is null) and (`inspected_by` is null)) or ((`state` in ('APPROVED','REJECTED')) and (`reviewed_by` is not null) and (`review_reason` is not null) and (`reviewed_at` is not null) and (`inspected_by` is null)) or ((`state` = 'INSPECTED') and (`reviewed_by` is not null) and (`inspected_by` is not null) and (`inspection_hash` is not null) and (`inspected_at` is not null))))
);

CREATE TABLE `receipt_document_audit` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `order_id` varchar(36) NOT NULL,
  `actor` varchar(100) NOT NULL,
  `reason` varchar(250) NOT NULL,
  `content_sha256` varchar(64) NOT NULL,
  `content_length` int NOT NULL,
  `created_at` timestamp(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `receipt_document_audit_tenant_id_2` (`tenant_id`,`branch_id`,`actor`),
  KEY `ix_receipt_document_scope` (`tenant_id`,`branch_id`,`order_id`,`created_at`,`id`),
  CONSTRAINT `receipt_document_audit_ibfk_1` FOREIGN KEY (`tenant_id`, `branch_id`, `order_id`) REFERENCES `orders` (`tenant_id`, `branch_id`, `id`),
  CONSTRAINT `receipt_document_audit_ibfk_2` FOREIGN KEY (`tenant_id`, `branch_id`, `actor`) REFERENCES `employees` (`tenant_id`, `branch_id`, `username`),
  CONSTRAINT `receipt_document_audit_chk_1` CHECK (((`content_length` > 0) and (`content_length` <= 2000000)))
);

CREATE TABLE `stock_reservations` (
  `tenant_id` bigint NOT NULL,
  `order_id` varchar(36) NOT NULL,
  `product_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `quantity` int NOT NULL,
  `state` varchar(16) NOT NULL,
  `expires_at` timestamp NOT NULL,
  PRIMARY KEY (`tenant_id`,`order_id`,`product_id`),
  KEY `ix_stock_reservations_location_owner` (`tenant_id`,`branch_id`,`product_id`),
  KEY `ix_stock_reservations_location_order` (`tenant_id`,`branch_id`,`order_id`),
  CONSTRAINT `fk_stock_reservations_order_stock_branch` FOREIGN KEY (`tenant_id`, `branch_id`, `order_id`) REFERENCES `orders` (`tenant_id`, `stock_branch_id`, `id`),
  CONSTRAINT `fk_stock_reservations_pos_stock_location` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `pos_stock_locations` (`tenant_id`, `branch_id`),
  CONSTRAINT `stock_reservations_ibfk_1` FOREIGN KEY (`tenant_id`, `order_id`) REFERENCES `orders` (`tenant_id`, `id`),
  CONSTRAINT `stock_reservations_ibfk_2` FOREIGN KEY (`tenant_id`, `branch_id`, `product_id`) REFERENCES `inventory` (`tenant_id`, `branch_id`, `product_id`),
  CONSTRAINT `stock_reservations_chk_1` CHECK ((`quantity` > 0)),
  CONSTRAINT `stock_reservations_chk_2` CHECK ((`state` in ('HELD','RELEASED','CONSUMED')))
);

CREATE TABLE `vendor_invoices` (
  `tenant_id` bigint NOT NULL,
  `order_id` varchar(36) NOT NULL,
  `invoice_number` varchar(100) NOT NULL,
  `seller_name` varchar(160) NOT NULL,
  `outlet_name` varchar(160) NOT NULL,
  `total` decimal(19,2) NOT NULL,
  `issued_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`tenant_id`,`order_id`),
  UNIQUE KEY `vendor_invoices_tenant_id` (`tenant_id`,`invoice_number`),
  CONSTRAINT `vendor_invoices_ibfk_1` FOREIGN KEY (`tenant_id`, `order_id`) REFERENCES `orders` (`tenant_id`, `id`)
);

CREATE TABLE `vendor_payment_attempts` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `order_id` varchar(36) NOT NULL,
  `method` varchar(8) NOT NULL,
  `merchant_account` varchar(80) NOT NULL,
  `state` varchar(48) NOT NULL,
  `amount` decimal(19,2) NOT NULL,
  `created_at` timestamp NOT NULL,
  `confirmed_at` timestamp NULL DEFAULT NULL,
  `provider_reference` varchar(80) DEFAULT NULL,
  `origin` varchar(24) NOT NULL DEFAULT 'ONLINE_MOCK',
  `evidence_reference` varchar(100) DEFAULT NULL,
  `reviewed_by` varchar(100) DEFAULT NULL,
  `review_reason` varchar(250) DEFAULT NULL,
  `reviewed_at` timestamp NULL DEFAULT NULL,
  `idempotency_key` varchar(80) NOT NULL,
  `request_hash` varchar(64) NOT NULL,
  `cash_received` decimal(19,2) DEFAULT NULL,
  `change_given` decimal(19,2) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tender_key` (`tenant_id`,`order_id`,`idempotency_key`),
  KEY `ix_terminal_review` (`tenant_id`,`origin`,`state`,`created_at`),
  KEY `ix_tenders_order` (`tenant_id`,`order_id`),
  CONSTRAINT `vendor_payment_attempts_ibfk_1` FOREIGN KEY (`tenant_id`, `order_id`) REFERENCES `orders` (`tenant_id`, `id`),
  CONSTRAINT `chk_cash_tender` CHECK (((`origin` <> 'POS_CASH') or ((`method` = 'CASH') and (`state` = 'CONFIRMED') and (`cash_received` >= `amount`) and (`change_given` >= 0) and ((`cash_received` - `change_given`) = `amount`)))),
  CONSTRAINT `chk_tender_method` CHECK ((`method` in ('UPI','CARD','CASH'))),
  CONSTRAINT `chk_tender_origin` CHECK ((`origin` in ('ONLINE_MOCK','POS_TERMINAL','POS_CASH'))),
  CONSTRAINT `chk_tender_state` CHECK ((`state` in ('PENDING','PENDING_VERIFICATION','CONFIRMED','FAILED','UNKNOWN_RECONCILIATION_REQUIRED'))),
  CONSTRAINT `chk_terminal_evidence` CHECK (((`origin` <> 'POS_TERMINAL') or (`state` not in ('CONFIRMED','FAILED')) or ((`reviewed_by` is not null) and (`reviewed_at` is not null) and (`provider_reference` is not null) and (`evidence_reference` is not null) and (`review_reason` is not null)))),
  CONSTRAINT `vendor_payment_attempts_chk_3` CHECK ((`amount` >= 0))
);

CREATE TABLE `pos_cash_refunds` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `return_id` varchar(36) NOT NULL,
  `order_id` varchar(36) NOT NULL,
  `original_receipt` bigint NOT NULL,
  `cashier` varchar(100) NOT NULL,
  `return_requester` varchar(100) NOT NULL,
  `session_id` varchar(36) NOT NULL,
  `idempotency_key` varchar(80) NOT NULL,
  `request_hash` varchar(64) NOT NULL,
  `quote_hash` varchar(64) NOT NULL,
  `amount` decimal(19,2) NOT NULL,
  `reason` varchar(250) NOT NULL,
  `paid_at` timestamp NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `pos_cash_refunds_tenant_id` (`tenant_id`,`id`),
  UNIQUE KEY `pos_cash_refunds_tenant_id_2` (`tenant_id`,`id`,`order_id`),
  UNIQUE KEY `pos_cash_refunds_tenant_id_3` (`tenant_id`,`return_id`),
  UNIQUE KEY `pos_cash_refunds_tenant_id_4` (`tenant_id`,`idempotency_key`),
  KEY `pos_cash_refunds_tenant_id_5` (`tenant_id`,`branch_id`,`return_id`),
  KEY `pos_cash_refunds_tenant_id_6` (`tenant_id`,`branch_id`,`order_id`),
  KEY `tenant_id_7` (`tenant_id`,`branch_id`,`cashier`,`session_id`),
  KEY `ix_refund_drawer` (`tenant_id`,`session_id`),
  KEY `ix_refund_branch_paid` (`tenant_id`,`branch_id`,`paid_at`,`id`),
  CONSTRAINT `pos_cash_refunds_ibfk_1` FOREIGN KEY (`tenant_id`, `branch_id`, `return_id`) REFERENCES `pos_returns` (`tenant_id`, `branch_id`, `id`),
  CONSTRAINT `pos_cash_refunds_ibfk_2` FOREIGN KEY (`tenant_id`, `branch_id`, `order_id`) REFERENCES `orders` (`tenant_id`, `branch_id`, `id`),
  CONSTRAINT `pos_cash_refunds_ibfk_3` FOREIGN KEY (`tenant_id`, `branch_id`, `cashier`, `session_id`) REFERENCES `pos_sessions` (`tenant_id`, `branch_id`, `cashier`, `id`),
  CONSTRAINT `pos_cash_refunds_chk_1` CHECK ((`amount` > 0)),
  CONSTRAINT `pos_cash_refunds_chk_2` CHECK ((`cashier` <> `return_requester`))
);

CREATE TABLE `pos_return_events` (
  `id` varchar(36) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `return_id` varchar(36) NOT NULL,
  `actor` varchar(100) NOT NULL,
  `action` varchar(16) NOT NULL,
  `note` varchar(250) NOT NULL,
  `created_at` timestamp NOT NULL,
  PRIMARY KEY (`id`),
  KEY `ix_return_event_timeline` (`tenant_id`,`return_id`,`created_at`,`id`),
  CONSTRAINT `pos_return_events_ibfk_1` FOREIGN KEY (`tenant_id`, `return_id`) REFERENCES `pos_returns` (`tenant_id`, `id`)
);

CREATE TABLE `pos_return_items` (
  `tenant_id` bigint NOT NULL,
  `return_id` varchar(36) NOT NULL,
  `order_id` varchar(36) NOT NULL,
  `product_id` bigint NOT NULL,
  `name` varchar(160) NOT NULL,
  `quantity` int NOT NULL,
  `received_condition` varchar(16) DEFAULT NULL,
  `disposition` varchar(16) DEFAULT NULL,
  `inspection_note` varchar(250) DEFAULT NULL,
  PRIMARY KEY (`tenant_id`,`return_id`,`product_id`),
  KEY `pos_return_items_tenant_id` (`tenant_id`,`return_id`,`order_id`),
  KEY `ix_original_return_items` (`tenant_id`,`order_id`,`product_id`),
  CONSTRAINT `pos_return_items_ibfk_1` FOREIGN KEY (`tenant_id`, `return_id`, `order_id`) REFERENCES `pos_returns` (`tenant_id`, `id`, `order_id`),
  CONSTRAINT `pos_return_items_ibfk_2` FOREIGN KEY (`tenant_id`, `order_id`, `product_id`) REFERENCES `order_items` (`tenant_id`, `order_id`, `product_id`),
  CONSTRAINT `pos_return_items_chk_1` CHECK ((`quantity` > 0)),
  CONSTRAINT `pos_return_items_chk_2` CHECK ((((`received_condition` is null) and (`disposition` is null)) or ((`received_condition` in ('SELLABLE','DAMAGED','INCOMPLETE')) and (`disposition` in ('RESTOCK','QUARANTINE')) and (`inspection_note` is not null) and ((`disposition` <> 'RESTOCK') or (`received_condition` = 'SELLABLE')))))
);

CREATE TABLE `inventory_return_dispositions` (
  `tenant_id` bigint NOT NULL,
  `branch_id` bigint NOT NULL,
  `return_id` varchar(36) NOT NULL,
  `product_id` bigint NOT NULL,
  `quantity` int NOT NULL,
  `disposition` varchar(16) NOT NULL,
  `received_condition` varchar(16) NOT NULL,
  `actor` varchar(100) NOT NULL,
  `created_at` timestamp NOT NULL,
  PRIMARY KEY (`tenant_id`,`return_id`,`product_id`),
  KEY `inventory_return_dispositions_tenant_id` (`tenant_id`,`branch_id`,`return_id`),
  KEY `ix_return_dispositions_location_owner` (`tenant_id`,`branch_id`,`product_id`),
  CONSTRAINT `fk_return_dispositions_pos_stock_location` FOREIGN KEY (`tenant_id`, `branch_id`) REFERENCES `pos_stock_locations` (`tenant_id`, `branch_id`),
  CONSTRAINT `inventory_return_dispositions_ibfk_1` FOREIGN KEY (`tenant_id`, `branch_id`, `return_id`) REFERENCES `pos_returns` (`tenant_id`, `branch_id`, `id`),
  CONSTRAINT `inventory_return_dispositions_ibfk_2` FOREIGN KEY (`tenant_id`, `return_id`, `product_id`) REFERENCES `pos_return_items` (`tenant_id`, `return_id`, `product_id`),
  CONSTRAINT `inventory_return_dispositions_ibfk_3` FOREIGN KEY (`tenant_id`, `branch_id`, `product_id`) REFERENCES `inventory` (`tenant_id`, `branch_id`, `product_id`),
  CONSTRAINT `inventory_return_dispositions_chk_1` CHECK ((`quantity` > 0)),
  CONSTRAINT `inventory_return_dispositions_chk_2` CHECK ((`disposition` in ('RESTOCK','QUARANTINE'))),
  CONSTRAINT `inventory_return_dispositions_chk_3` CHECK ((`received_condition` in ('SELLABLE','DAMAGED','INCOMPLETE'))),
  CONSTRAINT `inventory_return_dispositions_chk_4` CHECK (((`disposition` <> 'RESTOCK') or (`received_condition` = 'SELLABLE')))
);

CREATE TABLE `pos_cash_refund_items` (
  `tenant_id` bigint NOT NULL,
  `refund_id` varchar(36) NOT NULL,
  `return_id` varchar(36) NOT NULL,
  `order_id` varchar(36) NOT NULL,
  `product_id` bigint NOT NULL,
  `name` varchar(160) NOT NULL,
  `quantity` int NOT NULL,
  `net` decimal(19,2) NOT NULL,
  `tax` decimal(19,2) NOT NULL,
  `amount` decimal(19,2) NOT NULL,
  PRIMARY KEY (`tenant_id`,`refund_id`,`product_id`),
  KEY `pos_cash_refund_items_tenant_id` (`tenant_id`,`refund_id`,`order_id`),
  KEY `pos_cash_refund_items_tenant_id_2` (`tenant_id`,`return_id`,`product_id`),
  KEY `ix_refund_original_items` (`tenant_id`,`order_id`,`product_id`),
  CONSTRAINT `pos_cash_refund_items_ibfk_1` FOREIGN KEY (`tenant_id`, `refund_id`, `order_id`) REFERENCES `pos_cash_refunds` (`tenant_id`, `id`, `order_id`),
  CONSTRAINT `pos_cash_refund_items_ibfk_2` FOREIGN KEY (`tenant_id`, `return_id`, `product_id`) REFERENCES `pos_return_items` (`tenant_id`, `return_id`, `product_id`),
  CONSTRAINT `pos_cash_refund_items_ibfk_3` FOREIGN KEY (`tenant_id`, `order_id`, `product_id`) REFERENCES `order_items` (`tenant_id`, `order_id`, `product_id`),
  CONSTRAINT `pos_cash_refund_items_chk_1` CHECK ((`quantity` > 0)),
  CONSTRAINT `pos_cash_refund_items_chk_2` CHECK ((`net` >= 0)),
  CONSTRAINT `pos_cash_refund_items_chk_3` CHECK ((`tax` >= 0)),
  CONSTRAINT `pos_cash_refund_items_chk_4` CHECK ((`amount` = (`net` + `tax`)))
);

ALTER TABLE tenants ADD CONSTRAINT `fk_vendor_online_branch` FOREIGN KEY (`id`, `online_branch_id`) REFERENCES `branches` (`tenant_id`, `id`);

INSERT INTO platform_permission_catalogue (permission) VALUES
  ('PLATFORM_ANALYTICS_VIEW'),
  ('PLATFORM_AUDIT_VIEW'),
  ('PLATFORM_CONFIG_MANAGE'),
  ('PLATFORM_IDENTITY_MANAGE'),
  ('PLATFORM_PLAN_MANAGE'),
  ('PLATFORM_SUBSCRIPTION_ADJUST'),
  ('PLATFORM_SUBSCRIPTION_VIEW'),
  ('PLATFORM_SUPPORT_ACCESS'),
  ('PLATFORM_TENANT_CLOSE'),
  ('PLATFORM_TENANT_CREATE'),
  ('PLATFORM_TENANT_REACTIVATE'),
  ('PLATFORM_TENANT_SUSPEND'),
  ('PLATFORM_TENANT_UPDATE'),
  ('PLATFORM_TENANT_VIEW');

INSERT INTO vendor_permission_catalogue (permission) VALUES
  ('CATALOG_PROMOTION_MANAGE'),
  ('INVENTORY_RECEIVE'),
  ('INVENTORY_VIEW'),
  ('POS_CASHIER_REPORT_VIEW'),
  ('POS_CASH_IN'),
  ('POS_CASH_OUT'),
  ('POS_DISCOUNT_APPLY'),
  ('POS_DISCOUNT_APPROVE'),
  ('POS_DISCOUNT_OVERRIDE'),
  ('POS_RECEIPT_REPRINT'),
  ('POS_RECEIPT_VIEW'),
  ('POS_REFUND_APPROVE'),
  ('POS_REFUND_CASH_RECORD'),
  ('POS_REFUND_PRINT'),
  ('POS_REFUND_VIEW'),
  ('POS_REPORT_EXPORT'),
  ('POS_REPORT_VIEW'),
  ('POS_RETURN_APPROVE'),
  ('POS_RETURN_AUDIT_VIEW'),
  ('POS_RETURN_CREATE'),
  ('POS_RETURN_INSPECT'),
  ('POS_RETURN_VIEW'),
  ('POS_SAFE_DROP'),
  ('POS_SALE_CANCEL'),
  ('POS_SALE_CREATE'),
  ('POS_SESSION_CLOSE'),
  ('POS_SESSION_OPEN'),
  ('POS_SESSION_REOPEN'),
  ('POS_SETTINGS_MANAGE'),
  ('POS_SHIFT_VARIANCE_APPROVE'),
  ('POS_TENDER_CASH_RECORD'),
  ('POS_TENDER_EXTERNAL_RECORD'),
  ('POS_TENDER_MANUAL_VERIFY'),
  ('POS_VIEW'),
  ('PRICE_UPDATE'),
  ('PRICE_VIEW'),
  ('PRODUCT_ARCHIVE'),
  ('PRODUCT_CREATE'),
  ('PRODUCT_UPDATE'),
  ('PRODUCT_VIEW'),
  ('ROLE_ASSIGN'),
  ('ROLE_CREATE'),
  ('ROLE_UPDATE'),
  ('ROLE_VIEW'),
  ('USER_CREATE'),
  ('USER_DISABLE'),
  ('USER_UPDATE'),
  ('USER_VIEW');

INSERT INTO retail_sequences (name, next_id) VALUES ('REGISTER', 1), ('BRANCH', 1);

INSERT INTO catalog_sequences (name, next_id) VALUES ('CATEGORY', 1), ('PRODUCT', 1);

INSERT INTO tenant_sequences (id, next_id) VALUES (1, 1);

INSERT INTO identity_sequence (id, next_id) VALUES (1, 1);

-- Non-login system identity preserves the existing subscription audit actor foreign key.
INSERT INTO users (id, username, password_hash, enabled)
VALUES (0, 'system:subscription-grace-expiry', '!', FALSE),
       (-1, 'system:subscription-mock-billing', '!', FALSE);

/*!80000 CREATE TRIGGER `trg_platform_audit_no_update` BEFORE UPDATE ON `platform_audit_events` FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Platform audit events are immutable' */;

/*!80000 CREATE TRIGGER `trg_platform_audit_no_delete` BEFORE DELETE ON `platform_audit_events` FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Platform audit events cannot be deleted' */;


-- Consolidated in original Flyway order from V2__vendor_private_crm_notes.sql
INSERT INTO vendor_permission_catalogue (permission) VALUES
  ('CUSTOMER_RELATION_VIEW'), ('CRM_NOTE_VIEW'), ('CRM_NOTE_CREATE'), ('CRM_NOTE_UPDATE');

CREATE TABLE vendor_customer_crm_notes (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  tenant_customer_id VARCHAR(36) NOT NULL,
  note_text VARCHAR(2000) NOT NULL,
  created_by VARCHAR(100) NOT NULL,
  updated_by VARCHAR(100) NOT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_vendor_customer_crm_note_tenant_id (tenant_id, id),
  KEY ix_vendor_customer_crm_note_customer (tenant_id, tenant_customer_id, created_at, id),
  CONSTRAINT fk_vendor_crm_note_relationship FOREIGN KEY (tenant_id, tenant_customer_id)
    REFERENCES tenant_customers (tenant_id, id),
  CONSTRAINT fk_vendor_crm_note_created_by FOREIGN KEY (tenant_id, created_by)
    REFERENCES employees (tenant_id, username),
  CONSTRAINT fk_vendor_crm_note_updated_by FOREIGN KEY (tenant_id, updated_by)
    REFERENCES employees (tenant_id, username),
  CONSTRAINT chk_vendor_crm_note_nonblank CHECK (CHAR_LENGTH(TRIM(note_text)) > 0)
);

INSERT INTO vendor_role_permissions (tenant_id, role_id, permission, created_by)
SELECT r.tenant_id, r.id, p.permission, r.updated_by
FROM vendor_roles r
CROSS JOIN (
  SELECT 'CUSTOMER_RELATION_VIEW' AS permission
  UNION ALL SELECT 'CRM_NOTE_VIEW'
  UNION ALL SELECT 'CRM_NOTE_CREATE'
  UNION ALL SELECT 'CRM_NOTE_UPDATE'
) p
LEFT JOIN vendor_role_permissions existing
  ON existing.tenant_id = r.tenant_id
 AND existing.role_id = r.id
 AND existing.permission = p.permission
WHERE r.template_key = 'VENDOR_ADMIN'
  AND r.template_version = 1
  AND existing.permission IS NULL;

INSERT INTO vendor_access_audit_events
  (tenant_id, actor_username, resource_type, resource_id, action, reason)
SELECT r.tenant_id, r.updated_by, 'ROLE_PERMISSION', CAST(r.id AS CHAR),
       'CRM_PERMISSION_MIGRATED',
       'Vendor-private CRM permissions added to the standard Vendor Admin role'
FROM vendor_roles r
WHERE r.template_key = 'VENDOR_ADMIN'
  AND r.template_version = 1;


-- Consolidated in original Flyway order from V3__customer_other_session_revocation_audit.sql
CREATE TABLE identity_security_events (
 id BIGINT NOT NULL AUTO_INCREMENT,
 user_id BIGINT NOT NULL,
 actor_type VARCHAR(16) NOT NULL,
 action VARCHAR(64) NOT NULL,
 revoked_refresh_token_count INT NOT NULL,
 occurred_at TIMESTAMP(6) NOT NULL,
 PRIMARY KEY (id),
 KEY ix_identity_security_events_user_time (user_id,occurred_at,id),
 CONSTRAINT fk_identity_security_events_user FOREIGN KEY (user_id) REFERENCES users(id),
 CONSTRAINT chk_identity_security_events_actor CHECK (actor_type='CUSTOMER'),
 CONSTRAINT chk_identity_security_events_action CHECK (action='CUSTOMER_OTHER_SESSIONS_REVOKED'),
 CONSTRAINT chk_identity_security_events_count CHECK (revoked_refresh_token_count>=0)
);


-- Consolidated in original Flyway order from V4__shipment_tracking.sql
INSERT INTO vendor_permission_catalogue(permission) VALUES ('SHIPMENT_VIEW'),('SHIPMENT_UPDATE');
CREATE TABLE shipments (
 id BIGINT NOT NULL AUTO_INCREMENT, tenant_id BIGINT NOT NULL, order_id VARCHAR(36) NOT NULL,
 carrier VARCHAR(120) NOT NULL, tracking_reference VARCHAR(160) NOT NULL, tracking_url VARCHAR(1000),
 created_by VARCHAR(100) NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(id), UNIQUE KEY uk_shipments_tenant_order(tenant_id,order_id),
 UNIQUE KEY uk_shipments_tenant_id(tenant_id,id), KEY ix_shipments_tenant_created(tenant_id,created_at,id),
 CONSTRAINT fk_shipments_order FOREIGN KEY(tenant_id,order_id) REFERENCES orders(tenant_id,id),
 CONSTRAINT fk_shipments_actor FOREIGN KEY(tenant_id,created_by) REFERENCES employees(tenant_id,username)
);
CREATE TABLE shipment_events (
 id BIGINT NOT NULL AUTO_INCREMENT, tenant_id BIGINT NOT NULL, shipment_id BIGINT NOT NULL,
 event_code VARCHAR(40) NOT NULL, description VARCHAR(500) NOT NULL, reason VARCHAR(500) NOT NULL,
 actor_username VARCHAR(100) NOT NULL, occurred_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(id), KEY ix_shipment_events_history(tenant_id,shipment_id,occurred_at,id),
 CONSTRAINT fk_shipment_events_shipment FOREIGN KEY(tenant_id,shipment_id) REFERENCES shipments(tenant_id,id),
 CONSTRAINT fk_shipment_events_actor FOREIGN KEY(tenant_id,actor_username) REFERENCES employees(tenant_id,username)
);


-- Consolidated in original Flyway order from V5__marketplace_enquiry_intake.sql
INSERT INTO vendor_permission_catalogue(permission) VALUES ('LEAD_VIEW');

CREATE TABLE marketplace_enquiries (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  customer_id BIGINT NULL,
  product_id BIGINT NULL,
  product_name_snapshot VARCHAR(160) NULL,
  contact_name VARCHAR(120) NOT NULL,
  contact_email VARCHAR(254) NOT NULL,
  contact_phone VARCHAR(30) NULL,
  message VARCHAR(2000) NOT NULL,
  consent_at TIMESTAMP NOT NULL,
  status VARCHAR(20) NOT NULL DEFAULT 'NEW',
  requester_hash VARCHAR(64) NOT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_marketplace_enquiry_tenant_id (tenant_id,id),
  KEY ix_marketplace_enquiry_tenant_created (tenant_id,created_at,id),
  KEY ix_marketplace_enquiry_rate_limit (tenant_id,requester_hash,created_at),
  CONSTRAINT fk_marketplace_enquiry_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  CONSTRAINT fk_marketplace_enquiry_customer FOREIGN KEY (tenant_id,customer_id)
    REFERENCES tenant_customers(tenant_id,customer_id),
  CONSTRAINT fk_marketplace_enquiry_product FOREIGN KEY (tenant_id,product_id)
    REFERENCES products(tenant_id,id),
  CONSTRAINT chk_marketplace_enquiry_status CHECK (status IN ('NEW'))
);

INSERT INTO vendor_role_permissions (tenant_id,role_id,permission,created_by)
SELECT r.tenant_id,r.id,'LEAD_VIEW',r.updated_by
FROM vendor_roles r
LEFT JOIN vendor_role_permissions existing
  ON existing.tenant_id=r.tenant_id AND existing.role_id=r.id AND existing.permission='LEAD_VIEW'
WHERE r.template_key IN ('VENDOR_ADMIN','SALES_MANAGER')
  AND existing.permission IS NULL;

INSERT INTO vendor_access_audit_events
  (tenant_id,actor_username,resource_type,resource_id,action,reason)
SELECT r.tenant_id,r.updated_by,'ROLE_PERMISSION',CAST(r.id AS CHAR),
  'LEAD_VIEW_PERMISSION_MIGRATED','Tenant-scoped marketplace lead inbox permission added to supported sales roles'
FROM vendor_roles r
WHERE r.template_key IN ('VENDOR_ADMIN','SALES_MANAGER');


-- Consolidated in original Flyway order from V6__customer_email_verification.sql
ALTER TABLE users ADD COLUMN email_verified BOOLEAN NOT NULL DEFAULT TRUE;

CREATE TABLE identity_email_verification_tokens (
 token_hash CHAR(64) NOT NULL,
 user_id BIGINT NOT NULL,
 created_at TIMESTAMP(6) NOT NULL,
 expires_at TIMESTAMP(6) NOT NULL,
 consumed_at TIMESTAMP(6) NULL,
 cancelled_at TIMESTAMP(6) NULL,
 PRIMARY KEY (token_hash),
 KEY ix_identity_email_verification_user (user_id, created_at),
 CONSTRAINT fk_email_verification_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);


-- Consolidated in original Flyway order from V7__vendor_self_service_tenant_profile.sql
INSERT INTO vendor_permission_catalogue(permission)
VALUES ('TENANT_PROFILE_VIEW'),('TENANT_PROFILE_UPDATE');

CREATE TABLE tenant_profile_audit_events (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  actor_username VARCHAR(100) NOT NULL,
  action VARCHAR(24) NOT NULL,
  changed_fields VARCHAR(255) NOT NULL,
  before_version BIGINT NOT NULL,
  after_version BIGINT NOT NULL,
  occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_tenant_profile_audit_timeline (tenant_id,occurred_at,id),
  CONSTRAINT fk_tenant_profile_audit_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  CONSTRAINT fk_tenant_profile_audit_actor FOREIGN KEY (tenant_id,actor_username) REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_tenant_profile_audit_version CHECK (after_version >= before_version)
);

INSERT INTO vendor_role_permissions (tenant_id,role_id,permission,created_by)
SELECT r.tenant_id,r.id,'TENANT_PROFILE_VIEW',r.updated_by
FROM vendor_roles r
LEFT JOIN vendor_role_permissions existing ON existing.tenant_id=r.tenant_id AND existing.role_id=r.id AND existing.permission='TENANT_PROFILE_VIEW'
WHERE r.template_key='VENDOR_ADMIN' AND existing.permission IS NULL;

INSERT INTO vendor_role_permissions (tenant_id,role_id,permission,created_by)
SELECT r.tenant_id,r.id,'TENANT_PROFILE_UPDATE',r.updated_by
FROM vendor_roles r
LEFT JOIN vendor_role_permissions existing ON existing.tenant_id=r.tenant_id AND existing.role_id=r.id AND existing.permission='TENANT_PROFILE_UPDATE'
WHERE r.template_key='VENDOR_ADMIN' AND existing.permission IS NULL;

INSERT INTO vendor_access_audit_events(tenant_id,actor_username,resource_type,resource_id,action,reason)
SELECT r.tenant_id,r.updated_by,'ROLE_PERMISSION',CAST(r.id AS CHAR),'TENANT_PROFILE_PERMISSION_MIGRATED',
'Tenant-scoped vendor self-service profile permissions added to the existing Vendor Admin role'
FROM vendor_roles r WHERE r.template_key='VENDOR_ADMIN';

/*!80000 CREATE TRIGGER trg_tenant_profile_audit_no_update BEFORE UPDATE ON tenant_profile_audit_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Tenant profile audit events are immutable' */;
/*!80000 CREATE TRIGGER trg_tenant_profile_audit_no_delete BEFORE DELETE ON tenant_profile_audit_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Tenant profile audit events cannot be deleted' */;


-- Consolidated in original Flyway order from V8__solar_packages_and_product_media.sql
INSERT INTO catalog_sequences(name,next_id) VALUES ('SOLAR_PACKAGE',1);

CREATE TABLE solar_packages (
  id BIGINT NOT NULL,
  tenant_id BIGINT NOT NULL,
  sku VARCHAR(80) NOT NULL,
  name VARCHAR(160) NOT NULL,
  description VARCHAR(2000) NULL,
  system_capacity_kw DECIMAL(8,3) NOT NULL,
  package_price DECIMAL(19,2) NOT NULL,
  tax_rate DECIMAL(5,2) NOT NULL,
  published BOOLEAN NOT NULL DEFAULT FALSE,
  version BIGINT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_solar_package_tenant_id (tenant_id,id),
  UNIQUE KEY uk_solar_package_tenant_sku (tenant_id,sku),
  CONSTRAINT fk_solar_package_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  CONSTRAINT chk_solar_package_capacity CHECK (system_capacity_kw > 0),
  CONSTRAINT chk_solar_package_price CHECK (package_price >= 0),
  CONSTRAINT chk_solar_package_tax CHECK (tax_rate >= 0 AND tax_rate <= 100)
);

CREATE TABLE solar_package_items (
  tenant_id BIGINT NOT NULL,
  package_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  quantity INT NOT NULL,
  product_sku_snapshot VARCHAR(80) NOT NULL,
  product_name_snapshot VARCHAR(160) NOT NULL,
  unit_price_snapshot DECIMAL(19,2) NOT NULL,
  tax_rate_snapshot DECIMAL(5,2) NOT NULL,
  PRIMARY KEY (tenant_id,package_id,product_id),
  KEY ix_solar_package_item_product (tenant_id,product_id),
  CONSTRAINT fk_solar_package_item_package FOREIGN KEY (tenant_id,package_id)
    REFERENCES solar_packages(tenant_id,id),
  CONSTRAINT fk_solar_package_item_product FOREIGN KEY (tenant_id,product_id)
    REFERENCES products(tenant_id,id),
  CONSTRAINT chk_solar_package_item_qty CHECK (quantity > 0),
  CONSTRAINT chk_solar_package_item_price CHECK (unit_price_snapshot >= 0),
  CONSTRAINT chk_solar_package_item_tax CHECK (tax_rate_snapshot >= 0 AND tax_rate_snapshot <= 100)
);

CREATE TABLE product_image_metadata (
  id VARCHAR(36) NOT NULL,
  tenant_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  object_key VARCHAR(512) NOT NULL,
  content_type VARCHAR(40) NOT NULL,
  byte_size BIGINT NOT NULL,
  sha256 CHAR(64) NOT NULL,
  alt_text VARCHAR(180) NOT NULL,
  created_by VARCHAR(100) NOT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted_at TIMESTAMP NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_product_image_object_key (object_key),
  UNIQUE KEY uk_product_image_tenant_id (tenant_id,id),
  KEY ix_product_image_tenant_product_created (tenant_id,product_id,created_at,id),
  CONSTRAINT fk_product_image_product FOREIGN KEY (tenant_id,product_id)
    REFERENCES products(tenant_id,id),
  CONSTRAINT fk_product_image_actor FOREIGN KEY (tenant_id,created_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_product_image_size CHECK (byte_size > 0 AND byte_size <= 5242880),
  CONSTRAINT chk_product_image_type CHECK (content_type IN ('image/jpeg','image/png','image/webp'))
);


-- Consolidated in original Flyway order from V9__tenant_scoped_lead_assignment_and_lifecycle.sql
INSERT INTO vendor_permission_catalogue(permission) VALUES ('LEAD_UPDATE'),('LEAD_ASSIGN');

ALTER TABLE marketplace_enquiries
  ADD COLUMN lead_status VARCHAR(20) NOT NULL DEFAULT 'NEW';

ALTER TABLE marketplace_enquiries
  ADD COLUMN assigned_to VARCHAR(100) NULL;

ALTER TABLE marketplace_enquiries
  ADD COLUMN updated_by VARCHAR(100) NULL;

ALTER TABLE marketplace_enquiries
  ADD COLUMN updated_at TIMESTAMP NULL DEFAULT CURRENT_TIMESTAMP;

ALTER TABLE marketplace_enquiries
  ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

CREATE INDEX ix_marketplace_enquiry_assignee
  ON marketplace_enquiries(tenant_id,assigned_to,created_at,id);

ALTER TABLE marketplace_enquiries
  ADD CONSTRAINT fk_marketplace_enquiry_assignee
  FOREIGN KEY (tenant_id,assigned_to) REFERENCES employees(tenant_id,username);

ALTER TABLE marketplace_enquiries
  ADD CONSTRAINT fk_marketplace_enquiry_updated_by
  FOREIGN KEY (tenant_id,updated_by) REFERENCES employees(tenant_id,username);

ALTER TABLE marketplace_enquiries
  ADD CONSTRAINT chk_marketplace_lead_status
  CHECK (lead_status IN ('NEW','CONTACTED','QUALIFIED','LOST'));

INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
SELECT r.tenant_id,r.id,p.permission,r.updated_by
FROM vendor_roles r
CROSS JOIN (SELECT 'LEAD_UPDATE' permission UNION ALL SELECT 'LEAD_ASSIGN') p
LEFT JOIN vendor_role_permissions existing
 ON existing.tenant_id=r.tenant_id AND existing.role_id=r.id AND existing.permission=p.permission
WHERE r.template_key IN ('VENDOR_ADMIN','SALES_MANAGER') AND existing.permission IS NULL;

INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
SELECT r.tenant_id,r.id,p.permission,r.updated_by
FROM vendor_roles r
CROSS JOIN (SELECT 'LEAD_VIEW' permission UNION ALL SELECT 'LEAD_UPDATE') p
LEFT JOIN vendor_role_permissions existing
 ON existing.tenant_id=r.tenant_id AND existing.role_id=r.id AND existing.permission=p.permission
WHERE r.template_key='SALES_EXECUTIVE' AND existing.permission IS NULL;


-- Consolidated in original Flyway order from V10__transactional_outbox_and_inbox.sql
CREATE TABLE integration_outbox (
 event_id VARCHAR(36) NOT NULL PRIMARY KEY, tenant_id BIGINT NULL, actor VARCHAR(100) NOT NULL,
 aggregate_type VARCHAR(80) NOT NULL, aggregate_id VARCHAR(100) NOT NULL, event_type VARCHAR(120) NOT NULL,
 schema_version INT NOT NULL DEFAULT 1, correlation_id VARCHAR(80) NOT NULL, payload_json TEXT NOT NULL,
 state VARCHAR(16) NOT NULL DEFAULT 'PENDING', attempt_count INT NOT NULL DEFAULT 0,
 available_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, lease_owner VARCHAR(36) NULL, lease_until TIMESTAMP NULL,
 last_error VARCHAR(120) NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, published_at TIMESTAMP NULL,
 CONSTRAINT fk_integration_outbox_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
 CONSTRAINT chk_integration_outbox_state CHECK(state IN ('PENDING','PROCESSING','PUBLISHED','DEAD')),
 CONSTRAINT chk_integration_outbox_attempts CHECK(attempt_count>=0), CONSTRAINT chk_integration_outbox_schema CHECK(schema_version>0)
);
CREATE INDEX ix_integration_outbox_dispatch ON integration_outbox(state,available_at,created_at);
CREATE INDEX ix_integration_outbox_tenant_aggregate ON integration_outbox(tenant_id,aggregate_type,aggregate_id,created_at);
CREATE TABLE integration_inbox (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, consumer_key VARCHAR(100) NOT NULL, provider_event_id VARCHAR(160) NOT NULL,
 tenant_id BIGINT NULL, event_type VARCHAR(120) NOT NULL, payload_json TEXT NOT NULL,
 state VARCHAR(16) NOT NULL DEFAULT 'PROCESSED', duplicate_count INT NOT NULL DEFAULT 0,
 received_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, processed_at TIMESTAMP NULL,
 CONSTRAINT uq_integration_inbox_consumer_event UNIQUE(consumer_key,provider_event_id),
 CONSTRAINT fk_integration_inbox_tenant FOREIGN KEY(tenant_id) REFERENCES tenants(id),
 CONSTRAINT chk_integration_inbox_state CHECK(state='PROCESSED'), CONSTRAINT chk_integration_inbox_duplicates CHECK(duplicate_count>=0)
);
CREATE INDEX ix_integration_inbox_tenant_received ON integration_inbox(tenant_id,received_at);


-- Consolidated in original Flyway order from V11__tenant_scoped_site_surveys.sql
CREATE TABLE site_surveys (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  enquiry_id BIGINT NOT NULL,
  site_address VARCHAR(500) NOT NULL,
  scheduled_at TIMESTAMP NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'SCHEDULED',
  roof_type VARCHAR(40) NULL,
  monthly_consumption_kwh DECIMAL(12,2) NULL,
  proposed_capacity_kw DECIMAL(10,2) NULL,
  notes VARCHAR(2000) NULL,
  findings VARCHAR(4000) NULL,
  assigned_to VARCHAR(100) NOT NULL,
  created_by VARCHAR(100) NOT NULL,
  updated_by VARCHAR(100) NOT NULL,
  created_at TIMESTAMP NOT NULL,
  updated_at TIMESTAMP NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_site_surveys_tenant_id (tenant_id,id),
  KEY ix_site_surveys_tenant_scheduled (tenant_id,scheduled_at,id),
  KEY ix_site_surveys_tenant_assignee (tenant_id,assigned_to,scheduled_at,id),
  CONSTRAINT fk_site_survey_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  CONSTRAINT fk_site_survey_enquiry FOREIGN KEY (tenant_id,enquiry_id)
    REFERENCES marketplace_enquiries(tenant_id,id),
  CONSTRAINT fk_site_survey_assignee FOREIGN KEY (tenant_id,assigned_to)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_site_survey_creator FOREIGN KEY (tenant_id,created_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_site_survey_updater FOREIGN KEY (tenant_id,updated_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_site_survey_status CHECK (status IN ('SCHEDULED','COMPLETED','CANCELLED')),
  CONSTRAINT chk_site_survey_monthly_consumption CHECK (monthly_consumption_kwh IS NULL OR monthly_consumption_kwh > 0),
  CONSTRAINT chk_site_survey_capacity CHECK (proposed_capacity_kw IS NULL OR proposed_capacity_kw > 0)
);


-- Consolidated in original Flyway order from V12__tenant_scoped_quotations.sql
CREATE TABLE quotations (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  enquiry_id BIGINT NOT NULL,
  customer_id BIGINT NOT NULL,
  latest_revision_number INT NOT NULL DEFAULT 0,
  accepted_revision_number INT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'OPEN',
  accepted_by_customer_id BIGINT NULL,
  accepted_at TIMESTAMP NULL,
  converted_order_id VARCHAR(36) NULL,
  created_by VARCHAR(100) NOT NULL,
  updated_by VARCHAR(100) NOT NULL,
  created_at TIMESTAMP NOT NULL,
  updated_at TIMESTAMP NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_quotations_tenant_id (tenant_id,id),
  UNIQUE KEY uk_quotations_converted_order (tenant_id,converted_order_id),
  KEY ix_quotations_customer_created (customer_id,created_at,id),
  KEY ix_quotations_tenant_enquiry (tenant_id,enquiry_id,id),
  CONSTRAINT fk_quotation_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  CONSTRAINT fk_quotation_enquiry FOREIGN KEY (tenant_id,enquiry_id)
    REFERENCES marketplace_enquiries(tenant_id,id),
  CONSTRAINT fk_quotation_customer FOREIGN KEY (tenant_id,customer_id)
    REFERENCES tenant_customers(tenant_id,customer_id),
  CONSTRAINT fk_quotation_accepted_customer FOREIGN KEY (accepted_by_customer_id)
    REFERENCES customer_profiles(id),
  CONSTRAINT fk_quotation_order FOREIGN KEY (tenant_id,converted_order_id)
    REFERENCES orders(tenant_id,id),
  CONSTRAINT fk_quotation_created_by FOREIGN KEY (tenant_id,created_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_quotation_updated_by FOREIGN KEY (tenant_id,updated_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_quotation_status CHECK (status IN ('OPEN','ACCEPTED','CONVERTED')),
  CONSTRAINT chk_quotation_revision_number CHECK (latest_revision_number >= 0),
  CONSTRAINT chk_quotation_accepted_revision CHECK (
    (status='OPEN' AND accepted_revision_number IS NULL AND accepted_by_customer_id IS NULL AND accepted_at IS NULL AND converted_order_id IS NULL)
    OR (status IN ('ACCEPTED','CONVERTED') AND accepted_revision_number IS NOT NULL AND accepted_by_customer_id IS NOT NULL AND accepted_at IS NOT NULL)
  )
);

CREATE TABLE quotation_revisions (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  quotation_id BIGINT NOT NULL,
  revision_number INT NOT NULL,
  status VARCHAR(16) NOT NULL,
  currency VARCHAR(3) NOT NULL,
  valid_until TIMESTAMP NOT NULL,
  subtotal DECIMAL(19,2) NOT NULL,
  tax_total DECIMAL(19,2) NOT NULL,
  total DECIMAL(19,2) NOT NULL,
  terms VARCHAR(4000) NULL,
  created_by VARCHAR(100) NOT NULL,
  created_at TIMESTAMP NOT NULL,
  sent_at TIMESTAMP NULL,
  decided_by_customer_id BIGINT NULL,
  decision_at TIMESTAMP NULL,
  decision_reason VARCHAR(500) NULL,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_quotation_revision_tenant_id (tenant_id,id),
  UNIQUE KEY uk_quotation_revision_tenant_number (tenant_id,quotation_id,revision_number),
  KEY ix_quotation_revision_status (tenant_id,quotation_id,status),
  CONSTRAINT fk_quotation_revision_root FOREIGN KEY (tenant_id,quotation_id)
    REFERENCES quotations(tenant_id,id),
  CONSTRAINT fk_quotation_revision_actor FOREIGN KEY (tenant_id,created_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_quotation_revision_customer FOREIGN KEY (decided_by_customer_id)
    REFERENCES customer_profiles(id),
  CONSTRAINT chk_quotation_revision_status CHECK (status IN ('DRAFT','SENT','SUPERSEDED','EXPIRED','ACCEPTED','REJECTED')),
  CONSTRAINT chk_quotation_revision_amounts CHECK (subtotal >= 0 AND tax_total >= 0 AND total >= 0)
);

CREATE TABLE quotation_lines (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  quotation_revision_id BIGINT NOT NULL,
  quotation_id BIGINT NOT NULL,
  revision_number INT NOT NULL,
  line_number INT NOT NULL,
  product_id BIGINT NOT NULL,
  product_name_snapshot VARCHAR(160) NOT NULL,
  quantity INT NOT NULL,
  list_price DECIMAL(19,2) NOT NULL,
  unit_price DECIMAL(19,2) NOT NULL,
  discount_percent DECIMAL(5,2) NOT NULL,
  tax_rate DECIMAL(5,2) NOT NULL,
  tax_amount DECIMAL(19,2) NOT NULL,
  line_total DECIMAL(19,2) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_quotation_line_tenant_id (tenant_id,id),
  UNIQUE KEY uk_quotation_line_tenant_revision_line (tenant_id,quotation_revision_id,line_number),
  KEY ix_quotation_line_revision (tenant_id,quotation_id,revision_number),
  CONSTRAINT fk_quotation_line_root FOREIGN KEY (tenant_id,quotation_id)
    REFERENCES quotations(tenant_id,id),
  CONSTRAINT fk_quotation_line_revision FOREIGN KEY (tenant_id,quotation_revision_id)
    REFERENCES quotation_revisions(tenant_id,id),
  CONSTRAINT fk_quotation_line_product FOREIGN KEY (tenant_id,product_id)
    REFERENCES products(tenant_id,id),
  CONSTRAINT chk_quotation_line_quantity CHECK (quantity > 0),
  CONSTRAINT chk_quotation_line_values CHECK (
    list_price >= 0 AND unit_price >= 0 AND discount_percent BETWEEN 0 AND 100
    AND tax_rate BETWEEN 0 AND 100 AND tax_amount >= 0 AND line_total >= 0
  )
);

CREATE TABLE quotation_audit_events (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  quotation_id BIGINT NOT NULL,
  revision_id BIGINT NULL,
  actor_type VARCHAR(12) NOT NULL,
  actor_username VARCHAR(100) NOT NULL,
  customer_id BIGINT NULL,
  action VARCHAR(60) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  occurred_at TIMESTAMP NOT NULL,
  PRIMARY KEY (id),
  KEY ix_quotation_audit_tenant_quotation (tenant_id,quotation_id,occurred_at,id),
  CONSTRAINT fk_quotation_audit_root FOREIGN KEY (tenant_id,quotation_id)
    REFERENCES quotations(tenant_id,id),
  CONSTRAINT fk_quotation_audit_revision FOREIGN KEY (tenant_id,revision_id)
    REFERENCES quotation_revisions(tenant_id,id),
  CONSTRAINT fk_quotation_audit_customer FOREIGN KEY (customer_id)
    REFERENCES customer_profiles(id),
  CONSTRAINT chk_quotation_audit_actor CHECK (actor_type IN ('VENDOR','CUSTOMER'))
);


-- Consolidated in original Flyway order from V13__tenant_vendor_payment_account_onboarding.sql
CREATE TABLE vendor_payment_accounts (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  provider_key VARCHAR(40) NOT NULL,
  merchant_account_reference VARCHAR(160) NOT NULL,
  status VARCHAR(24) NOT NULL DEFAULT 'PENDING_VERIFICATION',
  verification_reference VARCHAR(160) NULL,
  verified_at TIMESTAMP(6) NULL,
  rejection_reason VARCHAR(500) NULL,
  submitted_by VARCHAR(100) NOT NULL,
  updated_by VARCHAR(100) NOT NULL,
  submitted_at TIMESTAMP(6) NOT NULL,
  updated_at TIMESTAMP(6) NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_vendor_payment_account_tenant_id (tenant_id,id),
  UNIQUE KEY uk_vendor_payment_account_tenant_provider (tenant_id,provider_key),
  KEY ix_vendor_payment_account_status (tenant_id,status,updated_at),
  CONSTRAINT fk_vendor_payment_account_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
  CONSTRAINT fk_vendor_payment_account_submitted_by FOREIGN KEY (tenant_id,submitted_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_vendor_payment_account_updated_by FOREIGN KEY (tenant_id,updated_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_vendor_payment_account_status CHECK (
    status IN ('PENDING_VERIFICATION','VERIFIED','REJECTED','SUSPENDED')
  ),
  CONSTRAINT chk_vendor_payment_account_verification CHECK (
    (status='VERIFIED' AND verification_reference IS NOT NULL AND verified_at IS NOT NULL)
    OR (status<>'VERIFIED' AND verification_reference IS NULL AND verified_at IS NULL)
  )
);

CREATE TABLE vendor_payment_account_events (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  account_id BIGINT NOT NULL,
  actor_username VARCHAR(100) NOT NULL,
  action VARCHAR(32) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_vendor_payment_account_event_timeline (tenant_id,account_id,occurred_at,id),
  CONSTRAINT fk_vendor_payment_account_event_account FOREIGN KEY (tenant_id,account_id)
    REFERENCES vendor_payment_accounts(tenant_id,id),
  CONSTRAINT fk_vendor_payment_account_event_actor FOREIGN KEY (tenant_id,actor_username)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_vendor_payment_account_event_action CHECK (
    action IN ('SUBMITTED','RESUBMITTED','PROVIDER_VERIFIED','PROVIDER_REJECTED')
  )
);

/*!80000 CREATE TRIGGER trg_vendor_payment_account_events_no_update BEFORE UPDATE ON vendor_payment_account_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Vendor payment account events are immutable' */;
/*!80000 CREATE TRIGGER trg_vendor_payment_account_events_no_delete BEFORE DELETE ON vendor_payment_account_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Vendor payment account events cannot be deleted' */;


-- Consolidated in original Flyway order from V14__tenant_owned_installation_jobs.sql
INSERT INTO vendor_permission_catalogue(permission) VALUES
  ('INSTALLATION_VIEW'),
  ('INSTALLATION_ASSIGN'),
  ('INSTALLATION_UPDATE'),
  ('INSTALLATION_COMMISSION');

INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
SELECT r.tenant_id,r.id,p.permission,r.updated_by
FROM vendor_roles r
CROSS JOIN (
  SELECT 'INSTALLATION_VIEW' permission
  UNION ALL SELECT 'INSTALLATION_ASSIGN'
  UNION ALL SELECT 'INSTALLATION_UPDATE'
  UNION ALL SELECT 'INSTALLATION_COMMISSION'
) p
LEFT JOIN vendor_role_permissions existing
  ON existing.tenant_id=r.tenant_id
 AND existing.role_id=r.id
 AND existing.permission=p.permission
WHERE r.template_key='VENDOR_ADMIN'
  AND existing.permission IS NULL;

CREATE TABLE installation_jobs (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  order_id VARCHAR(36) NOT NULL,
  site_address VARCHAR(1000) NOT NULL,
  scheduled_at TIMESTAMP(6) NOT NULL,
  status VARCHAR(20) NOT NULL DEFAULT 'ASSIGNED',
  assigned_to VARCHAR(100) NOT NULL,
  created_by VARCHAR(100) NOT NULL,
  updated_by VARCHAR(100) NOT NULL,
  created_at TIMESTAMP(6) NOT NULL,
  updated_at TIMESTAMP(6) NOT NULL,
  completed_at TIMESTAMP(6) NULL,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_installation_job_tenant_id (tenant_id,id),
  UNIQUE KEY uk_installation_job_order (tenant_id,order_id),
  KEY ix_installation_job_assignment (tenant_id,assigned_to,status,scheduled_at,id),
  KEY ix_installation_job_status (tenant_id,status,scheduled_at,id),
  CONSTRAINT fk_installation_job_order FOREIGN KEY (tenant_id,order_id)
    REFERENCES orders(tenant_id,id),
  CONSTRAINT fk_installation_job_assignee FOREIGN KEY (tenant_id,assigned_to)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_installation_job_created_by FOREIGN KEY (tenant_id,created_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_installation_job_updated_by FOREIGN KEY (tenant_id,updated_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_installation_job_status CHECK (
    status IN ('ASSIGNED','IN_PROGRESS','COMPLETED','CANCELLED')
  ),
  CONSTRAINT chk_installation_job_completion CHECK (
    (status='COMPLETED' AND completed_at IS NOT NULL)
    OR (status<>'COMPLETED' AND completed_at IS NULL)
  )
);

CREATE TABLE installation_events (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  installation_id BIGINT NOT NULL,
  actor_username VARCHAR(100) NOT NULL,
  event_type VARCHAR(32) NOT NULL,
  status VARCHAR(20) NOT NULL,
  note VARCHAR(1000) NOT NULL,
  reason VARCHAR(1000) NOT NULL,
  customer_visible BOOLEAN NOT NULL DEFAULT TRUE,
  occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_installation_event_timeline (tenant_id,installation_id,occurred_at,id),
  CONSTRAINT fk_installation_event_job FOREIGN KEY (tenant_id,installation_id)
    REFERENCES installation_jobs(tenant_id,id),
  CONSTRAINT fk_installation_event_actor FOREIGN KEY (tenant_id,actor_username)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_installation_event_type CHECK (
    event_type IN ('CREATED','ASSIGNED','RESCHEDULED','STATUS_CHANGED','COMMISSIONED','CANCELLED')
  ),
  CONSTRAINT chk_installation_event_status CHECK (
    status IN ('ASSIGNED','IN_PROGRESS','COMPLETED','CANCELLED')
  )
);

/*!80000 CREATE TRIGGER trg_installation_events_no_update BEFORE UPDATE ON installation_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Installation events are immutable' */;
/*!80000 CREATE TRIGGER trg_installation_events_no_delete BEFORE DELETE ON installation_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Installation events cannot be deleted' */;


-- Consolidated in original Flyway order from V15__tenant_owned_service_requests.sql
INSERT INTO vendor_permission_catalogue(permission) VALUES
  ('SERVICE_VIEW'),
  ('SERVICE_CREATE'),
  ('SERVICE_ASSIGN'),
  ('SERVICE_UPDATE'),
  ('SERVICE_RESOLVE');

INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
SELECT r.tenant_id,r.id,p.permission,r.updated_by
FROM vendor_roles r
CROSS JOIN (
  SELECT 'SERVICE_VIEW' permission
  UNION ALL SELECT 'SERVICE_CREATE'
  UNION ALL SELECT 'SERVICE_ASSIGN'
  UNION ALL SELECT 'SERVICE_UPDATE'
  UNION ALL SELECT 'SERVICE_RESOLVE'
) p
LEFT JOIN vendor_role_permissions existing
  ON existing.tenant_id=r.tenant_id
 AND existing.role_id=r.id
 AND existing.permission=p.permission
WHERE r.template_key='VENDOR_ADMIN'
  AND existing.permission IS NULL;

INSERT INTO vendor_roles(
  tenant_id,role_key,display_name,active,created_by,updated_by,template_key,template_version
)
SELECT admin.tenant_id,template.role_key,template.display_name,TRUE,
       admin.updated_by,admin.updated_by,template.template_key,1
FROM vendor_roles admin
CROSS JOIN (
  SELECT 'standard:SERVICE_MANAGER' role_key,'Service Manager' display_name,'SERVICE_MANAGER' template_key
  UNION ALL
  SELECT 'standard:SERVICE_ENGINEER','Service Engineer','SERVICE_ENGINEER'
) template
LEFT JOIN vendor_roles existing
  ON existing.tenant_id=admin.tenant_id AND existing.role_key=template.role_key
WHERE admin.template_key='VENDOR_ADMIN' AND existing.id IS NULL;

INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
SELECT r.tenant_id,r.id,p.permission,r.updated_by
FROM vendor_roles r
CROSS JOIN (
  SELECT 'SERVICE_MANAGER' template_key,'SERVICE_VIEW' permission
  UNION ALL SELECT 'SERVICE_MANAGER','SERVICE_CREATE'
  UNION ALL SELECT 'SERVICE_MANAGER','SERVICE_ASSIGN'
  UNION ALL SELECT 'SERVICE_MANAGER','SERVICE_UPDATE'
  UNION ALL SELECT 'SERVICE_MANAGER','SERVICE_RESOLVE'
  UNION ALL SELECT 'SERVICE_ENGINEER','SERVICE_VIEW'
  UNION ALL SELECT 'SERVICE_ENGINEER','SERVICE_UPDATE'
  UNION ALL SELECT 'SERVICE_ENGINEER','SERVICE_RESOLVE'
) p
LEFT JOIN vendor_role_permissions existing
  ON existing.tenant_id=r.tenant_id AND existing.role_id=r.id AND existing.permission=p.permission
WHERE r.template_key=p.template_key AND existing.permission IS NULL;

INSERT INTO vendor_access_audit_events(
  tenant_id,actor_username,resource_type,resource_id,action,reason
)
SELECT tenant_id,updated_by,'ROLE',CAST(id AS CHAR),'ROLE_TEMPLATE_APPLIED',
       'V15 service role template materialization'
FROM vendor_roles
WHERE template_key IN ('SERVICE_MANAGER','SERVICE_ENGINEER');

CREATE TABLE service_requests (
  id BIGINT NOT NULL AUTO_INCREMENT,
  request_key CHAR(36) NOT NULL,
  tenant_id BIGINT NOT NULL,
  order_id VARCHAR(36) NOT NULL,
  installation_id BIGINT NULL,
  subject VARCHAR(160) NOT NULL,
  description VARCHAR(2000) NOT NULL,
  priority VARCHAR(16) NOT NULL DEFAULT 'NORMAL',
  status VARCHAR(24) NOT NULL DEFAULT 'OPEN',
  assigned_to VARCHAR(100) NULL,
  created_by VARCHAR(160) NOT NULL,
  created_by_actor VARCHAR(10) NOT NULL,
  updated_by VARCHAR(160) NOT NULL,
  updated_by_actor VARCHAR(10) NOT NULL,
  created_at TIMESTAMP(6) NOT NULL,
  updated_at TIMESTAMP(6) NOT NULL,
  resolved_at TIMESTAMP(6) NULL,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_service_request_tenant_id (tenant_id,id),
  UNIQUE KEY uk_service_request_tenant_request_key (tenant_id,request_key),
  KEY ix_service_request_order (tenant_id,order_id,created_at,id),
  KEY ix_service_request_assignment (tenant_id,assigned_to,status,updated_at,id),
  KEY ix_service_request_status (tenant_id,status,updated_at,id),
  CONSTRAINT fk_service_request_order FOREIGN KEY (tenant_id,order_id)
    REFERENCES orders(tenant_id,id),
  CONSTRAINT fk_service_request_installation FOREIGN KEY (tenant_id,installation_id)
    REFERENCES installation_jobs(tenant_id,id),
  CONSTRAINT fk_service_request_assignee FOREIGN KEY (tenant_id,assigned_to)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_service_request_priority CHECK (
    priority IN ('LOW','NORMAL','HIGH','URGENT')
  ),
  CONSTRAINT chk_service_request_status CHECK (
    status IN ('OPEN','TRIAGED','ASSIGNED','IN_PROGRESS','WAITING_CUSTOMER','WAITING_PARTS','RESOLVED','CLOSED')
  ),
  CONSTRAINT chk_service_request_actor CHECK (
    created_by_actor IN ('CUSTOMER','VENDOR') AND updated_by_actor IN ('CUSTOMER','VENDOR')
  ),
  CONSTRAINT chk_service_request_resolution CHECK (
    (status IN ('RESOLVED','CLOSED') AND resolved_at IS NOT NULL)
    OR (status NOT IN ('RESOLVED','CLOSED') AND resolved_at IS NULL)
  )
);

CREATE TABLE service_request_events (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  service_request_id BIGINT NOT NULL,
  actor_type VARCHAR(10) NOT NULL,
  actor_id VARCHAR(160) NOT NULL,
  event_type VARCHAR(24) NOT NULL,
  from_status VARCHAR(24) NULL,
  to_status VARCHAR(24) NOT NULL,
  note VARCHAR(1000) NOT NULL,
  customer_visible BOOLEAN NOT NULL DEFAULT TRUE,
  occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_service_request_event_timeline (tenant_id,service_request_id,occurred_at,id),
  CONSTRAINT fk_service_request_event_request FOREIGN KEY (tenant_id,service_request_id)
    REFERENCES service_requests(tenant_id,id),
  CONSTRAINT chk_service_request_event_actor CHECK (actor_type IN ('CUSTOMER','VENDOR')),
  CONSTRAINT chk_service_request_event_type CHECK (event_type IN ('CREATED','ASSIGNED','STATUS_CHANGED'))
);

/*!80000 CREATE TRIGGER trg_service_request_events_no_update BEFORE UPDATE ON service_request_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Service request events are immutable' */;
/*!80000 CREATE TRIGGER trg_service_request_events_no_delete BEFORE DELETE ON service_request_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Service request events cannot be deleted' */;


-- Consolidated in original Flyway order from V16__tenant_owned_warranty_coverage.sql
-- Warranty coverage is registered explicitly by the vendor against a paid customer order item.
-- Coverage dates and terms are captured at registration time; historic order snapshots are never rewritten.
CREATE TABLE warranty_records (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  order_id VARCHAR(36) NOT NULL,
  product_id BIGINT NOT NULL,
  installation_id BIGINT NULL,
  coverage_start_date DATE NOT NULL,
  coverage_end_date DATE NOT NULL,
  terms_summary VARCHAR(2000) NOT NULL,
  registration_reason VARCHAR(500) NOT NULL,
  registered_by VARCHAR(100) NOT NULL,
  registered_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_warranty_tenant_id (tenant_id,id),
  UNIQUE KEY uk_warranty_order_item (tenant_id,order_id,product_id),
  KEY ix_warranty_order (tenant_id,order_id,registered_at,id),
  KEY ix_warranty_installation (tenant_id,installation_id),
  CONSTRAINT fk_warranty_order_item
    FOREIGN KEY (tenant_id,order_id,product_id)
    REFERENCES order_items(tenant_id,order_id,product_id),
  CONSTRAINT fk_warranty_installation
    FOREIGN KEY (tenant_id,installation_id)
    REFERENCES installation_jobs(tenant_id,id),
  CONSTRAINT fk_warranty_registered_by
    FOREIGN KEY (tenant_id,registered_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_warranty_coverage_dates
    CHECK (coverage_end_date >= coverage_start_date)
);

CREATE TABLE warranty_events (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  warranty_id BIGINT NOT NULL,
  event_type VARCHAR(24) NOT NULL,
  actor_type VARCHAR(10) NOT NULL,
  actor_id VARCHAR(100) NOT NULL,
  note VARCHAR(500) NOT NULL,
  occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_warranty_event_timeline (tenant_id,warranty_id,occurred_at,id),
  CONSTRAINT fk_warranty_event_record
    FOREIGN KEY (tenant_id,warranty_id)
    REFERENCES warranty_records(tenant_id,id),
  CONSTRAINT fk_warranty_event_actor
    FOREIGN KEY (tenant_id,actor_id)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_warranty_event_type CHECK (event_type IN ('REGISTERED')),
  CONSTRAINT chk_warranty_event_actor CHECK (actor_type IN ('VENDOR'))
);

-- Warranty terms are contractual snapshots. Corrections/amendments require a future
-- explicit, separately audited workflow rather than rewriting the registered terms.
 /*!80000 CREATE TRIGGER trg_warranty_records_no_update BEFORE UPDATE ON warranty_records FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Registered warranty terms are immutable' */;
 /*!80000 CREATE TRIGGER trg_warranty_records_no_delete BEFORE DELETE ON warranty_records FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Registered warranty records cannot be deleted' */;
 /*!80000 CREATE TRIGGER trg_warranty_events_no_update BEFORE UPDATE ON warranty_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Warranty events are immutable' */;
 /*!80000 CREATE TRIGGER trg_warranty_events_no_delete BEFORE DELETE ON warranty_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Warranty events cannot be deleted' */;


-- Consolidated in original Flyway order from V17__tenant_owned_warranty_claims.sql
-- Warranty claims are separate from immutable warranty coverage registrations.
-- Customers own claims only through their paid-online order references; vendors own tenant handling.
CREATE TABLE warranty_claims (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  warranty_id BIGINT NOT NULL,
  submitted_by VARCHAR(160) NOT NULL,
  claim_key CHAR(36) NOT NULL,
  subject VARCHAR(160) NOT NULL,
  description VARCHAR(2000) NOT NULL,
  status VARCHAR(32) NOT NULL DEFAULT 'SUBMITTED',
  assigned_to VARCHAR(100) NULL,
  inspection_summary VARCHAR(2000) NULL,
  decision VARCHAR(12) NULL,
  decision_reason VARCHAR(1000) NULL,
  resolution_type VARCHAR(16) NULL,
  submitted_at TIMESTAMP(6) NOT NULL,
  updated_at TIMESTAMP(6) NOT NULL,
  resolved_at TIMESTAMP(6) NULL,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_warranty_claim_tenant_id (tenant_id,id),
  UNIQUE KEY uk_warranty_claim_tenant_key (tenant_id,claim_key),
  KEY ix_warranty_claim_warranty (tenant_id,warranty_id,submitted_at,id),
  KEY ix_warranty_claim_assignment (tenant_id,assigned_to,status,updated_at,id),
  KEY ix_warranty_claim_status (tenant_id,status,updated_at,id),
  CONSTRAINT fk_warranty_claim_coverage FOREIGN KEY (tenant_id,warranty_id)
    REFERENCES warranty_records(tenant_id,id),
  CONSTRAINT fk_warranty_claim_assignee FOREIGN KEY (tenant_id,assigned_to)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_warranty_claim_status CHECK (
    status IN ('SUBMITTED','ASSIGNED','AWAITING_DECISION','REJECTED',
               'REPAIR_IN_PROGRESS','REPLACEMENT_IN_PROGRESS','RESOLVED')
  ),
  CONSTRAINT chk_warranty_claim_decision CHECK (
    (decision IS NULL AND decision_reason IS NULL AND resolution_type IS NULL)
    OR (decision IS NOT NULL AND decision='REJECTED' AND decision_reason IS NOT NULL AND resolution_type IS NULL)
    OR (decision IS NOT NULL AND decision='APPROVED' AND decision_reason IS NOT NULL AND resolution_type IS NOT NULL AND resolution_type IN ('REPAIR','REPLACEMENT'))
  ),
  CONSTRAINT chk_warranty_claim_decision_status CHECK (
    (status IN ('SUBMITTED','ASSIGNED','AWAITING_DECISION') AND decision IS NULL)
    OR (status='REJECTED' AND decision IS NOT NULL AND decision='REJECTED')
    OR (status='REPAIR_IN_PROGRESS' AND decision IS NOT NULL AND decision='APPROVED' AND resolution_type IS NOT NULL AND resolution_type='REPAIR')
    OR (status='REPLACEMENT_IN_PROGRESS' AND decision IS NOT NULL AND decision='APPROVED' AND resolution_type IS NOT NULL AND resolution_type='REPLACEMENT')
    OR (status='RESOLVED' AND decision IS NOT NULL AND decision='APPROVED' AND resolution_type IS NOT NULL AND resolution_type IN ('REPAIR','REPLACEMENT'))
  ),
  CONSTRAINT chk_warranty_claim_resolution CHECK (
    (status='RESOLVED' AND resolved_at IS NOT NULL)
    OR (status<>'RESOLVED' AND resolved_at IS NULL)
  )
);

CREATE TABLE warranty_claim_events (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  claim_id BIGINT NOT NULL,
  actor_type VARCHAR(10) NOT NULL,
  actor_id VARCHAR(160) NOT NULL,
  event_type VARCHAR(32) NOT NULL,
  from_status VARCHAR(32) NULL,
  to_status VARCHAR(32) NOT NULL,
  note VARCHAR(1000) NOT NULL,
  customer_visible BOOLEAN NOT NULL DEFAULT TRUE,
  occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_warranty_claim_event_timeline (tenant_id,claim_id,occurred_at,id),
  CONSTRAINT fk_warranty_claim_event_claim FOREIGN KEY (tenant_id,claim_id)
    REFERENCES warranty_claims(tenant_id,id),
  CONSTRAINT chk_warranty_claim_event_actor CHECK (actor_type IN ('CUSTOMER','VENDOR')),
  CONSTRAINT chk_warranty_claim_event_type CHECK (
    event_type IN ('SUBMITTED','ASSIGNED','INSPECTION_RECORDED','DECISION_RECORDED','RESOLVED','EVIDENCE_ADDED')
  )
);

CREATE TABLE warranty_claim_evidence (
  id CHAR(36) NOT NULL,
  tenant_id BIGINT NOT NULL,
  claim_id BIGINT NOT NULL,
  object_key VARCHAR(512) NOT NULL,
  original_file_name VARCHAR(255) NOT NULL,
  content_type VARCHAR(100) NOT NULL,
  byte_size BIGINT NOT NULL,
  sha256 CHAR(64) NOT NULL,
  uploaded_by VARCHAR(160) NOT NULL,
  uploader_type VARCHAR(10) NOT NULL,
  customer_visible BOOLEAN NOT NULL DEFAULT TRUE,
  created_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_warranty_claim_evidence_object (object_key),
  KEY ix_warranty_claim_evidence_timeline (tenant_id,claim_id,created_at,id),
  CONSTRAINT fk_warranty_claim_evidence_claim FOREIGN KEY (tenant_id,claim_id)
    REFERENCES warranty_claims(tenant_id,id),
  CONSTRAINT chk_warranty_claim_evidence_type CHECK (
    content_type IN ('application/pdf','image/jpeg','image/png')
  ),
  CONSTRAINT chk_warranty_claim_evidence_size CHECK (byte_size BETWEEN 1 AND 10485760),
  CONSTRAINT chk_warranty_claim_evidence_uploader CHECK (uploader_type IN ('CUSTOMER','VENDOR'))
);

-- Claim events and uploaded evidence metadata are append-only audit material.
 /*!80000 CREATE TRIGGER trg_warranty_claim_events_no_update BEFORE UPDATE ON warranty_claim_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Warranty claim events are immutable' */;
 /*!80000 CREATE TRIGGER trg_warranty_claim_events_no_delete BEFORE DELETE ON warranty_claim_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Warranty claim events cannot be deleted' */;
 /*!80000 CREATE TRIGGER trg_warranty_claim_evidence_no_update BEFORE UPDATE ON warranty_claim_evidence FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Warranty claim evidence metadata is immutable' */;
 /*!80000 CREATE TRIGGER trg_warranty_claim_evidence_no_delete BEFORE DELETE ON warranty_claim_evidence FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Warranty claim evidence metadata cannot be deleted' */;


-- Consolidated in original Flyway order from V18__tenant_owned_service_visits.sql
-- One tenant-owned visit aggregate can serve either warranty claims or general service requests.
CREATE TABLE service_visits (
  id BIGINT NOT NULL AUTO_INCREMENT,
  visit_key CHAR(36) NOT NULL,
  tenant_id BIGINT NOT NULL,
  case_type VARCHAR(24) NOT NULL,
  warranty_claim_id BIGINT NULL,
  service_request_id BIGINT NULL,
  site_address VARCHAR(1000) NOT NULL,
  scheduled_at TIMESTAMP(6) NOT NULL,
  status VARCHAR(20) NOT NULL DEFAULT 'SCHEDULED',
  assigned_to VARCHAR(100) NOT NULL,
  created_by VARCHAR(100) NOT NULL,
  updated_by VARCHAR(100) NOT NULL,
  created_at TIMESTAMP(6) NOT NULL,
  updated_at TIMESTAMP(6) NOT NULL,
  completed_at TIMESTAMP(6) NULL,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_service_visit_tenant_id (tenant_id,id),
  UNIQUE KEY uk_service_visit_tenant_key (tenant_id,visit_key),
  KEY ix_service_visit_assignment (tenant_id,assigned_to,status,scheduled_at,id),
  KEY ix_service_visit_claim (tenant_id,warranty_claim_id,scheduled_at,id),
  KEY ix_service_visit_request (tenant_id,service_request_id,scheduled_at,id),
  CONSTRAINT fk_service_visit_claim FOREIGN KEY (tenant_id,warranty_claim_id)
    REFERENCES warranty_claims(tenant_id,id),
  CONSTRAINT fk_service_visit_request FOREIGN KEY (tenant_id,service_request_id)
    REFERENCES service_requests(tenant_id,id),
  CONSTRAINT fk_service_visit_assignee FOREIGN KEY (tenant_id,assigned_to)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_service_visit_created_by FOREIGN KEY (tenant_id,created_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_service_visit_updated_by FOREIGN KEY (tenant_id,updated_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_service_visit_case CHECK (
    (case_type='WARRANTY_CLAIM' AND warranty_claim_id IS NOT NULL AND service_request_id IS NULL)
    OR (case_type='SERVICE_REQUEST' AND service_request_id IS NOT NULL AND warranty_claim_id IS NULL)
  ),
  CONSTRAINT chk_service_visit_status CHECK (
    status IN ('SCHEDULED','IN_PROGRESS','COMPLETED','CANCELLED')
  ),
  CONSTRAINT chk_service_visit_completion CHECK (
    (status='COMPLETED' AND completed_at IS NOT NULL)
    OR (status<>'COMPLETED' AND completed_at IS NULL)
  )
);

CREATE TABLE service_visit_events (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  service_visit_id BIGINT NOT NULL,
  actor_username VARCHAR(100) NOT NULL,
  event_type VARCHAR(24) NOT NULL,
  from_status VARCHAR(20) NULL,
  to_status VARCHAR(20) NOT NULL,
  note VARCHAR(1000) NOT NULL,
  reason VARCHAR(500) NOT NULL DEFAULT '',
  customer_visible BOOLEAN NOT NULL DEFAULT TRUE,
  occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_service_visit_event_timeline (tenant_id,service_visit_id,occurred_at,id),
  CONSTRAINT fk_service_visit_event_visit FOREIGN KEY (tenant_id,service_visit_id)
    REFERENCES service_visits(tenant_id,id),
  CONSTRAINT fk_service_visit_event_actor FOREIGN KEY (tenant_id,actor_username)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_service_visit_event_type CHECK (
    event_type IN ('SCHEDULED','ASSIGNED','RESCHEDULED','STATUS_CHANGED',
                   'COMPLETED','CANCELLED','NOTE_RECORDED')
  ),
  CONSTRAINT chk_service_visit_event_status CHECK (
    to_status IN ('SCHEDULED','IN_PROGRESS','COMPLETED','CANCELLED')
    AND (from_status IS NULL OR from_status IN ('SCHEDULED','IN_PROGRESS','COMPLETED','CANCELLED'))
  )
);

/*!80000 CREATE TRIGGER trg_service_visit_events_no_update BEFORE UPDATE ON service_visit_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Service visit events are immutable' */;
/*!80000 CREATE TRIGGER trg_service_visit_events_no_delete BEFORE DELETE ON service_visit_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Service visit events cannot be deleted' */;


-- Consolidated in original Flyway order from V19__tenant_service_sla_tracking.sql
-- Tenant-configurable response/resolution SLA targets and immutable escalation history.
CREATE TABLE service_sla_policies (
  tenant_id BIGINT NOT NULL,
  case_type VARCHAR(24) NOT NULL,
  priority VARCHAR(16) NOT NULL,
  response_target_minutes INT NOT NULL,
  resolution_target_minutes INT NOT NULL,
  updated_by VARCHAR(100) NOT NULL,
  updated_reason VARCHAR(500) NOT NULL,
  created_at TIMESTAMP(6) NOT NULL,
  updated_at TIMESTAMP(6) NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (tenant_id,case_type,priority),
  KEY ix_service_sla_policy_updated (tenant_id,updated_at,case_type,priority),
  CONSTRAINT fk_service_sla_policy_actor FOREIGN KEY (tenant_id,updated_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_service_sla_policy_case CHECK (
    (case_type='SERVICE_REQUEST' AND priority IN ('LOW','NORMAL','HIGH','URGENT'))
    OR (case_type='WARRANTY_CLAIM' AND priority='NORMAL')
  ),
  CONSTRAINT chk_service_sla_policy_targets CHECK (
    response_target_minutes BETWEEN 1 AND 525600
    AND resolution_target_minutes BETWEEN 1 AND 525600
    AND resolution_target_minutes>=response_target_minutes
  )
);

CREATE TABLE service_case_sla (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  case_type VARCHAR(24) NOT NULL,
  service_request_id BIGINT NULL,
  warranty_claim_id BIGINT NULL,
  priority VARCHAR(16) NOT NULL,
  response_target_minutes INT NOT NULL,
  resolution_target_minutes INT NOT NULL,
  opened_at TIMESTAMP(6) NOT NULL,
  response_due_at TIMESTAMP(6) NOT NULL,
  resolution_due_at TIMESTAMP(6) NOT NULL,
  first_response_at TIMESTAMP(6) NULL,
  closed_at TIMESTAMP(6) NULL,
  response_breached_at TIMESTAMP(6) NULL,
  resolution_breached_at TIMESTAMP(6) NULL,
  created_at TIMESTAMP(6) NOT NULL,
  updated_at TIMESTAMP(6) NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_service_case_sla_tenant_id (tenant_id,id),
  UNIQUE KEY uk_service_case_sla_request (tenant_id,service_request_id),
  UNIQUE KEY uk_service_case_sla_claim (tenant_id,warranty_claim_id),
  KEY ix_service_case_sla_response_due (tenant_id,closed_at,first_response_at,response_due_at),
  KEY ix_service_case_sla_resolution_due (tenant_id,closed_at,resolution_due_at),
  CONSTRAINT fk_service_case_sla_request FOREIGN KEY (tenant_id,service_request_id)
    REFERENCES service_requests(tenant_id,id),
  CONSTRAINT fk_service_case_sla_claim FOREIGN KEY (tenant_id,warranty_claim_id)
    REFERENCES warranty_claims(tenant_id,id),
  CONSTRAINT chk_service_case_sla_parent CHECK (
    (case_type='SERVICE_REQUEST' AND service_request_id IS NOT NULL AND warranty_claim_id IS NULL
      AND priority IN ('LOW','NORMAL','HIGH','URGENT'))
    OR (case_type='WARRANTY_CLAIM' AND warranty_claim_id IS NOT NULL AND service_request_id IS NULL
      AND priority='NORMAL')
  ),
  CONSTRAINT chk_service_case_sla_targets CHECK (
    response_target_minutes BETWEEN 1 AND 525600
    AND resolution_target_minutes BETWEEN 1 AND 525600
    AND response_due_at>=opened_at AND resolution_due_at>=opened_at
    AND resolution_target_minutes>=response_target_minutes
  )
);

CREATE TABLE service_sla_events (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  service_case_sla_id BIGINT NOT NULL,
  event_type VARCHAR(32) NOT NULL,
  actor_type VARCHAR(10) NOT NULL,
  actor_id VARCHAR(160) NOT NULL,
  detail VARCHAR(500) NOT NULL,
  occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_service_sla_event_timeline (tenant_id,service_case_sla_id,occurred_at,id),
  CONSTRAINT fk_service_sla_event_clock FOREIGN KEY (tenant_id,service_case_sla_id)
    REFERENCES service_case_sla(tenant_id,id),
  CONSTRAINT chk_service_sla_event_type CHECK (
    event_type IN ('SLA_STARTED','FIRST_RESPONSE_RECORDED','CASE_CLOSED',
                   'RESPONSE_BREACHED','RESOLUTION_BREACHED')
  ),
  CONSTRAINT chk_service_sla_event_actor CHECK (actor_type IN ('VENDOR','CUSTOMER','SYSTEM'))
);

CREATE TABLE service_sla_policy_audit (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  case_type VARCHAR(24) NOT NULL,
  priority VARCHAR(16) NOT NULL,
  change_type VARCHAR(12) NOT NULL,
  previous_response_target_minutes INT NULL,
  previous_resolution_target_minutes INT NULL,
  response_target_minutes INT NOT NULL,
  resolution_target_minutes INT NOT NULL,
  actor_username VARCHAR(100) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_service_sla_policy_audit_timeline (tenant_id,case_type,priority,occurred_at,id),
  CONSTRAINT fk_service_sla_policy_audit_policy FOREIGN KEY (tenant_id,case_type,priority)
    REFERENCES service_sla_policies(tenant_id,case_type,priority),
  CONSTRAINT fk_service_sla_policy_audit_actor FOREIGN KEY (tenant_id,actor_username)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_service_sla_policy_audit_change CHECK (change_type IN ('CREATED','UPDATED')),
  CONSTRAINT chk_service_sla_policy_audit_targets CHECK (
    response_target_minutes BETWEEN 1 AND 525600
    AND resolution_target_minutes BETWEEN 1 AND 525600
    AND resolution_target_minutes>=response_target_minutes
  )
);

/*!80000 CREATE TRIGGER trg_service_sla_events_no_update BEFORE UPDATE ON service_sla_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Service SLA events are immutable' */;
/*!80000 CREATE TRIGGER trg_service_sla_events_no_delete BEFORE DELETE ON service_sla_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Service SLA events cannot be deleted' */;
/*!80000 CREATE TRIGGER trg_service_sla_policy_audit_no_update BEFORE UPDATE ON service_sla_policy_audit FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Service SLA policy audit is immutable' */;
/*!80000 CREATE TRIGGER trg_service_sla_policy_audit_no_delete BEFORE DELETE ON service_sla_policy_audit FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Service SLA policy audit cannot be deleted' */;


-- Consolidated in original Flyway order from V20__vendor_invoice_register_permission.sql
INSERT INTO vendor_permission_catalogue(permission) VALUES ('INVOICE_VIEW');

INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
SELECT r.tenant_id,r.id,'INVOICE_VIEW',r.updated_by
FROM vendor_roles r
LEFT JOIN vendor_role_permissions existing
  ON existing.tenant_id=r.tenant_id
 AND existing.role_id=r.id
 AND existing.permission='INVOICE_VIEW'
WHERE (r.role_key IN ('standard:VENDOR_ADMIN','standard:ACCOUNTANT')
       OR (r.template_key IN ('VENDOR_ADMIN','ACCOUNTANT') AND r.template_version=1))
  AND existing.permission IS NULL;

INSERT INTO vendor_access_audit_events
  (tenant_id,actor_username,resource_type,resource_id,action,reason)
SELECT r.tenant_id,r.updated_by,'ROLE',CAST(r.id AS CHAR),'INVOICE_VIEW_PERMISSION_MIGRATED',
       'Read-only tenant invoice register permission added to Vendor Admin and Accountant templates'
FROM vendor_roles r
WHERE r.role_key IN ('standard:VENDOR_ADMIN','standard:ACCOUNTANT')
   OR (r.template_key IN ('VENDOR_ADMIN','ACCOUNTANT') AND r.template_version=1);


-- Consolidated in original Flyway order from V21__tenant_warehouses_and_stock_transfers.sql
-- Tenant-owned branch warehouses and auditable transfer lifecycle.
CREATE TABLE warehouses (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  branch_id BIGINT NOT NULL,
  code VARCHAR(40) NOT NULL,
  name VARCHAR(160) NOT NULL,
  active BOOLEAN NOT NULL DEFAULT TRUE,
  created_by VARCHAR(100) NOT NULL,
  updated_by VARCHAR(100) NOT NULL,
  created_at TIMESTAMP(6) NOT NULL,
  updated_at TIMESTAMP(6) NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_warehouses_tenant_id (tenant_id,id),
  UNIQUE KEY uk_warehouses_tenant_branch_id (tenant_id,branch_id,id),
  UNIQUE KEY uk_warehouses_tenant_branch_code (tenant_id,branch_id,code),
  KEY ix_warehouses_tenant_branch_active (tenant_id,branch_id,active,code),
  CONSTRAINT fk_warehouses_branch FOREIGN KEY (tenant_id,branch_id)
    REFERENCES branches(tenant_id,id),
  CONSTRAINT fk_warehouses_created_by FOREIGN KEY (tenant_id,created_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_warehouses_updated_by FOREIGN KEY (tenant_id,updated_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_warehouses_code CHECK (CHAR_LENGTH(code) BETWEEN 2 AND 40 AND code=UPPER(code)),
  CONSTRAINT chk_warehouses_name CHECK (CHAR_LENGTH(TRIM(name)) BETWEEN 1 AND 160)
);

CREATE TABLE warehouse_inventory (
  tenant_id BIGINT NOT NULL,
  warehouse_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  on_hand INT NOT NULL DEFAULT 0,
  reserved INT NOT NULL DEFAULT 0,
  damaged INT NOT NULL DEFAULT 0,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (tenant_id,warehouse_id,product_id),
  KEY ix_warehouse_inventory_product (tenant_id,product_id,warehouse_id),
  CONSTRAINT fk_warehouse_inventory_warehouse FOREIGN KEY (tenant_id,warehouse_id)
    REFERENCES warehouses(tenant_id,id),
  CONSTRAINT fk_warehouse_inventory_product FOREIGN KEY (tenant_id,product_id)
    REFERENCES products(tenant_id,id),
  CONSTRAINT chk_warehouse_inventory_quantities CHECK (
    on_hand >= 0 AND reserved >= 0 AND damaged >= 0
    AND reserved + damaged <= on_hand
  )
);

CREATE TABLE inventory_transfers (
  id VARCHAR(36) NOT NULL,
  tenant_id BIGINT NOT NULL,
  command_key VARCHAR(80) NOT NULL,
  source_type VARCHAR(12) NOT NULL,
  source_warehouse_id BIGINT NULL,
  source_branch_id BIGINT NOT NULL,
  destination_type VARCHAR(12) NOT NULL,
  destination_warehouse_id BIGINT NULL,
  destination_branch_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  quantity INT NOT NULL,
  received_quantity INT NOT NULL DEFAULT 0,
  status VARCHAR(28) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  created_by VARCHAR(100) NOT NULL,
  approved_by VARCHAR(100) NULL,
  dispatched_by VARCHAR(100) NULL,
  completed_by VARCHAR(100) NULL,
  created_at TIMESTAMP(6) NOT NULL,
  approved_at TIMESTAMP(6) NULL,
  dispatched_at TIMESTAMP(6) NULL,
  completed_at TIMESTAMP(6) NULL,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_inventory_transfer_tenant_id (tenant_id,id),
  UNIQUE KEY uk_inventory_transfer_command (tenant_id,source_branch_id,command_key),
  KEY ix_inventory_transfer_source (tenant_id,source_branch_id,created_at,id),
  KEY ix_inventory_transfer_destination (tenant_id,destination_branch_id,created_at,id),
  KEY ix_inventory_transfer_source_warehouse (tenant_id,source_warehouse_id,status),
  KEY ix_inventory_transfer_destination_warehouse (tenant_id,destination_warehouse_id,status),
  CONSTRAINT fk_inventory_transfer_source_branch FOREIGN KEY (tenant_id,source_branch_id)
    REFERENCES branches(tenant_id,id),
  CONSTRAINT fk_inventory_transfer_destination_branch FOREIGN KEY (tenant_id,destination_branch_id)
    REFERENCES branches(tenant_id,id),
  CONSTRAINT fk_inventory_transfer_source_warehouse FOREIGN KEY (tenant_id,source_branch_id,source_warehouse_id)
    REFERENCES warehouses(tenant_id,branch_id,id),
  CONSTRAINT fk_inventory_transfer_destination_warehouse FOREIGN KEY (tenant_id,destination_branch_id,destination_warehouse_id)
    REFERENCES warehouses(tenant_id,branch_id,id),
  CONSTRAINT fk_inventory_transfer_product FOREIGN KEY (tenant_id,product_id)
    REFERENCES products(tenant_id,id),
  CONSTRAINT fk_inventory_transfer_created_by FOREIGN KEY (tenant_id,created_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_inventory_transfer_approved_by FOREIGN KEY (tenant_id,approved_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_inventory_transfer_dispatched_by FOREIGN KEY (tenant_id,dispatched_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_inventory_transfer_completed_by FOREIGN KEY (tenant_id,completed_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_inventory_transfer_source CHECK (
    (source_type='WAREHOUSE' AND source_warehouse_id IS NOT NULL)
    OR (source_type='BRANCH' AND source_warehouse_id IS NULL)
  ),
  CONSTRAINT chk_inventory_transfer_destination CHECK (
    (destination_type='WAREHOUSE' AND destination_warehouse_id IS NOT NULL)
    OR (destination_type='BRANCH' AND destination_warehouse_id IS NULL)
  ),
  CONSTRAINT chk_inventory_transfer_location CHECK (
    NOT (source_type=destination_type AND
      ((source_type='WAREHOUSE' AND source_warehouse_id=destination_warehouse_id)
       OR (source_type='BRANCH' AND source_branch_id=destination_branch_id)))
  ),
  CONSTRAINT chk_inventory_transfer_quantities CHECK (
    quantity > 0 AND received_quantity >= 0 AND received_quantity <= quantity
  ),
  CONSTRAINT chk_inventory_transfer_status CHECK (
    status IN ('DRAFT','APPROVED','IN_TRANSIT','PARTIALLY_RECEIVED','RECEIVED','RECEIVED_WITH_DISCREPANCY','CANCELLED')
  )
);

CREATE TABLE inventory_transfer_events (
  id VARCHAR(36) NOT NULL,
  tenant_id BIGINT NOT NULL,
  transfer_id VARCHAR(36) NOT NULL,
  event_type VARCHAR(32) NOT NULL,
  actor_username VARCHAR(100) NOT NULL,
  quantity INT NULL,
  is_final BOOLEAN NULL,
  command_key VARCHAR(80) NULL,
  detail VARCHAR(500) NOT NULL,
  occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_inventory_transfer_event_tenant_id (tenant_id,id),
  UNIQUE KEY uk_inventory_transfer_event_command (tenant_id,transfer_id,command_key),
  KEY ix_inventory_transfer_event_timeline (tenant_id,transfer_id,occurred_at,id),
  CONSTRAINT fk_inventory_transfer_event_transfer FOREIGN KEY (tenant_id,transfer_id)
    REFERENCES inventory_transfers(tenant_id,id),
  CONSTRAINT fk_inventory_transfer_event_actor FOREIGN KEY (tenant_id,actor_username)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_inventory_transfer_event_type CHECK (
    event_type IN ('CREATED','APPROVED','DISPATCHED','RECEIVED','RECEIVED_WITH_DISCREPANCY','CANCELLED')
  ),
  CONSTRAINT chk_inventory_transfer_event_quantity CHECK (quantity IS NULL OR quantity > 0)
);

CREATE TABLE inventory_transfer_movements (
  id VARCHAR(36) NOT NULL,
  tenant_id BIGINT NOT NULL,
  transfer_id VARCHAR(36) NOT NULL,
  location_type VARCHAR(12) NOT NULL,
  warehouse_id BIGINT NULL,
  branch_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  movement_type VARCHAR(16) NOT NULL,
  quantity_delta INT NOT NULL,
  movement_key VARCHAR(100) NOT NULL,
  actor_username VARCHAR(100) NOT NULL,
  occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_inventory_transfer_movement_tenant_id (tenant_id,id),
  UNIQUE KEY uk_inventory_transfer_movement_command (tenant_id,transfer_id,movement_key),
  KEY ix_inventory_transfer_movement_location (tenant_id,location_type,warehouse_id,branch_id,product_id,occurred_at),
  CONSTRAINT fk_inventory_transfer_movement_transfer FOREIGN KEY (tenant_id,transfer_id)
    REFERENCES inventory_transfers(tenant_id,id),
  CONSTRAINT fk_inventory_transfer_movement_branch FOREIGN KEY (tenant_id,branch_id)
    REFERENCES branches(tenant_id,id),
  CONSTRAINT fk_inventory_transfer_movement_warehouse FOREIGN KEY (tenant_id,branch_id,warehouse_id)
    REFERENCES warehouses(tenant_id,branch_id,id),
  CONSTRAINT fk_inventory_transfer_movement_product FOREIGN KEY (tenant_id,product_id)
    REFERENCES products(tenant_id,id),
  CONSTRAINT fk_inventory_transfer_movement_actor FOREIGN KEY (tenant_id,actor_username)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_inventory_transfer_movement_location CHECK (
    (location_type='WAREHOUSE' AND warehouse_id IS NOT NULL)
    OR (location_type='BRANCH' AND warehouse_id IS NULL)
  ),
  CONSTRAINT chk_inventory_transfer_movement_type CHECK (
    (movement_type='DISPATCH_OUT' AND quantity_delta<0)
    OR (movement_type='RECEIPT_IN' AND quantity_delta>0)
  )
);

CREATE TABLE warehouse_audit_events (
  id VARCHAR(36) NOT NULL,
  tenant_id BIGINT NOT NULL,
  warehouse_id BIGINT NOT NULL,
  actor_username VARCHAR(100) NOT NULL,
  action VARCHAR(24) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  before_state TEXT NULL,
  after_state TEXT NOT NULL,
  occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_warehouse_audit_timeline (tenant_id,warehouse_id,occurred_at,id),
  CONSTRAINT fk_warehouse_audit_warehouse FOREIGN KEY (tenant_id,warehouse_id)
    REFERENCES warehouses(tenant_id,id),
  CONSTRAINT fk_warehouse_audit_actor FOREIGN KEY (tenant_id,actor_username)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_warehouse_audit_action CHECK (action IN ('CREATED','UPDATED','DEACTIVATED','REACTIVATED'))
);

/*!80000 CREATE TRIGGER trg_inventory_transfer_events_no_update BEFORE UPDATE ON inventory_transfer_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Inventory transfer events are immutable' */;
/*!80000 CREATE TRIGGER trg_inventory_transfer_events_no_delete BEFORE DELETE ON inventory_transfer_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Inventory transfer events cannot be deleted' */;
/*!80000 CREATE TRIGGER trg_warehouse_audit_events_no_update BEFORE UPDATE ON warehouse_audit_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Warehouse audit events are immutable' */;
/*!80000 CREATE TRIGGER trg_warehouse_audit_events_no_delete BEFORE DELETE ON warehouse_audit_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Warehouse audit events cannot be deleted' */;
/*!80000 CREATE TRIGGER trg_inventory_transfer_movements_no_update BEFORE UPDATE ON inventory_transfer_movements FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Inventory transfer movements are immutable' */;
/*!80000 CREATE TRIGGER trg_inventory_transfer_movements_no_delete BEFORE DELETE ON inventory_transfer_movements FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Inventory transfer movements cannot be deleted' */;


-- Consolidated in original Flyway order from V22__vendor_inventory_transfer_permission.sql
-- Activate the already-approved SRS inventory transfer permission for warehouse operations.
INSERT INTO vendor_permission_catalogue(permission) VALUES ('INVENTORY_TRANSFER');

INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
SELECT r.tenant_id,r.id,'INVENTORY_TRANSFER',r.updated_by
FROM vendor_roles r
LEFT JOIN vendor_role_permissions existing
  ON existing.tenant_id=r.tenant_id
 AND existing.role_id=r.id
 AND existing.permission='INVENTORY_TRANSFER'
WHERE (r.role_key IN ('standard:VENDOR_ADMIN','standard:INVENTORY_MANAGER')
       OR (r.template_key IN ('VENDOR_ADMIN','INVENTORY_MANAGER') AND r.template_version=1))
  AND existing.permission IS NULL;

INSERT INTO vendor_access_audit_events
  (tenant_id,actor_username,resource_type,resource_id,action,reason)
SELECT r.tenant_id,r.updated_by,'ROLE',CAST(r.id AS CHAR),'INVENTORY_TRANSFER_PERMISSION_MIGRATED',
       'SRS inventory transfer permission enabled for Vendor Admin and Inventory Manager warehouse operations'
FROM vendor_roles r
WHERE r.role_key IN ('standard:VENDOR_ADMIN','standard:INVENTORY_MANAGER')
   OR (r.template_key IN ('VENDOR_ADMIN','INVENTORY_MANAGER') AND r.template_version=1);


-- Consolidated in original Flyway order from V23__tenant_online_returns_and_vendor_review.sql
-- Tenant-scoped online return requests. No refund, carrier label, or stock movement.
CREATE TABLE online_return_policies (
 tenant_id BIGINT NOT NULL PRIMARY KEY, return_window_days INT NOT NULL DEFAULT 0,
 version BIGINT NOT NULL DEFAULT 0, updated_by VARCHAR(100) NOT NULL, updated_at TIMESTAMP(6) NOT NULL,
 CONSTRAINT fk_online_return_policy_tenant FOREIGN KEY(tenant_id) REFERENCES tenants(id),
 CONSTRAINT fk_online_return_policy_actor FOREIGN KEY(tenant_id,updated_by) REFERENCES employees(tenant_id,username),
 CONSTRAINT chk_online_return_window CHECK(return_window_days BETWEEN 0 AND 365)
);
CREATE TABLE online_return_policy_events (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL, actor_username VARCHAR(100) NOT NULL,
 before_days INT NOT NULL, after_days INT NOT NULL, reason VARCHAR(500) NOT NULL, occurred_at TIMESTAMP(6) NOT NULL,
 KEY ix_online_return_policy_events_tenant(tenant_id,occurred_at,id),
 CONSTRAINT fk_online_return_policy_event_tenant FOREIGN KEY(tenant_id) REFERENCES tenants(id),
 CONSTRAINT fk_online_return_policy_event_actor FOREIGN KEY(tenant_id,actor_username) REFERENCES employees(tenant_id,username),
 CONSTRAINT chk_online_return_policy_event_days CHECK(before_days BETWEEN 0 AND 365 AND after_days BETWEEN 0 AND 365)
);
CREATE TABLE online_returns (
 id VARCHAR(36) NOT NULL PRIMARY KEY, tenant_id BIGINT NOT NULL, customer_id BIGINT NOT NULL, order_id VARCHAR(36) NOT NULL,
 idempotency_key VARCHAR(64) NOT NULL, request_hash VARCHAR(64) NOT NULL, reason VARCHAR(250) NOT NULL,
 status VARCHAR(16) NOT NULL DEFAULT 'REQUESTED', reviewed_by VARCHAR(100) NULL, review_reason VARCHAR(500) NULL,
 customer_message VARCHAR(500) NULL, created_at TIMESTAMP(6) NOT NULL, reviewed_at TIMESTAMP(6) NULL, version BIGINT NOT NULL DEFAULT 0,
 UNIQUE KEY uk_online_return_tenant_id(tenant_id,id), UNIQUE KEY uk_online_return_idempotency(tenant_id,customer_id,idempotency_key),
 KEY ix_online_return_order(tenant_id,order_id,status),
 CONSTRAINT fk_online_return_order FOREIGN KEY(tenant_id,order_id) REFERENCES orders(tenant_id,id),
 CONSTRAINT fk_online_return_customer FOREIGN KEY(customer_id) REFERENCES customer_profiles(id),
 CONSTRAINT fk_online_return_reviewer FOREIGN KEY(tenant_id,reviewed_by) REFERENCES employees(tenant_id,username),
 CONSTRAINT chk_online_return_status CHECK(status IN ('REQUESTED','APPROVED','REJECTED')),
 CONSTRAINT chk_online_return_review CHECK((status='REQUESTED' AND reviewed_by IS NULL AND reviewed_at IS NULL) OR (status<>'REQUESTED' AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL AND review_reason IS NOT NULL AND customer_message IS NOT NULL))
);
CREATE TABLE online_return_items (
 tenant_id BIGINT NOT NULL, return_id VARCHAR(36) NOT NULL, order_id VARCHAR(36) NOT NULL,
 product_id BIGINT NOT NULL, product_name VARCHAR(160) NOT NULL, quantity INT NOT NULL,
 PRIMARY KEY(tenant_id,return_id,product_id),
 CONSTRAINT fk_online_return_item_return FOREIGN KEY(tenant_id,return_id) REFERENCES online_returns(tenant_id,id),
 CONSTRAINT fk_online_return_item_order_line FOREIGN KEY(tenant_id,order_id,product_id) REFERENCES order_items(tenant_id,order_id,product_id),
 CONSTRAINT chk_online_return_item_quantity CHECK(quantity BETWEEN 1 AND 10000)
);
CREATE TABLE online_return_events (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL, return_id VARCHAR(36) NOT NULL,
 actor_type VARCHAR(12) NOT NULL, actor_id VARCHAR(100) NOT NULL, event_type VARCHAR(24) NOT NULL,
 customer_message VARCHAR(500) NOT NULL, occurred_at TIMESTAMP(6) NOT NULL,
 KEY ix_online_return_events_history(tenant_id,return_id,occurred_at,id),
 CONSTRAINT fk_online_return_event_return FOREIGN KEY(tenant_id,return_id) REFERENCES online_returns(tenant_id,id),
 CONSTRAINT chk_online_return_event_actor CHECK(actor_type IN('CUSTOMER','VENDOR')),
 CONSTRAINT chk_online_return_event_type CHECK(event_type IN('REQUESTED','APPROVED','REJECTED'))
);
/*!80000 CREATE TRIGGER trg_online_return_events_no_update BEFORE UPDATE ON online_return_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Online return events are immutable' */;
/*!80000 CREATE TRIGGER trg_online_return_events_no_delete BEFORE DELETE ON online_return_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Online return events are immutable' */;
/*!80000 CREATE TRIGGER trg_online_return_policy_events_no_update BEFORE UPDATE ON online_return_policy_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Online return policy events are immutable' */;
/*!80000 CREATE TRIGGER trg_online_return_policy_events_no_delete BEFORE DELETE ON online_return_policy_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Online return policy events are immutable' */;
INSERT INTO vendor_permission_catalogue(permission) VALUES('RETURN_VIEW'),('RETURN_APPROVE');
-- Vendor Admin can configure/review; Inventory Manager receives read-only queue visibility.
INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
SELECT r.tenant_id,r.id,'RETURN_VIEW',r.updated_by FROM vendor_roles r
LEFT JOIN vendor_role_permissions x ON x.tenant_id=r.tenant_id AND x.role_id=r.id AND x.permission='RETURN_VIEW'
WHERE (r.role_key IN('standard:VENDOR_ADMIN','standard:INVENTORY_MANAGER') OR (r.template_key IN('VENDOR_ADMIN','INVENTORY_MANAGER') AND r.template_version=1))
AND x.permission IS NULL;
INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
SELECT r.tenant_id,r.id,'RETURN_APPROVE',r.updated_by FROM vendor_roles r
LEFT JOIN vendor_role_permissions x ON x.tenant_id=r.tenant_id AND x.role_id=r.id AND x.permission='RETURN_APPROVE'
WHERE (r.role_key='standard:VENDOR_ADMIN' OR (r.template_key='VENDOR_ADMIN' AND r.template_version=1))
AND x.permission IS NULL;
INSERT INTO vendor_access_audit_events(tenant_id,actor_username,resource_type,resource_id,action,reason)
SELECT r.tenant_id,r.updated_by,'ROLE',CAST(r.id AS CHAR),'ONLINE_RETURN_PERMISSION_MIGRATED','Online return access enabled for tenant operations'
FROM vendor_roles r
WHERE r.role_key IN('standard:VENDOR_ADMIN','standard:INVENTORY_MANAGER') OR (r.template_key IN('VENDOR_ADMIN','INVENTORY_MANAGER') AND r.template_version=1);


-- Consolidated in original Flyway order from V24__tenant_service_sla_escalations.sql
-- Tenant-owned escalation rules and idempotent, acknowledgeable SLA escalation records.
CREATE TABLE service_sla_escalation_policies (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  case_type VARCHAR(24) NOT NULL,
  priority VARCHAR(16) NOT NULL,
  breach_type VARCHAR(16) NOT NULL,
  escalation_level INT NOT NULL,
  after_minutes INT NOT NULL,
  recipient_role_key VARCHAR(64) NOT NULL,
  enabled BOOLEAN NOT NULL DEFAULT TRUE,
  created_by VARCHAR(100) NOT NULL,
  updated_by VARCHAR(100) NOT NULL,
  created_at TIMESTAMP(6) NOT NULL,
  updated_at TIMESTAMP(6) NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_service_sla_escalation_policy (tenant_id,case_type,priority,breach_type,escalation_level),
  KEY ix_service_sla_escalation_policy_active (tenant_id,enabled,case_type,priority,breach_type,escalation_level),
  CONSTRAINT fk_service_sla_escalation_policy_creator FOREIGN KEY (tenant_id,created_by) REFERENCES employees(tenant_id,username),
  CONSTRAINT fk_service_sla_escalation_policy_updater FOREIGN KEY (tenant_id,updated_by) REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_service_sla_escalation_policy_case CHECK (
    (case_type='SERVICE_REQUEST' AND priority IN ('LOW','NORMAL','HIGH','URGENT'))
    OR (case_type='WARRANTY_CLAIM' AND priority='NORMAL')
  ),
  CONSTRAINT chk_service_sla_escalation_policy_breach CHECK (breach_type IN ('RESPONSE','RESOLUTION')),
  CONSTRAINT chk_service_sla_escalation_policy_level CHECK (escalation_level BETWEEN 1 AND 5),
  CONSTRAINT chk_service_sla_escalation_policy_delay CHECK (after_minutes BETWEEN 0 AND 525600),
  CONSTRAINT chk_service_sla_escalation_policy_role CHECK (recipient_role_key REGEXP '^[A-Z][A-Z0-9_]{1,63}$')
);

CREATE TABLE service_sla_escalations (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  service_case_sla_id BIGINT NOT NULL,
  breach_type VARCHAR(16) NOT NULL,
  escalation_level INT NOT NULL,
  recipient_role_key VARCHAR(64) NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'OPEN',
  escalated_at TIMESTAMP(6) NOT NULL,
  acknowledged_by VARCHAR(100) NULL,
  acknowledged_at TIMESTAMP(6) NULL,
  acknowledgement_note VARCHAR(500) NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_service_sla_escalation_tenant_id (tenant_id,id),
  UNIQUE KEY uk_service_sla_escalation_level (tenant_id,service_case_sla_id,breach_type,escalation_level),
  KEY ix_service_sla_escalation_queue (tenant_id,status,escalated_at,id),
  CONSTRAINT fk_service_sla_escalation_clock FOREIGN KEY (tenant_id,service_case_sla_id)
    REFERENCES service_case_sla(tenant_id,id),
  CONSTRAINT fk_service_sla_escalation_ack_actor FOREIGN KEY (tenant_id,acknowledged_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_service_sla_escalation_breach CHECK (breach_type IN ('RESPONSE','RESOLUTION')),
  CONSTRAINT chk_service_sla_escalation_level CHECK (escalation_level BETWEEN 1 AND 5),
  CONSTRAINT chk_service_sla_escalation_status CHECK (status IN ('OPEN','ACKNOWLEDGED')),
  CONSTRAINT chk_service_sla_escalation_ack CHECK (
    (status='OPEN' AND acknowledged_by IS NULL AND acknowledged_at IS NULL AND acknowledgement_note IS NULL)
    OR (status='ACKNOWLEDGED' AND acknowledged_by IS NOT NULL AND acknowledged_at IS NOT NULL AND acknowledgement_note IS NOT NULL)
  )
);

CREATE TABLE service_sla_escalation_events (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  escalation_id BIGINT NOT NULL,
  event_type VARCHAR(24) NOT NULL,
  actor_type VARCHAR(10) NOT NULL,
  actor_id VARCHAR(100) NOT NULL,
  detail VARCHAR(500) NOT NULL,
  occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_service_sla_escalation_event_timeline (tenant_id,escalation_id,occurred_at,id),
  CONSTRAINT fk_service_sla_escalation_event FOREIGN KEY (tenant_id,escalation_id)
    REFERENCES service_sla_escalations(tenant_id,id),
  CONSTRAINT chk_service_sla_escalation_event_type CHECK (event_type IN ('CREATED','ACKNOWLEDGED')),
  CONSTRAINT chk_service_sla_escalation_event_actor CHECK (actor_type IN ('VENDOR','SYSTEM'))
);

/*!80000 CREATE TRIGGER trg_service_sla_escalation_events_no_update BEFORE UPDATE ON service_sla_escalation_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Service SLA escalation events are immutable' */;
/*!80000 CREATE TRIGGER trg_service_sla_escalation_events_no_delete BEFORE DELETE ON service_sla_escalation_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Service SLA escalation events cannot be deleted' */;


-- Consolidated in original Flyway order from V25__service_sla_escalation_policy_audit.sql
-- Immutable audit trail for every tenant SLA escalation policy change.
ALTER TABLE service_sla_escalation_policies
  ADD COLUMN updated_reason VARCHAR(500) NOT NULL DEFAULT 'Initial policy creation';

ALTER TABLE service_sla_escalation_policies
  ADD CONSTRAINT uk_service_sla_escalation_policy_tenant_id UNIQUE (tenant_id,id);

CREATE TABLE service_sla_escalation_policy_audit (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  policy_id BIGINT NOT NULL,
  case_type VARCHAR(24) NOT NULL,
  priority VARCHAR(16) NOT NULL,
  breach_type VARCHAR(16) NOT NULL,
  escalation_level INT NOT NULL,
  change_type VARCHAR(12) NOT NULL,
  previous_after_minutes INT NULL,
  previous_recipient_role_key VARCHAR(64) NULL,
  previous_enabled BOOLEAN NULL,
  after_minutes INT NOT NULL,
  recipient_role_key VARCHAR(64) NOT NULL,
  enabled BOOLEAN NOT NULL,
  actor_username VARCHAR(100) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_service_sla_escalation_policy_audit_timeline (tenant_id,policy_id,occurred_at,id),
  CONSTRAINT fk_service_sla_escalation_policy_audit_policy
    FOREIGN KEY (tenant_id,policy_id)
    REFERENCES service_sla_escalation_policies(tenant_id,id),
  CONSTRAINT fk_service_sla_escalation_policy_audit_actor
    FOREIGN KEY (tenant_id,actor_username) REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_service_sla_escalation_policy_audit_change CHECK (change_type IN ('CREATED','UPDATED')),
  CONSTRAINT chk_service_sla_escalation_policy_audit_delay CHECK (after_minutes BETWEEN 0 AND 525600)
);

/*!80000 CREATE TRIGGER trg_service_sla_escalation_policy_audit_no_update BEFORE UPDATE ON service_sla_escalation_policy_audit FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Service SLA escalation policy audit is immutable' */;
/*!80000 CREATE TRIGGER trg_service_sla_escalation_policy_audit_no_delete BEFORE DELETE ON service_sla_escalation_policy_audit FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Service SLA escalation policy audit cannot be deleted' */;


-- Consolidated in original Flyway order from V26__shipment_serial_asset_traceability.sql
-- Serialized units captured during fulfilment and linked immutably to installation jobs.
ALTER TABLE installation_jobs
  ADD CONSTRAINT uk_installation_job_order_id UNIQUE (tenant_id,order_id,id);

CREATE TABLE shipment_serial_assets (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  shipment_id BIGINT NOT NULL,
  order_id VARCHAR(36) NOT NULL,
  product_id BIGINT NOT NULL,
  serial_number VARCHAR(120) NOT NULL,
  recorded_by VARCHAR(100) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  recorded_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uk_shipment_serial_asset_tenant_id (tenant_id,id),
  UNIQUE KEY uk_shipment_serial_asset_tenant_order_id (tenant_id,id,order_id),
  UNIQUE KEY uk_shipment_serial_asset_tenant_serial (tenant_id,serial_number),
  KEY ix_shipment_serial_asset_order (tenant_id,order_id,product_id,id),
  KEY ix_shipment_serial_asset_shipment (tenant_id,shipment_id,product_id,id),
  CONSTRAINT fk_shipment_serial_asset_shipment FOREIGN KEY (tenant_id,shipment_id) REFERENCES shipments(tenant_id,id),
  CONSTRAINT fk_shipment_serial_asset_order FOREIGN KEY (tenant_id,order_id) REFERENCES orders(tenant_id,id),
  CONSTRAINT fk_shipment_serial_asset_order_item FOREIGN KEY (tenant_id,order_id,product_id) REFERENCES order_items(tenant_id,order_id,product_id),
  CONSTRAINT fk_shipment_serial_asset_product FOREIGN KEY (tenant_id,product_id) REFERENCES products(tenant_id,id),
  CONSTRAINT fk_shipment_serial_asset_actor FOREIGN KEY (tenant_id,recorded_by) REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_shipment_serial_asset_serial CHECK (CHAR_LENGTH(TRIM(serial_number)) BETWEEN 1 AND 120),
  CONSTRAINT chk_shipment_serial_asset_reason CHECK (CHAR_LENGTH(TRIM(reason)) BETWEEN 1 AND 500)
);

CREATE TABLE installation_serial_asset_links (
  tenant_id BIGINT NOT NULL,
  serial_asset_id BIGINT NOT NULL,
  order_id VARCHAR(36) NOT NULL,
  installation_id BIGINT NOT NULL,
  linked_by VARCHAR(100) NOT NULL,
  linked_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (tenant_id,serial_asset_id),
  KEY ix_installation_serial_asset_order (tenant_id,order_id,installation_id),
  CONSTRAINT fk_installation_serial_asset_asset FOREIGN KEY (tenant_id,serial_asset_id,order_id)
    REFERENCES shipment_serial_assets(tenant_id,id,order_id),
  CONSTRAINT fk_installation_serial_asset_job FOREIGN KEY (tenant_id,order_id,installation_id)
    REFERENCES installation_jobs(tenant_id,order_id,id),
  CONSTRAINT fk_installation_serial_asset_actor FOREIGN KEY (tenant_id,linked_by) REFERENCES employees(tenant_id,username)
);

CREATE TABLE shipment_serial_asset_events (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  serial_asset_id BIGINT NOT NULL,
  actor_username VARCHAR(100) NOT NULL,
  event_type VARCHAR(32) NOT NULL,
  detail VARCHAR(500) NOT NULL,
  occurred_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_shipment_serial_asset_event_timeline (tenant_id,serial_asset_id,occurred_at,id),
  CONSTRAINT fk_shipment_serial_asset_event_asset FOREIGN KEY (tenant_id,serial_asset_id) REFERENCES shipment_serial_assets(tenant_id,id),
  CONSTRAINT fk_shipment_serial_asset_event_actor FOREIGN KEY (tenant_id,actor_username) REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_shipment_serial_asset_event_type CHECK (event_type IN ('CAPTURED_AT_SHIPMENT','INSTALLATION_LINKED','INSTALLATION_COMMISSIONED'))
);

/*!80000 CREATE TRIGGER trg_shipment_serial_assets_no_update BEFORE UPDATE ON shipment_serial_assets FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Serialized asset identity is immutable' */;
/*!80000 CREATE TRIGGER trg_shipment_serial_assets_no_delete BEFORE DELETE ON shipment_serial_assets FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Serialized assets cannot be deleted' */;
/*!80000 CREATE TRIGGER trg_installation_serial_asset_links_no_update BEFORE UPDATE ON installation_serial_asset_links FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Installation serial asset links are immutable' */;
/*!80000 CREATE TRIGGER trg_installation_serial_asset_links_no_delete BEFORE DELETE ON installation_serial_asset_links FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Installation serial asset links cannot be deleted' */;
/*!80000 CREATE TRIGGER trg_shipment_serial_asset_events_no_update BEFORE UPDATE ON shipment_serial_asset_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Shipment serial asset events are immutable' */;
/*!80000 CREATE TRIGGER trg_shipment_serial_asset_events_no_delete BEFORE DELETE ON shipment_serial_asset_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Shipment serial asset events cannot be deleted' */;


-- Consolidated in original Flyway order from V27__inbound_serial_receiving.sql
-- Opt-in serial tracking; existing products retain their aggregate stock behavior.
ALTER TABLE products
  ADD COLUMN serial_tracking_required BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE inventory_receipts
  ADD CONSTRAINT uk_inventory_receipts_tenant_branch_id_product
  UNIQUE (tenant_id,branch_id,id,product_id);

CREATE TABLE inventory_receipt_serial_assets (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  branch_id BIGINT NOT NULL,
  receipt_id VARCHAR(36) NOT NULL,
  product_id BIGINT NOT NULL,
  serial_number VARCHAR(120) NOT NULL,
  recorded_by VARCHAR(100) NOT NULL,
  recorded_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uk_inventory_receipt_serial_asset_tenant_id (tenant_id,id),
  UNIQUE KEY uk_inventory_receipt_serial_asset_tenant_product (tenant_id,id,product_id),
  UNIQUE KEY uk_inventory_receipt_serial_asset_tenant_serial (tenant_id,serial_number),
  KEY ix_inventory_receipt_serial_asset_receipt (tenant_id,branch_id,receipt_id,id),
  CONSTRAINT fk_inventory_receipt_serial_asset_receipt
    FOREIGN KEY (tenant_id,branch_id,receipt_id,product_id)
    REFERENCES inventory_receipts (tenant_id,branch_id,id,product_id),
  CONSTRAINT fk_inventory_receipt_serial_asset_product
    FOREIGN KEY (tenant_id,product_id) REFERENCES products (tenant_id,id),
  CONSTRAINT fk_inventory_receipt_serial_asset_actor
    FOREIGN KEY (tenant_id,recorded_by) REFERENCES employees (tenant_id,username),
  CONSTRAINT chk_inventory_receipt_serial_asset_serial
    CHECK (CHAR_LENGTH(TRIM(serial_number)) BETWEEN 1 AND 120)
);

ALTER TABLE shipment_serial_assets
  ADD COLUMN receipt_serial_asset_id BIGINT NULL;

ALTER TABLE shipment_serial_assets
  ADD CONSTRAINT uk_shipment_serial_asset_receipt_source
  UNIQUE (tenant_id,receipt_serial_asset_id);

ALTER TABLE shipment_serial_assets
  ADD CONSTRAINT fk_shipment_serial_asset_receipt_source
  FOREIGN KEY (tenant_id,receipt_serial_asset_id,product_id)
  REFERENCES inventory_receipt_serial_assets (tenant_id,id,product_id);

/*!80000 CREATE TRIGGER trg_inventory_receipt_serial_assets_no_update BEFORE UPDATE ON inventory_receipt_serial_assets FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Received serial identity is immutable' */;
/*!80000 CREATE TRIGGER trg_inventory_receipt_serial_assets_no_delete BEFORE DELETE ON inventory_receipt_serial_assets FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Received serial identity is append-only' */;


-- Consolidated in original Flyway order from V28__serial_aware_warehouse_transfers.sql
-- Serial position, reservation and immutable movement history for warehouse/branch transfers.
ALTER TABLE inventory_transfers
  ADD UNIQUE KEY uk_inventory_transfer_tenant_id_product (tenant_id,id,product_id);

CREATE TABLE inventory_serial_asset_positions (
  tenant_id BIGINT NOT NULL,
  serial_asset_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  location_type VARCHAR(16) NOT NULL,
  branch_id BIGINT NOT NULL,
  warehouse_id BIGINT NULL,
  status VARCHAR(16) NOT NULL,
  reserved_transfer_id VARCHAR(36) NULL,
  in_transit_transfer_id VARCHAR(36) NULL,
  version BIGINT NOT NULL DEFAULT 0,
  updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (tenant_id,serial_asset_id),
  UNIQUE KEY uk_inventory_serial_asset_position_product (tenant_id,serial_asset_id,product_id),
  KEY ix_inventory_serial_asset_position_location (tenant_id,location_type,branch_id,warehouse_id,product_id,status),
  KEY ix_inventory_serial_asset_position_reserved (tenant_id,reserved_transfer_id,status),
  KEY ix_inventory_serial_asset_position_transit (tenant_id,in_transit_transfer_id,status),
  CONSTRAINT fk_inventory_serial_asset_position_source
    FOREIGN KEY (tenant_id,serial_asset_id,product_id)
    REFERENCES inventory_receipt_serial_assets (tenant_id,id,product_id),
  CONSTRAINT fk_inventory_serial_asset_position_branch
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches (tenant_id,id),
  CONSTRAINT fk_inventory_serial_asset_position_warehouse
    FOREIGN KEY (tenant_id,branch_id,warehouse_id) REFERENCES warehouses (tenant_id,branch_id,id),
  CONSTRAINT fk_inventory_serial_asset_position_reserved_transfer
    FOREIGN KEY (tenant_id,reserved_transfer_id,product_id)
    REFERENCES inventory_transfers (tenant_id,id,product_id),
  CONSTRAINT fk_inventory_serial_asset_position_transit_transfer
    FOREIGN KEY (tenant_id,in_transit_transfer_id,product_id)
    REFERENCES inventory_transfers (tenant_id,id,product_id),
  CONSTRAINT chk_inventory_serial_asset_position_state CHECK (
    (status='AVAILABLE' AND reserved_transfer_id IS NULL AND in_transit_transfer_id IS NULL
      AND location_type IN ('BRANCH','WAREHOUSE'))
    OR (status='RESERVED' AND reserved_transfer_id IS NOT NULL AND in_transit_transfer_id IS NULL
      AND location_type IN ('BRANCH','WAREHOUSE'))
    OR (status='IN_TRANSIT' AND reserved_transfer_id IS NULL AND in_transit_transfer_id IS NOT NULL
      AND location_type='IN_TRANSIT' AND warehouse_id IS NULL)
    OR (status='SHIPPED' AND reserved_transfer_id IS NULL AND in_transit_transfer_id IS NULL
      AND location_type='SHIPPED' AND warehouse_id IS NULL)
    OR (status='DISCREPANCY' AND reserved_transfer_id IS NULL AND in_transit_transfer_id IS NULL
      AND location_type='DISCREPANCY' AND warehouse_id IS NULL)
  ),
  CONSTRAINT chk_inventory_serial_asset_position_location CHECK (
    (location_type='WAREHOUSE' AND warehouse_id IS NOT NULL)
    OR (location_type<>'WAREHOUSE' AND warehouse_id IS NULL)
  )
);

CREATE TABLE inventory_transfer_serial_assets (
  tenant_id BIGINT NOT NULL,
  transfer_id VARCHAR(36) NOT NULL,
  receipt_serial_asset_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  serial_number VARCHAR(120) NOT NULL,
  state VARCHAR(16) NOT NULL,
  receipt_command_key VARCHAR(80) NULL,
  PRIMARY KEY (tenant_id,transfer_id,receipt_serial_asset_id),
  UNIQUE KEY uk_inventory_transfer_serial_number (tenant_id,transfer_id,serial_number),
  KEY ix_inventory_transfer_serial_state (tenant_id,transfer_id,state,serial_number),
  CONSTRAINT fk_inventory_transfer_serial_transfer
    FOREIGN KEY (tenant_id,transfer_id,product_id)
    REFERENCES inventory_transfers (tenant_id,id,product_id),
  CONSTRAINT fk_inventory_transfer_serial_source
    FOREIGN KEY (tenant_id,receipt_serial_asset_id,product_id)
    REFERENCES inventory_receipt_serial_assets (tenant_id,id,product_id),
  CONSTRAINT chk_inventory_transfer_serial_state CHECK (
    state IN ('RESERVED','IN_TRANSIT','RECEIVED','DISCREPANCY','CANCELLED')
  )
);

CREATE TABLE inventory_serial_asset_movements (
  id VARCHAR(36) NOT NULL,
  tenant_id BIGINT NOT NULL,
  serial_asset_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  transfer_id VARCHAR(36) NULL,
  from_location_type VARCHAR(16) NULL,
  from_branch_id BIGINT NULL,
  from_warehouse_id BIGINT NULL,
  to_location_type VARCHAR(16) NOT NULL,
  to_branch_id BIGINT NOT NULL,
  to_warehouse_id BIGINT NULL,
  movement_type VARCHAR(32) NOT NULL,
  movement_key VARCHAR(140) NOT NULL,
  actor_username VARCHAR(100) NOT NULL,
  detail VARCHAR(500) NOT NULL,
  occurred_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uk_inventory_serial_asset_movement_tenant_id (tenant_id,id),
  UNIQUE KEY uk_inventory_serial_asset_movement_key (tenant_id,serial_asset_id,movement_key),
  KEY ix_inventory_serial_asset_movement_timeline (tenant_id,serial_asset_id,occurred_at,id),
  CONSTRAINT fk_inventory_serial_asset_movement_source
    FOREIGN KEY (tenant_id,serial_asset_id,product_id)
    REFERENCES inventory_receipt_serial_assets (tenant_id,id,product_id),
  CONSTRAINT fk_inventory_serial_asset_movement_transfer
    FOREIGN KEY (tenant_id,transfer_id,product_id)
    REFERENCES inventory_transfers (tenant_id,id,product_id),
  CONSTRAINT fk_inventory_serial_asset_movement_actor
    FOREIGN KEY (tenant_id,actor_username) REFERENCES employees (tenant_id,username),
  CONSTRAINT chk_inventory_serial_asset_movement_type CHECK (
    movement_type IN ('RECEIVED','TRANSFER_RESERVED','TRANSFER_DISPATCHED','TRANSFER_RECEIVED',
      'TRANSFER_CANCELLED','TRANSFER_DISCREPANCY','SHIPPED')
  )
);

-- Existing inbound serials begin at the branch that accepted the receipt. Shipment-linked units
-- are seeded as shipped so pre-V28 history cannot be re-transferred.
INSERT INTO inventory_serial_asset_positions
  (tenant_id,serial_asset_id,product_id,location_type,branch_id,warehouse_id,status,
   reserved_transfer_id,in_transit_transfer_id,version,updated_at)
SELECT a.tenant_id,a.id,a.product_id,
  CASE WHEN s.id IS NULL THEN 'BRANCH' ELSE 'SHIPPED' END,
  a.branch_id,NULL,
  CASE WHEN s.id IS NULL THEN 'AVAILABLE' ELSE 'SHIPPED' END,
  NULL,NULL,0,a.recorded_at
FROM inventory_receipt_serial_assets a
LEFT JOIN shipment_serial_assets s
  ON s.tenant_id=a.tenant_id AND s.receipt_serial_asset_id=a.id;

INSERT INTO inventory_serial_asset_movements
  (id,tenant_id,serial_asset_id,product_id,transfer_id,from_location_type,from_branch_id,
   from_warehouse_id,to_location_type,to_branch_id,to_warehouse_id,movement_type,movement_key,
   actor_username,detail,occurred_at)
SELECT CONCAT('V28-SEED:',a.id),a.tenant_id,a.id,a.product_id,NULL,NULL,NULL,NULL,
  CASE WHEN s.id IS NULL THEN 'BRANCH' ELSE 'SHIPPED' END,
  a.branch_id,NULL,
  CASE WHEN s.id IS NULL THEN 'RECEIVED' ELSE 'SHIPPED' END,
  CONCAT('V28-SEED:',a.id),
  COALESCE(s.recorded_by,a.recorded_by),
  CASE WHEN s.id IS NULL THEN 'Initial location established from stock receipt' ELSE 'Existing shipment linked before serial position tracking' END,
  COALESCE(s.recorded_at,a.recorded_at)
FROM inventory_receipt_serial_assets a
LEFT JOIN shipment_serial_assets s
  ON s.tenant_id=a.tenant_id AND s.receipt_serial_asset_id=a.id;

/*!80000 CREATE TRIGGER trg_inventory_serial_asset_movements_no_update BEFORE UPDATE ON inventory_serial_asset_movements FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Inventory serial movements are immutable' */;
/*!80000 CREATE TRIGGER trg_inventory_serial_asset_movements_no_delete BEFORE DELETE ON inventory_serial_asset_movements FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Inventory serial movements cannot be deleted' */;


-- Consolidated in original Flyway order from V29__installation_commissioning_checklist.sql
-- Tenant-scoped installation commissioning checklist and immutable evidence history.
CREATE TABLE installation_checklist_items (
  tenant_id BIGINT NOT NULL,
  installation_id BIGINT NOT NULL,
  item_key VARCHAR(64) NOT NULL,
  label VARCHAR(255) NOT NULL,
  sort_order SMALLINT NOT NULL,
  required BOOLEAN NOT NULL DEFAULT TRUE,
  completed BOOLEAN NOT NULL DEFAULT FALSE,
  completed_by VARCHAR(100) NULL,
  completed_at TIMESTAMP(6) NULL,
  evidence_note VARCHAR(1000) NULL,
  PRIMARY KEY (tenant_id,installation_id,item_key),
  KEY ix_installation_checklist_order (tenant_id,installation_id,sort_order,item_key),
  CONSTRAINT fk_installation_checklist_job FOREIGN KEY (tenant_id,installation_id)
    REFERENCES installation_jobs(tenant_id,id),
  CONSTRAINT fk_installation_checklist_actor FOREIGN KEY (tenant_id,completed_by)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_installation_checklist_state CHECK (
    (completed=TRUE AND completed_by IS NOT NULL AND completed_at IS NOT NULL AND evidence_note IS NOT NULL)
    OR (completed=FALSE AND completed_by IS NULL AND completed_at IS NULL AND evidence_note IS NULL)
  )
);

CREATE TABLE installation_checklist_events (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  installation_id BIGINT NOT NULL,
  item_key VARCHAR(64) NOT NULL,
  actor_username VARCHAR(100) NOT NULL,
  event_type VARCHAR(32) NOT NULL,
  evidence_note VARCHAR(1000) NOT NULL,
  occurred_at TIMESTAMP(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_installation_checklist_event_timeline (tenant_id,installation_id,occurred_at,id),
  CONSTRAINT fk_installation_checklist_event_item
    FOREIGN KEY (tenant_id,installation_id,item_key)
    REFERENCES installation_checklist_items(tenant_id,installation_id,item_key),
  CONSTRAINT fk_installation_checklist_event_actor
    FOREIGN KEY (tenant_id,actor_username)
    REFERENCES employees(tenant_id,username),
  CONSTRAINT chk_installation_checklist_event_type CHECK (
    event_type IN ('ITEM_COMPLETED','CHECKLIST_SUBMITTED')
  )
);

-- Existing open jobs receive the required checklist. Historical terminal jobs are not
-- represented as having evidence that was never captured.
INSERT INTO installation_checklist_items(
  tenant_id,installation_id,item_key,label,sort_order,required)
SELECT j.tenant_id,j.id,c.item_key,c.label,c.sort_order,TRUE
FROM installation_jobs j
CROSS JOIN (
  SELECT 'SITE_READINESS' item_key,'Site readiness and customer access are confirmed against the approved survey and design' label,10 sort_order
  UNION ALL SELECT 'ORDER_EQUIPMENT_MATCH','Equipment and serialized products match the approved order and records',20
  UNION ALL SELECT 'MOUNTING_MODULES_VERIFIED','Mounting system and modules are verified against the approved design by a qualified installer',30
  UNION ALL SELECT 'ELECTRICAL_WORK_VERIFIED','Electrical connections and protection are verified by a qualified professional against the approved design',40
  UNION ALL SELECT 'EARTHING_SAFETY_VERIFIED','Earthing and applicable safety checks are verified by a qualified professional',50
  UNION ALL SELECT 'INVERTER_COMMISSIONING_VERIFIED','Inverter configuration and commissioning results are verified against the approved plan',60
  UNION ALL SELECT 'MONITORING_CONNECTED','Monitoring and telemetry connectivity are confirmed',70
  UNION ALL SELECT 'CUSTOMER_HANDOVER_COMPLETED','Customer handover and required documentation are completed',80
) c
WHERE j.status IN ('ASSIGNED','IN_PROGRESS');

/*!80000 CREATE TRIGGER trg_installation_checklist_events_no_update BEFORE UPDATE ON installation_checklist_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Installation checklist events are immutable' */;
/*!80000 CREATE TRIGGER trg_installation_checklist_events_no_delete BEFORE DELETE ON installation_checklist_events FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Installation checklist events cannot be deleted' */;
/*!80000 CREATE TRIGGER trg_installation_checklist_items_completed_no_update BEFORE UPDATE ON installation_checklist_items FOR EACH ROW IF OLD.completed=TRUE THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Completed installation checklist evidence is immutable'; END IF */;
/*!80000 CREATE TRIGGER trg_installation_checklist_items_no_delete BEFORE DELETE ON installation_checklist_items FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Installation checklist items cannot be deleted' */;


-- Consolidated in original Flyway order from V30__payment_modes_and_cash_collection_audit.sql
ALTER TABLE orders
  ADD COLUMN payment_mode varchar(12) NOT NULL DEFAULT 'CASH';

ALTER TABLE vendor_payment_attempts
  ADD COLUMN payment_mode varchar(12) NOT NULL DEFAULT 'MOCK';
ALTER TABLE vendor_payment_attempts
  ADD COLUMN collected_by varchar(100) NULL;
ALTER TABLE vendor_payment_attempts
  ADD COLUMN collected_at timestamp(6) NULL;

UPDATE vendor_payment_attempts
SET payment_mode = CASE
  WHEN origin='POS_CASH' THEN 'CASH'
  WHEN origin='POS_TERMINAL' THEN 'TERMINAL'
  ELSE 'MOCK'
END;

UPDATE orders SET payment_mode='MOCK'
WHERE LEFT(payment_method,5)='MOCK_';
UPDATE orders SET payment_method=SUBSTRING(payment_method,6)
WHERE LEFT(payment_method,5)='MOCK_';
UPDATE orders SET payment_mode='TERMINAL'
WHERE sales_channel='IN_STORE' AND payment_method IN ('UPI','CARD');
UPDATE orders SET payment_mode='MIXED'
WHERE payment_method='SPLIT';

ALTER TABLE vendor_payment_attempts
  ADD CONSTRAINT chk_vendor_payment_mode
  CHECK (payment_mode IN ('CASH','MOCK','LIVE','TERMINAL'));

ALTER TABLE orders
  ADD CONSTRAINT chk_order_payment_mode
  CHECK (payment_mode IN ('CASH','MOCK','LIVE','TERMINAL','MIXED'));


-- Consolidated in original Flyway order from V31__payment_provider_identity_and_order_total.sql
ALTER TABLE vendor_payment_attempts
  ADD COLUMN order_total decimal(19,2) NOT NULL DEFAULT 0.00;
ALTER TABLE vendor_payment_attempts
  ADD COLUMN provider_key varchar(40) NULL;
ALTER TABLE vendor_payment_attempts
  ADD COLUMN checkout_url varchar(2048) NULL;

UPDATE vendor_payment_attempts
SET order_total = (
  SELECT o.total
  FROM orders o
  WHERE o.tenant_id = vendor_payment_attempts.tenant_id
    AND o.id = vendor_payment_attempts.order_id
);

UPDATE vendor_payment_attempts
SET provider_key = 'MOCK'
WHERE payment_mode = 'MOCK';

ALTER TABLE vendor_payment_attempts
  ADD CONSTRAINT chk_tender_order_total CHECK (order_total >= amount);

ALTER TABLE vendor_payment_attempts
  ADD CONSTRAINT chk_tender_provider_key CHECK (
    (payment_mode = 'MOCK' AND provider_key = 'MOCK')
    OR (payment_mode = 'LIVE' AND provider_key IS NOT NULL AND LENGTH(TRIM(provider_key)) > 0)
    OR (payment_mode IN ('CASH','TERMINAL') AND provider_key IS NULL)
  );


-- Consolidated in original Flyway order from V32__solar_package_system_type_and_component_roles.sql
ALTER TABLE solar_packages
  ADD COLUMN brand VARCHAR(120) NOT NULL DEFAULT 'Unspecified';
ALTER TABLE solar_packages
  ADD COLUMN system_type VARCHAR(16) NOT NULL DEFAULT 'ON_GRID';
ALTER TABLE solar_packages
  ADD COLUMN battery_included BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE solar_packages
  ADD COLUMN warranty_summary VARCHAR(1000) NOT NULL DEFAULT 'Warranty terms are model-specific; check the supplied manufacturer certificates.';
ALTER TABLE solar_packages
  ADD COLUMN technical_specifications VARCHAR(4000) NOT NULL DEFAULT '';

ALTER TABLE solar_packages
  ADD CONSTRAINT chk_solar_package_system_type
  CHECK (system_type IN ('ON_GRID','OFF_GRID','HYBRID'));
ALTER TABLE solar_packages
  ADD CONSTRAINT chk_solar_package_battery_topology
  CHECK (
    (system_type='ON_GRID' AND battery_included=FALSE) OR
    (system_type IN ('OFF_GRID','HYBRID') AND battery_included=TRUE)
  );

ALTER TABLE solar_package_items
  ADD COLUMN component_role VARCHAR(32) NOT NULL DEFAULT 'ACCESSORY';
ALTER TABLE solar_package_items
  ADD CONSTRAINT chk_solar_package_component_role
  CHECK (component_role IN (
    'PANEL','ON_GRID_INVERTER','OFF_GRID_PCU','HYBRID_INVERTER','BATTERY','ACDB','DCDB',
    'DC_CABLE','AC_CABLE','MC4_CONNECTOR','EARTHING_KIT','LIGHTNING_ARRESTER',
    'MOUNTING_STRUCTURE','INSTALLATION_ACCESSORY','ACCESSORY'
  ));


-- Consolidated in original Flyway order from V33__solar_package_component_electrical_snapshots.sql
ALTER TABLE solar_package_items ADD COLUMN rated_power_watts DECIMAL(10,2) NULL;
ALTER TABLE solar_package_items ADD COLUMN max_pv_array_watts DECIMAL(10,2) NULL;
ALTER TABLE solar_package_items ADD COLUMN battery_bus_voltage_v INT NULL;
ALTER TABLE solar_package_items ADD COLUMN nominal_capacity_wh DECIMAL(12,2) NULL;
ALTER TABLE solar_package_items ADD COLUMN datasheet_url VARCHAR(512) NULL;

ALTER TABLE solar_package_items
  ADD CONSTRAINT chk_solar_package_item_electrical_values
  CHECK (
    (rated_power_watts IS NULL OR rated_power_watts > 0) AND
    (max_pv_array_watts IS NULL OR max_pv_array_watts > 0) AND
    (battery_bus_voltage_v IS NULL OR battery_bus_voltage_v > 0) AND
    (nominal_capacity_wh IS NULL OR nominal_capacity_wh > 0) AND
    (datasheet_url IS NULL OR datasheet_url LIKE 'https://%')
  );


-- Consolidated in original Flyway order from V34__solar_package_customer_cart_and_order_snapshots.sql
CREATE TABLE cart_package_items (
  tenant_id BIGINT NOT NULL,
  cart_id VARCHAR(36) NOT NULL,
  package_id BIGINT NOT NULL,
  quantity INT NOT NULL,
  package_version_snapshot BIGINT NOT NULL,
  package_sku_snapshot VARCHAR(80) NOT NULL,
  package_name_snapshot VARCHAR(160) NOT NULL,
  package_price_snapshot DECIMAL(19,2) NOT NULL,
  tax_rate_snapshot DECIMAL(5,2) NOT NULL,
  PRIMARY KEY (tenant_id,cart_id,package_id),
  KEY ix_cart_package_package (tenant_id,package_id),
  CONSTRAINT fk_cart_package_cart FOREIGN KEY (tenant_id,cart_id)
    REFERENCES carts(tenant_id,id),
  CONSTRAINT fk_cart_package_package FOREIGN KEY (tenant_id,package_id)
    REFERENCES solar_packages(tenant_id,id),
  CONSTRAINT chk_cart_package_quantity CHECK (quantity > 0 AND quantity <= 10000),
  CONSTRAINT chk_cart_package_price CHECK (package_price_snapshot >= 0),
  CONSTRAINT chk_cart_package_tax CHECK (tax_rate_snapshot >= 0 AND tax_rate_snapshot <= 100)
);

CREATE TABLE order_package_lines (
  tenant_id BIGINT NOT NULL,
  order_id VARCHAR(36) NOT NULL,
  package_id BIGINT NOT NULL,
  package_version BIGINT NOT NULL,
  sku VARCHAR(80) NOT NULL,
  name VARCHAR(160) NOT NULL,
  brand VARCHAR(120) NOT NULL,
  system_type VARCHAR(16) NOT NULL,
  battery_included BOOLEAN NOT NULL,
  warranty_summary VARCHAR(1000) NOT NULL,
  technical_specifications VARCHAR(4000) NOT NULL,
  description VARCHAR(2000) NULL,
  system_capacity_kw DECIMAL(8,3) NOT NULL,
  quantity INT NOT NULL,
  unit_price DECIMAL(19,2) NOT NULL,
  tax_rate DECIMAL(5,2) NOT NULL,
  tax DECIMAL(19,2) NOT NULL,
  total DECIMAL(19,2) NOT NULL,
  PRIMARY KEY (tenant_id,order_id,package_id),
  KEY ix_order_package_id (tenant_id,package_id),
  CONSTRAINT fk_order_package_order FOREIGN KEY (tenant_id,order_id)
    REFERENCES orders(tenant_id,id),
  CONSTRAINT fk_order_package_catalogue FOREIGN KEY (tenant_id,package_id)
    REFERENCES solar_packages(tenant_id,id),
  CONSTRAINT chk_order_package_type CHECK (system_type IN ('ON_GRID','OFF_GRID','HYBRID')),
  CONSTRAINT chk_order_package_quantity CHECK (quantity > 0 AND quantity <= 10000),
  CONSTRAINT chk_order_package_price CHECK (unit_price >= 0 AND tax_rate >= 0 AND tax_rate <= 100 AND tax >= 0 AND total >= 0)
);

CREATE TABLE order_package_components (
  tenant_id BIGINT NOT NULL,
  order_id VARCHAR(36) NOT NULL,
  package_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  component_role VARCHAR(32) NOT NULL,
  product_sku_snapshot VARCHAR(80) NOT NULL,
  product_name_snapshot VARCHAR(160) NOT NULL,
  quantity_per_package INT NOT NULL,
  unit_price_snapshot DECIMAL(19,2) NOT NULL,
  tax_rate_snapshot DECIMAL(5,2) NOT NULL,
  rated_power_watts DECIMAL(10,2) NULL,
  max_pv_array_watts DECIMAL(10,2) NULL,
  battery_bus_voltage_v INT NULL,
  nominal_capacity_wh DECIMAL(12,2) NULL,
  datasheet_url VARCHAR(512) NULL,
  PRIMARY KEY (tenant_id,order_id,package_id,product_id),
  KEY ix_order_package_component_product (tenant_id,product_id),
  CONSTRAINT fk_order_package_component_line FOREIGN KEY (tenant_id,order_id,package_id)
    REFERENCES order_package_lines(tenant_id,order_id,package_id),
  CONSTRAINT fk_order_package_component_product FOREIGN KEY (tenant_id,product_id)
    REFERENCES products(tenant_id,id),
  CONSTRAINT chk_order_package_component_quantity CHECK (quantity_per_package > 0),
  CONSTRAINT chk_order_package_component_electrical CHECK (
    (rated_power_watts IS NULL OR rated_power_watts > 0) AND
    (max_pv_array_watts IS NULL OR max_pv_array_watts > 0) AND
    (battery_bus_voltage_v IS NULL OR battery_bus_voltage_v > 0) AND
    (nominal_capacity_wh IS NULL OR nominal_capacity_wh > 0) AND
    (datasheet_url IS NULL OR datasheet_url LIKE 'https://%')
  )
);


-- Consolidated in original Flyway order from V35__default_subscription_plan_catalogue.sql
-- Seed catalogue offers once. Existing plan keys and published versions are preserved.
INSERT INTO users(id,username,password_hash,enabled)
VALUES (-2,'system:default-plan-catalogue','!',FALSE);

INSERT INTO subscription_plans(plan_key,display_name,active,current_version)
SELECT offers.plan_key,offers.display_name,TRUE,1
FROM (
    SELECT 'trial' AS plan_key, 'Trial' AS display_name
    UNION ALL SELECT 'basic-monthly', 'Basic · Monthly'
    UNION ALL SELECT 'basic-quarterly', 'Basic · Quarterly'
    UNION ALL SELECT 'basic-yearly', 'Basic · Yearly'
    UNION ALL SELECT 'premium-monthly', 'Premium · Monthly'
    UNION ALL SELECT 'premium-quarterly', 'Premium · Quarterly'
    UNION ALL SELECT 'premium-yearly', 'Premium · Yearly'
    UNION ALL SELECT 'enterprise-monthly', 'Enterprise · Monthly'
    UNION ALL SELECT 'enterprise-quarterly', 'Enterprise · Quarterly'
    UNION ALL SELECT 'enterprise-yearly', 'Enterprise · Yearly'
) offers
WHERE NOT EXISTS (SELECT 1 FROM subscription_plans p WHERE p.plan_key=offers.plan_key);

INSERT INTO subscription_plan_versions(
    plan_id,version,price,currency,billing_interval,max_users,max_storage_mb,max_branches,
    max_warehouses,entitlements,trial_eligible,grace_days,tax_metadata,invoice_description,created_by
)
SELECT p.id,1,offers.price,'INR',offers.billing_interval,tiers.max_users,tiers.max_storage_mb,
    tiers.max_branches,tiers.max_warehouses,tiers.entitlements,
    CASE WHEN tiers.tier='trial' THEN TRUE ELSE FALSE END,
    CASE WHEN tiers.tier='trial' THEN 0 ELSE 7 END,
    '{}',CONCAT(p.display_name,' SaaS subscription'),'system:default-plan-catalogue'
FROM subscription_plans p
JOIN (
    SELECT 'trial' AS plan_key, 'trial' AS tier, 0 AS price, 'MONTHLY' AS billing_interval
    UNION ALL SELECT 'basic-monthly', 'basic', 999, 'MONTHLY'
    UNION ALL SELECT 'basic-quarterly', 'basic', 2847, 'QUARTERLY'
    UNION ALL SELECT 'basic-yearly', 'basic', 10190, 'YEARLY'
    UNION ALL SELECT 'premium-monthly', 'premium', 2999, 'MONTHLY'
    UNION ALL SELECT 'premium-quarterly', 'premium', 8367, 'QUARTERLY'
    UNION ALL SELECT 'premium-yearly', 'premium', 28790, 'YEARLY'
    UNION ALL SELECT 'enterprise-monthly', 'enterprise', 9999, 'MONTHLY'
    UNION ALL SELECT 'enterprise-quarterly', 'enterprise', 26997, 'QUARTERLY'
    UNION ALL SELECT 'enterprise-yearly', 'enterprise', 89991, 'YEARLY'
) offers ON offers.plan_key=p.plan_key
JOIN (
    SELECT 'trial' AS tier, 1 AS max_users, 512 AS max_storage_mb, 1 AS max_branches, 0 AS max_warehouses, '{"features":{"POS":true,"CATALOG":true,"ADMINISTRATION":true},"allowedPermissions":["POS_RECEIPT_VIEW","POS_SALE_CREATE","POS_SESSION_CLOSE","POS_SESSION_OPEN","POS_TENDER_CASH_RECORD","POS_VIEW","PRICE_UPDATE","PRICE_VIEW","PRODUCT_CREATE","PRODUCT_UPDATE","PRODUCT_VIEW","TENANT_PROFILE_VIEW"]}' AS entitlements
    UNION ALL SELECT 'basic', 3, 2048, 1, 0, '{"features":{"POS":true,"CATALOG":true,"ADMINISTRATION":true,"INVENTORY":true,"LEADS":true,"QUOTATIONS":true,"ORDERS":true,"REPORTING":true},"allowedPermissions":["CATALOG_PROMOTION_MANAGE","INVENTORY_RECEIVE","INVENTORY_TRANSFER","INVENTORY_VIEW","LEAD_ASSIGN","LEAD_UPDATE","LEAD_VIEW","POS_CASHIER_REPORT_VIEW","POS_CASH_IN","POS_CASH_OUT","POS_DISCOUNT_APPLY","POS_DISCOUNT_APPROVE","POS_DISCOUNT_OVERRIDE","POS_RECEIPT_REPRINT","POS_RECEIPT_VIEW","POS_REFUND_CASH_RECORD","POS_REFUND_PRINT","POS_REFUND_VIEW","POS_REPORT_EXPORT","POS_REPORT_VIEW","POS_RETURN_APPROVE","POS_RETURN_AUDIT_VIEW","POS_RETURN_CREATE","POS_RETURN_INSPECT","POS_RETURN_VIEW","POS_SAFE_DROP","POS_SALE_CANCEL","POS_SALE_CREATE","POS_SESSION_CLOSE","POS_SESSION_OPEN","POS_TENDER_CASH_RECORD","POS_TENDER_EXTERNAL_RECORD","POS_TENDER_MANUAL_VERIFY","POS_VIEW","PRICE_UPDATE","PRICE_VIEW","PRODUCT_ARCHIVE","PRODUCT_CREATE","PRODUCT_UPDATE","PRODUCT_VIEW","ROLE_ASSIGN","ROLE_CREATE","ROLE_UPDATE","ROLE_VIEW","TENANT_PROFILE_UPDATE","TENANT_PROFILE_VIEW","USER_CREATE","USER_DISABLE","USER_UPDATE","USER_VIEW"]}'
    UNION ALL SELECT 'premium', 12, 10240, 3, 2, '{"features":{"POS":true,"CATALOG":true,"ADMINISTRATION":true,"INVENTORY":true,"LEADS":true,"QUOTATIONS":true,"ORDERS":true,"REPORTING":true,"CRM":true,"RETURNS":true,"FINANCE":true,"SHIPMENTS":true},"allowedPermissions":["CATALOG_PROMOTION_MANAGE","CRM_NOTE_CREATE","CRM_NOTE_UPDATE","CRM_NOTE_VIEW","CUSTOMER_RELATION_VIEW","INVENTORY_RECEIVE","INVENTORY_TRANSFER","INVENTORY_VIEW","INVOICE_VIEW","LEAD_ASSIGN","LEAD_UPDATE","LEAD_VIEW","POS_CASHIER_REPORT_VIEW","POS_CASH_IN","POS_CASH_OUT","POS_DISCOUNT_APPLY","POS_DISCOUNT_APPROVE","POS_DISCOUNT_OVERRIDE","POS_RECEIPT_REPRINT","POS_RECEIPT_VIEW","POS_REFUND_APPROVE","POS_REFUND_CASH_RECORD","POS_REFUND_PRINT","POS_REFUND_VIEW","POS_REPORT_EXPORT","POS_REPORT_VIEW","POS_RETURN_APPROVE","POS_RETURN_AUDIT_VIEW","POS_RETURN_CREATE","POS_RETURN_INSPECT","POS_RETURN_VIEW","POS_SAFE_DROP","POS_SALE_CANCEL","POS_SALE_CREATE","POS_SESSION_CLOSE","POS_SESSION_OPEN","POS_SESSION_REOPEN","POS_SETTINGS_MANAGE","POS_SHIFT_VARIANCE_APPROVE","POS_TENDER_CASH_RECORD","POS_TENDER_EXTERNAL_RECORD","POS_TENDER_MANUAL_VERIFY","POS_VIEW","PRICE_UPDATE","PRICE_VIEW","PRODUCT_ARCHIVE","PRODUCT_CREATE","PRODUCT_UPDATE","PRODUCT_VIEW","RETURN_APPROVE","RETURN_VIEW","ROLE_ASSIGN","ROLE_CREATE","ROLE_UPDATE","ROLE_VIEW","SHIPMENT_UPDATE","SHIPMENT_VIEW","TENANT_PROFILE_UPDATE","TENANT_PROFILE_VIEW","USER_CREATE","USER_DISABLE","USER_UPDATE","USER_VIEW"]}'
    UNION ALL SELECT 'enterprise', 50, 51200, 10, 10, '{"features":{"POS":true,"CATALOG":true,"ADMINISTRATION":true,"INVENTORY":true,"LEADS":true,"QUOTATIONS":true,"ORDERS":true,"REPORTING":true,"CRM":true,"RETURNS":true,"FINANCE":true,"SHIPMENTS":true,"SERVICE":true},"allowedPermissions":["CATALOG_PROMOTION_MANAGE","CRM_NOTE_CREATE","CRM_NOTE_UPDATE","CRM_NOTE_VIEW","CUSTOMER_RELATION_VIEW","INSTALLATION_ASSIGN","INSTALLATION_COMMISSION","INSTALLATION_UPDATE","INSTALLATION_VIEW","INVENTORY_RECEIVE","INVENTORY_TRANSFER","INVENTORY_VIEW","INVOICE_VIEW","LEAD_ASSIGN","LEAD_UPDATE","LEAD_VIEW","POS_CASHIER_REPORT_VIEW","POS_CASH_IN","POS_CASH_OUT","POS_DISCOUNT_APPLY","POS_DISCOUNT_APPROVE","POS_DISCOUNT_OVERRIDE","POS_RECEIPT_REPRINT","POS_RECEIPT_VIEW","POS_REFUND_APPROVE","POS_REFUND_CASH_RECORD","POS_REFUND_PRINT","POS_REFUND_VIEW","POS_REPORT_EXPORT","POS_REPORT_VIEW","POS_RETURN_APPROVE","POS_RETURN_AUDIT_VIEW","POS_RETURN_CREATE","POS_RETURN_INSPECT","POS_RETURN_VIEW","POS_SAFE_DROP","POS_SALE_CANCEL","POS_SALE_CREATE","POS_SESSION_CLOSE","POS_SESSION_OPEN","POS_SESSION_REOPEN","POS_SETTINGS_MANAGE","POS_SHIFT_VARIANCE_APPROVE","POS_TENDER_CASH_RECORD","POS_TENDER_EXTERNAL_RECORD","POS_TENDER_MANUAL_VERIFY","POS_VIEW","PRICE_UPDATE","PRICE_VIEW","PRODUCT_ARCHIVE","PRODUCT_CREATE","PRODUCT_UPDATE","PRODUCT_VIEW","RETURN_APPROVE","RETURN_VIEW","ROLE_ASSIGN","ROLE_CREATE","ROLE_UPDATE","ROLE_VIEW","SERVICE_ASSIGN","SERVICE_CREATE","SERVICE_RESOLVE","SERVICE_UPDATE","SERVICE_VIEW","SHIPMENT_UPDATE","SHIPMENT_VIEW","TENANT_PROFILE_UPDATE","TENANT_PROFILE_VIEW","USER_CREATE","USER_DISABLE","USER_UPDATE","USER_VIEW"]}'
) tiers ON tiers.tier=offers.tier
WHERE p.current_version=1
  AND NOT EXISTS (SELECT 1 FROM subscription_plan_versions v WHERE v.plan_id=p.id AND v.version=1);


-- Consolidated in original Flyway order from V36__customer_request_progress.sql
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
