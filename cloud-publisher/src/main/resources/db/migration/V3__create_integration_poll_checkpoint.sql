-- Posisi terakhir poller per sumber. Baris ini juga dikunci (FOR UPDATE) agar hanya satu instance publisher yang poll pada satu waktu.
CREATE TABLE integration_poll_checkpoint (
  poller_name VARCHAR(50) NOT NULL,
  last_updated_at DATETIME NOT NULL,
  last_id VARCHAR(100) NOT NULL DEFAULT '',
  updated_at DATETIME NOT NULL,
  PRIMARY KEY (poller_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
