# PLAN-3: Pindah database ke Oracle Database 23ai

> Implementation plan = gambaran besar + pembagian task. Plan TIDAK dieksekusi langsung;
> yang dieksekusi adalah `tasks/TASK-5.md` yang diturunkan dari plan ini.

## 1. Tujuan

Database Ferizy dipindah penuh ke Oracle (keputusan Akbar 2026-12-22). DB dev cloud memakai Oracle Database 23ai dan belum
punya tabel untuk proyek ini; DB lokal (server pelabuhan) juga Oracle. Plan ini mengganti seluruh lapisan database
dock-ship-sync dari MySQL/MariaDB ke Oracle: driver, DDL, migrasi, SQL di kode, test otomatis, harness e2e, dan dokumentasi.
Hasil akhirnya: semua test lulus di atas Oracle Free 23ai, latihan lokal 14/14 lulus, dan e2e berjalan terhadap Oracle dev
ASDP + TIBCO EMS staging dengan DB lokal berupa container Oracle Free.

```mermaid
flowchart LR
  A[Fase A\ntest + DDL + migrasi Oracle\nMERAH] --> B[Fase B\nSQL kode ke dialek Oracle\nHIJAU]
  B --> C[Fase C\nharness sqlplus + compose\nlatihan 14/14]
  C --> D[Fase D\ne2e Oracle dev + EMS staging]
```

## 2. Keputusan

