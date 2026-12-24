# TASK-5: Pindah ke Oracle 23ai — test, kode, harness, dan e2e

Plan induk: PLAN-3 · Jenis: kode + data + harness + dokumen · Eksekutor: Gemini (Antigravity) · Verifikator: Claude (chat perencana)

## 0. Keputusan (mengalahkan teks lain di task ini)

Semua keputusan PLAN-3 K1–K18 berlaku. Ringkasnya:
- K1/K2: hanya Oracle Database 23ai; `ojdbc11` (runtime, versi BOM) menggantikan `mysql-connector-j`; test memakai `org.testcontainers:oracle-free` dengan image `gvenzl/oracle-free:23-slim-faststart`. Semua jejak MySQL/MariaDB dihapus.
- K3/K4: DDL `dock_ship` dan migrasi Oracle **disalin persis** dari PLAN-3 §4.1–§4.3. File migrasi MySQL dihapus. `docs/ddl/dock_ship-dev.sql` tidak disentuh.
- K5: format SQL: tiap statement diakhiri baris `/`; tanpa `/` lain di luar string; tanpa `/* */`; tanpa baris kosong di dalam statement. Test: `spring.sql.init.separator=/`.
- K6: trigger `updated_at` hanya di cloud (V5), tidak ada trigger di lokal.
- K7: "sekarang" = `CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0))`; `SYSDATE`/`LOCALTIMESTAMP`/`CURRENT_TIMESTAMP`/`CURRENT_DATE` dilarang.
- K8: `connection-init-sql: ALTER SESSION SET NLS_SORT=BINARY NLS_COMP=BINARY`; schema lain lewat env `SPRING_DATASOURCE_HIKARI_SCHEMA`.
- K9/K10: peta dialek PLAN-3 §4.4; checkpoint awal `last_id = ' '`.
- K11: kontrak event tetap; payload outbox `CLOB` + `IS JSON`.
- K12: `OracleTestDatabase` per modul, schema per kelas test; assertion test lama tidak berubah; 6 tes penerimaan baru §4.5.
- K13–K16: harness e2e memakai `sqlplus` di container `local-oracle`; baris uji dibuat baru (§4.6); latihan dengan container `dss-rh-cloud-oracle` + `local-oracle` project `dss-rh` + Artemis; harness lama `.e2e/up.sh` dkk. dihapus.
- K17: eksekutor tidak commit. Setiap checkpoint disetujui Akbar setelah diverifikasi Claude, lalu di-commit Akbar sebelum fase berikutnya.
- Istilah dipakai: `local-oracle`, `dss-rh-cloud-oracle`, `OracleTestDatabase`, "DB dev" (Oracle dev ASDP), "DB lokal" (container `local-oracle`).
  **Tidak boleh dipakai:** `local-mysql`, `mysql`, `mariadb`, `mysql-connector-j`, `LIMIT`, `INSERT IGNORE`, `ON DUPLICATE KEY`, `NOW()`,
  `DEV_DB_NAME`, `LOCAL_DB_NAME`, `E2E_SOURCE_BRANCH_ID`, `E2E_SOURCE_HARBOR_ID`, `source-id.txt`, `out/*.cnf`.

## 1. Kondisi awal (diukur, bukan diasumsikan)

- Branch dasar: `feature/p0-production-readiness` @ commit yang memuat `tasks/PLAN-3.md`, `tasks/TASK-5.md`, `tools/plan_sql_check.py`
  (lihat `git log -1 -- tasks/TASK-5.md`). Commit sebelumnya: `5efacc6` (DDL MySQL dev + `staging.env.example` Oracle), `6caa109` (mode koneksi langsung).
- Baseline yang diharapkan dari `python3 tools/gate.py tasks/TASK-5.md --baseline`:
  - `suite-penuh`: LULUS (masih MySQL/MariaDB); `test-jumlah`: 101; `penerimaan-jumlah`: 22; gagal/error: 0.
  - `plan-sql`: `BEDA=8`; `ddl-terkunci`: GAGAL (file belum ada); `migrasi-nama`: 0; `tanpa-mysql`: > 0; `ojdbc-ada`: 0.
  - Gate Fase C dan D: GAGAL (file/hasil belum ada). `rahasia`: 0.
- `.e2e/staging/staging.env` sudah memakai variabel Oracle (isinya diisi Akbar). Tanpa isinya, Fase A dan B tetap bisa dikerjakan.
- `docs/superpowers/` adalah file lama di luar task; jangan disentuh.
- Bila baseline berbeda → BERHENTI, laporkan.

## 2. Tujuan & di luar lingkup

- Tujuan: seluruh test lulus di Oracle Free 23ai; latihan lokal 14/14; e2e Oracle dev + EMS staging 14/14 dengan data uji bersih kembali.
- Di luar lingkup: PLAN-3 §3. Tidak mengubah `shared-contract`, `JmsConfig`, atau mode koneksi EMS (sudah selesai di TASK-4 Fase A).

## 3. Alat wajib & larangan substitusi

