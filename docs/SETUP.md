# Tatacara Setup — Ferizy Dock Ship Sync

Panduan pemasangan `dock-ship-sync`: sinkronisasi satu arah tabel `dock_ship` dari Oracle Database 23ai cloud ke satu Oracle Database 23ai lokal per pelabuhan.

Dokumen pendamping: [`DEPLOYMENT.md`](DEPLOYMENT.md) (ringkas), [`TESTING.md`](TESTING.md) (test otomatis + staging), [`MANUAL-TEST.md`](MANUAL-TEST.md) (tatacara uji manual).

---

## 1. Arsitektur yang dipasang

```text
Cloud DB (Oracle 23ai)
  dock_ship + integration_outbox
            │
            ▼
     cloud-publisher  ──►  TIBCO EMS
                              │
        ┌─────────────────────┼─────────────────────┐
        ▼                     ▼                     ▼
  BRANCH.001.HARBOR.010  BRANCH.001.HARBOR.011  BRANCH.00n.HARBOR.0nn
  local-consumer         local-consumer         local-consumer
  Local Oracle 010       Local Oracle 011       Local Oracle 0nn
```

Tiga artefak Maven:

| Modul | Peran | Jumlah instance |
|---|---|---|
| `shared-contract` | kontrak event JSON versi 1 (`DockShipEvent`, `DockShipPayload`), helper koneksi JMS | pustaka, tidak dideploy |
| `cloud-publisher` | membaca perubahan `dock_ship`, mengklaim `integration_outbox`, menerbitkan pesan ke queue | 1 atau lebih di sisi cloud |
| `local-consumer` | validasi pelabuhan, deduplikasi inbox, `MERGE` upsert `dock_ship` lokal | 1 per pelabuhan, artefak sama |

---

## 2. Prasyarat

| Komponen | Versi | Catatan |
|---|---|---|
| Java | 17 | `pom.xml` menetapkan `java.version=17` |
| Maven | 3.9+ | atau pakai container Maven bila host tidak punya |
| Oracle Database | 23ai | cloud dan lokal; driver runtime `ojdbc11` |
| TIBCO EMS client (Jakarta) | sesuai standar organisasi | **tidak** disertakan di repo; dimuat lewat `-Dloader.path` |

Yang disediakan administrator middleware:

- Queue persistent per kombinasi cabang dan pelabuhan.
- User EMS dan hak baca/tulis.
- Batas redelivery dan dead-letter queue.
- TLS bila diwajibkan.

---

## 3. Nama queue

Dihasilkan `QueueRouter` dan `DockShipQueueName.from` dengan format:

```text
FERIZY.DOCK_SHIP.BRANCH.%03d.HARBOR.%03d
```

`branch_id=1, harbor_id=10` → `FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010`

Contoh perintah EMS:

```text
create queue FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010
create queue FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.011
create queue FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.010
create queue FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.011
```

Aturan:

1. Semua destination adalah **queue** (`pubSubDomain=false`), bukan topic.
2. Padding `%03d` tidak dinormalisasi. `BRANCH.1` dan `BRANCH.001` adalah dua queue berbeda.
3. Consumer membentuk nama queue utama dari `SITE_BRANCH_ID` dan `SITE_HARBOR_ID`.
4. `branch_id` atau `harbor_id` bernilai null membuat publisher gagal routing (`IllegalArgumentException`).

---

## 4. Variabel lingkungan

### 4.1 cloud-publisher

