# Tatacara Setup — Ferizy Dock Ship Sync

Panduan pemasangan `dock-ship-sync`: sinkronisasi satu arah tabel `Core_ticketing.dock_ship` dari database cloud ke satu database lokal per pelabuhan.

Dokumen pendamping: [`DEPLOYMENT.md`](DEPLOYMENT.md) (ringkas), [`TESTING.md`](TESTING.md) (test otomatis + staging), [`MANUAL-TEST.md`](MANUAL-TEST.md) (tatacara uji manual).

---

## 1. Arsitektur yang dipasang

```text
Cloud DB (Core_ticketing)
  dock_ship + integration_outbox
            │
            ▼
     cloud-publisher  ──►  TIBCO EMS
                              │
        ┌─────────────────────┼─────────────────────┐
        ▼                     ▼                     ▼
  BRANCH.001.HARBOR.010  BRANCH.001.HARBOR.011  BRANCH.00n.HARBOR.0nn
  local-consumer         local-consumer         local-consumer
  Local DB 010           Local DB 011           Local DB 0nn
```

Tiga artefak Maven:

| Modul | Peran | Jumlah instance |
|---|---|---|
| `shared-contract` | kontrak event JSON versi 1 (`DockShipEvent`, `DockShipPayload`) | pustaka, tidak dideploy |
| `cloud-publisher` | klaim `integration_outbox` dan publikasikan ke queue | 1 atau lebih, di sisi cloud |
| `local-consumer` | validasi pelabuhan, dedup, upsert `dock_ship` lokal | 1 per pelabuhan, artefak sama |

---

## 2. Prasyarat

Versi minimum:

| Komponen | Versi | Catatan |
|---|---|---|
| Java | 17 | `pom.xml` menetapkan `java.version=17` |
| Maven | 3.9+ | atau pakai container bila host tidak punya |
| MySQL / MariaDB | 8.0+ | cloud dan lokal |
| Jakarta JMS `ConnectionFactory` | via JNDI | disediakan EMS atau broker lain |
| TIBCO EMS client (Jakarta) | sesuai standar organisasi | **tidak** disertakan di repo |

Yang disediakan administrator middleware:

- Queue persistent per kombinasi cabang/pelabuhan.
- User EMS + hak tulis/baca.
- Redelivery limit dan dead-letter queue.
- TLS bila diwajibkan.

---

## 3. Nama queue

Dihasilkan `QueueRouter` dengan format:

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

Aturan yang harus dipatuhi:

1. Tidak ada topik/topic. Semua destination adalah **queue** (`pubSubDomain=false`).
2. Padding `%03d` tidak dinormalisasi. `BRANCH.1` dan `BRANCH.001` adalah dua queue berbeda.
3. Consumer membentuk nama queue utama dari `SITE_BRANCH_ID` dan `SITE_HARBOR_ID` dengan aturan yang sama; `DOCK_SHIP_QUEUE` tidak perlu dikonfigurasi.
4. `branch_id`/`harbor_id` null membuat publisher gagal routing (`IllegalArgumentException`).

---

## 4. Variabel lingkungan

### 4.1 cloud-publisher

| Variabel | Wajib | Default | Sumber di `application.yml` |
|---|---|---|---|
| `SPRING_DATASOURCE_URL` | ya | — | `spring.datasource.url` |
| `SPRING_DATASOURCE_USERNAME` | ya | — | `spring.datasource.username` |
| `SPRING_DATASOURCE_PASSWORD` | ya | — | `spring.datasource.password` |
| `JMS_JNDI_INITIAL_CONTEXT_FACTORY` | ya | — | `jms.jndi.initial-context-factory` |
| `JMS_JNDI_PROVIDER_URL` | ya | — | `jms.jndi.provider-url` |
| `JMS_JNDI_CONNECTION_FACTORY` | ya | — | `jms.jndi.connection-factory` |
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
| `RESYNC_BATCH_SIZE` | tidak | `500` | `sync.resync.batch-size` |