| Keperluan | Wajib pakai | Bila tidak tersedia |
|---|---|---|
| Build dan test | `mvn -B clean verify` dengan Java 17 (`export JAVA_HOME="$(brew --prefix openjdk@17)"; export PATH="$JAVA_HOME/bin:$PATH"`) dan Docker aktif | BLOCKED |
| DB test dan DB lokal | image `gvenzl/oracle-free:23-slim-faststart` | BLOCKED; jangan ganti image atau versi Oracle |
| SQL harness | `sqlplus` di dalam container `local-oracle` | BLOCKED; jangan memasang klien Oracle di Mac atau memakai JDBC/skrip Java sebagai pengganti |
| Broker e2e | TIBCO EMS staging (mode langsung), JAR di `EMS_LIB_DIR` | BLOCKED (Fase D) |
| Skill eksekusi | superpowers:test-driven-development, superpowers:systematic-debugging, superpowers:verification-before-completion | Lanjut tanpa skill, sebut di laporan; gate tetap berlaku |
| Dokumen untuk manusia (docs, laporan e2e) | skill `humanizer` sebagai langkah terakhir, hanya untuk paragraf yang ditulis di task ini | BLOCKED untuk langkah itu |

## 4. Langkah

### Fase A — test, DDL, dan migrasi Oracle (MERAH)

A1. POM: di `cloud-publisher/pom.xml` dan `local-consumer/pom.xml`, ganti `com.mysql:mysql-connector-j` dengan `com.oracle.database.jdbc:ojdbc11`
    (scope `runtime`, tanpa `<version>`), ganti `org.testcontainers:mysql` (dan `mariadb` bila ada) dengan `org.testcontainers:oracle-free` (scope `test`).
    Perbarui komentar POM yang menyebut MySQL.
A2. Buat `docs/ddl/dock_ship-oracle.sql` dan ketujuh file migrasi **persis** sesuai PLAN-3 §4.1–§4.3; hapus file migrasi MySQL yang lama
    (`V2__add_outbox_processing_started_at.sql`, `V3__create_integration_poll_checkpoint.sql`, `V5__create_integration_poll_error.sql` cloud;
    `V2__add_sync_state_and_inbox_error.sql` lokal; file dengan nama sama ditimpa). Salin `docs/ddl/dock_ship-oracle.sql` byte-per-byte ke
    `src/test/resources/test-dock-ship-schema.sql` di kedua modul. Cek: `python3 tools/plan_sql_check.py tasks/PLAN-3.md` → `BEDA=0`.
A3. Buat `OracleTestDatabase` di `cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/OracleTestDatabase.java` dan
    `local-consumer/src/test/java/com/asdp/ferizy/dockshipsync/local/OracleTestDatabase.java`:
    - container `static` tunggal (`org.testcontainers.oracle.OracleContainer`, image `gvenzl/oracle-free:23-slim-faststart`, env `TZ=Asia/Jakarta`), start sekali per JVM;
    - `static Schema schema(String nama)`: lewat koneksi SYSTEM, `DROP USER <nama> CASCADE` bila ada, lalu
      `CREATE USER <nama> IDENTIFIED BY "<password acak>" QUOTA UNLIMITED ON USERS` dan
      `GRANT CREATE SESSION, CREATE TABLE, CREATE TRIGGER, CREATE SEQUENCE TO <nama>`; kembalikan record `Schema(url, user, password)`;
    - `static void register(DynamicPropertyRegistry r, Schema s, String scripts)`: mengisi `spring.datasource.url/username/password`,
      `spring.sql.init.mode=always`, `spring.sql.init.separator=/`, `spring.sql.init.schema-locations=<scripts>`.
A4. Ubah setiap test yang memakai `MySQLContainer` agar memakai `OracleTestDatabase` (nama schema unik per kelas, mis. `T_CREATED_ROW`)
    dan daftar skrip baru (`test-dock-ship-schema.sql` + migrasi Oracle sesuai modul). Hapus `@Container`/`@Testcontainers` hanya untuk DB;
    container Artemis tetap. SQL yang ditulis langsung di dalam test (INSERT data uji, query pemeriksaan) diganti ke dialek Oracle
    (§4.4, K7) dengan arti yang sama. **Assertion dan nilai yang diharapkan tidak boleh berubah.** Bila sebuah assertion bergantung pada
    perilaku khas MySQL (mis. `TINYINT(1)` sebagai Boolean di `DockShipRowMapperTest` unit), biarkan test unit itu apa adanya.
A5. Tulis 6 tes penerimaan PLAN-3 §4.5, persis nama kelas, nama metode, dan isi pemeriksaannya. Properti poller untuk test: `sync.poller.lag-seconds=0`,
    `sync.scheduling.enabled=false`; batch 2 untuk `OracleKeysetOrderAcceptanceTest`.
A6. `mvn -B clean verify -fae` lalu catat hasil surefire per modul.

