# TASK-1-a: Harness e2e `.e2e/staging/` + preflight lingkungan DB dev dan EMS staging

Plan induk: PLAN-1 · Jenis: kode (skrip uji) + data (read-only) · Eksekutor: Claude Code

## 0. Keputusan (mengalahkan teks lain di task ini)

- K1: cloud = DB dev ASDP (bersama tim); lokal = MySQL di Mac Akbar. Dalam task ini **kedua DB hanya dibaca**.
- K2: broker = TIBCO EMS staging; JAR client Jakarta ada di `EMS_LIB_DIR` (disediakan Akbar, di-ignore git).
- K4: pelabuhan uji = `E2E_BRANCH_ID`/`E2E_HARBOR_ID` di `.e2e/staging/staging.env`.
- K6: data uji = salinan baris nyata pelabuhan uji dengan id baru mengikuti pola id yang ada. Task ini hanya
  **mengukur** pola id dan memilih baris sumber; tidak menulis ke DB.
- K8: DB lokal tanpa `dock_ship` → nanti dibuat dari DDL dev; `dock_ship` lokal ada tapi DDL beda → preflight gagal.
- K9: rahasia hanya di `staging.env`; `mysql` lewat `--defaults-extra-file` mode 600 di `out/`; tidak ada password di argumen/log.
- K13: tidak mengubah kode aplikasi.
- Istilah yang dipakai: `baris uji`, `baris sumber`, `checksum` (PLAN-1 §4), `DB dev`, `DB lokal`.
  Yang TIDAK boleh dipakai: `DOCK_SHIP_QUEUE`, `java -jar` untuk menjalankan aplikasi.

## 1. Kondisi awal (diukur, bukan diasumsikan)

- Branch dasar: `feature/p0-production-readiness`; HEAD = commit `chore: add executor kit and e2e plan for dev DB and EMS staging`
  (memuat file task ini, `staging.env.example`, `no-secrets.sh`). Working tree bersih kecuali `docs/superpowers/` (untracked, bukan urusan task ini).
- Prasyarat dari Akbar sebelum mulai: `.e2e/staging/staging.env` sudah diisi, JAR client TIBCO EMS Jakarta ada di
  `EMS_LIB_DIR`, Docker Desktop hidup, Mac terhubung ke jaringan yang menjangkau DB dev dan EMS staging.
- Hasil baseline yang diharapkan (`python3 tools/gate.py tasks/TASK-1-a.md --baseline`):
  - `harness-sintaks`: exit ≠ 0 (skrip belum ada)
  - `preflight`: exit ≠ 0, nilai None (skrip belum ada)
  - `check-merah`: nilai None
  - `check-cakupan`: nilai 0
  - `ddl-dev`: exit ≠ 0
  - `aplikasi-tidak-jalan`: nilai None (skrip belum ada)
  - `rahasia`: nilai 0
  - `suite-penuh`: exit 0 (68 test)
  - `ukuran-diff`: nilai 0
- Bila baseline berbeda → BERHENTI, laporkan.

## 2. Tujuan & di luar lingkup

- Tujuan: skrip di `.e2e/staging/` lengkap sesuai §4; preflight terhadap lingkungan nyata lulus (`PREFLIGHT_GAGAL=0`);
  `docs/ddl/dock_ship-dev.sql` berisi DDL dev; `check.sh` merah dengan benar (`GAGAL=11`) karena skenario belum dijalankan.
- Di luar lingkup: menjalankan migrasi, menulis ke DB mana pun, menjalankan aplikasi ke EMS, menjalankan skenario
  (semua itu TASK-1-b); perubahan kode aplikasi; commit.

## 3. Alat wajib & larangan substitusi

