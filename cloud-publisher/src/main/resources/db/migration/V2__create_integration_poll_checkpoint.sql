-- Posisi terakhir poller per jalur. Baris ini juga dikunci (FOR UPDATE) agar hanya satu instance publisher yang poll pada satu waktu.
-- last_id awal berupa satu spasi karena Oracle menganggap string kosong sama dengan NULL (PLAN-3 K10).
CREATE TABLE IF NOT EXISTS integration_poll_checkpoint (
  poller_name VARCHAR2(50 CHAR) NOT NULL,
  last_updated_at TIMESTAMP(0) NOT NULL,
  last_id VARCHAR2(100 CHAR) DEFAULT ' ' NOT NULL,
  updated_at TIMESTAMP(0) NOT NULL,
  CONSTRAINT pk_integration_poll_checkpoint PRIMARY KEY (poller_name)
)
/