⏸ **CP1**: tunjukkan:
- `python3 tools/plan_sql_check.py tasks/PLAN-3.md` (`BEDA=0`) dan `python3 tools/gate.py tasks/TASK-5.md --only ddl-terkunci,format-sql,migrasi-nama,migrasi-jumlah,plan-sql`;
- `git diff --stat`, dan `git diff` untuk satu test lama yang diubah (bukti hanya setup dan dialek SQL yang berubah);
- jumlah test, gagal, error per modul, dan **sebab gagal** tiap tes penerimaan Oracle (harus karena SQL kode masih dialek MySQL, bukan error setup container atau kompilasi).
Tunggu persetujuan. Setelah disetujui, Akbar meng-commit Fase A.

### Fase B — SQL kode ke dialek Oracle (HIJAU)

B1. Ubah SQL di `DockShipChangePoller`, `OutboxPublisher`, `DockShipOutboxService`, `DockShipResyncService`, `RejectedEventHandler`,
    `DockShipSynchronizer` sesuai PLAN-3 §4.4 dan K7, K9, K10. Perbarui komentar `DockShipRowMapper` (logika tetap).
B2. Kedua `application.yml`: tambahkan di bawah `spring.datasource`:
    `hikari:` → `connection-init-sql: ALTER SESSION SET NLS_SORT=BINARY NLS_COMP=BINARY` (persis teks ini, satu baris).
B3. Tidak ada file Fase A yang berubah (migrasi, DDL, `src/test/resources`, semua `*AcceptanceTest.java`). Test lain boleh diubah hanya bila
    ternyata masih memuat SQL MySQL yang terlewat di A4 (catat di Deviasi).
B4. `mvn -B clean verify` → hijau.

⏸ **CP2**: tunjukkan `python3 tools/gate.py tasks/TASK-5.md --only suite-penuh,test-jumlah,penerimaan-jumlah,penerimaan-error,penerimaan-merah,semua-test-gagal,semua-test-error,tanpa-dialek-mysql,tanpa-waktu-sesi,nls-binary,ojdbc-ada,terkunci-sejak-cp1`
dan `git diff` keenam kelas. Tunggu persetujuan; Akbar meng-commit Fase B.

### Fase C — harness Oracle, docs, latihan penuh

C1. `docker-compose.e2e.yml`: ganti service `local-mysql` dengan `local-oracle` (K13): image `gvenzl/oracle-free:23-slim-faststart`, env `TZ=Asia/Jakarta`,
    `ORACLE_PASSWORD: ${LOCAL_DB_ADMIN_PASSWORD}`, `APP_USER: ${LOCAL_DB_USER}`, `APP_USER_PASSWORD: ${LOCAL_DB_PASSWORD}`, port `127.0.0.1:${LOCAL_DB_PORT}:1521`,
    volume `local-oracle-data:/opt/oracle/oradata`, healthcheck `["CMD", "healthcheck.sh"]` (interval 10s, timeout 5s, retries 60, start_period 30s).
    `cloud-publisher`: `SPRING_DATASOURCE_URL: ${DSS_DEV_DB_URL}`, `SPRING_DATASOURCE_HIKARI_SCHEMA: ${DSS_DEV_DB_SCHEMA}`.
    `local-consumer`: `SPRING_DATASOURCE_URL: jdbc:oracle:thin:@//local-oracle:1521/${LOCAL_DB_SERVICE}`, `SPRING_DATASOURCE_HIKARI_SCHEMA: ${LOCAL_DB_USER}`,
    `depends_on` `local-oracle` healthy. Kedua aplikasi: `JMS_CONNECTION_FACTORY_CLASS: ${JMS_CONNECTION_FACTORY_CLASS}` dan `JMS_SERVER_URL: ${DSS_JMS_SERVER_URL}`
    (variabel JNDI tetap). `compose-check.env`: nilai palsu untuk semua variabel baru.
C2. `lib.sh`: ganti lapisan `mysql` dengan `sqlplus` (K13). Fungsi `sql_db`, `sql_in`, `sql_dev`, `sql_local` tetap ada dengan arti yang sama.
    Setiap pemanggilan: `docker compose -p <project> -f .e2e/staging/docker-compose.e2e.yml exec -T local-oracle sqlplus -S -L /nolog`, lalu lewat stdin:
    `SET DEFINE OFF SQLBLANKLINES ON FEEDBACK OFF HEADING OFF PAGESIZE 0 LINESIZE 32767 TRIMSPOOL ON TRIMOUT ON VERIFY OFF ECHO OFF`,
    `SET MARKUP CSV ON DELIMITER '|' QUOTE OFF`, `WHENEVER SQLERROR EXIT FAILURE`, `CONNECT "<user>"/"<password>"@//<host>:<port>/<service>`,
    `ALTER SESSION SET NLS_SORT=BINARY NLS_COMP=BINARY CURRENT_SCHEMA=<schema>;`, SQL, `EXIT`. DB dev dicapai dengan `DEV_DB_HOST` (lewat `docker_host` bila
    `127.0.0.1`); DB lokal dengan `localhost:1521/${LOCAL_DB_SERVICE}` dari dalam container. Password tidak boleh muncul di argumen perintah, log, atau `out/`.
    `write_cnf`/`write_cnfs` dan file `out/*.cnf` dihapus. Pemisah kolom output `|` (sesuaikan semua parser).