### 4.2 local-consumer

| Variabel | Wajib | Default | Sumber di `application.yml` |
|---|---|---|---|
| `SITE_BRANCH_ID` | ya | — | `site.branch-id` |
| `SITE_HARBOR_ID` | ya | — | `site.harbor-id` |
| Queue utama | otomatis | `FERIZY.DOCK_SHIP.BRANCH.%03d.HARBOR.%03d` dari `SITE_BRANCH_ID` dan `SITE_HARBOR_ID` | bean `dockShipQueueName` |
| `DOCK_SHIP_ERROR_QUEUE` | tidak | kosong | `sync.error-queue` |
| `DOCK_SHIP_LISTENER_CONCURRENCY` | tidak | `1-4` | `sync.listener-concurrency` |
| `SYNC_EXPECTED_TIME_ZONE` | tidak | `Asia/Jakarta` | `sync.expected-time-zone` |
| `SPRING_DATASOURCE_*` | ya | — | sama seperti publisher |
| `JMS_JNDI_*` | ya | — | sama seperti publisher (termasuk `JMS_JNDI_EXTRA_PROPERTIES_FILE` opsional) |
| `JMS_USERNAME`, `JMS_PASSWORD` | tidak | kosong | sama seperti publisher |

Tanpa default berarti aplikasi gagal start bila variabel tidak ada. `SITE_*` termasuk kategori ini.

**Zona waktu.** Kedua aplikasi menolak start bila zona waktu JVM tidak sama dengan `SYNC_EXPECTED_TIME_ZONE`. Pesan errornya memuat nilai yang diharapkan dan nilai JVM. Jalankan JVM dengan `-Duser.timezone=Asia/Jakarta`; DB dev ASDP dan DB lokal juga berzona waktu itu. Aplikasi tidak mengubah zona waktu JVM sendiri.

**Batas retry.** Kiriman ke EMS yang gagal diulang dengan jeda bertambah. Setelah `PUBLISHER_MAX_RETRIES` kali gagal, baris outbox berstatus `FAILED`, `last_error` terisi, dan log ERROR memuat `event_id`. Baris `FAILED` tidak dikirim ulang otomatis (lihat `docs/DEPLOYMENT.md`, bagian Operasional).

### 4.3 Autentikasi & TLS TIBCO EMS

Isi `JMS_USERNAME` dan `JMS_PASSWORD` bila broker EMS mewajibkan autentikasi (diteruskan ke JNDI dan `UserCredentialsConnectionFactoryAdapter`). Untuk TLS atau properti JNDI tambahan, arahkan `JMS_JNDI_EXTRA_PROPERTIES_FILE` ke file `.properties` eksternal (**contoh, nama properti dan URL wajib dikonfirmasi admin TIBCO**):

```properties
com.tibco.tibjms.naming.security_protocol=ssl
com.tibco.tibjms.naming.ssl_enable_verify_host=true
com.tibco.tibjms.naming.ssl_trusted_certs=/etc/ferizy/ems-ca.pem
```

Jangan menaruh password di file properti ini; gunakan `JMS_PASSWORD`. Catatan: file ini mengatur TLS pada **JNDI lookup**; konfirmasikan juga dengan admin TIBCO apakah `ConnectionFactory` SSL (mis. `SSLQueueConnectionFactory`) membutuhkan properti truststore JVM tambahan di level koneksi JMS.

---

## 5. Setup database

### 5.1 Cloud

```bash
# ganti nilai koneksi sesuai lingkungan: -h, -u, -p, dan nama database
mysql -h <db-cloud> -u <user> -p Core_ticketing \
  < cloud-publisher/src/main/resources/db/migration/V1__create_integration_outbox.sql
mysql -h <db-cloud> -u <user> -p Core_ticketing \
  < cloud-publisher/src/main/resources/db/migration/V2__add_outbox_processing_started_at.sql
mysql -h <db-cloud> -u <user> -p Core_ticketing \
  < cloud-publisher/src/main/resources/db/migration/V3__create_integration_poll_checkpoint.sql
# V4 menambah indeks pada tabel bisnis dock_ship — koordinasikan dengan DBA dan lewati bila indeks setara sudah ada
mysql -h <db-cloud> -u <user> -p Core_ticketing \
  < cloud-publisher/src/main/resources/db/migration/V4__add_dock_ship_updated_at_index.sql
mysql -h <db-cloud> -u <user> -p Core_ticketing \
  < cloud-publisher/src/main/resources/db/migration/V5__create_integration_poll_error.sql
```

