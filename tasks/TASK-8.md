# TASK-8: Tutup celah poller (commit terlambat), resync `updated-since`, dan baris tanpa tanggal

Plan induk: PLAN-6 · Jenis: kode + data + test + harness · Eksekutor: Gemini (Antigravity) · Verifikator: Claude (chat perencana)

## 0. Keputusan (mengalahkan teks lain di task ini)

- PLAN-6 K1: baca ulang di belakang checkpoint per jalur, jendela `lag + sync.poller.rescan-seconds` (env `POLLER_RESCAN_SECONDS`, default 300, 0 = mati), query PLAN-6 §4.4; checkpoint tidak dimundurkan.
- PLAN-6 K2: kolom `integration_outbox.source_changed_at` + indeks (cloud V7); semua jalur pembuat outbox mengisinya dengan `COALESCE(updated_at, created_at)`.
- PLAN-6 K3: resync `updated-since` memakai `COALESCE(updated_at, created_at) >= ?`.
- PLAN-6 K4: `created_at` default jam WIB (cloud V8, tanpa NOT NULL; DDL §4.1); baris tanpa tanggal dicatat sekali ke `integration_poll_error` dengan `poller_name='dock_ship_no_date'`.
- PLAN-6 K5: `shared-contract` dan `local-consumer/src/main` tidak berubah; DB lokal tanpa migrasi baru.
- PLAN-6 K7: format SQL dicek `tools/sql_format_check.py`. AGENTS.md §1 berlaku (tanpa commit, tanpa rahasia, hanya baris uji di DB dev).
- Istilah dipakai: "baca ulang", `rescan-seconds`, `source_changed_at`, `dock_ship_no_date`. Tidak dipakai: trigger/CDC sebagai sumber event, `updated_at >= ?` di resync.

## 1. Kondisi awal (diukur, bukan diasumsikan)

- Branch `feature/p0-production-readiness` @ commit yang memuat `tasks/PLAN-6.md`, `tasks/TASK-8.md`, `tools/sql_format_check.py` (`git log -1 -- tasks/TASK-8.md`); commit sebelumnya `627efa3`.
- Baseline `python3 tools/gate.py tasks/TASK-8.md --baseline`: `suite-penuh` LULUS; `test-jumlah` 111; `penerimaan-jumlah` 32; gagal/error 0;
  `plan-sql` `BEDA=3`; `format-sql` 0; `migrasi-jumlah` 9; `rescan-config` 0; `resync-coalesce` 0; `resync-lama` 2. `rahasia` 0.
- Tabel di DB dev Oracle sudah ada dari TASK-5/TASK-6 (`--verify dev` `BELUM=0` versi lama), tanpa kolom `SOURCE_CHANGED_AT`.
- Bila baseline berbeda → BERHENTI, laporkan.

## 2. Tujuan & di luar lingkup

- Tujuan: ketiga celah PLAN-6 §1 tertutup dan dibuktikan 6 tes penerimaan; tes lama tetap lulus tanpa diubah; migrasi V7/V8 terpasang di DB dev.
- Di luar lingkup: PLAN-6 §3.

## 3. Alat wajib & larangan substitusi

| Keperluan | Wajib pakai | Bila tidak tersedia |
|---|---|---|
| Build dan test | `mvn -B clean verify`, Java 17, Docker | BLOCKED |
| DB test | `OracleTestDatabase` (`gvenzl/oracle-free:23-slim-faststart`) | BLOCKED |
| SQL harness | fungsi `lib.sh` yang ada (sqlplus di container) | BLOCKED |
| Skill | superpowers:test-driven-development, superpowers:systematic-debugging, superpowers:verification-before-completion | Lanjut, sebut di laporan |
| Docs untuk manusia | skill `humanizer`, hanya untuk paragraf baru | BLOCKED untuk langkah itu |

## 4. Langkah

### Fase A — tes, DDL, dan migrasi (MERAH)

