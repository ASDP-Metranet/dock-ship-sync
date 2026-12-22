-- Outbox event dock_ship. processing_started_at dipakai untuk mengembalikan baris yang tertahan di status PROCESSING.
CREATE TABLE IF NOT EXISTS integration_outbox (
  event_id VARCHAR2(36 CHAR) NOT NULL,
  aggregate_id VARCHAR2(100 CHAR) NOT NULL,
  branch_id NUMBER(10),
  harbor_id NUMBER(10),
  destination_queue VARCHAR2(180 CHAR) NOT NULL,
  payload CLOB NOT NULL,
  status VARCHAR2(20 CHAR) NOT NULL,
  retry_count NUMBER(10) DEFAULT 0 NOT NULL,
  next_attempt_at TIMESTAMP(0) NOT NULL,
  created_at TIMESTAMP(0) NOT NULL,
  published_at TIMESTAMP(0),
  last_error VARCHAR2(1000 CHAR),
  processing_started_at TIMESTAMP(0),
  CONSTRAINT pk_integration_outbox PRIMARY KEY (event_id),
  CONSTRAINT ck_outbox_payload_json CHECK (payload IS JSON)
)
/
CREATE INDEX IF NOT EXISTS idx_outbox_publish ON integration_outbox (status, next_attempt_at, created_at)
/
CREATE INDEX IF NOT EXISTS idx_outbox_processing ON integration_outbox (status, processing_started_at)
/