Tabel yang terbentuk: `integration_outbox` dengan indeks `idx_outbox_publish(status, next_attempt_at, created_at)` dan `idx_outbox_processing(status, processing_started_at)`, `integration_poll_checkpoint` (PK `poller_name`), dan `integration_poll_error` dari V5 (baris `dock_ship` yang dilewati poller, lihat bagian 9). V4 menambahkan indeks `idx_dock_ship_updated_at_id(updated_at, id)` pada tabel bisnis `dock_ship` (koordinasikan dengan DBA; lewati bila indeks setara sudah ada).

Tabel `dock_ship` **tidak** dibuat repo ini — sudah ada di `Core_ticketing` produksi.

### 5.2 Setiap pelabuhan

```bash
mysql -h <db-lokal> -u <user> -p Core_ticketing \
  < local-consumer/src/main/resources/db/migration/V1__create_integration_inbox.sql
mysql -h <db-lokal> -u <user> -p Core_ticketing \
  < local-consumer/src/main/resources/db/migration/V2__add_sync_state_and_inbox_error.sql
```

Tabel yang terbentuk: `integration_inbox` (PK `event_id`), `integration_sync_state` (PK `aggregate_id`), plus kolom `error_message VARCHAR(500)`.

Urutan wajib: V1 lalu V2, karena V2 menambah `processing_started_at` (cloud) dan `integration_sync_state` + `error_message` (lokal).

### 5.3 Catatan DDL `dock_ship`

`src/test/resources/test-dock-ship-schema.sql` di kedua modul berisi DDL `dock_ship` dari DB dev ASDP (MariaDB 10.4.24, diambil 2026-12-21). Tipe kolomnya memengaruhi `DockShipRowMapper` (mis. `TINYINT(1)`, `INT UNSIGNED ZEROFILL`, `DOUBLE`). Bila DDL di DB dev berubah, ambil ulang dan ganti isi kedua file itu.

---

## 6. Build

### 6.1 Host dengan JDK 17 + Maven

```bash
mvn clean verify
```

Hasil: `cloud-publisher/target/cloud-publisher-0.1.0-SNAPSHOT.jar`, `local-consumer/target/local-consumer-0.1.0-SNAPSHOT.jar`.

`verify` menjalankan 88 test (cloud-publisher 53, local-consumer 28, shared-contract 7), termasuk integrasi Testcontainers (butuh Docker). Test cloud-publisher berjalan di MariaDB 10.4 (versi DB dev ASDP), test local-consumer di MySQL 8.0, dan semua container berzona waktu `Asia/Jakarta`.

Hanya build tanpa test:

```bash
mvn -B -DskipTests package
```

### 6.2 Host tanpa JDK 17 / Maven

PowerShell:

```powershell
docker run --rm -v //var/run/docker.sock:/var/run/docker.sock `
  -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal `
  -v "${PWD}:/workspace" -v "$env:USERPROFILE\.m2\repository:/root/.m2/repository" `
  -w /workspace maven:3.9.9-eclipse-temurin-17 mvn -B clean verify
```

Git Bash (Windows), macOS, atau Linux:

```bash
export MSYS_NO_PATHCONV=1   # hanya berpengaruh di Git Bash
REPO=$(cygpath -w "$PWD" 2>/dev/null || pwd)                          # Git Bash: path Windows; macOS/Linux: apa adanya
M2=$(cygpath -w "$HOME/.m2/repository" 2>/dev/null || echo "$HOME/.m2/repository")
docker run --rm -v //var/run/docker.sock:/var/run/docker.sock \
  -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal \
  -v "$REPO":/workspace -v "$M2":/root/.m2/repository \
  -w /workspace maven:3.9.9-eclipse-temurin-17 mvn -B clean verify