C3. `apps.sh`: `up-db` menyalakan dan menunggu `local-oracle` healthy; mengekspor `DSS_DEV_DB_URL=jdbc:oracle:thin:@//<host>:<port>/<service>`,
    `DSS_DEV_DB_SCHEMA` (= `DEV_DB_SCHEMA`, atau `DEV_DB_USER` bila kosong, huruf besar), `DSS_JMS_SERVER_URL`. `status` tetap mencetak angka di baris terakhir.
C4. `preflight.sh` (P1–P12, baris terakhir `PREFLIGHT_GAGAL=<n>`, ditulis juga ke `out/preflight.txt`):
    P1 java 17, mvn, docker; P2 variabel wajib `staging.env.example` (mode EMS langsung atau JNDI lengkap); P3 JAR memuat kelas `JMS_CONNECTION_FACTORY_CLASS`;
    P4 koneksi DB dev (versi dari `product_component_version`, mayor harus 23) dan DB lokal; P5 bila `dock_ship` dev ada: 26 kolom kontrak ada (bandingkan dengan
    `docs/ddl/dock_ship-oracle.sql`), DDL disimpan ke `out/ddl-dev-oracle.sql` lewat `DBMS_METADATA.GET_DDL`; bila belum ada: INFO "akan dibuat migrate.sh dev";
    P6 hak akun dev: `session_privs` memuat `CREATE TABLE`, `CREATE TRIGGER`, `CREATE SEQUENCE` bila schema = user, atau semua objek PLAN-3 sudah ada, selain itu GAGAL;
    pola id (`out/id-pattern.txt`: `ANGKA` bila tabel kosong atau ≥ 90% id `^[0-9]{23}$`); P7 aktivitas 1 jam/24 jam (INFO); P8 `BELUM=<n>` objek dev; P9 objek lokal;
    P10 EMS terjangkau (host:port dari `JMS_SERVER_URL`); P11 Docker Compose + memori Docker (`docker info`) ≥ 4 GiB; P12 dari container `local-oracle`: DB dev dan EMS terjangkau.
    Tidak ada lagi baris sumber, `source-id.txt`, atau penulisan ke `docs/ddl`.
C5. `migrate.sh`: `--verify dev|local` mencetak `ADA`/`BELUM` per objek (dev: `DOCK_SHIP`, tiga tabel integration, indeks `IDX_DOCK_SHIP_UPDATED_AT_ID`,
    trigger `TRG_DOCK_SHIP_UPDATED_AT`; lokal: `DOCK_SHIP`, `INTEGRATION_INBOX`, `INTEGRATION_SYNC_STATE`), baris terakhir `BELUM=<n>`.
    `dev`: cetak lalu jalankan `docs/ddl/dock_ship-oracle.sql` dan cloud V1–V5 dengan sqlplus (`@` tidak dipakai; isi file dikirim lewat stdin). `local`: DDL + lokal V1–V2.
    Opsi `--with-v4` dihapus.
C6. `scenario.sh`, `check.sh`, `cleanup.sh`: port ke Oracle dengan arti skenario yang sama (S1–S11, PROBE-DBLOKAL; 14 pemeriksaan S1–S11, G1–G3).
    Baris uji dibuat baru dengan nilai PLAN-3 §4.6 dan id 23 digit; checksum §4.6. `cleanup.sh` hanya menghapus id di `out/test-ids.txt` dari `dock_ship`,
    `integration_outbox`, `integration_poll_error` (dev) dan `dock_ship`, `integration_inbox`, `integration_sync_state` (lokal); tabel tidak di-drop.
    Probe menghentikan `local-oracle` (bukan `local-mysql`).
C7. `rehearsal.sh` (K15): `up [--reuse]` menyalakan `dss-rh-cloud-oracle` (`gvenzl/oracle-free:23-slim-faststart`, `TZ=Asia/Jakarta`, user aplikasi `RH_CLOUD`,
    port `127.0.0.1`), Artemis, dan `local-oracle` project `dss-rh`; menolak jalan bila memori Docker < 6 GiB; mengisi 5 baris seed pelabuhan `1011/348` (§4.6) di cloud.
    `rehearsal.env` memakai mode langsung Artemis: `JMS_CONNECTION_FACTORY_CLASS=org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory`,
    `JMS_SERVER_URL=tcp://127.0.0.1:<port Artemis>`. `down` menghapus semua container `dss-rh*` dan volumenya.