| Keperluan | Wajib pakai | Bila tidak tersedia |
|---|---|---|
| Java | JDK 17 (`java -version` → 17.x), `JAVA_HOME` sesuai AGENTS.md §4 | BLOCKED |
| Build & tes | `mvn -B clean verify` (Docker hidup) | BLOCKED; jangan lewati suite |
| Akses DB | klien `mysql` 8.x dengan `--defaults-extra-file`. Bila belum ada: `brew install mysql-client` lalu tambahkan `$(brew --prefix mysql-client)/bin` ke PATH di `lib.sh` | BLOCKED bila instalasi gagal; jangan ganti dengan JDBC/python/docker |
| Cek port EMS | `nc -z -w 5 <host> <port>` | BLOCKED |
| Cek JAR | `unzip -l` | BLOCKED |
| Skill eksekusi | superpowers:executing-plans, superpowers:verification-before-completion | Lanjut tanpa skill, sebutkan di laporan; gate tetap berlaku |
| Navigasi kode | baca langsung (`DockShipSynchronizer.java`, `DockShipRepository.java`, `application.yml`) — graphify belum dipasang | — |

## 4. Langkah

Aturan umum skrip (berlaku untuk semua file di bawah):
- `#!/bin/bash`, kompatibel bash 3.2 (tanpa `mapfile`, tanpa associative array), `set -u`.
  Jangan memakai `|| true` atau `set +e` (terdeteksi gate sebagai penelan kegagalan); tangani dengan `if ...; then`.
- Semua path relatif ke root repo: setiap skrip diawali `cd "$(dirname "$0")/../.." || exit 2`.
- Komentar dan pesan dalam Bahasa Indonesia. Nilai rahasia tidak pernah dicetak.
- Hasil kerja (log, pid, cnf, state) hanya di `.e2e/staging/out/` (di-ignore git).

1. **`lib.sh`** (di-`source` oleh skrip lain):
   - `load_env`: baca `staging.env` (gagal jelas bila tidak ada), `export` semua variabel, cek variabel wajib tidak kosong
     (semua di `staging.env.example` kecuali `JMS_JNDI_EXTRA_PROPERTIES_FILE`, dan `JMS_USERNAME`/`JMS_PASSWORD` boleh kosong).
   - Tulis `out/dev.cnf` dan `out/local.cnf` (`[client]` host/port/user/password/database, `chmod 600`).
   - `sql_dev "<sql>"` / `sql_local "<sql>"`: `mysql --defaults-extra-file=out/<x>.cnf --protocol=TCP -N -B -e "<sql>"`.
   - `test_queue`: cetak `FERIZY.DOCK_SHIP.BRANCH.%03d.HARBOR.%03d` dari `E2E_BRANCH_ID`/`E2E_HARBOR_ID`;
     `error_queue`: `FERIZY.DOCK_SHIP.ERROR.BRANCH.%03d.HARBOR.%03d`.
   - `CONTRACT_COLUMNS`: 26 kolom persis seperti daftar kolom `INSERT` di `DockShipSynchronizer.java` (urutan sama).
   - `checksum_sql <id>`: `SELECT MD5(CONCAT_WS('|', <26 kolom>)) FROM dock_ship WHERE id='<id>'`.