```

---

## 7. Deploy di cloud

1. Salin JAR `cloud-publisher-0.1.0-SNAPSHOT.jar` ke server cloud.
2. Siapkan folder `lib/` berisi JAR client TIBCO EMS versi Jakarta (tidak disertakan di dalam JAR aplikasi).
3. Set seluruh variabel bagian 4.1.
4. Jalankan dengan `PropertiesLauncher` agar `lib/` masuk classpath (sama seperti `local-consumer`):

```bash
java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ -cp cloud-publisher-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher
```

5. Cek log: `Started CloudPublisherApplication` tanpa exception; scheduler poller (`POLLER_DELAY_MS`) dan publisher (`PUBLISHER_DELAY_MS`) aktif.
6. Pastikan `dock_ship.updated_at` selalu diperbarui pada setiap perubahan data (lihat bagian 9). Aplikasi bisnis juga boleh memanggil `DockShipOutboxService.enqueueCurrentState(...)` di transaksi yang sama untuk push instan.

---

## 8. Deploy di server pelabuhan

1. Salin JAR `local-consumer-0.1.0-SNAPSHOT.jar`.
2. Siapkan folder `lib/` berisi JAR client TIBCO EMS versi Jakarta.
3. Set variabel bagian 4.2 dengan nilai pelabuhan tersebut, mis. pelabuhan 010:

```text
SITE_BRANCH_ID=1
SITE_HARBOR_ID=10
# Queue utama otomatis menjadi FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010
DOCK_SHIP_ERROR_QUEUE=FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.010
```

4. Jalankan dengan `PropertiesLauncher` agar `lib/` masuk classpath:

```bash
java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ -cp local-consumer-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher
```

5. Cek log: `Started LocalConsumerApplication` tanpa error, listener terhubung ke queue.

Artefak identik untuk semua pelabuhan; hanya variabel yang berbeda.

---

## 9. Sumber event (Poller & integrasi aplikasi online)

Secara default, `cloud-publisher` menjalankan poller (`DockShipChangePoller`) yang membaca perubahan tabel `dock_ship` per batch dan menyimpannya ke `integration_outbox`. Poller punya dua jalur, masing-masing dengan checkpoint sendiri di `integration_poll_checkpoint`:

| Jalur | Baris yang dibaca | Urutan | `poller_name` |
|---|---|---|---|
| `dock_ship` | baris dengan `updated_at` terisi | `(updated_at, id)` | `dock_ship` |
| `dock_ship_created` | baris dengan `updated_at IS NULL` (baru dibuat, belum pernah diubah) | `(created_at, id)` | `dock_ship_created` |

Pada jalur `dock_ship_created`, kolom `last_updated_at` di checkpoint berisi nilai `created_at`. Setelah baris itu diubah dan `updated_at` terisi, jalur `dock_ship` mengirimnya lagi sebagai pembaruan. Baris yang `updated_at`-nya sudah terisi sejak dibuat hanya dibaca jalur `dock_ship`, jadi tidak ada event ganda.

Checkpoint dikunci dengan `SELECT ... FOR UPDATE`, sehingga beberapa instance publisher dapat berjalan bersamaan tanpa membuat event ganda. Baris tanpa `branch_id` atau `harbor_id` dilewati (dicatat di log `WARN`) sambil tetap memajukan checkpoint agar poller tidak macet.

**Prasyarat wajib poller:** setiap `UPDATE` pada `dock_ship` harus mengubah `updated_at` (di DDL dev sudah ada `ON UPDATE current_timestamp()`). `INSERT` tanpa `updated_at` tetap tertangkap lewat jalur `dock_ship_created`.

**Jendela lag (`POLLER_LAG_SECONDS`, default `10` detik):** poller hanya membaca baris dengan `updated_at <= NOW() - POLLER_LAG_SECONDS` agar transaksi yang belum commit atau pembaruan kedua pada detik yang sama tidak terlewat. **Risiko:** transaksi yang berjalan dan baru commit lebih lambat dari `POLLER_LAG_SECONDS` dapat terlewat oleh poller — tutup celah ini secara berkala atau saat pemulihan dengan perintah resync. Jalur `dock_ship_created` memakai lag yang sama terhadap `created_at`.

**Baris rusak.** Bila isi satu baris tidak bisa dipetakan ke event (misalnya `branch_id` di luar rentang Integer), poller mencatatnya di tabel `integration_poll_error`, menulis log `WARN` dengan id baris, lalu melewatinya. Baris lain di batch yang sama tetap masuk outbox dan checkpoint tetap maju, sehingga satu baris rusak tidak menghentikan pelabuhan lain. Baris itu tidak dibaca ulang; perbaiki datanya di `dock_ship`, lalu jalankan resync untuk id tersebut. Kesalahan lain, seperti gagal menulis outbox atau checkpoint dan koneksi database putus, membatalkan seluruh batch dan diulang pada siklus berikutnya.

Pantau baris yang dilewati dengan:

```sql
SELECT * FROM integration_poll_error ORDER BY created_at DESC;
```

Kolom `source_changed_at` berisi `updated_at` (jalur `dock_ship`) atau `created_at` (jalur `dock_ship_created`) dari baris yang dilewati.

Aplikasi bisnis tetap boleh memanggil `DockShipOutboxService.enqueueCurrentState(...)` di dalam transaksi yang sama untuk push instan; duplikat event aman karena consumer memvalidasi urutan berdasarkan `source_updated_at` dan `occurred_at`.

```java
@Transactional
public void updateDockShip(DockShipCommand command) {
    dockShipBusinessRepository.update(command);
    dockShipOutboxService.enqueueCurrentState(command.id(), DockShipEventType.UPSERT);
}
```

Yang dilakukan `enqueueCurrentState`:

1. Membaca baris `dock_ship` terkini (snapshot penuh, bukan delta).
2. Membuat `event_id` UUID, `occurred_at=now()` (mikrodetik), `source_updated_at=dock_ship.updated_at` (detik).
3. Menyisipkan `integration_outbox` status `PENDING`, `next_attempt_at=NOW()`.

Server lokal **tidak boleh** query database cloud.

### 9.1 Resync / initial load

Gunakan JAR `cloud-publisher` dalam mode CLI (`--sync.resync.enabled=true`, scheduler otomatis nonaktif) untuk initial load pelabuhan baru atau pemulihan data yang terlewat:

```bash
java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ -cp cloud-publisher-0.1.0-SNAPSHOT.jar org.springframework.boot.loader.launch.PropertiesLauncher \
  --sync.resync.enabled=true --sync.resync.branch-id=1 --sync.resync.harbor-id=10 [--sync.resync.updated-since=2026-01-01T00:00:00]