A1. Tulis 6 tes penerimaan PLAN-6 §4.5 di `cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/`, persis nama kelas, metode, properti, dan pemeriksaannya.
    Sisipkan baris uji dengan SQL langsung (INSERT eksplisit); waktu relatif dihitung dari jam WIB DB.
A2. Ubah `docs/ddl/dock_ship-oracle.sql` persis PLAN-6 §4.1 dan salin byte-per-byte ke `src/test/resources/test-dock-ship-schema.sql` di **kedua** modul.
    Buat `V7__add_outbox_source_changed_at.sql` dan `V8__default_dock_ship_created_at.sql` persis PLAN-6 §4.2.
A3. `OracleTestDatabase.ALL_SCRIPTS` cloud: tambahkan V7 lalu V8 di akhir. Test lain yang menulis daftar skrip sendiri hanya boleh ditambah V7/V8.
A4. `mvn -B clean verify -fae`. Catat sebab gagal tiap tes baru: harus karena fitur belum ada (mis. baris B tidak masuk outbox, `source_changed_at` NULL,
    `poll_error` kosong, resync tidak memuat X), **bukan** error SQL migrasi atau setup. `OutboxSourceChangedMigrationAcceptanceTest` boleh sudah lulus.

⏸ **CP1**: tunjukkan sebab gagal A4 per test, jumlah test/gagal/error per modul, dan
`python3 tools/gate.py tasks/TASK-8.md --only plan-sql,ddl-terkunci,format-sql,migrasi-jumlah,kode-local-tetap,tes-lama-tetap`. Tunggu persetujuan; Akbar meng-commit Fase A.

### Fase B — implementasi (HIJAU)

B1. `application.yml` cloud: properti PLAN-6 §4.3 persis.
B2. `DockShipOutboxService`: INSERT outbox mengisi `source_changed_at` = `updatedAt` payload bila ada, selain itu `createdAt`; berlaku untuk `enqueueCurrentState`
    dan `enqueuePrepared` (dipakai poller, baca ulang, dan resync).
B3. `DockShipChangePoller`: baca ulang PLAN-6 §4.4 untuk kedua jalur, di transaksi jalur yang sama setelah UPDATE checkpoint, dilewati bila `rescan-seconds` = 0;
    baris rusak memakai `recordPollError` yang sama (dengan `source_changed_at`), baris tanpa routing tidak diambil. Deteksi baris tanpa tanggal di transaksi
    jalur `dock_ship_created`. `pollOnce()` mengembalikan total baris yang diantrekan termasuk hasil baca ulang. Pesan log persis PLAN-6 §4.4.
B4. `DockShipResyncService`: kedua query `updated-since` memakai `COALESCE(updated_at, created_at) >= ?`.
B5. `mvn -B clean verify` → hijau. Tes lama (selain daftar skrip) tidak diubah; bila ada tes lama gagal karena perilaku baru: BERHENTI dan laporkan.

⏸ **CP2**: `python3 tools/gate.py tasks/TASK-8.md --only suite-penuh,test-jumlah,penerimaan-jumlah,penerimaan-error,penerimaan-merah,semua-test-gagal,semua-test-error,rescan-config,resync-coalesce,resync-lama,source-changed-diisi,no-date-ada,kode-local-tetap`
dan `git diff` ketiga kelas. Tunggu persetujuan; Akbar meng-commit Fase B.

### Fase C — harness, docs, latihan, DB dev

C1. `.e2e/staging/migrate.sh`: `dev` menjalankan V7 lalu V8 setelah V6. `lib.sh` `verify_objects dev` menambah tiga pemeriksaan dengan label persis:
    `kolom INTEGRATION_OUTBOX.SOURCE_CHANGED_AT`, `indeks IDX_OUTBOX_SOURCE_CHANGED`, `default DOCK_SHIP.CREATED_AT` (memakai `all_tab_columns`/`all_indexes` dengan owner seperti pemeriksaan lain).