2. **`preflight.sh`** (read-only ke kedua DB; menulis `out/preflight.txt` dan `docs/ddl/dock_ship-dev.sql`).
   Setiap cek mencetak satu baris `P<n> OK|GAGAL|INFO <keterangan>`; baris terakhir `PREFLIGHT_GAGAL=<jumlah GAGAL>`:
   - P1 alat: java 17, mvn 3.9.x, mysql, nc, unzip.
   - P2 `staging.env` lengkap (nama variabel yang kosong saja yang dicetak).
   - P3 `EMS_LIB_DIR` berisi JAR yang memuat `com/tibco/tibjms/naming/TibjmsInitialContextFactory.class`;
     INFO: daftar nama JAR dan apakah ada JAR yang memuat `jakarta/jms/` atau `javax/jms/`.
   - P4 koneksi DB dev dan DB lokal (`SELECT VERSION()`), cetak versi server.
   - P5 DDL dev: `SHOW CREATE TABLE dock_ship` → `docs/ddl/dock_ship-dev.sql` (buang `AUTO_INCREMENT=<n>`, tambah komentar
     header `-- DDL dock_ship dari DB dev ASDP, diambil <tanggal> oleh preflight.sh`). GAGAL bila salah satu dari 26 kolom kontrak
     tidak ada. INFO: tipe `updated_at`, ada/tidaknya `ON UPDATE CURRENT_TIMESTAMP`, index yang kolom pertamanya `updated_at`.
   - P6 pelabuhan uji di DB dev: jumlah baris (`GAGAL` bila 0); pola id (panjang min/maks; apakah semua cocok UUID
     `^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$`, semua angka, atau lainnya; 3 contoh id);
     baris sumber yang dipilih = baris pelabuhan uji dengan `id_pkk IS NOT NULL` dan `updated_at IS NOT NULL` yang
     `updated_at`-nya paling baru (bila tidak ada yang `id_pkk` tidak NULL, ambil yang `updated_at` terbaru dan beri INFO);
     daftar nilai `gs_regu` berbeda yang dipakai pelabuhan uji.
   - P7 INFO aktivitas DB dev (untuk K3): jumlah baris `dock_ship` dengan `updated_at` dalam 1 jam dan 24 jam terakhir,
     dan jumlah pasangan (branch_id, harbor_id) berbeda di antaranya.
   - P8 INFO DB dev: tabel/kolom/index migrasi yang sudah ada (`integration_outbox`, `processing_started_at`,
     `integration_poll_checkpoint`, index `updated_at`). Gunakan fungsi yang sama dengan `migrate.sh --verify dev`.
   - P9 DB lokal: `dock_ship` TIDAK ADA (INFO) / SAMA (OK) / BEDA (GAGAL, cetak diff). Bandingkan `SHOW CREATE TABLE`
     setelah dinormalisasi (buang `AUTO_INCREMENT=<n>`, `ROW_FORMAT`, nama constraint/charset default bila beda versi server).
     INFO: tabel `integration_*` yang sudah ada.
   - P10 port EMS dari `JMS_JNDI_PROVIDER_URL` terjangkau (`nc -z`).
   - Simpan seluruh output juga ke `out/preflight.txt`. Simpan id baris sumber ke `out/source-id.txt`.
3. Jalankan `bash .e2e/staging/preflight.sh`.
   ⏸ **CHECKPOINT 1**: tunjukkan isi `out/preflight.txt` (tanpa rahasia), isi `docs/ddl/dock_ship-dev.sql`, dan usulan
   **aturan id uji** berdasarkan P6 (UUID → UUID v4 baru dari `uuidgen | tr A-Z a-z`; pola lain → usulkan aturan yang
   mengikuti pola itu). Jalankan `python3 tools/gate.py tasks/TASK-1-a.md --only preflight,ddl-dev`.
   Tunggu persetujuan Akbar atas aturan id uji dan baris sumber.
4. **`migrate.sh`** (dipakai di TASK-1-b; di task ini hanya mode `--verify` yang boleh dijalankan):
   - `migrate.sh --verify dev`: cetak tiap objek `ADA/BELUM` (`integration_outbox`, kolom `processing_started_at`,
     `integration_poll_checkpoint`, index dengan kolom pertama `updated_at` pada `dock_ship`), baris terakhir `BELUM=<n>`.
   - `migrate.sh --verify local`: objek `dock_ship`, `integration_inbox`, kolom `integration_inbox.error_message`,
     `integration_sync_state`; baris terakhir `BELUM=<n>`.
   - `migrate.sh dev [--with-v4]`: terapkan file V1–V3 cloud (dan V4 hanya dengan `--with-v4`) untuk objek yang `BELUM`
     saja, memakai file SQL asli di `cloud-publisher/src/main/resources/db/migration/`. Cetak SQL yang akan dijalankan sebelum menjalankan.
   - `migrate.sh local`: bila `dock_ship` belum ada, jalankan `docs/ddl/dock_ship-dev.sql`; lalu V1–V2 lokal untuk objek yang `BELUM`.