# atau satu ID: --sync.resync.enabled=true --sync.resync.dock-ship-id=<id>
```

Perintah ini menyisipkan event ke `integration_outbox` lalu keluar dengan exit code `0` bila berhasil atau `1` bila argumen tidak valid / terjadi error. Mode resync tidak membuka koneksi JMS/EMS (`JmsConfig` dan `OutboxPublisher` otomatis nonaktif), sehingga tetap dapat dijalankan meski EMS sedang tidak tersedia (termasuk langsung via `java -Duser.timezone=Asia/Jakarta -jar` tanpa `lib/`). Event yang dibuat akan dikirim ke EMS oleh instance `cloud-publisher` yang sedang berjalan.

---

## 10. Verifikasi pasca-setup

Cloud:

```sql
SELECT event_id, aggregate_id, destination_queue, status, retry_count, last_error,
       created_at, published_at
FROM integration_outbox ORDER BY created_at DESC LIMIT 20;
```

Lokal:

```sql
SELECT event_id, aggregate_id, status, error_message, processed_at
FROM integration_inbox ORDER BY processed_at DESC LIMIT 20;

SELECT * FROM integration_sync_state WHERE aggregate_id = '<id>';
```

Bandingkan isi baris cloud vs lokal:

```sql
SELECT MD5(CONCAT_WS('|', id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,
  gs_shift,gs_regu,gs_rekap,dock_time,created_at,pend_hewan,pend_curah,pend_pos,updated_at,id_pkk,approved_by_operator,
  manifest_approved_at,manifest_document_url,approve_manifest,tootlip)) AS checksum