| # | Keputusan | Menggantikan | Alasan singkat |
|---|---|---|---|
| K1 | DB cloud dan DB lokal sama-sama **Oracle Database 23ai**. Dukungan MySQL/MariaDB dihapus seluruhnya (driver, dialek SQL, test, harness, docs). **MENGESAMPINGKAN AGENTS.md §5** "jangan menambah dependency runtime": `ojdbc11` menggantikan `mysql-connector-j` (pengganti, bukan tambahan). | PLAN-2 K6 (MariaDB 10.4 / MySQL 8), AGENTS.md §3 "DB dev ASDP = MariaDB 10.4.24" | Keputusan Akbar 2026-12-22: migrasi penuh ke Oracle |
| K2 | Dependency: runtime `com.oracle.database.jdbc:ojdbc11` (versi dari BOM Spring Boot 3.2.1, tanpa `<version>`); test `org.testcontainers:oracle-free` (versi dari BOM Testcontainers 1.21.4). Dihapus: `com.mysql:mysql-connector-j`, `org.testcontainers:mysql`, dan `org.testcontainers:mariadb` bila ada. Image test dan DB lokal: `gvenzl/oracle-free:23-slim-faststart`. | mysql-connector-j, Testcontainers mysql/mariadb | — |
| K3 | Tabel bisnis `dock_ship` dibuat oleh proyek ini (keputusan Akbar 2026-12-22) dengan DDL Oracle §4.1, disimpan di `docs/ddl/dock_ship-oracle.sql`. `docs/ddl/dock_ship-dev.sql` (DDL MySQL 8.4 dev) tetap sebagai acuan histori dan tidak diubah. Skema test `src/test/resources/test-dock-ship-schema.sql` di kedua modul = salinan byte-per-byte `docs/ddl/dock_ship-oracle.sql`. | DDL MariaDB 10.4 sebagai skema test | DB dev Oracle belum punya tabel |
| K4 | Migrasi ditulis ulang untuk Oracle dengan penomoran baru (cloud V1–V5, lokal V1–V2, isi §4.2–§4.3); semua file migrasi MySQL dihapus. **MENGESAMPINGKAN AGENTS.md §5** "file V* yang sudah ada tidak diubah", sekali ini, karena belum ada migrasi yang pernah diterapkan ke DB bersama (P8 DB dev MySQL: `BELUM=5`). | Migrasi MySQL V1–V5 cloud, V1–V2 lokal | Tidak ada DB yang perlu dipertahankan |
| K5 | Format semua file SQL (DDL dan migrasi): tiap statement diakhiri **baris berisi `/` saja**; DDL biasa tanpa `;` di akhir; blok PL/SQL diakhiri `END;` lalu baris `/`. Tidak ada karakter `/` lain kecuali di dalam string berkutip tunggal; tanpa komentar `/* */`; komentar hanya `--`; tanpa baris kosong di dalam statement; objek dibuat dengan `IF NOT EXISTS` atau `CREATE OR REPLACE` sehingga file bisa dijalankan dua kali. Test menjalankan file ini lewat `spring.sql.init.separator=/`; harness menjalankannya dengan `sqlplus` (`SET SQLBLANKLINES ON`, `SET DEFINE OFF`). | Statement diakhiri `;` (MySQL) | Satu file yang sama bisa dipakai Spring dan sqlplus |
| K6 | Trigger `trg_dock_ship_updated_at` (`BEFORE UPDATE ... FOR EACH ROW`) **hanya di DB cloud** (migrasi cloud V5). Trigger selalu mengisi `updated_at` dengan jam WIB, juga bila statement UPDATE mengisi `updated_at` sendiri. Trigger ini tidak menghasilkan event; sumber event tetap poller (AGENTS.md §3). DB lokal **tidak** punya trigger, karena `updated_at` di sana harus sama dengan nilai dari cloud. | `ON UPDATE CURRENT_TIMESTAMP` (MariaDB) / tanpa penjaga (MySQL 8.4 dev) | Oracle tidak punya `ON UPDATE`; poller bergantung pada `updated_at` |
| K7 | "Sekarang" di semua SQL aplikasi, migrasi, dan harness ditulis `CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0))`; mundur/maju N detik dengan `- NUMTODSINTERVAL(?, 'SECOND')` / `+ NUMTODSINTERVAL(..., 'SECOND')`. `SYSDATE`, `LOCALTIMESTAMP`, `CURRENT_TIMESTAMP`, dan `CURRENT_DATE` tidak dipakai. Penjaga zona waktu JVM (PLAN-2 K5) tetap. | `NOW()`, `DATE_SUB`, `DATE_ADD` | Hasilnya tidak bergantung pada zona waktu server atau sesi DB |
| K8 | Sesi DB aplikasi: `spring.datasource.hikari.connection-init-sql: ALTER SESSION SET NLS_SORT=BINARY NLS_COMP=BINARY` di kedua `application.yml`. Bila pemilik tabel berbeda dari user koneksi, schema diatur lewat env `SPRING_DATASOURCE_HIKARI_SCHEMA` (tidak ditulis di `application.yml`). Harness e2e selalu mengisinya. | — | Urutan `ORDER BY id` dan perbandingan `id > ?` harus sama (keyset poller dan resync) |
| K9 | Penyesuaian dialek di kode (lengkapnya §4.4): `LIMIT ?` → `FETCH FIRST ? ROWS ONLY`; `INSERT IGNORE` → `INSERT` biasa dengan `DuplicateKeyException` ditangkap dan diabaikan; upsert `dock_ship` (`ON DUPLICATE KEY UPDATE`) → `MERGE INTO ... USING (SELECT ... FROM dual)` dengan aturan COALESCE yang sama dan parameter bertipe; `SELECT EXISTS(...)` → `SELECT COUNT(*) ...`; backoff → `NUMTODSINTERVAL(LEAST(300, POWER(2, LEAST(retry_count, 8))), 'SECOND')`. Kunci `FOR UPDATE` tetap. | Dialek MySQL | — |
| K10 | Checkpoint awal poller memakai `last_id = ' '` (satu spasi), karena Oracle memperlakukan `''` sebagai NULL. Kolom `last_id VARCHAR2(100 CHAR) DEFAULT ' ' NOT NULL`. | `last_id = ''` | Dengan `''`, INSERT checkpoint gagal NOT NULL dan poller berhenti |
| K11 | Kontrak event (`shared-contract`) tidak berubah. Payload outbox disimpan sebagai `CLOB` dengan `CHECK (payload IS JSON)`. | Kolom `JSON` MySQL | Kompatibel dengan driver tanpa tipe JSON khusus |
| K12 | Test otomatis: satu container Oracle per modul per JVM, dibuat oleh kelas `OracleTestDatabase` di `src/test` tiap modul (cloud dan lokal). Tiap kelas test memakai schema sendiri (user baru dibuat lewat SYSTEM; bila sudah ada, `DROP USER ... CASCADE` dulu). Test yang sudah ada mempertahankan semua assertion; yang diganti hanya setup container, datasource, dan daftar skrip skema. Enam tes penerimaan Oracle ditambah (§4.5). | Satu container MariaDB/MySQL per kelas test | Oracle lambat start; isolasi tetap per kelas |
| K13 | E2E: "DB dev" = Oracle 23ai dev ASDP (schema `DEV_DB_SCHEMA`, atau `DEV_DB_USER` bila kosong). `migrate.sh dev` membuat `dock_ship` dari `docs/ddl/dock_ship-oracle.sql` bila belum ada, lalu cloud V1–V5. "DB lokal" = container `local-oracle` di compose (`gvenzl/oracle-free:23-slim-faststart`, port `127.0.0.1:${LOCAL_DB_PORT}` → 1521, `APP_USER=${LOCAL_DB_USER}`, volume bernama `local-oracle-data`). Semua SQL harness dijalankan `sqlplus` di dalam container `local-oracle` (`docker compose ... exec -T local-oracle sqlplus -S -L /nolog`); user dan password dikirim lewat stdin, tidak lewat argumen perintah. Klien `mysql` dan file `out/*.cnf` tidak dipakai lagi. Variabel `staging.env` sesuai `.e2e/staging/staging.env.example` (commit 5efacc6). | PLAN-2 K11 (`local-mysql`), klien `mysql` di Mac | Tidak perlu memasang klien Oracle di Mac |
| K14 | Baris uji e2e **dibuat baru** dengan nilai §4.6 (tabel `dock_ship` Oracle dev masih kosong). Id 23 digit: `yyyyMMddHHmmss` + 7 digit acak + `00`, dipastikan belum dipakai. AGENTS.md §1.14 tetap berlaku: hanya baris uji yang boleh di-UPDATE/DELETE. Tabel yang dibuat proyek ini tidak di-drop saat bersih-bersih. Variabel `E2E_SOURCE_BRANCH_ID`/`E2E_SOURCE_HARBOR_ID`, file `out/source-id.txt`, dan fungsi baris sumber dihapus. | PLAN-2 K7 (salinan baris pelabuhan 1011/348) | Tidak ada baris sumber di DB dev Oracle |
| K15 | Latihan (`rehearsal.sh`): "cloud" = container Oracle Free terpisah `dss-rh-cloud-oracle` (port `127.0.0.1` acak/tetap sesuai skrip), "lokal" = service `local-oracle` project compose `dss-rh`, broker Artemis. Tidak ada lagi pengambilan DDL atau data dari DB lain; `up` mengisi 5 baris sintetis pelabuhan `1011/348` (nilai §4.6 dengan branch/harbor itu) supaya ada data pelabuhan lain. Pemeriksaan tetap 14 (S1–S11, G1–G3) ditambah `PROBE-DBLOKAL` sebagai INFO. Perintah: `rehearsal.sh up [--reuse]`. | PLAN-2 K11/K12 untuk latihan (MariaDB + salinan data staging) | — |
| K16 | Harness e2e lama tanpa TIBCO (`.e2e/up.sh`, `.e2e/down.sh`, `.e2e/run-app.sh`, `.e2e/cloud-seed.sql`, `.e2e/scenarios.sql`) **dihapus**; latihan `rehearsal.sh` menggantikannya. | `.e2e/up.sh` | Berbasis MySQL dan sudah tidak dirawat |
| K17 | TASK-5 dikerjakan Gemini (Antigravity) seluruhnya. Claude (chat perencana) memverifikasi setiap checkpoint dan hasil akhir. Eksekutor tidak commit; setelah tiap checkpoint disetujui, Akbar (atau perencana atas perintah Akbar) meng-commit hasil fase itu dengan author `Akbar <akbar.tahir89@gmail.com>`, tanpa `Co-Authored-By`. | — | Keputusan Akbar 2026-12-22 |
| K18 | TASK-4 Fase B dan C dibatalkan dan diganti TASK-5 Fase C dan D. Fase A TASK-4 (mode koneksi langsung, commit 6caa109) tetap dipakai. | TASK-4 Fase B, C | Fase B/C ditulis untuk MySQL |

