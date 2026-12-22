-- Hanya untuk DB cloud (PLAN-3 K6): setiap UPDATE dock_ship mengisi updated_at dengan jam WIB supaya tertangkap poller.
-- Di produksi, minta persetujuan DBA dan pemilik aplikasi tiket sebelum menerapkan.
CREATE OR REPLACE TRIGGER trg_dock_ship_updated_at
BEFORE UPDATE ON dock_ship
FOR EACH ROW
BEGIN
  SELECT CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0)) INTO :NEW.updated_at FROM dual;
END;
/