| Variabel | Wajib | Default | Sumber di `application.yml` |
|---|---|---|---|
| `SPRING_DATASOURCE_URL` | ya | — | `spring.datasource.url` (`jdbc:oracle:thin:@//host:port/service`) |
| `SPRING_DATASOURCE_USERNAME` | ya | — | `spring.datasource.username` |
| `SPRING_DATASOURCE_PASSWORD` | ya | — | `spring.datasource.password` |
| `SPRING_DATASOURCE_HIKARI_SCHEMA` | tidak | user koneksi | schema pemilik tabel bila berbeda dari user koneksi |
| `JMS_CONNECTION_FACTORY_CLASS` | mode langsung | kosong | `jms.connection-factory-class` |
| `JMS_SERVER_URL` | mode langsung | kosong | `jms.server-url` |
| `JMS_JNDI_INITIAL_CONTEXT_FACTORY` | mode JNDI | kosong | `jms.jndi.initial-context-factory` |
| `JMS_JNDI_PROVIDER_URL` | mode JNDI | kosong | `jms.jndi.provider-url` |
| `JMS_JNDI_CONNECTION_FACTORY` | mode JNDI | kosong | `jms.jndi.connection-factory` |
| `JMS_USERNAME` | tidak | kosong | `jms.username` |
| `JMS_PASSWORD` | tidak | kosong | `jms.password` |
| `JMS_JNDI_EXTRA_PROPERTIES_FILE` | tidak | kosong | `jms.jndi.extra-properties-file` |
| `PUBLISHER_DELAY_MS` | tidak | `1000` | `sync.publisher-delay-ms` |
| `PUBLISHER_PROCESSING_TIMEOUT_SECONDS` | tidak | `300` | `sync.processing-timeout-seconds` |
| `PUBLISHER_STUCK_CHECK_DELAY_MS` | tidak | `60000` | `sync.stuck-check-delay-ms` |
| `PUBLISHER_MAX_RETRIES` | tidak | `20` | `sync.max-retries` |
| `SYNC_EXPECTED_TIME_ZONE` | tidak | `Asia/Jakarta` | `sync.expected-time-zone` |
| `SYNC_SCHEDULING_ENABLED` | tidak | `true` | `sync.scheduling.enabled` |
| `POLLER_ENABLED` | tidak | `true` | `sync.poller.enabled` |
| `POLLER_DELAY_MS` | tidak | `5000` | `sync.poller.delay-ms` |
| `POLLER_LAG_SECONDS` | tidak | `10` | `sync.poller.lag-seconds` |
| `POLLER_BATCH_SIZE` | tidak | `500` | `sync.poller.batch-size` |
| `POLLER_RESCAN_SECONDS` | tidak | `300` | `sync.poller.rescan-seconds` (jendela baca ulang di belakang checkpoint; `0` = mati) |
| `RESYNC_BATCH_SIZE` | tidak | `500` | `sync.resync.batch-size` |

### 4.2 local-consumer

| Variabel | Wajib | Default | Sumber di `application.yml` |
|---|---|---|---|
| `SITE_BRANCH_ID` | ya | — | `site.branch-id` |
| `SITE_HARBOR_ID` | ya | — | `site.harbor-id` |
| Queue utama | otomatis | `FERIZY.DOCK_SHIP.BRANCH.%03d.HARBOR.%03d` | bean `dockShipQueueName` |
| `DOCK_SHIP_ERROR_QUEUE` | tidak | kosong | `sync.error-queue` |
| `DOCK_SHIP_LISTENER_CONCURRENCY` | tidak | `1-4` | `sync.listener-concurrency` |
| `SYNC_EXPECTED_TIME_ZONE` | tidak | `Asia/Jakarta` | `sync.expected-time-zone` |
| `SPRING_DATASOURCE_*` | ya | — | sama seperti publisher (termasuk `SPRING_DATASOURCE_HIKARI_SCHEMA` opsional) |
| `JMS_CONNECTION_FACTORY_CLASS`, `JMS_SERVER_URL` | mode langsung | kosong | sama seperti publisher |
| `JMS_JNDI_*` | mode JNDI | kosong | sama seperti publisher |
| `JMS_USERNAME`, `JMS_PASSWORD` | tidak | kosong | sama seperti publisher |

**Mode koneksi EMS.** Aplikasi mendukung dua mode:

1. **Mode langsung**: isi `JMS_CONNECTION_FACTORY_CLASS` dan `JMS_SERVER_URL` bersama-sama. Aplikasi membuat instance `ConnectionFactory` lewat reflection tanpa menyentuh JNDI. Mode ini dipakai untuk EMS staging ASDP karena factory JNDI di sana mengembalikan alamat internal OpenShift yang tidak dapat dijangkau dari luar klaster. Contoh:
   ```text
   JMS_CONNECTION_FACTORY_CLASS=com.tibco.tibjms.TibjmsConnectionFactory
   JMS_SERVER_URL=tcp://<host-ems-staging>:<port>
   ```
2. **Mode JNDI**: kosongkan kedua variabel mode langsung lalu isi ketiga `JMS_JNDI_*`. Mengisi hanya satu dari dua variabel mode langsung membuat aplikasi gagal start.

**Sesi Oracle dan zona waktu.** Kedua `application.yml` menjalankan `ALTER SESSION SET NLS_SORT=BINARY NLS_COMP=BINARY` di setiap koneksi Hikari agar perbandingan keyset `id > ?` konsisten. Jalankan JVM dengan `-Duser.timezone=Asia/Jakarta`; aplikasi menolak start bila zona waktu JVM berbeda dari `SYNC_EXPECTED_TIME_ZONE`.