C8. Hapus `.e2e/up.sh`, `.e2e/down.sh`, `.e2e/run-app.sh`, `.e2e/cloud-seed.sql`, `.e2e/scenarios.sql` (K16).
C9. Docs: `README.md`, `docs/SETUP.md`, `docs/DEPLOYMENT.md`, `docs/TESTING.md`, `docs/MANUAL-TEST.md`, `.env.example`: ganti semua bagian MySQL/MariaDB dengan Oracle
    (format `jdbc:oracle:thin:@//host:port/service`, `SPRING_DATASOURCE_HIKARI_SCHEMA`, init NLS, trigger hanya di cloud dan perlu persetujuan DBA di produksi,
    urutan menjalankan migrasi dengan sqlplus, latihan `rehearsal.sh` menggantikan `.e2e/up.sh`). Humanizer hanya untuk paragraf baru.
C10. Latihan penuh, perintah persis:
```
bash .e2e/staging/rehearsal.sh up
bash .e2e/staging/rehearsal.sh run apps.sh up-db
bash .e2e/staging/rehearsal.sh run preflight.sh
bash .e2e/staging/rehearsal.sh run migrate.sh dev
bash .e2e/staging/rehearsal.sh run migrate.sh local
bash .e2e/staging/rehearsal.sh run apps.sh build
bash .e2e/staging/rehearsal.sh run apps.sh start consumer
bash .e2e/staging/rehearsal.sh run apps.sh start publisher
bash .e2e/staging/rehearsal.sh run scenario.sh all
bash .e2e/staging/rehearsal.sh run check.sh | tee .e2e/staging/out/rehearsal/check-latihan.txt
bash .e2e/staging/rehearsal.sh run apps.sh logs
bash .e2e/staging/rehearsal.sh run apps.sh stop all
bash .e2e/staging/rehearsal.sh down
```
     Skenario gagal → systematic-debugging; penyebab di harness → perbaiki dan ulangi; penyebab di kode aplikasi → BERHENTI dan laporkan (jangan ubah kode Fase B tanpa izin).
C11. Dengan `staging.env` asli dan VPN tersambung: `bash .e2e/staging/apps.sh up-db && bash .e2e/staging/preflight.sh | tee .e2e/staging/out/preflight-c.txt`
     → `PREFLIGHT_GAGAL=0`. Bila P6 GAGAL (hak akun), status Fase D akan BLOCKED; tetap lanjut ke CP3 dan laporkan.

⏸ **CP3**: tunjukkan `check-latihan.txt` (14 LULUS, `GAGAL=0`, baris `PROBE-DBLOKAL`), baris `Koneksi JMS mode langsung` dari log latihan,
`preflight-c.txt` utuh, dan `python3 tools/gate.py tasks/TASK-5.md --only compose-valid,compose-var-lengkap,compose-oracle,compose-mode-langsung,harness-sqlplus,tanpa-mysql,e2e-lama-terhapus,docs-oracle,slop-setup,latihan-hasil,latihan-lengkap,latihan-mode-langsung,container-latihan-tersisa,preflight-c,rahasia,terkunci-sejak-cp1`.
Tunggu persetujuan; Akbar meng-commit Fase C.

### Fase D — e2e Oracle dev + EMS staging

D1. `bash .e2e/staging/apps.sh up-db && bash .e2e/staging/preflight.sh | tee .e2e/staging/out/preflight-d.txt` → `PREFLIGHT_GAGAL=0`. Bila tidak, BERHENTI.
D2. `bash .e2e/staging/migrate.sh --verify dev`.

⏸ **CP4 (sebelum membuat objek di DB dev bersama)**: tunjukkan output `--verify dev` dan daftar statement yang akan dijalankan `migrate.sh dev`
(nama objek saja). Tunggu persetujuan, lalu `bash .e2e/staging/migrate.sh dev` dan `bash .e2e/staging/migrate.sh --verify dev` (`BELUM=0`).

D3. `bash .e2e/staging/migrate.sh local`, lalu `bash .e2e/staging/migrate.sh --verify local | tee .e2e/staging/out/migrasi-lokal.txt` (`BELUM=0`).
D4. `apps.sh build`, `apps.sh start consumer`, `apps.sh start publisher`. Periksa 60 detik pertama `apps.sh logs`: `Koneksi JMS mode langsung` di kedua log,
    tidak ada exception koneksi DB/EMS.
D5. `scenario.sh S1`, lalu `check.sh S1`.

⏸ **CP5**: tunjukkan output `check.sh S1`, baris outbox dan inbox id uji, dan kedua checksum. Tunggu persetujuan.

D6. `scenario.sh S2` … `S11` berurutan, lalu `scenario.sh PROBE-DBLOKAL`; `check.sh <ID>` setelah tiap skenario. Gagal → systematic-debugging; penyebab di harness →
    perbaiki skrip yang diizinkan, catat di Deviasi, ulangi; penyebab di aplikasi/lingkungan → BERHENTI.
