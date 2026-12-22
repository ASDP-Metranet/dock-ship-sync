-- Event yang sudah diproses consumer (idempotensi) beserta alasan penolakan.
CREATE TABLE IF NOT EXISTS integration_inbox (
  event_id VARCHAR2(36 CHAR) NOT NULL,
  aggregate_id VARCHAR2(100 CHAR) NOT NULL,
  status VARCHAR2(30 CHAR) NOT NULL,
  processed_at TIMESTAMP(0) NOT NULL,
  error_message VARCHAR2(500 CHAR),
  CONSTRAINT pk_integration_inbox PRIMARY KEY (event_id)
)
/
CREATE INDEX IF NOT EXISTS idx_inbox_aggregate ON integration_inbox (aggregate_id, processed_at)
/