**Batas retry.** Kiriman ke EMS yang gagal diulang dengan jeda bertambah. Setelah `PUBLISHER_MAX_RETRIES` kali gagal, baris outbox berstatus `FAILED`, `last_error` terisi, dan log ERROR memuat `event_id`.

### 4.3 Autentikasi & TLS TIBCO EMS

Isi `JMS_USERNAME` dan `JMS_PASSWORD` bila broker mewajibkan autentikasi. Untuk TLS pada mode JNDI, arahkan `JMS_JNDI_EXTRA_PROPERTIES_FILE` ke file `.properties` eksternal tanpa password di dalamnya:

```properties
com.tibco.tibjms.naming.security_protocol=ssl
com.tibco.tibjms.naming.ssl_enable_verify_host=true
com.tibco.tibjms.naming.ssl_trusted_certs=/etc/ferizy/ems-ca.pem
```

---

## 5. Setup database (Oracle 23ai)

Semua file SQL memakai garis miring `/` pada baris tersendiri sebagai penutup statement sehingga dapat dijalankan langsung lewat `sqlplus` (dengan `SET DEFINE OFF SQLBLANKLINES ON`) maupun `spring.sql.init.separator=/`.

### 5.1 Cloud

Jalankan berurutan lewat `sqlplus` pada schema target:

1. `docs/ddl/dock_ship-oracle.sql` (lewati bila tabel `dock_ship` sudah ada)
2. `cloud-publisher/src/main/resources/db/migration/V1__create_integration_outbox.sql`
3. `cloud-publisher/src/main/resources/db/migration/V2__create_integration_poll_checkpoint.sql`
4. `cloud-publisher/src/main/resources/db/migration/V3__create_integration_poll_error.sql`
5. `cloud-publisher/src/main/resources/db/migration/V4__add_dock_ship_updated_at_index.sql` (koordinasikan dengan DBA di produksi)
6. `cloud-publisher/src/main/resources/db/migration/V5__create_dock_ship_updated_at_trigger.sql` (hanya cloud; perlu persetujuan DBA dan pemilik aplikasi tiket di produksi)
7. `cloud-publisher/src/main/resources/db/migration/V6__widen_dock_ship_branch_harbor.sql` (memperlebar `branch_id` dan `harbor_id` ke `NUMBER(10)` serta compile ulang trigger)
8. `cloud-publisher/src/main/resources/db/migration/V7__add_outbox_source_changed_at.sql` (menambah kolom `source_changed_at` dan indeks pada `integration_outbox`)
9. `cloud-publisher/src/main/resources/db/migration/V8__default_dock_ship_created_at.sql` (memberi default jam WIB pada `dock_ship.created_at` tanpa `NOT NULL`)

Contoh menjalankan satu file via `sqlplus` (password lewat stdin, bukan argumen perintah):

```bash
{
  printf 'SET DEFINE OFF SQLBLANKLINES ON\nWHENEVER SQLERROR EXIT FAILURE\n'
  printf 'CONNECT %s/"%s"@//%s:1521/%s\n' "$DB_USER" "$DB_PASS" "$DB_HOST" "$DB_SERVICE"
  cat cloud-publisher/src/main/resources/db/migration/V1__create_integration_outbox.sql
  printf '\nEXIT\n'
} | sqlplus -S -L /nolog
```

### 5.2 Setiap pelabuhan (lokal)

Jalankan berurutan lewat `sqlplus`:

1. `docs/ddl/dock_ship-oracle.sql` (lewati bila tabel `dock_ship` sudah ada)
2. `local-consumer/src/main/resources/db/migration/V1__create_integration_inbox.sql`
3. `local-consumer/src/main/resources/db/migration/V2__create_integration_sync_state.sql`
4. `local-consumer/src/main/resources/db/migration/V3__widen_dock_ship_branch_harbor.sql` (memperlebar `branch_id` dan `harbor_id` ke `NUMBER(10)`)

DB lokal tidak memakai trigger `trg_dock_ship_updated_at` agar kolom `updated_at` lokal selalu sama persis dengan nilai dari cloud.

### 5.3 Catatan DDL `dock_ship`

`src/test/resources/test-dock-ship-schema.sql` di kedua modul adalah salinan byte-per-byte dari `docs/ddl/dock_ship-oracle.sql`. Bila DDL produksi berbeda, perbarui file DDL dan sesuaikan tes sebelum deploy.

---

## 6. Build

### 6.1 Host dengan JDK 17 + Maven

```bash
mvn clean verify
```

