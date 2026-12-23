# TASK-6: Perlebar `branch_id` dan `harbor_id` ke `NUMBER(10)`

Plan induk: PLAN-4 · Jenis: data + test + harness · Eksekutor: Gemini (Antigravity) · Verifikator: Claude (chat perencana)

## 0. Keputusan (mengalahkan teks lain di task ini)

- PLAN-4 K1: `dock_ship.branch_id` dan `harbor_id` = `NUMBER(10)`; DDL terkunci = PLAN-4 §4.1 (menggantikan PLAN-3 §4.1 `NUMBER(3)`).
- PLAN-4 K2: migrasi baru cloud `V6__widen_dock_ship_branch_harbor.sql` dan lokal `V3__widen_dock_ship_branch_harbor.sql`, isi persis PLAN-4 §4.2–§4.3.
  File migrasi yang sudah ada (cloud V1–V5, lokal V1–V2) tidak diubah.
- PLAN-4 K3: kode `src/main/java` tidak berubah. Bila test membuktikan kode harus diubah: BERHENTI dan laporkan.
- PLAN-4 K4: 4 tes penerimaan PLAN-4 §4.4; seed latihan kembali ke `1011/348`; `migrate.sh --verify` memeriksa presisi kolom.
- PLAN-3 K5–K7 tetap berlaku (format SQL dengan baris `/`, waktu WIB eksplisit). AGENTS.md §1.12–§1.14 berlaku.
- Istilah dipakai: `NUMBER(10)`, `V6__widen_dock_ship_branch_harbor.sql`, `V3__widen_dock_ship_branch_harbor.sql`. Tidak boleh dipakai: `NUMBER(3)` untuk
  `branch_id`/`harbor_id` (kecuali di dalam string DDL lama di kedua test migrasi), seed `101/348`.

## 1. Kondisi awal (diukur, bukan diasumsikan)

- Branch dasar: `feature/p0-production-readiness` @ commit yang memuat `tasks/PLAN-4.md` dan `tasks/TASK-6.md` (`git log -1 -- tasks/TASK-6.md`).
  Commit sebelumnya: `b8680a9` (TASK-5 Fase D).
- Baseline dari `python3 tools/gate.py tasks/TASK-6.md --baseline`:
  - `suite-penuh`: LULUS; `test-jumlah`: 107; `penerimaan-jumlah`: 28; gagal/error: 0.
  - `plan-sql`: `BEDA=3`; `ddl-terkunci`: LULUS (salinan test masih sama dengan DDL lama); `presisi-ddl`: 0; `migrasi-jumlah`: 7; `seed-latihan`: 0.
  - Gate latihan dan DB: GAGAL atau nilai lama (hasil TASK-5). `rahasia`: 0.
- Tabel `DOCK_SHIP` di DB dev Oracle sudah ada dengan `branch_id`/`harbor_id` `NUMBER(3)` (dibuat TASK-5 Fase D) dan berisi 0 baris setelah bersih-bersih.
- Bila baseline berbeda → BERHENTI, laporkan.

## 2. Tujuan & di luar lingkup

- Tujuan: cabang/pelabuhan 4 digit bisa disimpan dan disinkronkan; tabel yang sudah ada di DB dev dan DB lokal sudah diperlebar.
- Di luar lingkup: PLAN-4 §3. Tidak mengulang e2e penuh di DB dev.

## 3. Alat wajib & larangan substitusi

| Keperluan | Wajib pakai | Bila tidak tersedia |
|---|---|---|
| Build dan test | `mvn -B clean verify`, Java 17, Docker | BLOCKED |
| DB test | `gvenzl/oracle-free:23-slim-faststart` lewat `OracleTestDatabase` | BLOCKED |
| SQL harness | `sqlplus` lewat fungsi `lib.sh` yang ada | BLOCKED |
| Skill | superpowers:test-driven-development, superpowers:systematic-debugging, superpowers:verification-before-completion | Lanjut, sebut di laporan |

## 4. Langkah

### Fase A — DDL, migrasi, dan tes

A1. Tulis 4 tes penerimaan PLAN-4 §4.4, persis nama kelas, metode, dan pemeriksaannya. Untuk kedua test migrasi, DDL lama ditulis sebagai string di dalam test
    (salinan PLAN-3 §4.1, termasuk `NUMBER(3)`); jalankan file migrasi dari classpath dengan `ScriptUtils` dan separator `/`.