FROM dock_ship WHERE id = '<id>';
```

Kriteria setup berhasil:

| Cek | Nilai benar |
|---|---|
| outbox setelah perubahan | `PUBLISHED`, `last_error` NULL |
| inbox pelabuhan tujuan | 1 baris `SUCCESS` per event |
| inbox pelabuhan lain | tidak ada baris |
| `integration_sync_state` | `last_event_id`, `source_updated_at`, `occurred_at`, `applied_at` terisi |
| checksum | cloud = lokal |

---

## 11. Setup lingkungan lokal tanpa TIBCO

Untuk pengembangan dan uji cepat. Broker: ActiveMQ Artemis (Jakarta JMS lewat JNDI, pengganti EMS).

```bash
# infrastruktur
docker run -d --name dss-mysql-cloud -e MYSQL_ROOT_PASSWORD=pw \
  -e MYSQL_DATABASE=Core_ticketing -p 3307:3306 mysql:8.0
docker run -d --name dss-mysql-local -e MYSQL_ROOT_PASSWORD=pw \
  -e MYSQL_DATABASE=Core_ticketing -p 3308:3306 mysql:8.0
docker run -d --name dss-artemis -e ANONYMOUS_LOGIN=true \
  -p 61616:61616 apache/activemq-artemis:2.31.2

# migrasi (tanpa warning diabaikan tidak masalah)
docker exec -i dss-mysql-cloud mysql -uroot -ppw Core_ticketing \
  < cloud-publisher/src/test/resources/test-dock-ship-schema.sql
docker exec -i dss-mysql-cloud mysql -uroot -ppw Core_ticketing \
  < cloud-publisher/src/main/resources/db/migration/V1__create_integration_outbox.sql
docker exec -i dss-mysql-cloud mysql -uroot -ppw Core_ticketing \
  < cloud-publisher/src/main/resources/db/migration/V2__add_outbox_processing_started_at.sql
docker exec -i dss-mysql-cloud mysql -uroot -ppw Core_ticketing \
  < cloud-publisher/src/main/resources/db/migration/V3__create_integration_poll_checkpoint.sql
docker exec -i dss-mysql-cloud mysql -uroot -ppw Core_ticketing \
  < cloud-publisher/src/main/resources/db/migration/V4__add_dock_ship_updated_at_index.sql
docker exec -i dss-mysql-cloud mysql -uroot -ppw Core_ticketing \
  < cloud-publisher/src/main/resources/db/migration/V5__create_integration_poll_error.sql

docker exec -i dss-mysql-local mysql -uroot -ppw Core_ticketing \
  < local-consumer/src/test/resources/test-dock-ship-schema.sql
docker exec -i dss-mysql-local mysql -uroot -ppw Core_ticketing \
  < local-consumer/src/main/resources/db/migration/V1__create_integration_inbox.sql
docker exec -i dss-mysql-local mysql -uroot -ppw Core_ticketing \
  < local-consumer/src/main/resources/db/migration/V2__add_sync_state_and_inbox_error.sql
