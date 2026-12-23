-- PLAN-4 K2: kode cabang dan pelabuhan bisa 4 digit (mis. 1011). Memperlebar presisi aman untuk tabel berisi data.
-- Trigger di-compile ulang supaya statusnya pasti VALID setelah tabel diubah. Bisa dijalankan dua kali.
ALTER TABLE dock_ship MODIFY (branch_id NUMBER(10), harbor_id NUMBER(10))
/
ALTER TRIGGER trg_dock_ship_updated_at COMPILE
/