A2. Jalankan `mvn -B clean verify -fae`. Catat sebab gagal keempat test baru (harus karena DDL masih `NUMBER(3)` atau file V6/V3 belum ada).
A3. Ubah `docs/ddl/dock_ship-oracle.sql` persis PLAN-4 §4.1; salin byte-per-byte ke `src/test/resources/test-dock-ship-schema.sql` di kedua modul.
A4. Buat `cloud-publisher/src/main/resources/db/migration/V6__widen_dock_ship_branch_harbor.sql` dan
    `local-consumer/src/main/resources/db/migration/V3__widen_dock_ship_branch_harbor.sql` persis PLAN-4 §4.2–§4.3.
A5. `OracleTestDatabase.ALL_SCRIPTS` di kedua modul: tambahkan V6 (cloud) / V3 (lokal) di akhir daftar. Ubah test lain hanya bila daftar skripnya ditulis sendiri
    (bukan lewat `ALL_SCRIPTS`), dan hanya untuk menambahkan file migrasi baru.
A6. `mvn -B clean verify` → hijau.

⏸ **CP1**: tunjukkan sebab gagal dari A2, lalu `python3 tools/gate.py tasks/TASK-6.md --only suite-penuh,test-jumlah,penerimaan-jumlah,penerimaan-error,penerimaan-merah,semua-test-gagal,semua-test-error,plan-sql,ddl-terkunci,format-sql,presisi-ddl,migrasi-jumlah,kode-tetap,migrasi-lama-tetap`
dan `git diff --stat`. Tunggu persetujuan; Akbar meng-commit Fase A.

### Fase B — harness, latihan, dan DB dev

B1. `.e2e/staging/migrate.sh`: `dev` juga menjalankan `V6__widen_dock_ship_branch_harbor.sql` setelah V5; `local` juga menjalankan `V3__widen_dock_ship_branch_harbor.sql`
    setelah V2.
B2. `.e2e/staging/lib.sh`: fungsi baru `db_has_wide_branch <dev|local>` (kode 0 bila `data_precision` = 10 untuk `BRANCH_ID` **dan** `HARBOR_ID` di `user_tab_columns`
    tabel `DOCK_SHIP`, 1 bila belum); `verify_objects` memanggilnya untuk dev dan lokal dengan label `presisi BRANCH_ID/HARBOR_ID = 10`.
B3. `.e2e/staging/rehearsal.sh`: seed 5 baris kembali ke `branch_id=1011`, `harbor_id=348` (komentar dan pesan ikut disesuaikan).
B4. `docs/DEPLOYMENT.md` dan `docs/SETUP.md`: daftar migrasi ditambah V6 cloud dan V3 lokal (satu baris masing-masing, tanpa penulisan ulang bagian lain).
    `docs/TESTING.md`: jumlah test diperbarui bila disebut.
B5. Latihan penuh, perintah persis:
```
bash .e2e/staging/rehearsal.sh up
bash .e2e/staging/rehearsal.sh run apps.sh up-db
bash .e2e/staging/rehearsal.sh run preflight.sh
bash .e2e/staging/rehearsal.sh run migrate.sh dev
bash .e2e/staging/rehearsal.sh run migrate.sh local
bash .e2e/staging/rehearsal.sh run migrate.sh --verify dev
bash .e2e/staging/rehearsal.sh run migrate.sh --verify local
bash .e2e/staging/rehearsal.sh run apps.sh build
bash .e2e/staging/rehearsal.sh run apps.sh start consumer
bash .e2e/staging/rehearsal.sh run apps.sh start publisher
bash .e2e/staging/rehearsal.sh run scenario.sh all
bash .e2e/staging/rehearsal.sh run check.sh | tee .e2e/staging/out/rehearsal/check-latihan.txt
bash .e2e/staging/rehearsal.sh run apps.sh stop all
bash .e2e/staging/rehearsal.sh down
```

⏸ **CP2**: tunjukkan output kedua `--verify` latihan (baris `ADA presisi BRANCH_ID/HARBOR_ID = 10`, `BELUM=0`), `check-latihan.txt` (14 LULUS, `GAGAL=0`),
dan `python3 tools/gate.py tasks/TASK-6.md --only seed-latihan,latihan-hasil,latihan-lengkap,container-latihan-tersisa,verify-presisi,rahasia`.
Tunggu persetujuan.