Hasil: `cloud-publisher/target/cloud-publisher-0.1.0-SNAPSHOT.jar` dan `local-consumer/target/local-consumer-0.1.0-SNAPSHOT.jar`.

`verify` menjalankan 117 test (shared-contract 10, cloud-publisher 71, local-consumer 36) terhadap Oracle Free 23ai (`gvenzl/oracle-free:23-slim-faststart`) dan ActiveMQ Artemis lewat Testcontainers.

Build tanpa test:

```bash
mvn -B -DskipTests package
```

### 6.2 Host tanpa JDK 17 / Maven

```bash
docker run --rm -v /var/run/docker.sock:/var/run/docker.sock \
  -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal \
  -v "$PWD":/workspace -v "$HOME/.m2/repository":/root/.m2/repository \
  -w /workspace maven:3.9.9-eclipse-temurin-17 mvn -B clean verify
```

---

## 7. Deploy di cloud

1. Salin `cloud-publisher-0.1.0-SNAPSHOT.jar` ke server cloud.
2. Siapkan folder `lib/` berisi JAR client TIBCO EMS versi Jakarta.
3. Set variabel bagian 4.1 (`SPRING_DATASOURCE_URL=jdbc:oracle:thin:@//host:port/service`, `SPRING_DATASOURCE_HIKARI_SCHEMA` bila perlu, dan variabel EMS).
4. Jalankan dengan `PropertiesLauncher`:

```bash
java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ -cp cloud-publisher-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher
```

5. Cek log: muncul `Koneksi JMS mode langsung` (atau `mode JNDI`) dan `Started CloudPublisherApplication` tanpa exception.

---

## 8. Deploy di server pelabuhan

1. Salin `local-consumer-0.1.0-SNAPSHOT.jar` dan folder `lib/` berisi JAR client TIBCO EMS versi Jakarta.
2. Set variabel bagian 4.2, misalnya untuk pelabuhan 010:

```text
SITE_BRANCH_ID=1
SITE_HARBOR_ID=10
DOCK_SHIP_ERROR_QUEUE=FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.010
SPRING_DATASOURCE_URL=jdbc:oracle:thin:@//db-lokal:1521/FREEPDB1
SPRING_DATASOURCE_USERNAME=CORE_TICKETING
SPRING_DATASOURCE_PASSWORD=...
SPRING_DATASOURCE_HIKARI_SCHEMA=CORE_TICKETING
JMS_CONNECTION_FACTORY_CLASS=com.tibco.tibjms.TibjmsConnectionFactory
JMS_SERVER_URL=tcp://<host-ems>:<port>
```

3. Jalankan dengan `PropertiesLauncher`:

```bash
java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ -cp local-consumer-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher
```

4. Cek log: muncul `Started LocalConsumerApplication` tanpa error dan listener terhubung ke queue pelabuhan.

---

## 9. Sumber event (Poller & resync)

`cloud-publisher` menjalankan `DockShipChangePoller` pada dua jalur dengan checkpoint terpisah di `integration_poll_checkpoint` (`last_id` awal berupa satu spasi `' '` karena Oracle menganggap string kosong sama dengan NULL):

| Jalur | Baris yang dibaca | Urutan | `poller_name` |
|---|---|---|---|
| `dock_ship` | baris dengan `updated_at` terisi | `(updated_at, id)` | `dock_ship` |
| `dock_ship_created` | baris dengan `updated_at IS NULL` | `(created_at, id)` | `dock_ship_created` |

Checkpoint dikunci `SELECT ... FOR UPDATE`. Poller menunda baris lebih baru dari `CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0)) - NUMTODSINTERVAL(POLLER_LAG_SECONDS, 'SECOND')` agar transaksi yang belum commit tidak terlewat.

**Baris rusak.** Baris `dock_ship` yang isinya gagal dipetakan dicatat ke `integration_poll_error` dan dilewati tanpa menghentikan batch. Perbaiki datanya lalu jalankan resync untuk id tersebut.

**Baca ulang.** Setelah checkpoint maju, setiap jalur membaca ulang baris di belakang checkpoint yang berubah dalam jendela `POLLER_LAG_SECONDS + POLLER_RESCAN_SECONDS` dan belum ada di outbox dengan `source_changed_at` yang sama. Dengan begitu, transaksi yang commit lebih lambat dari lag tetap terkirim, tanpa duplikat. Isi `POLLER_RESCAN_SECONDS=0` untuk mematikannya.

**Baris tanpa tanggal.** Baris yang `updated_at` dan `created_at`-nya sama-sama kosong tidak bisa dibaca kedua jalur. Baris seperti ini dicatat sekali di `integration_poll_error` dengan `poller_name = 'dock_ship_no_date'`; kirim lewat resync per id.