C2. Docs: `docs/DEPLOYMENT.md` (V7, V8, `POLLER_RESCAN_SECONDS`, cara menangani `dock_ship_no_date` lewat resync per id), `docs/SETUP.md` dan `.env.example`
    (`POLLER_RESCAN_SECONDS`), `docs/TESTING.md` (jumlah test), `docs/TINDAK-LANJUT.md` (butir baru: resync berkala sebagai jaring pengaman, belum diputuskan tim).
    Humanizer untuk paragraf baru saja.
C3. Latihan regresi, perintah persis (hentikan container proyek lain bila memori Docker kurang, atas izin Akbar):
```
bash .e2e/staging/rehearsal.sh up
bash .e2e/staging/rehearsal.sh run apps.sh up-db
bash .e2e/staging/rehearsal.sh run preflight.sh
bash .e2e/staging/rehearsal.sh run migrate.sh dev
bash .e2e/staging/rehearsal.sh run migrate.sh local
bash .e2e/staging/rehearsal.sh run migrate.sh --verify dev
bash .e2e/staging/rehearsal.sh run apps.sh build
bash .e2e/staging/rehearsal.sh run apps.sh start consumer
bash .e2e/staging/rehearsal.sh run apps.sh start publisher
bash .e2e/staging/rehearsal.sh run scenario.sh all
bash .e2e/staging/rehearsal.sh run check.sh | tee .e2e/staging/out/rehearsal/check-latihan.txt
bash .e2e/staging/rehearsal.sh run apps.sh stop all
bash .e2e/staging/rehearsal.sh down
```

⏸ **CP3**: output `--verify dev` latihan (ketiga label baru `ADA`, `BELUM=0`), `check-latihan.txt` (14 LULUS, `GAGAL=0`), dan
`python3 tools/gate.py tasks/TASK-8.md --only latihan-hasil,latihan-lengkap,container-latihan-tersisa,verify-label,rahasia`. Tunggu persetujuan.

C4. VPN + `staging.env` asli: `bash .e2e/staging/apps.sh up-db`, `bash .e2e/staging/migrate.sh --verify dev` (diharapkan dua `BELUM` untuk kolom dan indeks baru,
    satu untuk default) dan jumlah baris `DOCK_SHIP` dev.

⏸ **CP4 (sebelum mengubah DB dev bersama)**: tunjukkan output C4 serta isi V7 dan V8. Tunggu persetujuan, lalu:
```
bash .e2e/staging/migrate.sh dev
bash .e2e/staging/migrate.sh --verify dev | tee .e2e/staging/out/migrasi-dev-t8.txt
bash .e2e/staging/apps.sh down
```

C5. Gate penuh `python3 tools/gate.py tasks/TASK-8.md`. Laporan sesuai AGENTS.md §2.

## 5. Contoh

- ✅ Benar: baca ulang berjalan setelah `UPDATE integration_poll_checkpoint` di transaksi yang sama, hanya untuk baris `(changed_at, id) <= checkpoint`, dengan `NOT EXISTS` ke outbox.
- ❌ Salah: memundurkan checkpoint sebesar jendela (baris yang sudah terkirim terkirim ulang tiap siklus), atau dedupe di memori Java (hilang saat restart, tidak aman untuk dua instance).
- ✅ Benar: `source_changed_at` diisi di satu tempat (`DockShipOutboxService`) untuk semua jalur.
- ❌ Salah: mengubah `DockShipPayload`/kontrak event, atau menjadikan `created_at` `NOT NULL`.