5. **`apps.sh`**: `build` (`mvn -B -DskipTests package`), `start publisher|consumer`, `stop publisher|consumer|all`, `status`.
   - Menjalankan dengan `java -Dloader.path=$EMS_LIB_DIR -cp <jar> org.springframework.boot.loader.launch.PropertiesLauncher`
     di background (`nohup`), log ke `out/publisher.log` / `out/consumer.log`, pid ke `out/<app>.pid`.
   - Env publisher: `SPRING_DATASOURCE_URL=jdbc:mysql://$DEV_DB_HOST:$DEV_DB_PORT/$DEV_DB_NAME`, user/password dev,
     `JMS_*`, `PUBLISHER_STUCK_CHECK_DELAY_MS=10000`, `PUBLISHER_PROCESSING_TIMEOUT_SECONDS=60` (untuk S9).
   - Env consumer: datasource lokal, `SITE_BRANCH_ID=$E2E_BRANCH_ID`, `SITE_HARBOR_ID=$E2E_HARBOR_ID`,
     `DOCK_SHIP_ERROR_QUEUE=$(error_queue)`, `JMS_*`.
   - `start` menunggu maks. 120 dtk sampai log memuat `Started CloudPublisherApplication` / `Started LocalConsumerApplication`;
     gagal jelas (cetak 30 baris terakhir log) bila tidak.
   - `status`: cetak status tiap aplikasi, baris terakhir `BERJALAN=<n>`.
   - Resync: `apps.sh resync --id <id>` dan `apps.sh resync --harbor --since <yyyy-MM-ddTHH:mm:ss>` menjalankan publisher
     dalam mode resync (foreground, log ke `out/resync-<n>.log`), mengembalikan exit code aplikasi.
6. **`scenario.sh S1|…|S9|all`**: aksi persis seperti tabel PLAN-1 §4, menulis `out/state.env`
   (`RUN_STARTED_AT`, `TEST_ID`, `SOURCE_ID`, event id per skenario, jumlah baris log `Event dock_ship ditolak` sebelum S5, dll.).
   - Semua tulisan ke `dock_ship` dev memakai `WHERE id = '<TEST_ID>'` atau `INSERT` baris uji. Salin baris sumber dengan
     `CREATE TEMPORARY TABLE ... AS SELECT * FROM dock_ship WHERE id='<SOURCE_ID>'`, ubah `id` dan `updated_at`, lalu `INSERT`,
     dalam satu sesi `mysql`. Id baru mengikuti aturan yang disetujui di CHECKPOINT 1 dan ditambahkan ke `out/test-ids.txt` **sebelum** INSERT.
   - Event sintetis S4–S6 dibuat dengan menyalin `payload` outbox yang sudah ada lewat `JSON_SET`, `event_id` = UUID baru
     (juga di dalam payload), `destination_queue` = `test_queue`, `status='PENDING'`.
   - Setiap skenario menunggu kondisinya (polling 2 dtk) dengan batas waktu sesuai PLAN-1 §4, lalu selesai; penilaian bukan tugas `scenario.sh`.
7. **`check.sh [S1 … G2]`**: menilai kondisi akhir dari DB dan log saja (tidak mengubah apa pun). Tanpa argumen menilai semua.
   - Satu baris per skenario dengan format `<ID> LULUS <bukti singkat>` atau `<ID> GAGAL <alasan>`, urutan S1…S9, G1, G2.
   - Bila `out/state.env` belum ada: semua baris `GAGAL (belum dijalankan)`.
   - Opsi `--save`: salin seluruh output ke `out/check-final.txt`.
   - Baris terakhir selalu `GAGAL=<n>` (n = jumlah baris GAGAL yang dinilai). Exit 0 bila n=0, 1 bila tidak.
   - Tambahkan bagian `INFO` (sebelum baris terakhir) berisi jumlah baris outbox per `destination_queue` dan status untuk queue
     **selain** queue pelabuhan uji (bahan laporan K3). Bagian INFO tidak dihitung.
8. **`cleanup.sh`**:
   - `cleanup.sh --verify`: hitung baris di `dock_ship` dev dan lokal (serta `integration_inbox`/`integration_sync_state` lokal)
     yang id-nya ada di `out/test-ids.txt`; baris terakhir `SISA=<n>`. File tidak ada → `SISA=0`.
   - `cleanup.sh`: cetak daftar id yang akan dihapus dan jumlah per tabel, minta konfirmasi `ya` dari stdin (atau `--yes`),
     hapus hanya baris dengan id di `out/test-ids.txt`, lalu hapus `out/*.cnf`.
