CREATE TABLE integration_outbox (
  event_id VARCHAR(36) NOT NULL,
  aggregate_id VARCHAR(100) NOT NULL,
  branch_id INT NULL,
  harbor_id INT NULL,
  destination_queue VARCHAR(180) NOT NULL,
  payload JSON NOT NULL,
  status VARCHAR(20) NOT NULL,
  retry_count INT NOT NULL DEFAULT 0,
  next_attempt_at DATETIME NOT NULL,
  created_at DATETIME NOT NULL,
  published_at DATETIME NULL,
  last_error VARCHAR(1000) NULL,
  PRIMARY KEY (event_id),
  KEY idx_outbox_publish (status, next_attempt_at, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
