-- Baris dock_ship yang dilewati poller karena isinya tidak bisa dipetakan ke event (PLAN-2 K2).
CREATE TABLE integration_poll_error (
  id BIGINT NOT NULL AUTO_INCREMENT,
  poller_name VARCHAR(50) NOT NULL,
  dock_ship_id VARCHAR(100) NOT NULL,
  source_changed_at DATETIME NULL,
  error_message VARCHAR(1000) NOT NULL,
  created_at DATETIME NOT NULL,
  PRIMARY KEY (id),
  KEY idx_poll_error_dock_ship (dock_ship_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
