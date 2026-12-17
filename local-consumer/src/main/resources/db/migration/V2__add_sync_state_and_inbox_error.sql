-- Versi terakhir yang diterapkan per dock_ship. Baris ini juga menjadi kunci (row lock)
-- sehingga event untuk id yang sama diproses berurutan walaupun consumer berjalan paralel.
CREATE TABLE integration_sync_state (
  aggregate_id VARCHAR(100) NOT NULL,
  last_event_id VARCHAR(36) NULL,
  source_updated_at DATETIME NULL,
  occurred_at DATETIME(6) NULL,
  applied_at DATETIME NULL,
  PRIMARY KEY (aggregate_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

ALTER TABLE integration_inbox ADD COLUMN error_message VARCHAR(500) NULL;
