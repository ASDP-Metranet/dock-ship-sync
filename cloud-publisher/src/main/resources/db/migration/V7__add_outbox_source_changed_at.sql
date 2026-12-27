-- PLAN-6 K2: waktu perubahan sumber per event, yaitu COALESCE(updated_at, created_at) baris saat diantrekan, sebagai kunci pencegah duplikat saat baca ulang.
-- Bisa dijalankan dua kali: kolom hanya ditambahkan bila belum ada di schema aktif.
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM all_tab_columns
   WHERE owner = SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')
     AND table_name = 'INTEGRATION_OUTBOX' AND column_name = 'SOURCE_CHANGED_AT';
  IF n = 0 THEN
    EXECUTE IMMEDIATE 'ALTER TABLE integration_outbox ADD (source_changed_at TIMESTAMP(0))';
  END IF;
END;
/
CREATE INDEX IF NOT EXISTS idx_outbox_source_changed ON integration_outbox (aggregate_id, source_changed_at)
/