9. Jalankan pemeriksaan akhir task ini (tanpa menulis ke DB): `bash .e2e/staging/check.sh` (harus `GAGAL=11`),
   `bash .e2e/staging/migrate.sh --verify dev`, `bash .e2e/staging/migrate.sh --verify local`, `bash .e2e/staging/cleanup.sh --verify`,
   `bash .e2e/staging/apps.sh build`, `bash .e2e/staging/apps.sh status` (harus `BERJALAN=0`).
10. Jalankan gate penuh. Tulis laporan sesuai AGENTS.md §2, sertakan isi `out/preflight.txt` (tanpa rahasia) dan output
    `migrate.sh --verify` kedua DB (angka ini menjadi kondisi awal TASK-1-b).

## 5. Contoh (wajib untuk perubahan yang bersifat kualitatif)

- ✅ Benar: `check.sh` S1 menghitung checksum di DB dev dan DB lokal secara terpisah lalu membandingkan string-nya,
  dan baru LULUS bila outbox `PUBLISHED`, inbox `SUCCESS`, dan kedua checksum sama.
- ❌ Salah: `check.sh` S1 LULUS hanya karena `scenario.sh S1` selesai tanpa error, atau karena outbox `PUBLISHED`
  (belum membuktikan data sampai dan identik di lokal).
- ✅ Benar: `scenario.sh` menulis id uji ke `out/test-ids.txt` sebelum `INSERT`, dan semua `UPDATE dock_ship` dev memakai `WHERE id='<TEST_ID>'`.
- ❌ Salah: `UPDATE dock_ship SET updated_at=NOW() WHERE branch_id=? AND harbor_id=?` (menyentuh baris milik tim).

## 6. Scope
```scope
base: feature/p0-production-readiness
allow:
  - .e2e/staging/*.sh
  - docs/ddl/dock_ship-dev.sql
protect:
  - .e2e/staging/staging.env.example
  - .e2e/staging/no-secrets.sh
  - shared-contract/**
  - cloud-publisher/**
  - local-consumer/**
ignore:
  - docs/superpowers/*
```

## 7. Gerbang
```gates
- name: harness-sintaks
  run: for f in lib preflight migrate apps scenario check cleanup no-secrets; do bash -n ".e2e/staging/$f.sh" || exit 1; done
  pass: exit=0
- name: preflight
  run: bash .e2e/staging/preflight.sh
  pass: eq=0
  timeout: 300
- name: ddl-dev
  run: test -s docs/ddl/dock_ship-dev.sql && grep -c "CREATE TABLE" docs/ddl/dock_ship-dev.sql
  pass: eq=1
- name: check-merah
  run: test ! -f .e2e/staging/out/state.env && bash .e2e/staging/check.sh
  pass: eq=11
- name: check-cakupan
  run: bash .e2e/staging/check.sh | grep -cE '^(S[1-9]|G[12]) (LULUS|GAGAL)'
  pass: eq=11
- name: aplikasi-tidak-jalan
  run: bash .e2e/staging/apps.sh status
  pass: eq=0
- name: rahasia
  run: bash .e2e/staging/no-secrets.sh
  pass: eq=0
- name: suite-penuh
  run: mvn -B -q clean verify
  pass: exit=0
  timeout: 1800
- name: ukuran-diff
  run: git diff --shortstat feature/p0-production-readiness | awk '{n=$4+$6} END {print n+0}'
  pass: max=50
```

Catatan gate `ukuran-diff`: file baru (untracked) tidak dihitung `git diff`; gate ini memastikan file yang sudah di-commit
(termasuk `staging.env.example`, `no-secrets.sh`, kode aplikasi) praktis tidak berubah.

## 8. Definisi selesai
- [ ] `python3 tools/gate.py tasks/TASK-1-a.md` → LULUS
- [ ] CHECKPOINT 1 disetujui (aturan id uji dan baris sumber)
- [ ] Laporan sesuai AGENTS.md §2, bagian "TIDAK dikerjakan" dan "Deviasi" terisi, angka `migrate.sh --verify` dev/lokal dicantumkan