**Revisi CP1 (2026-12-22):** isi trigger V5 diganti `SELECT ... INTO :NEW.updated_at FROM dual`, karena PL/SQL menolak `CAST(... AS TIMESTAMP(0))`
(PLS-00103, ditemukan Gemini di CP1). Ekspresi K7 tetap sama, dijalankan lewat mesin SQL. Tes `skripCloudBisaDijalankanDuaKali` ditambah
pemeriksaan `user_objects.status = 'VALID'` dan `user_errors` kosong, karena `user_triggers.status` tetap `ENABLED` walau trigger tidak valid.

## 3. Di luar lingkup

- Memindahkan data Ferizy dari MySQL ke Oracle, dan DDL `dock_ship` produksi (milik tim migrasi/DBA). Bila DDL produksi nanti berbeda dari §4.1, perlu task baru.
- Dukungan dua database sekaligus (Oracle dan MySQL).
- Event DELETE, monitoring, metrik, konfigurasi redelivery/DLQ di EMS.
- Push dan pull request.

## 4. Kontrak & spesifikasi yang dikunci

### 4.1 DDL `dock_ship` Oracle (`docs/ddl/dock_ship-oracle.sql`, isi persis)

> **Digantikan PLAN-4 §4.1 (2026-12-23):** `branch_id`/`harbor_id` menjadi `NUMBER(10)`. Blok di bawah hanya catatan histori TASK-5.

