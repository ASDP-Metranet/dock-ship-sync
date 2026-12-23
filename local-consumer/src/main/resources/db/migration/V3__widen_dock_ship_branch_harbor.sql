-- PLAN-4 K2: kode cabang dan pelabuhan bisa 4 digit (mis. 1011). Memperlebar presisi aman untuk tabel berisi data.
-- DB lokal tidak punya trigger (PLAN-3 K6). Bisa dijalankan dua kali.
ALTER TABLE dock_ship MODIFY (branch_id NUMBER(10), harbor_id NUMBER(10))
/
