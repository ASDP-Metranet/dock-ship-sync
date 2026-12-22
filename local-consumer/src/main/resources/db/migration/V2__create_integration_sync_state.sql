-- Versi terakhir yang diterapkan per dock_ship. Baris ini juga menjadi kunci (row lock)
-- sehingga event untuk id yang sama diproses berurutan walaupun consumer berjalan paralel.
CREATE TABLE IF NOT EXISTS integration_sync_state (
  aggregate_id VARCHAR2(100 CHAR) NOT NULL,
  last_event_id VARCHAR2(36 CHAR),
  source_updated_at TIMESTAMP(0),
  occurred_at TIMESTAMP(6),
  applied_at TIMESTAMP(0),
  CONSTRAINT pk_integration_sync_state PRIMARY KEY (aggregate_id)
)
/