D7. `bash .e2e/staging/check.sh --save` → `out/check-final.txt`, `GAGAL=0`.
D8. Tulis `docs/e2e/HASIL-E2E-DEV-STAGING.md` (ganti isi lama bila ada): ringkasan 3–5 kalimat (tanggal, commit HEAD, pelabuhan uji, hasil); diagram mermaid
    DB dev Oracle → poller → outbox → cloud-publisher → EMS staging → local-consumer → `local-oracle`; lingkungan (versi Oracle dev dan container, image,
    nama JAR EMS, queue uji, mode koneksi langsung) **tanpa** host, IP, service name, user, atau password; tabel hasil (tempel baris `check-final.txt` apa adanya,
    `PROBE-DBLOKAL` + 1–2 kalimat artinya); temuan (objek yang dibuat di DB dev, isi `integration_poll_error`, outbox `FAILED`, deviasi harness);
    tindak lanjut maks. 5 butir (mis. DDL produksi dari tim migrasi, persetujuan trigger oleh DBA, `maxRedelivery` EMS). Humanizer terakhir; angka dan tempelan tidak berubah.
D9. `bash .e2e/staging/apps.sh stop all` (`local-oracle` tetap hidup).

⏸ **CP6 (sebelum bersih-bersih)**: tunjukkan `out/test-ids.txt`, `cleanup.sh --verify`, dan bagian INFO `check-final.txt`. Tunggu persetujuan, lalu
`bash .e2e/staging/cleanup.sh --yes`, `bash .e2e/staging/cleanup.sh --verify` (`SISA=0`), `bash .e2e/staging/apps.sh down`.

D10. Gate penuh `python3 tools/gate.py tasks/TASK-5.md`. Laporan sesuai AGENTS.md §2.

## 5. Contoh

- ✅ Benar (A4): di `CreatedRowPollerAcceptanceTest`, blok `MySQLContainer` + `DynamicPropertySource` diganti
  `OracleTestDatabase.register(r, OracleTestDatabase.schema("T_CREATED_ROW"), "<daftar skrip Oracle>")`; INSERT uji `NOW()` diganti ekspresi K7;
  semua `assertThat(...)` sama persis.
- ❌ Salah (A4): menghapus test yang gagal di Oracle, mengganti nilai yang diharapkan agar cocok, atau menambah `@Disabled`.
- ✅ Benar (B1): `"... ORDER BY updated_at, id FETCH FIRST ? ROWS ONLY"` dan checkpoint awal `INSERT ... VALUES(?, <sekarang K7> - NUMTODSINTERVAL(?, 'SECOND'), ' ', <sekarang K7>)`
  di dalam `try { ... } catch (DuplicateKeyException ignored) { }` dengan komentar alasannya.
- ❌ Salah (B1): memakai `SYSDATE` atau `LOCALTIMESTAMP`, menyimpan `''` sebagai `last_id`, atau membungkus `MERGE` dengan `catch (Exception e)`.
- ✅ Benar (C2): password dikirim ke sqlplus lewat stdin (`printf '%s\n' ... | docker compose ... exec -T local-oracle sqlplus -S -L /nolog`).
- ❌ Salah (C2): `sqlplus user/password@...` sebagai argumen perintah, atau `docker compose exec -e ORA_PWD=...`.

## 6. Scope
```scope
base: feature/p0-production-readiness
allow:
  - cloud-publisher/pom.xml
  - local-consumer/pom.xml
  - cloud-publisher/src/**
  - local-consumer/src/**
  - docs/ddl/dock_ship-oracle.sql
  - .e2e/up.sh
  - .e2e/down.sh
  - .e2e/run-app.sh
  - .e2e/cloud-seed.sql
  - .e2e/scenarios.sql
  - .e2e/staging/lib.sh
  - .e2e/staging/apps.sh
  - .e2e/staging/preflight.sh
  - .e2e/staging/migrate.sh
  - .e2e/staging/scenario.sh
  - .e2e/staging/check.sh
  - .e2e/staging/cleanup.sh
  - .e2e/staging/rehearsal.sh
  - .e2e/staging/docker-compose.e2e.yml
  - .e2e/staging/compose-check.env
  - README.md
  - docs/SETUP.md
  - docs/DEPLOYMENT.md
  - docs/TESTING.md
  - docs/MANUAL-TEST.md
  - .env.example
  - docs/e2e/HASIL-E2E-DEV-STAGING.md
protect:
  - shared-contract/**
  - cloud-publisher/src/main/java/com/asdp/ferizy/dockshipsync/cloud/config/JmsConfig.java
  - local-consumer/src/main/java/com/asdp/ferizy/dockshipsync/local/JmsConfig.java
  - .e2e/staging/no-secrets.sh
  - .e2e/staging/staging.env.example
  - docs/ddl/dock_ship-dev.sql
  - pom.xml
ignore:
  - docs/superpowers/*
  - .idea/*
```

## 7. Gerbang