```sql
-- DDL dock_ship untuk Oracle Database 23ai (PLAN-3 K3), dikonversi dari DDL DB dev lama (berkas dock_ship-dev.sql).
-- Format PLAN-3 K5: tiap statement diakhiri baris berisi garis miring saja. Dipakai test (spring.sql.init) dan harness (sqlplus).
CREATE TABLE IF NOT EXISTS dock_ship (
  id VARCHAR2(100 CHAR) NOT NULL,
  branch_id NUMBER(3),
  harbor_id NUMBER(3),
  route_id NUMBER(20),
  ship_id NUMBER(10),
  dock_id NUMBER(10),
  dock_price NUMBER(16,2) NOT NULL,
  ship_grt NUMBER(16,2) NOT NULL,
  bea_call NUMBER(10) DEFAULT 1 NOT NULL,
  bea_sandar NUMBER(16,2) NOT NULL,
  bea_kepil NUMBER(10) DEFAULT 0,
  gs_shift VARCHAR2(255 CHAR),
  gs_regu VARCHAR2(255 CHAR),
  gs_rekap TIMESTAMP(0),
  dock_time TIMESTAMP(0),
  created_at TIMESTAMP(0),
  pend_hewan NUMBER,
  pend_curah NUMBER,
  pend_pos NUMBER,
  updated_at TIMESTAMP(0),
  id_pkk VARCHAR2(100 CHAR),
  approved_by_operator VARCHAR2(120 CHAR),
  manifest_approved_at TIMESTAMP(0),
  manifest_document_url VARCHAR2(255 CHAR),
  approve_manifest NUMBER(1),
  tootlip NUMBER(1),
  CONSTRAINT pk_dock_ship PRIMARY KEY (id)
)
/
CREATE INDEX IF NOT EXISTS dock_ship_searching ON dock_ship (gs_rekap, gs_shift, gs_regu, branch_id, harbor_id, route_id, ship_id)
/
CREATE INDEX IF NOT EXISTS idx_dock_ship_cover ON dock_ship (created_at, branch_id, ship_id)
/
```

Aturan konversi yang dipakai: `int(3/6) unsigned zerofill` → `NUMBER(3)`/`NUMBER(20)` (format `%03d` tetap di Java);
`int` → `NUMBER(10)`; `double(16,2)` → `NUMBER(16,2)`; `double unsigned` → `NUMBER`; `varchar(n)` → `VARCHAR2(n CHAR)`;
`datetime` → `TIMESTAMP(0)`; `tinyint(1)` → `NUMBER(1)`. Komentar kolom `bea_sandar` tidak dibawa.

### 4.2 Migrasi cloud (`cloud-publisher/src/main/resources/db/migration/`, isi persis)

`V1__create_integration_outbox.sql`
```sql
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
```