B6. Dengan VPN dan `staging.env` asli: `bash .e2e/staging/apps.sh up-db`, lalu `bash .e2e/staging/migrate.sh --verify dev`
    (diharapkan `BELUM presisi BRANCH_ID/HARBOR_ID = 10`, `BELUM=1`) dan jumlah baris `DOCK_SHIP` dev.

⏸ **CP3 (sebelum ALTER di DB dev bersama)**: tunjukkan output B6 dan isi `V6__widen_dock_ship_branch_harbor.sql`. Tunggu persetujuan, lalu:
```
bash .e2e/staging/migrate.sh dev
bash .e2e/staging/migrate.sh --verify dev | tee .e2e/staging/out/migrasi-dev-t6.txt
bash .e2e/staging/migrate.sh local
bash .e2e/staging/migrate.sh --verify local | tee .e2e/staging/out/migrasi-lokal-t6.txt
bash .e2e/staging/apps.sh down
```
Kedua file harus berakhir `BELUM=0`.

B7. Gate penuh `python3 tools/gate.py tasks/TASK-6.md`. Laporan sesuai AGENTS.md §2.

## 5. Contoh

- ✅ Benar: `ALL_SCRIPTS` cloud berakhir `..., classpath:db/migration/V5__create_dock_ship_updated_at_trigger.sql, classpath:db/migration/V6__widen_dock_ship_branch_harbor.sql`.
- ❌ Salah: mengubah `V1__...` sampai `V5__...` agar memakai `NUMBER(10)`, atau menghapus `ALTER TRIGGER ... COMPILE` dari V6 karena "tidak perlu".
- ✅ Benar (test migrasi): DDL lama di dalam string test, lalu V6 dari classpath dua kali.
- ❌ Salah: test migrasi yang langsung memakai DDL baru, sehingga V6 tidak pernah memperlebar apa pun.

## 6. Scope
```scope
base: feature/p0-production-readiness
allow:
  - docs/ddl/dock_ship-oracle.sql
  - cloud-publisher/src/test/resources/test-dock-ship-schema.sql
  - local-consumer/src/test/resources/test-dock-ship-schema.sql
  - cloud-publisher/src/main/resources/db/migration/V6__widen_dock_ship_branch_harbor.sql
  - local-consumer/src/main/resources/db/migration/V3__widen_dock_ship_branch_harbor.sql
  - cloud-publisher/src/test/java/**
  - local-consumer/src/test/java/**
  - .e2e/staging/migrate.sh
  - .e2e/staging/lib.sh
  - .e2e/staging/rehearsal.sh
  - docs/DEPLOYMENT.md
  - docs/SETUP.md
  - docs/TESTING.md
protect:
  - shared-contract/**
  - cloud-publisher/src/main/java/**
  - local-consumer/src/main/java/**
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/[!BW]*
  - local-consumer/src/test/java/com/asdp/ferizy/dockshipsync/local/acceptance/[!BW]*
  - .e2e/staging/no-secrets.sh
  - .e2e/staging/check.sh
  - .e2e/staging/scenario.sh
  - docs/ddl/dock_ship-dev.sql
ignore:
  - docs/superpowers/*
  - .idea/*
```

## 7. Gerbang