### 9.1 Resync / initial load

```bash
java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ -cp cloud-publisher-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher \
  --sync.resync.enabled=true --sync.resync.branch-id=1 --sync.resync.harbor-id=10 \
  [--sync.resync.updated-since=2026-01-01T00:00:00]
# atau satu ID: --sync.resync.enabled=true --sync.resync.dock-ship-id=<id>
```

Mode resync menonaktifkan JMS dan scheduler, menyisipkan event ke `integration_outbox`, lalu keluar dengan exit code `0` bila berhasil. Opsi `updated-since` menyaring dengan `COALESCE(updated_at, created_at)`, sehingga baris yang belum pernah diubah ikut terkirim.

---

## 10. Verifikasi pasca-setup

Cloud:

```sql
SELECT event_id, aggregate_id, destination_queue, status, retry_count, last_error,
       created_at, published_at
FROM integration_outbox ORDER BY created_at DESC FETCH FIRST 20 ROWS ONLY;
```

Lokal:

```sql
SELECT event_id, aggregate_id, status, error_message, processed_at
FROM integration_inbox ORDER BY processed_at DESC FETCH FIRST 20 ROWS ONLY;

SELECT * FROM integration_sync_state WHERE aggregate_id = '<id>';
```

Kriteria setup berhasil:

| Cek | Nilai benar |
|---|---|
| outbox setelah perubahan | `PUBLISHED`, `last_error` NULL |
| inbox pelabuhan tujuan | 1 baris `SUCCESS` per event |
| inbox pelabuhan lain | tidak ada baris |
| `integration_sync_state` | `last_event_id`, `source_updated_at`, `occurred_at`, `applied_at` terisi |
| checksum 26 kolom | cloud = lokal |

---

## 11. Latihan lokal tanpa TIBCO (`rehearsal.sh`)

Untuk latihan end-to-end penuh di mesin lokal (Oracle Free 23ai cloud, Oracle Free 23ai lokal, ActiveMQ Artemis, kedua aplikasi dalam container), gunakan `.e2e/staging/rehearsal.sh` (butuh Docker dengan memori minimal 6 GiB):

```bash
bash .e2e/staging/rehearsal.sh up
bash .e2e/staging/rehearsal.sh run apps.sh up-db
bash .e2e/staging/rehearsal.sh run preflight.sh
bash .e2e/staging/rehearsal.sh run migrate.sh dev
bash .e2e/staging/rehearsal.sh run migrate.sh local
bash .e2e/staging/rehearsal.sh run apps.sh build
bash .e2e/staging/rehearsal.sh run apps.sh start consumer
bash .e2e/staging/rehearsal.sh run apps.sh start publisher
bash .e2e/staging/rehearsal.sh run scenario.sh all
bash .e2e/staging/rehearsal.sh run check.sh
bash .e2e/staging/rehearsal.sh run apps.sh stop all
bash .e2e/staging/rehearsal.sh down
```

---

## 12. Troubleshooting

| Gejala | Kemungkinan sebab | Cek |
|---|---|---|
| Aplikasi gagal start karena zona waktu | JVM tidak dijalankan dengan `-Duser.timezone=Asia/Jakarta` | tambahkan `-Duser.timezone=Asia/Jakarta` |
| Aplikasi gagal start karena konfigurasi JMS | hanya satu dari `JMS_CONNECTION_FACTORY_CLASS`/`JMS_SERVER_URL` yang diisi, atau variabel JNDI kosong | isi keduanya untuk mode langsung, atau kosongkan keduanya dan isi 3 variabel JNDI |
| Consumer tidak menerima pesan | queue pelabuhan belum dibuat di EMS | pastikan queue `FERIZY.DOCK_SHIP.BRANCH.%03d.HARBOR.%03d` sesuai `SITE_BRANCH_ID`/`SITE_HARBOR_ID` |
| Outbox tertahan `PROCESSING` | publisher mati setelah klaim | tunggu `PUBLISHER_PROCESSING_TIMEOUT_SECONDS`, otomatis kembali `RETRY` |
| Data lokal tidak berubah | event lebih tua (`IGNORED_OLD_EVENT`) | bandingkan `source_updated_at` dengan `integration_sync_state` |
| `id_pkk` atau URL manifest hilang | bukan dari event NULL (`COALESCE` melindungi kolom ini) | cek DDL `dock_ship` lokal |

Jangan mencatat password database, kredensial EMS, atau payload penuh di log produksi.