`V2__create_integration_poll_checkpoint.sql`
```sql
-- Posisi terakhir poller per jalur. Baris ini juga dikunci (FOR UPDATE) agar hanya satu instance publisher yang poll pada satu waktu.
-- last_id awal berupa satu spasi karena Oracle menganggap string kosong sama dengan NULL (PLAN-3 K10).
CREATE TABLE IF NOT EXISTS integration_poll_checkpoint (
  poller_name VARCHAR2(50 CHAR) NOT NULL,
  last_updated_at TIMESTAMP(0) NOT NULL,
  last_id VARCHAR2(100 CHAR) DEFAULT ' ' NOT NULL,
  updated_at TIMESTAMP(0) NOT NULL,
  CONSTRAINT pk_integration_poll_checkpoint PRIMARY KEY (poller_name)
)
/
```

`V3__create_integration_poll_error.sql`
```sql
-- Baris dock_ship yang dilewati poller karena isinya tidak bisa dipetakan ke event (PLAN-2 K2).
CREATE TABLE IF NOT EXISTS integration_poll_error (
  id NUMBER GENERATED BY DEFAULT AS IDENTITY,
  poller_name VARCHAR2(50 CHAR) NOT NULL,
  dock_ship_id VARCHAR2(100 CHAR) NOT NULL,
  source_changed_at TIMESTAMP(0),
  error_message VARCHAR2(1000 CHAR) NOT NULL,
  created_at TIMESTAMP(0) NOT NULL,
  CONSTRAINT pk_integration_poll_error PRIMARY KEY (id)
)
/
CREATE INDEX IF NOT EXISTS idx_poll_error_dock_ship ON integration_poll_error (dock_ship_id, created_at)
/
```

`V4__add_dock_ship_updated_at_index.sql`
```sql
-- Indeks untuk query poller berdasarkan (updated_at, id) pada tabel bisnis dock_ship.
-- Di produksi, koordinasikan dengan DBA sebelum menerapkan; lewati bila indeks setara sudah ada.
CREATE INDEX IF NOT EXISTS idx_dock_ship_updated_at_id ON dock_ship (updated_at, id)
/
```

`V5__create_dock_ship_updated_at_trigger.sql`
```sql
-- Hanya untuk DB cloud (PLAN-3 K6): setiap UPDATE dock_ship mengisi updated_at dengan jam WIB supaya tertangkap poller.
-- Di produksi, minta persetujuan DBA dan pemilik aplikasi tiket sebelum menerapkan.
CREATE OR REPLACE TRIGGER trg_dock_ship_updated_at
BEFORE UPDATE ON dock_ship
FOR EACH ROW
BEGIN
  SELECT CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0)) INTO :NEW.updated_at FROM dual;
END;
/
```

### 4.3 Migrasi lokal (`local-consumer/src/main/resources/db/migration/`, isi persis)

`V1__create_integration_inbox.sql`
```sql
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
```

`V2__create_integration_sync_state.sql`
```sql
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
```

### 4.4 Peta dialek per kelas

| Kelas | MySQL sekarang | Oracle |
|---|---|---|
| `DockShipChangePoller` | `DATE_SUB(NOW(), INTERVAL ? SECOND)`, `LIMIT ?`, `INSERT IGNORE` checkpoint dengan `''`, `NOW()` | `<sekarang K7> - NUMTODSINTERVAL(?, 'SECOND')`, `FETCH FIRST ? ROWS ONLY`, `INSERT` dengan `last_id=' '` lalu `DuplicateKeyException` diabaikan, `<sekarang K7>` |
| `OutboxPublisher` | `NOW()`, `LIMIT 100`, `DATE_ADD(NOW(), INTERVAL LEAST(300,POW(2,LEAST(retry_count,8))) SECOND)`, `DATE_SUB` | `<sekarang K7>`, `FETCH FIRST 100 ROWS ONLY`, `<sekarang K7> + NUMTODSINTERVAL(LEAST(300, POWER(2, LEAST(retry_count, 8))), 'SECOND')`, `- NUMTODSINTERVAL(?, 'SECOND')` |
| `DockShipOutboxService` | `NOW()` | `<sekarang K7>` |
| `DockShipResyncService` | `LIMIT ?` | `FETCH FIRST ? ROWS ONLY` |
| `RejectedEventHandler` | `INSERT IGNORE ... NOW()` | `INSERT ... <sekarang K7>`, `DuplicateKeyException` diabaikan |
| `DockShipSynchronizer` | `INSERT ... ON DUPLICATE KEY UPDATE` (dock_ship dan sync_state), `SELECT EXISTS`, `NOW()` | `MERGE INTO dock_ship t USING (SELECT ? AS id, ... FROM dual) s ON (t.id = s.id) WHEN MATCHED THEN UPDATE SET ... (kolom manifest: COALESCE(s.x, t.x)) WHEN NOT MATCHED THEN INSERT ...`; parameter diikat dengan tipe eksplisit (`SqlParameterValue` atau `argTypes`) supaya NULL valid; sync_state: `INSERT` + `DuplicateKeyException` diabaikan, lalu `SELECT ... FOR UPDATE`; `SELECT COUNT(*) FROM integration_inbox WHERE event_id=?`; `<sekarang K7>` |
| `DockShipRowMapper` | komentar tentang MySQL Connector/J | komentar diganti (Oracle mengembalikan `NUMBER` sebagai `BigDecimal`); logika konversi tetap |