## 6. Scope
```scope
base: feature/p0-production-readiness
allow:
  - docs/ddl/dock_ship-oracle.sql
  - cloud-publisher/src/test/resources/test-dock-ship-schema.sql
  - local-consumer/src/test/resources/test-dock-ship-schema.sql
  - cloud-publisher/src/main/resources/db/migration/V7__add_outbox_source_changed_at.sql
  - cloud-publisher/src/main/resources/db/migration/V8__default_dock_ship_created_at.sql
  - cloud-publisher/src/main/resources/application.yml
  - cloud-publisher/src/main/java/com/asdp/ferizy/dockshipsync/cloud/DockShipChangePoller.java
  - cloud-publisher/src/main/java/com/asdp/ferizy/dockshipsync/cloud/DockShipOutboxService.java
  - cloud-publisher/src/main/java/com/asdp/ferizy/dockshipsync/cloud/DockShipResyncService.java
  - cloud-publisher/src/test/java/**
  - .e2e/staging/migrate.sh
  - .e2e/staging/lib.sh
  - docs/DEPLOYMENT.md
  - docs/SETUP.md
  - docs/TESTING.md
  - docs/TINDAK-LANJUT.md
  - .env.example
protect:
  - shared-contract/**
  - local-consumer/src/main/**
  - local-consumer/src/test/java/**
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/BranchFourDigitAcceptanceTest.java
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/CloudTimeZoneGuardAcceptanceTest.java
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/CreatedRowPollerAcceptanceTest.java
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/DirectConnectionModeAcceptanceTest.java
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/OracleKeysetOrderAcceptanceTest.java
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/OracleMigrationIdempotencyAcceptanceTest.java
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/OracleUpdatedAtTriggerAcceptanceTest.java
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/OutboxRetryLimitAcceptanceTest.java
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/PoisonRowAcceptanceTest.java
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/PublisherConnectionAcceptanceTest.java
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/WidenBranchHarborMigrationAcceptanceTest.java
  - .e2e/staging/check.sh
  - .e2e/staging/scenario.sh
  - .e2e/staging/no-secrets.sh
  - docs/ddl/dock_ship-dev.sql
ignore:
  - docs/superpowers/*
  - .idea/*
  - '**/.DS_Store'
```

## 7. Gerbang