```

Jalankan aplikasi:

```bash
REPO=$(cygpath -w "$PWD" 2>/dev/null || pwd)                          # Git Bash: path Windows; macOS/Linux: apa adanya
M2=$(cygpath -w "$HOME/.m2/repository" 2>/dev/null || echo "$HOME/.m2/repository")
docker run -d --name dss-apps \
  -v //var/run/docker.sock:/var/run/docker.sock \
  -v "$REPO":/workspace -v "$M2":/root/.m2/repository \
  -w /workspace maven:3.9.9-eclipse-temurin-17 \
  bash -c "bash .e2e/run-app.sh consumer > /workspace/.e2e/log/consumer.log 2>&1 & \
           bash .e2e/run-app.sh publisher > /workspace/.e2e/log/publisher.log 2>&1 & wait"
```

Nilai JNDI untuk Artemis:

```text
JMS_JNDI_INITIAL_CONTEXT_FACTORY=org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory
JMS_JNDI_PROVIDER_URL=tcp://host.docker.internal:61616
JMS_JNDI_CONNECTION_FACTORY=ConnectionFactory
```

Harness siap pakai:

```bash
sh .e2e/up.sh     # seluruh rantai + skenario
sh .e2e/down.sh   # bersihkan
```

---

## 12. Troubleshooting

### 12.1 Windows (Git Bash)

| Gejala | Penyebab | Solusi |
|---|---|---|
| `execvpe(/bin/bash) failed` | `bash` di PATH = `C:\WINDOWS\system32\bash.exe` (WSL) | jalankan skrip dengan `sh` |
| `working directory 'C:/Program Files/Git/workspace' invalid` | MSYS mengubah `/workspace` | `export MSYS_NO_PATHCONV=1`, pakai `cygpath -w` |
| `Access denied for user 'root'` saat migrasi | `mysqladmin ping` lolos sebelum user siap | tunggu `SELECT 1` berhasil, bukan `ping` |
| `Unable to find a suitable main class` | `spring-boot:run` dipanggil dari POM induk | `cd` ke `cloud-publisher/` atau `local-consumer/` |
| Build gagal `offline mode` | plugin belum ada di `~/.m2` | jalankan `mvn -B -DskipTests install` sekali tanpa `-o` |

### 12.2 Aplikasi

| Gejala | Kemungkinan sebab | Cek |
|---|---|---|
| Consumer tidak menerima apa pun | queue untuk kombinasi site belum tersedia di broker | pastikan queue hasil format `SITE_BRANCH_ID`/`SITE_HARBOR_ID` sama dengan `destination_queue` |
| Inbox penuh `REJECTED` pelabuhan lain | `SITE_HARBOR_ID`/`SITE_BRANCH_ID` salah | `error_message` di inbox |
| Outbox tetap `PENDING` | publisher mati, atau `next_attempt_at` di masa depan | log publisher, kolom `last_error` |
| Outbox `RETRY` terus | broker tidak terjangkau / queue tidak ada | `last_error`, status EMS |
| Outbox tertahan `PROCESSING` | publisher mati setelah klaim | tunggu `PUBLISHER_PROCESSING_TIMEOUT_SECONDS`, lalu `RETRY` otomatis |
| Data lokal tidak berubah | event lebih tua (`IGNORED_OLD_EVENT`) | `integration_sync_state` vs `source_updated_at` event |
| `id_pkk` hilang | bukan penyebab umum: kolom ini dilindungi `COALESCE` | pastikan DDL lokal punya kolom tersebut |

### 12.3 Log

Jangan mencatat password database, kredensial EMS, atau payload penuh di log produksi.

---

## 13. Batasan versi ini

- Sinkronisasi hanya cloud → lokal.
- Hanya tabel `dock_ship`.
- Belum ada propagasi `DELETE`; hanya `UPSERT`.
- Konflik perubahan lokal tidak dikirim kembali ke cloud.
- Urutan memakai `source_updated_at` lalu `occurred_at`; bergantung jam publisher. `sync_version BIGINT` monotonik masih disarankan.
- `id_pkk`, `approved_by_operator`, `manifest_approved_at`, `manifest_document_url` terlindungi dari penimpaan `NULL`.
- Nama kolom fisik `tootlip` dipertahankan apa adanya.
