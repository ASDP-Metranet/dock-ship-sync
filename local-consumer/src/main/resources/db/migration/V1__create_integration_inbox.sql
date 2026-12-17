CREATE TABLE integration_inbox (
  event_id VARCHAR(36) NOT NULL,
  aggregate_id VARCHAR(100) NOT NULL,
  status VARCHAR(30) NOT NULL,
  processed_at DATETIME NOT NULL,
  PRIMARY KEY (event_id),
  KEY idx_inbox_aggregate (aggregate_id, processed_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