Fase A: `plan-sql` … `tes-lama-tetap`. Fase B: `suite-penuh` … `no-date-ada`. Fase C: `latihan-hasil` … `migrasi-dev-t8`. `rahasia` untuk semua fase.
`kode-local-tetap` dan `tes-lama-tetap` dibandingkan dengan HEAD, jadi bermakna sebelum tiap fase di-commit.
```gates
- name: plan-sql
  run: python3 tools/plan_sql_check.py tasks/PLAN-6.md --expect 3
  pass: eq=0
- name: ddl-terkunci
  run: cmp docs/ddl/dock_ship-oracle.sql cloud-publisher/src/test/resources/test-dock-ship-schema.sql && cmp docs/ddl/dock_ship-oracle.sql local-consumer/src/test/resources/test-dock-ship-schema.sql
  pass: exit=0
- name: format-sql
  run: python3 tools/sql_format_check.py docs/ddl/dock_ship-oracle.sql cloud-publisher/src/main/resources/db/migration/*.sql local-consumer/src/main/resources/db/migration/*.sql
  pass: eq=0
- name: migrasi-jumlah
  run: ls cloud-publisher/src/main/resources/db/migration local-consumer/src/main/resources/db/migration | grep -c '\.sql$'
  pass: eq=11
- name: kode-local-tetap
  run: git diff --name-only HEAD -- shared-contract local-consumer/src/main | wc -l
  pass: eq=0
- name: tes-lama-tetap
  run: git diff --name-only HEAD -- local-consumer/src/test/java cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/BranchFourDigitAcceptanceTest.java cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/CloudTimeZoneGuardAcceptanceTest.java cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/CreatedRowPollerAcceptanceTest.java cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/DirectConnectionModeAcceptanceTest.java cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/OracleKeysetOrderAcceptanceTest.java cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/OracleMigrationIdempotencyAcceptanceTest.java cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/OracleUpdatedAtTriggerAcceptanceTest.java cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/OutboxRetryLimitAcceptanceTest.java cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/PoisonRowAcceptanceTest.java cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/PublisherConnectionAcceptanceTest.java cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/WidenBranchHarborMigrationAcceptanceTest.java | wc -l
  pass: eq=0
- name: suite-penuh
  run: mvn -B -q clean verify
  pass: exit=0
  timeout: 3600
- name: test-jumlah
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*.xml' tests
  pass: min=117
- name: penerimaan-jumlah
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*AcceptanceTest.xml' tests
  pass: eq=38
- name: penerimaan-error
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*AcceptanceTest.xml' errors
  pass: eq=0
- name: penerimaan-merah
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*AcceptanceTest.xml' failures
  pass: eq=0
- name: semua-test-gagal
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*.xml' failures
  pass: eq=0
- name: semua-test-error
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*.xml' errors
  pass: eq=0
- name: rescan-config
  run: grep -c 'rescan-seconds: \${POLLER_RESCAN_SECONDS:300}$' cloud-publisher/src/main/resources/application.yml
  pass: eq=1
- name: resync-coalesce
  run: grep -c 'COALESCE(updated_at, created_at) >= ?' cloud-publisher/src/main/java/com/asdp/ferizy/dockshipsync/cloud/DockShipResyncService.java
  pass: eq=2
- name: resync-lama
  run: grep -cE 'AND updated_at >= \?' cloud-publisher/src/main/java/com/asdp/ferizy/dockshipsync/cloud/DockShipResyncService.java
  pass: eq=0
- name: source-changed-diisi
  run: grep -c 'source_changed_at' cloud-publisher/src/main/java/com/asdp/ferizy/dockshipsync/cloud/DockShipOutboxService.java
  pass: min=1
- name: no-date-ada
  run: grep -c 'dock_ship_no_date' cloud-publisher/src/main/java/com/asdp/ferizy/dockshipsync/cloud/DockShipChangePoller.java
  pass: min=1
- name: latihan-hasil
  run: test -f .e2e/staging/out/rehearsal/check-latihan.txt && test .e2e/staging/out/rehearsal/check-latihan.txt -nt tasks/TASK-8.md && tail -n 1 .e2e/staging/out/rehearsal/check-latihan.txt
  pass: eq=0
- name: latihan-lengkap
  run: grep -cE '^(S([1-9]|1[01])|G[1-3]) LULUS' .e2e/staging/out/rehearsal/check-latihan.txt
  pass: eq=14
- name: container-latihan-tersisa
  run: docker ps -a -q --filter name=dss-rh | wc -l
  pass: eq=0
- name: verify-label
  run: grep -cE 'kolom INTEGRATION_OUTBOX\.SOURCE_CHANGED_AT|indeks IDX_OUTBOX_SOURCE_CHANGED|default DOCK_SHIP\.CREATED_AT' .e2e/staging/lib.sh
  pass: eq=3
- name: migrasi-dev-t8
  run: test -f .e2e/staging/out/migrasi-dev-t8.txt && awk '/^ADA kolom INTEGRATION_OUTBOX.SOURCE_CHANGED_AT$/ {a++} /^ADA indeks IDX_OUTBOX_SOURCE_CHANGED$/ {a++} /^ADA default DOCK_SHIP.CREATED_AT$/ {a++} /^BELUM=/ {split($0,x,"="); b=x[2]} END {print (a == 3 && b == "0") ? 0 : 1}' .e2e/staging/out/migrasi-dev-t8.txt
  pass: eq=0
- name: rahasia
  run: bash .e2e/staging/no-secrets.sh
  pass: eq=0
```

## 8. Definisi selesai
- [ ] Gate semua fase LULUS; CP1–CP4 disetujui.
- [ ] Laporan sesuai AGENTS.md §2 dengan sebab gagal Fase A, `check-latihan.txt`, dan `migrasi-dev-t8.txt`; "TIDAK dikerjakan" dan "Deviasi" terisi.