Fase A–B: `suite-penuh` … `terkunci-sejak-cp1`. Fase C: `compose-valid` … `preflight-c`. Fase D: `preflight-d` … `slop-laporan`.
`rahasia` berlaku untuk semua fase. `terkunci-sejak-cp1` dinilai mulai Fase B (setelah Fase A di-commit).
```gates
- name: suite-penuh
  run: mvn -B -q clean verify
  pass: exit=0
  timeout: 3600
- name: test-jumlah
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*.xml' tests
  pass: min=107
- name: penerimaan-jumlah
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*AcceptanceTest.xml' tests
  pass: eq=28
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
  run: python3 tools/plan_sql_check.py tasks/PLAN-3.md
  pass: eq=0
- name: ddl-terkunci
  run: cmp docs/ddl/dock_ship-oracle.sql cloud-publisher/src/test/resources/test-dock-ship-schema.sql && cmp docs/ddl/dock_ship-oracle.sql local-consumer/src/test/resources/test-dock-ship-schema.sql
  pass: exit=0
- name: format-sql
  run: cat docs/ddl/dock_ship-oracle.sql */src/main/resources/db/migration/*.sql | grep -vx '/' | grep -v ':NEW\.' | grep -vxE ' *END;' | sed "s/'[^']*'//g" | grep -cE '/|;[[:space:]]*$|^[[:space:]]*$'
  pass: eq=0
- name: migrasi-nama
  run: ls cloud-publisher/src/main/resources/db/migration local-consumer/src/main/resources/db/migration | grep -cxE 'V1__create_integration_outbox\.sql|V2__create_integration_poll_checkpoint\.sql|V3__create_integration_poll_error\.sql|V4__add_dock_ship_updated_at_index\.sql|V5__create_dock_ship_updated_at_trigger\.sql|V1__create_integration_inbox\.sql|V2__create_integration_sync_state\.sql'
  pass: eq=7
- name: migrasi-jumlah
  run: ls cloud-publisher/src/main/resources/db/migration local-consumer/src/main/resources/db/migration | grep -c '\.sql$'
  pass: eq=7
- name: tanpa-dialek-mysql
  run: cat $(find cloud-publisher/src/main/java local-consumer/src/main/java -name '*.java') | grep -cE 'LIMIT |INSERT IGNORE|ON DUPLICATE|NOW\(\)|DATE_SUB|DATE_ADD|INTERVAL |SELECT EXISTS'
  pass: eq=0
- name: tanpa-waktu-sesi
  run: cat $(find cloud-publisher/src local-consumer/src -name '*.java' -o -name '*.sql') .e2e/staging/*.sh | grep -cE 'SYSDATE|LOCALTIMESTAMP|CURRENT_TIMESTAMP|CURRENT_DATE'
  pass: eq=0
- name: nls-binary
  run: cat cloud-publisher/src/main/resources/application.yml local-consumer/src/main/resources/application.yml | grep -c 'connection-init-sql: ALTER SESSION SET NLS_SORT=BINARY NLS_COMP=BINARY$'
  pass: eq=2
- name: ojdbc-ada
  run: cat cloud-publisher/pom.xml local-consumer/pom.xml | grep -cE '<artifactId>(ojdbc11|oracle-free)</artifactId>'
  pass: eq=4
- name: tanpa-import-vendor
  run: grep -rlE 'import (com\.tibco|org\.apache\.activemq)' shared-contract/src/main cloud-publisher/src/main local-consumer/src/main | wc -l
  pass: eq=0
- name: terkunci-sejak-cp1
  run: git diff --name-only HEAD -- docs/ddl '*/db/migration/*' '*/src/test/resources/*' '*/acceptance/*' | wc -l
  pass: eq=0
- name: compose-valid
  run: docker compose --env-file .e2e/staging/compose-check.env -p dss-e2e -f .e2e/staging/docker-compose.e2e.yml config -q
  pass: exit=0
- name: compose-var-lengkap
  run: docker compose --env-file .e2e/staging/compose-check.env -p dss-e2e -f .e2e/staging/docker-compose.e2e.yml config -q 2>&1 | grep -c 'not set'
  pass: eq=0
- name: compose-oracle
  run: grep -cE 'image: gvenzl/oracle-free:23-slim-faststart$' .e2e/staging/docker-compose.e2e.yml
  pass: eq=1
- name: compose-mode-langsung
  run: grep -cE 'JMS_CONNECTION_FACTORY_CLASS: \$\{JMS_CONNECTION_FACTORY_CLASS\}|JMS_SERVER_URL: \$\{DSS_JMS_SERVER_URL\}' .e2e/staging/docker-compose.e2e.yml
  pass: eq=4
- name: harness-sqlplus
  run: grep -c 'exec -T local-oracle sqlplus -S -L /nolog' .e2e/staging/lib.sh
  pass: min=1
- name: tanpa-mysql
  run: grep -rliE 'mysql|mariadb' cloud-publisher/pom.xml local-consumer/pom.xml cloud-publisher/src local-consumer/src README.md .env.example docs/SETUP.md docs/DEPLOYMENT.md docs/TESTING.md docs/MANUAL-TEST.md .e2e/staging/lib.sh .e2e/staging/apps.sh .e2e/staging/preflight.sh .e2e/staging/migrate.sh .e2e/staging/scenario.sh .e2e/staging/check.sh .e2e/staging/cleanup.sh .e2e/staging/rehearsal.sh .e2e/staging/docker-compose.e2e.yml .e2e/staging/compose-check.env | wc -l
  pass: eq=0
- name: e2e-lama-terhapus
  run: ls .e2e/up.sh .e2e/down.sh .e2e/run-app.sh .e2e/cloud-seed.sql .e2e/scenarios.sql 2>/dev/null | wc -l
  pass: eq=0
- name: docs-oracle
  run: cat docs/SETUP.md .env.example | grep -c 'jdbc:oracle:thin:@//'
  pass: min=2
- name: slop-setup
  run: python3 tools/slop_check.py docs/SETUP.md
  pass: max=baseline+5
- name: latihan-hasil
  run: test -f .e2e/staging/out/rehearsal/check-latihan.txt && tail -n 1 .e2e/staging/out/rehearsal/check-latihan.txt
  pass: eq=0
- name: latihan-lengkap
  run: grep -cE '^(S([1-9]|1[01])|G[1-3]) LULUS' .e2e/staging/out/rehearsal/check-latihan.txt
  pass: eq=14
- name: latihan-mode-langsung
  run: cat .e2e/staging/out/rehearsal/out/publisher.log .e2e/staging/out/rehearsal/out/consumer.log | grep -c 'Koneksi JMS mode langsung'
  pass: min=2
- name: container-latihan-tersisa
  run: docker ps -a -q --filter name=dss-rh | wc -l
  pass: eq=0
- name: preflight-c
  run: test -f .e2e/staging/out/preflight-c.txt && tail -n 1 .e2e/staging/out/preflight-c.txt
  pass: eq=0
- name: preflight-d
  run: test -f .e2e/staging/out/preflight-d.txt && tail -n 1 .e2e/staging/out/preflight-d.txt
  pass: eq=0
- name: migrasi-dev
  run: bash .e2e/staging/migrate.sh --verify dev
  pass: eq=0
- name: migrasi-lokal
  run: test -f .e2e/staging/out/migrasi-lokal.txt && tail -n 1 .e2e/staging/out/migrasi-lokal.txt
  pass: eq=0
- name: hasil-e2e
  run: test -f .e2e/staging/out/check-final.txt && tail -n 1 .e2e/staging/out/check-final.txt
  pass: eq=0
- name: hasil-e2e-lengkap
  run: grep -cE '^(S([1-9]|1[01])|G[1-3]) LULUS' .e2e/staging/out/check-final.txt
  pass: eq=14
- name: probe-tercatat
  run: grep -cE '^PROBE-DBLOKAL HASIL=(TERKIRIM|HILANG)' .e2e/staging/out/check-final.txt
  pass: eq=1
- name: container-e2e-tersisa
  run: docker ps -a --filter label=com.docker.compose.project=dss-e2e -q | wc -l
  pass: eq=0
- name: sisa-data-uji
  run: bash .e2e/staging/cleanup.sh --verify
  pass: eq=0
- name: aplikasi-tidak-jalan
  run: bash .e2e/staging/apps.sh status
  pass: eq=0
- name: rahasia
  run: bash .e2e/staging/no-secrets.sh
  pass: eq=0
- name: laporan-ada
  run: grep -c "GAGAL=0" docs/e2e/HASIL-E2E-DEV-STAGING.md
  pass: min=1
- name: laporan-tanpa-host
  run: bash -c 'set -a; . .e2e/staging/staging.env; n=0; for v in "$DEV_DB_HOST" "$DEV_DB_USER" "$DEV_DB_SERVICE" "10.1.58.105" "worker02.ocp"; do if [ ${#v} -ge 3 ] && grep -qiF -- "$v" docs/e2e/HASIL-E2E-DEV-STAGING.md; then n=$((n+1)); fi; done; echo "BOCOR=$n"'
  pass: eq=0
- name: slop-laporan
  run: python3 tools/slop_check.py docs/e2e/HASIL-E2E-DEV-STAGING.md --per-1000
  pass: max=3
```

Catatan: `migrasi-dev` membaca DB dev langsung (butuh VPN dan `local-oracle` hidup), jadi di gate akhir jalankan `bash .e2e/staging/apps.sh up-db` dulu bila
container sudah dihapus, lalu `apps.sh down` lagi sesudahnya. Hasil preflight dinilai dari file yang ditulis saat langkahnya dijalankan.

## 8. Definisi selesai
- [ ] Fase A–C: gerbang fase itu LULUS, CP1–CP3 disetujui dan di-commit.
- [ ] Fase D: gerbang Fase D LULUS, CP4–CP6 disetujui. Bila P6 menemukan hak akun dev kurang: status `BLOCKED (Fase D: hak akun Oracle dev)` dengan Fase A–C selesai.
- [ ] Laporan sesuai AGENTS.md §2 (dengan `check-latihan.txt` dan, bila Fase D jalan, `check-final.txt`); "TIDAK dikerjakan" dan "Deviasi" terisi.