Fase A: `suite-penuh` … `migrasi-lama-tetap`. Fase B: `seed-latihan` … `migrasi-lokal-t6`. `rahasia` untuk semua fase.
```gates
- name: suite-penuh
  run: mvn -B -q clean verify
  pass: exit=0
  timeout: 3600
- name: test-jumlah
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*.xml' tests
  pass: min=111
- name: penerimaan-jumlah
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*AcceptanceTest.xml' tests
  pass: eq=32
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
- name: plan-sql
  run: python3 tools/plan_sql_check.py tasks/PLAN-4.md --expect 3
  pass: eq=0
- name: ddl-terkunci
  run: cmp docs/ddl/dock_ship-oracle.sql cloud-publisher/src/test/resources/test-dock-ship-schema.sql && cmp docs/ddl/dock_ship-oracle.sql local-consumer/src/test/resources/test-dock-ship-schema.sql
  pass: exit=0
- name: format-sql
  run: cat docs/ddl/dock_ship-oracle.sql */src/main/resources/db/migration/*.sql | grep -vx '/' | grep -v ':NEW\.' | grep -vxE ' *END;' | sed "s/'[^']*'//g" | grep -cE '/|;[[:space:]]*$|^[[:space:]]*$'
  pass: eq=0
- name: presisi-ddl
  run: grep -cxE '  (branch|harbor)_id NUMBER\(10\),' docs/ddl/dock_ship-oracle.sql
  pass: eq=2
- name: migrasi-jumlah
  run: ls cloud-publisher/src/main/resources/db/migration local-consumer/src/main/resources/db/migration | grep -c '\.sql$'
  pass: eq=9
- name: kode-tetap
  run: git diff --name-only HEAD -- shared-contract cloud-publisher/src/main/java local-consumer/src/main/java | wc -l
  pass: eq=0
- name: migrasi-lama-tetap
  run: git diff --name-only HEAD -- cloud-publisher/src/main/resources/db/migration/V1__create_integration_outbox.sql cloud-publisher/src/main/resources/db/migration/V2__create_integration_poll_checkpoint.sql cloud-publisher/src/main/resources/db/migration/V3__create_integration_poll_error.sql cloud-publisher/src/main/resources/db/migration/V4__add_dock_ship_updated_at_index.sql cloud-publisher/src/main/resources/db/migration/V5__create_dock_ship_updated_at_trigger.sql local-consumer/src/main/resources/db/migration/V1__create_integration_inbox.sql local-consumer/src/main/resources/db/migration/V2__create_integration_sync_state.sql | wc -l
  pass: eq=0
- name: seed-latihan
  run: grep -c "', 1011, 348, " .e2e/staging/rehearsal.sh
  pass: min=1
- name: latihan-hasil
  run: test -f .e2e/staging/out/rehearsal/check-latihan.txt && tail -n 1 .e2e/staging/out/rehearsal/check-latihan.txt
  pass: eq=0
- name: latihan-lengkap
  run: grep -cE '^(S([1-9]|1[01])|G[1-3]) LULUS' .e2e/staging/out/rehearsal/check-latihan.txt
  pass: eq=14
- name: container-latihan-tersisa
  run: docker ps -a -q --filter name=dss-rh | wc -l
  pass: eq=0
- name: verify-presisi
  run: grep -c 'presisi BRANCH_ID/HARBOR_ID = 10' .e2e/staging/lib.sh
  pass: min=1
- name: migrasi-dev-t6
  run: test -f .e2e/staging/out/migrasi-dev-t6.txt && awk '/^ADA presisi BRANCH_ID.HARBOR_ID = 10$/ {a=1} /^BELUM=/ {split($0,x,"="); b=x[2]} END {print (a && b == "0") ? 0 : 1}' .e2e/staging/out/migrasi-dev-t6.txt
  pass: eq=0
- name: migrasi-lokal-t6
  run: test -f .e2e/staging/out/migrasi-lokal-t6.txt && awk '/^ADA presisi BRANCH_ID.HARBOR_ID = 10$/ {a=1} /^BELUM=/ {split($0,x,"="); b=x[2]} END {print (a && b == "0") ? 0 : 1}' .e2e/staging/out/migrasi-lokal-t6.txt
  pass: eq=0
- name: rahasia
  run: bash .e2e/staging/no-secrets.sh
  pass: eq=0
```

Catatan: `migrasi-dev-t6` dan `migrasi-lokal-t6` bernilai 0 hanya bila file memuat baris `ADA presisi BRANCH_ID/HARBOR_ID = 10` **dan** berakhir `BELUM=0`.
`kode-tetap` dan `migrasi-lama-tetap` dibandingkan dengan HEAD, jadi bermakna di CP1 (sebelum Fase A di-commit); setelah itu `protect` di scope yang menjaga.

## 8. Definisi selesai
- [ ] Gate Fase A dan B LULUS; CP1–CP3 disetujui.
- [ ] Laporan sesuai AGENTS.md §2 dengan `check-latihan.txt`, `migrasi-dev-t6.txt`, `migrasi-lokal-t6.txt`; "TIDAK dikerjakan" dan "Deviasi" terisi.