### 4.5 Tes penerimaan Oracle (ditulis di Fase A, dikunci setelah CP1)

Semua di paket `acceptance`, memakai `OracleTestDatabase` (K12) dengan schema sendiri dan `spring.sql.init.separator=/`.

| Kelas (modul) | Test | Yang dibuktikan |
|---|---|---|
| `OracleUpdatedAtTriggerAcceptanceTest` (cloud) | `updateTanpaUpdatedAtMengisiJamWibDanTertangkapPoller` | Baris dengan `updated_at` 2020-01-01 di-UPDATE tanpa menyentuh `updated_at` → `updated_at` berada dalam ±5 detik dari `LocalDateTime.now(ZoneId.of("Asia/Jakarta"))`; setelah `pollOnce()` (lag 0) ada 1 baris outbox untuk id itu |
| `OracleUpdatedAtTriggerAcceptanceTest` (cloud) | `updateDenganUpdatedAtLamaTetapDitimpaTrigger` | `UPDATE ... SET updated_at = TIMESTAMP '2020-01-01 00:00:00'` → nilai tersimpan tetap ±5 detik dari jam WIB sekarang |
| `OracleKeysetOrderAcceptanceTest` (cloud) | `checkpointAwalMembacaSemuaIdTermasukHurufDanAngka` | `pollOnce()` pertama tidak error (checkpoint `' '`); lalu (setelah ≥1,1 detik) 5 baris dengan `updated_at` sama dan id `20261121143816014916800`, `20261121193521086947200`, `DUMMY-ADMIN-MIX-20261110`, `DUMMY-MANIFEST-PED-20261110`, `abc-lower-1`; dengan batch 2 dan lag 0, `pollOnce()` diulang sampai 0 (maks. 10 kali) → 5 `aggregate_id` berbeda di outbox; `NLS_SORT` dan `NLS_COMP` sesi dari DataSource aplikasi = `BINARY` |
| `OracleMigrationIdempotencyAcceptanceTest` (cloud) | `skripCloudBisaDijalankanDuaKali` | `test-dock-ship-schema.sql` + V1–V5 dijalankan dua kali (ScriptUtils, separator `/`) tanpa error; `user_tables` memuat `DOCK_SHIP`, `INTEGRATION_OUTBOX`, `INTEGRATION_POLL_CHECKPOINT`, `INTEGRATION_POLL_ERROR`; trigger `TRG_DOCK_SHIP_UPDATED_AT` berstatus `ENABLED` di `user_triggers` **dan** `VALID` di `user_objects`, serta `user_errors` untuk trigger itu kosong; indeks `IDX_DOCK_SHIP_UPDATED_AT_ID` ada |
| `LocalOracleUpsertAcceptanceTest` (lokal) | `upsertDuaKaliMempertahankanKolomManifestDanTanpaTrigger` | Event E1 (`approve_manifest=true`, `id_pkk='PKK-1'`) lalu E2 yang lebih baru (`approve_manifest` dan `id_pkk` null, `gs_regu='B'`) lewat `DockShipSynchronizer.synchronize` → `gs_regu='B'`, `approve_manifest=1`, `id_pkk='PKK-1'`, `updated_at` sama persis dengan nilai E2; `user_triggers` untuk `DOCK_SHIP` = 0 |
| `LocalOracleMigrationIdempotencyAcceptanceTest` (lokal) | `skripLokalBisaDijalankanDuaKali` | `test-dock-ship-schema.sql` + V1–V2 lokal dua kali tanpa error; `user_tables` memuat `DOCK_SHIP`, `INTEGRATION_INBOX`, `INTEGRATION_SYNC_STATE`; `user_triggers` = 0 |

