-- Upgrade path for databases previously created by ddl-auto:update.
-- Fresh installs already have these objects from V1; each step is conditional.

SET @exist := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'alternative_plan' AND column_name = 'version'
);
SET @sql := IF(@exist = 0, 'ALTER TABLE alternative_plan ADD COLUMN version BIGINT NOT NULL DEFAULT 0', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @exist := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'plan_vote' AND column_name = 'version'
);
SET @sql := IF(@exist = 0, 'ALTER TABLE plan_vote ADD COLUMN version BIGINT NOT NULL DEFAULT 0', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @exist := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'trip' AND column_name = 'version'
);
SET @sql := IF(@exist = 0, 'ALTER TABLE trip ADD COLUMN version BIGINT NOT NULL DEFAULT 0', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @exist := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'node_change' AND column_name = 'version'
);
SET @sql := IF(@exist = 0, 'ALTER TABLE node_change ADD COLUMN version BIGINT NOT NULL DEFAULT 0', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS outbox_message (
  attempt_count integer not null,
  created_at datetime(6),
  id bigint not null auto_increment,
  next_attempt_at datetime(6),
  updated_at datetime(6),
  last_error varchar(1000),
  exchange_name varchar(255),
  payload TEXT,
  routing_key varchar(255),
  status enum ('FAILED','PENDING','SENDING','SENT'),
  primary key (id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS idempotency_record (
  response_status integer,
  created_at datetime(6) not null,
  id bigint not null auto_increment,
  lease_until datetime(6) not null,
  updated_at datetime(6) not null,
  user_id bigint not null,
  owner_token varchar(64) not null,
  request_hash varchar(64) not null,
  idem_key varchar(128) not null,
  endpoint varchar(190) not null,
  response_body TEXT,
  status enum ('COMPLETED','IN_PROGRESS') not null,
  primary key (id),
  unique key uk_idempotency_scope (user_id, endpoint, idem_key)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS trip_monitor_lock (
  trip_id BIGINT NOT NULL,
  owner VARCHAR(64) NOT NULL,
  fence BIGINT NOT NULL,
  expires_at DATETIME(6) NOT NULL,
  PRIMARY KEY (trip_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

SET @exist := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'trip_monitor_lock' AND column_name = 'fence'
);
SET @sql := IF(@exist = 0, 'ALTER TABLE trip_monitor_lock ADD COLUMN fence BIGINT NOT NULL DEFAULT 0', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @exist := (
  SELECT COUNT(*) FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'external_event' AND index_name = 'uk_external_event_idempotency'
);
SET @sql := IF(@exist = 0, 'CREATE UNIQUE INDEX uk_external_event_idempotency ON external_event (source, place_name, start_time, trip_id)', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @exist := (
  SELECT COUNT(*) FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'outbox_message' AND index_name = 'idx_outbox_due'
);
SET @sql := IF(@exist = 0, 'CREATE INDEX idx_outbox_due ON outbox_message (status, next_attempt_at, created_at)', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @exist := (
  SELECT COUNT(*) FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'idempotency_record' AND index_name = 'idx_idempotency_lease'
);
SET @sql := IF(@exist = 0, 'CREATE INDEX idx_idempotency_lease ON idempotency_record (status, lease_until)', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