Jumlah setelah PLAN-3: tes penerimaan 22 + 6 = **28**; seluruh test minimal **107** (101 + 6).

### 4.6 Nilai baris uji e2e dan seed latihan

`branch_id`/`harbor_id` = pelabuhan uji (`E2E_BRANCH_ID`/`E2E_HARBOR_ID`), atau `1011`/`348` untuk 5 baris seed latihan;
`route_id` 1, `ship_id` 1, `dock_id` 1, `dock_price` 1500000.00, `ship_grt` 1200.00, `bea_call` 1, `bea_sandar` 1800000.00,
`bea_kepil` 0, `gs_shift` `'1'`, `gs_regu` `'A'`, `gs_rekap` tanggal hari ini (jam 00:00:00), `dock_time` dan `created_at` = sekarang (K7),
`pend_hewan`/`pend_curah`/`pend_pos` NULL, `updated_at` NULL saat INSERT, `id_pkk`/`approved_by_operator`/`manifest_approved_at`/
`manifest_document_url` NULL, `approve_manifest` 0, `tootlip` 0. Checksum baris untuk membandingkan DB dev dan DB lokal:
`RAWTOHEX(STANDARD_HASH(<26 kolom digabung '|' dengan TO_CHAR; timestamp 'YYYY-MM-DD HH24:MI:SS'; NULL → '~'>, 'MD5'))`.

## 5. Pembagian task

| Task | Jenis | Eksekutor | Bergantung pada | Gerbang utama |
|---|---|---|---|---|
| TASK-5 Fase A | Test Oracle + DDL + migrasi (spesifikasi) | Gemini | commit plan ini | 6 tes penerimaan Oracle ada; DDL/migrasi sama persis dengan §4; CP1 |
| TASK-5 Fase B | SQL kode ke dialek Oracle, driver | Gemini | A disetujui + di-commit | suite penuh hijau, 28 tes penerimaan, tanpa dialek MySQL; CP2 |
| TASK-5 Fase C | Harness sqlplus, compose `local-oracle`, docs, latihan penuh | Gemini | B di-commit | latihan 14/14, compose valid, preflight Oracle dev `GAGAL=0`; CP3 |
| TASK-5 Fase D | E2E Oracle dev + EMS staging | Gemini | C di-commit, VPN | 14/14 di lingkungan nyata, sisa data uji 0; CP4–CP6 |
| Verifikasi | Review tiap CP dan akhir | Claude (chat perencana) | tiap fase | gate ulang oleh Akbar + review diff |

## 6. Risiko & titik rawan

- **DDL produksi.** `dock_ship` §4.1 adalah rancangan proyek ini. Bila tim migrasi membuat `dock_ship` produksi dengan tipe lain (mis. `DATE` alih-alih `TIMESTAMP`, atau tanpa trigger), poller dan mapper perlu dicek ulang.
- **Trigger di produksi** butuh persetujuan DBA dan pemilik aplikasi tiket. Tanpa trigger, perubahan yang tidak mengisi `updated_at` tidak tersinkron.
- **Image Oracle di Apple Silicon.** `gvenzl/oracle-free:23-slim-faststart` multi-arsitektur; bila gagal di arm64, BLOCKED (jangan ganti image diam-diam).
- **Memori Docker.** Latihan menyalakan dua container Oracle Free; Docker Desktop perlu memori ≥ 6 GiB.
- **Waktu test** naik karena Oracle; satu container per modul (K12) membatasinya.
- **Hak akun Oracle dev**: perlu `CREATE TABLE`, `CREATE TRIGGER`, `CREATE SEQUENCE` (kolom identity) di schema target. Tanpa itu, Fase D BLOCKED.
- **Nilai seed §4.6** (`gs_shift`, `gs_regu`, harga) adalah perkiraan yang realistis, bukan data nyata; Akbar boleh mengoreksi sebelum Fase D.
