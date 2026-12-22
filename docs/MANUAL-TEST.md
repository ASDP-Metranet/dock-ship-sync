# Tatacara Uji Manual — Ferizy Dock Ship Sync

Panduan menguji `dock-ship-sync` secara manual, dari uji cepat di laptop sampai penerimaan di staging dengan TIBCO EMS.

Dokumen pendamping: [`SETUP.md`](SETUP.md) (tatacara setup), [`TESTING.md`](TESTING.md) (ringkasan test otomatis + staging).

---

## 1. Ringkasan tahapan

| Tahap | Lingkungan | Broker | Durasi | Tujuan |
|---|---|---|---|---|
| A | laptop | Testcontainers (Artemis) | ±3 menit | memastikan kode lulus 88 test |
| B | laptop | Artemis di Docker | ±3 menit | melihat rantai nyata end-to-end otomatis |
| C | laptop | Artemis di Docker | ±20 menit | menguji manual skenario satu per satu |
| D | staging | TIBCO EMS | ±1 jam | penerimaan sebelum produksi |

Tahap A dan B awalnya diverifikasi pada Windows 11 + Docker Desktop 29.9.2. Skrip `.e2e/` juga berjalan di macOS/Linux (path Windows hanya dipakai bila `cygpath` tersedia).

---

## 2. Persiapan umum

### 2.1 Prasyarat

| Komponen | Kebutuhan |
|---|---|
| Docker | Desktop / Engine hidup, `docker version` menampilkan Server |
| Dependensi Maven | tersedia di `~/.m2/repository` (sekali `mvn -B -DskipTests install`) |
| JDK 17 + Maven | opsional bila memakai container |

Verifikasi:

```bash
docker version --format '{{.Server.Version}}'
```

Keluaran contoh: `29.9.2`.

### 2.2 Alat bantu SQL

Semua perintah di dokumen ini memakai `docker exec ... mysql`. Tidak perlu client MySQL di host.

### 2.3 Identitas uji yang dipakai

| Parameter | Nilai |
|---|---|
| Pelabuhan uji | `branch_id=1`, `harbor_id=10` |
| Pelabuhan pembanding | `harbor_id=11` (tidak dideploy) |
| Queue utama | `FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010` |
| Queue error | `FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.010` |
| Cloud MySQL | port `3307` |
| Lokal MySQL | port `3308` |
| Broker | port `61616` |

---

## 3. Tahap A — Uji otomatis

### 3.1 Langkah

PowerShell, dari root repository (macOS/Linux: lihat `README.md` bagian Tests):

```powershell
docker run --rm -v //var/run/docker.sock:/var/run/docker.sock `
  -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal `
  -v "${PWD}:/workspace" -v "$env:USERPROFILE\.m2\repository:/root/.m2/repository" `
  -w /workspace maven:3.9.9-eclipse-temurin-17 mvn -B clean verify
```

### 3.2 Hasil yang diharapkan

```
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0     <- shared-contract
[INFO] Tests run: 36, Failures: 0, Errors: 0, Skipped: 0    <- cloud-publisher
[INFO] Tests run: 25, Failures: 0, Errors: 0, Skipped: 0    <- local-consumer
[INFO] BUILD SUCCESS
```

Rincian 88 test:

| Test | Modul | Jumlah | Yang dibuktikan |
|---|---|---:|---|
| `QueueRouterTest` | cloud-publisher | 2 | format nama queue; tolak site tidak lengkap |
| `DockShipRowMapperTest` | cloud-publisher | 3 | konversi `TINYINT(1)`, `BIT(1)`, `INT UNSIGNED` |
| `CloudPublisherIntegrationTest` | cloud-publisher | 3 | outbox → publish → queue, retry backoff, `PROCESSING` tertahan |
| `DockShipChangePollerIntegrationTest` | cloud-publisher | 8 | poller `(updated_at, id)`: checkpoint, batch, lag, lewati baris tanpa routing, dua instance tanpa event ganda |
| `DockShipResyncIntegrationTest` | cloud-publisher | 5 | resync per pelabuhan (lintas batch, filter `updated-since`) dan per ID |
| `ResyncRequestTest` | cloud-publisher | 6 | validasi argumen resync |
| `ResyncCommandRunnerTest` | cloud-publisher | 5 | exit code 0/1 dan parsing argumen CLI |
| `ResyncModeContextTest` | cloud-publisher | 1 | mode resync tidak memuat JMS, publisher, dan scheduler |
| `JmsCredentialsIntegrationTest` | cloud-publisher | 1 | publish ke broker yang mewajibkan user/password |
| `JmsConfigTest` | cloud-publisher | 2 | `InitialContext` selalu ditutup |
| `DevSchemaPayloadIntegrationTest` | cloud-publisher | 1 | nilai kolom DDL dev (`date`, `timestamp`, `double`, `zerofill`) utuh di payload outbox |
| `CreatedRowPollerAcceptanceTest` | cloud-publisher | 7 | jalur `dock_ship_created` untuk baris `updated_at` NULL |
| `PoisonRowAcceptanceTest` | cloud-publisher | 4 | baris rusak dicatat di `integration_poll_error` dan dilewati; kegagalan infrastruktur me-rollback batch |
| `PublisherConnectionAcceptanceTest` | cloud-publisher | 1 | `JmsTemplate` publisher memakai `CachingConnectionFactory` |
| `OutboxRetryLimitAcceptanceTest` | cloud-publisher | 3 | batas `sync.max-retries`; baris `FAILED` tidak dikirim ulang |
| `CloudTimeZoneGuardAcceptanceTest` | cloud-publisher | 1 | cloud-publisher menolak start bila zona waktu JVM salah |
| `DockShipEventValidatorTest` | local-consumer | 5 | envelope wajib, panjang id, schema, pelabuhan |
| `EventOrderingTest` | local-consumer | 7 | aturan urutan `source_updated_at` + `occurred_at` |
| `LocalConsumerIntegrationTest` | local-consumer | 9 | apply, duplikat, urutan, kolom terlindungi, reject, JSON rusak, paralel |
| `JmsConfigTest` | local-consumer | 4 | pembungkus kredensial; `InitialContext` selalu ditutup |
| `DevSchemaApplyIntegrationTest` | local-consumer | 1 | nilai kolom DDL dev utuh setelah ditulis consumer |
| `ErrorQueueTemplateAcceptanceTest` | local-consumer | 1 | `JmsTemplate` error queue di-cache, listener tidak |
| `LocalTimeZoneGuardAcceptanceTest` | local-consumer | 1 | local-consumer menolak start bila zona waktu JVM salah |
| `DockShipQueueNameTest` | shared-contract | 2 | nama queue dari `branch_id` + `harbor_id` |
| `JndiEnvironmentTest` | shared-contract | 5 | kredensial dan file properti JNDI tambahan (TLS) |

### 3.3 Bila gagal

Baca laporan per test:

```bash
ls cloud-publisher/target/surefire-reports/
ls local-consumer/target/surefire-reports/
```

File `*.txt` memuat pesan kegagalan. Sering karena:

- Docker mati → Testcontainers gagal start.
- Port bentrok dengan container lain → hapus container uji lama.
- `~/.m2` kosong dan mode offline → jalankan sekali tanpa `-o`.

---

## 4. Tahap B — End-to-end otomatis di laptop

### 4.1 Langkah

Dari root repository:

```bash
sh .e2e/up.sh
```

Skrip menjalankan 6 langkah:

1. Hapus container uji lama.
2. Nyalakan MySQL cloud, MySQL lokal, Artemis.
3. Terapkan skema + migrasi.
4. Jalankan `local-consumer` dan `cloud-publisher` sebagai dua proses terpisah.
5. Seed satu event outbox, tunggu `PUBLISHED` dan `SUCCESS`.
6. Jalankan skenario duplikat / stale / salah pelabuhan / data baru.

### 4.2 Hasil yang diharapkan

Keluaran ringkas yang harus muncul:

```
=== 2/6 nyalakan infrastruktur ===
dss-mysql-cloud siap
dss-mysql-local siap
mysql cloud :3307, mysql lokal :3308, artemis :61616

=== 4/6 jalankan local-consumer + cloud-publisher ===
kedua aplikasi running setelah 62s

=== 5/6 seed satu event outbox ===
outbox cloud = PUBLISHED | inbox lokal = SUCCESS
```

Tabel akhir:

| `integration_inbox.event_id` | `status` | `dock_ship` lokal |
|---|---|---|
| `11111111-…` | `SUCCESS` | `gs_regu=A` |
| `22222222-…` | `IGNORED_OLD_EVENT` | tetap `A` |
| `33333333-…` | `REJECTED` | tidak ditulis |
| `44444444-…` | `SUCCESS` | `gs_regu=NEWER` |

`integration_outbox`: seluruh baris `PUBLISHED`, `retry_count=0`.

### 4.3 Bersihkan

```bash
sh .e2e/down.sh
```

---

## 5. Tahap C — Uji manual langkah demi langkah

Tahap ini menguji tiap komponen secara terpisah agar kegagalan mudah dilokalisasi.

### 5.1 Siapkan infrastruktur

```bash
docker rm -f dss-apps dss-mysql-cloud dss-mysql-local dss-artemis 2>/dev/null

docker run -d --name dss-mysql-cloud -e MYSQL_ROOT_PASSWORD=pw \
  -e MYSQL_DATABASE=Core_ticketing -p 3307:3306 mysql:8.0
docker run -d --name dss-mysql-local -e MYSQL_ROOT_PASSWORD=pw \
  -e MYSQL_DATABASE=Core_ticketing -p 3308:3306 mysql:8.0
docker run -d --name dss-artemis -e ANONYMOUS_LOGIN=true \
  -p 61616:61616 apache/activemq-artemis:2.31.2
```

Tunggu hingga benar-benar siap — **jangan memakai `mysqladmin ping`**, ia lolos terlalu dini:

```bash
until docker exec dss-mysql-cloud mysql -uroot -ppw -N -B -e "SELECT 1" >/dev/null 2>&1; do sleep 3; done
until docker exec dss-mysql-local mysql -uroot -ppw -N -B -e "SELECT 1" >/dev/null 2>&1; do sleep 3; done
echo "mysql siap"
```

Cek broker:

```bash
docker logs dss-artemis 2>&1 | grep -c AMQ221007   # harus >= 1
```

### 5.2 Terapkan skema

```bash
# cloud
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

# lokal
docker exec -i dss-mysql-local mysql -uroot -ppw Core_ticketing \
  < local-consumer/src/test/resources/test-dock-ship-schema.sql
docker exec -i dss-mysql-local mysql -uroot -ppw Core_ticketing \
  < local-consumer/src/main/resources/db/migration/V1__create_integration_inbox.sql
docker exec -i dss-mysql-local mysql -uroot -ppw Core_ticketing \
  < local-consumer/src/main/resources/db/migration/V2__add_sync_state_and_inbox_error.sql
```

Verifikasi tabel:

```bash
docker exec dss-mysql-cloud mysql -uroot -ppw Core_ticketing -e "SHOW TABLES;"
# dock_ship, integration_outbox, integration_poll_checkpoint

docker exec dss-mysql-local mysql -uroot -ppw Core_ticketing -e "SHOW TABLES;"
# dock_ship, integration_inbox, integration_sync_state
```

### 5.3 Jalankan aplikasi

```bash
mkdir -p .e2e/log
REPO=$(cygpath -w "$PWD" 2>/dev/null || pwd)
M2=$(cygpath -w "$HOME/.m2/repository" 2>/dev/null || echo "$HOME/.m2/repository")
docker run -d --name dss-apps \
  -v //var/run/docker.sock:/var/run/docker.sock \
  -v "$REPO":/workspace -v "$M2":/root/.m2/repository \
  -w /workspace maven:3.9.9-eclipse-temurin-17 \
  bash -c "bash .e2e/run-app.sh consumer > /workspace/.e2e/log/consumer.log 2>&1 & \
           bash .e2e/run-app.sh publisher > /workspace/.e2e/log/publisher.log 2>&1 & wait"
```

Tunggu tanda start:

```bash
until grep -q 'Started LocalConsumerApplication' .e2e/log/consumer.log; do sleep 2; done
until grep -q 'Started CloudPublisherApplication' .e2e/log/publisher.log; do sleep 2; done
echo "kedua aplikasi running"
```

Tanpa error:

```bash
grep -E 'ERROR|Exception' .e2e/log/consumer.log .e2e/log/publisher.log
```

### 5.4 Uji C1 — data baru (happy path)

Seed satu baris `dock_ship` dan satu outbox `PENDING`:

```bash
docker exec -i dss-mysql-cloud mysql -uroot -ppw Core_ticketing < .e2e/cloud-seed.sql
```

Tunggu hasil:

```bash
EV=11111111-2222-3333-4444-555555555555
until [ "$(docker exec dss-mysql-cloud mysql -uroot -ppw -N -B Core_ticketing \
  -e "SELECT status FROM integration_outbox WHERE event_id='$EV'" | tr -d '\r')" = PUBLISHED ]; do sleep 2; done
until [ "$(docker exec dss-mysql-local mysql -uroot -ppw -N -B Core_ticketing \
  -e "SELECT status FROM integration_inbox WHERE event_id='$EV'" | tr -d '\r')" = SUCCESS ]; do sleep 2; done
echo "C1 LULUS"
```

Cek isi:

```bash
docker exec dss-mysql-cloud mysql -uroot -ppw -t Core_ticketing -e \
  "SELECT event_id,status,retry_count,last_error FROM integration_outbox"

docker exec dss-mysql-local mysql -uroot -ppw -t Core_ticketing -e \
  "SELECT event_id,aggregate_id,status,error_message FROM integration_inbox;
   SELECT * FROM integration_sync_state;
   SELECT id,branch_id,harbor_id,gs_regu,updated_at,id_pkk,tootlip FROM dock_ship"
```

| Cek | Nilai benar |
|---|---|
| `integration_outbox.status` | `PUBLISHED` |
| `integration_outbox.retry_count` | `0` |
| `integration_outbox.last_error` | `NULL` |
| `integration_inbox.status` | `SUCCESS` |
| `integration_sync_state.source_updated_at` | `2026-12-17 10:29:58` |
| `integration_sync_state.occurred_at` | `2026-12-17 10:30:00.000000` |
| `dock_ship.id` | `e2e-dock-001` |
| `dock_ship.gs_regu` | `A` |
| `dock_ship.id_pkk` | `PKK-E2E` |
| `dock_ship.tootlip` | `0` |

### 5.5 Uji C2 — event duplikat

Publikasikan ulang event yang sama:

```bash
docker exec dss-mysql-cloud mysql -uroot -ppw Core_ticketing -e \
  "UPDATE integration_outbox SET status='PENDING', next_attempt_at=NOW(), published_at=NULL
   WHERE event_id='11111111-2222-3333-4444-555555555555'"
sleep 10
docker exec dss-mysql-local mysql -uroot -ppw -t Core_ticketing -e \
  "SELECT event_id,status FROM integration_inbox;
   SELECT id,gs_regu,updated_at FROM dock_ship"
```

| Cek | Nilai benar |
|---|---|
| jumlah baris inbox untuk `event_id` itu | tetap `1` |
| `dock_ship.updated_at` | tidak berubah |

### 5.6 Uji C3 — event datang terlambat

```bash
# ambil event lama (source_updated_at 08:00) dari .e2e/scenarios.sql, atau sisipkan manual
docker exec -i dss-mysql-cloud mysql -uroot -ppw Core_ticketing < .e2e/scenarios.sql
sleep 25
docker exec dss-mysql-local mysql -uroot -ppw -t Core_ticketing -e \
  "SELECT event_id,status,error_message FROM integration_inbox ORDER BY processed_at;
   SELECT id,gs_regu FROM dock_ship"
```

| Cek | Nilai benar |
|---|---|
| `22222222-…` | `IGNORED_OLD_EVENT` |
| `dock_ship.gs_regu` | tetap `A`, **bukan** `STALE` |

### 5.7 Uji C4 — event pelabuhan lain

`scenarios.sql` menyertakan event `harbor_id=11` yang dikirim ke queue pelabuhan 10.

| Cek | Nilai benar |
|---|---|
| `33333333-…` | `REJECTED` |
| `error_message` | `Event ditujukan ke pelabuhan lain: branch_id=1, harbor_id=11` |
| `dock_ship` id `e2e-dock-011` | tidak ada |
| log consumer | satu baris `Event dock_ship ditolak`, tidak berulang |

Cek log:

```bash
grep -c 'Event dock_ship ditolak' .e2e/log/consumer.log   # harus 1, bukan bertambah terus
```

### 5.8 Uji C5 — data lebih baru menimpa

| Cek | Nilai benar |
|---|---|
| `44444444-…` | `SUCCESS` |
| `dock_ship.gs_regu` | `NEWER` |
| `dock_ship.updated_at` | `2026-12-17 11:59:58` |
| `dock_ship.id_pkk` | tetap `PKK-E2E` walau event mengirim `NULL` |

### 5.9 Uji C6 — kolom terlindungi

Event `44444444-…` mengirim `id_pkk=null`, `manifest_document_url=null`. Nilai lokal harus bertahan karena `COALESCE`.

```bash
docker exec dss-mysql-local mysql -uroot -ppw -t Core_ticketing -e \
  "SELECT id,id_pkk,manifest_document_url FROM dock_ship WHERE id='e2e-dock-001'"
```

| Cek | Nilai benar |
|---|---|
| `id_pkk` | `PKK-E2E` |
| `manifest_document_url` | tetap nilai lama / `NULL` bila memang belum pernah diisi |

### 5.10 Uji C7 — JSON rusak

Kirim pesan yang bukan JSON langsung ke queue. Cara termudah: sisipkan outbox dengan payload string tidak valid.

```bash
docker exec dss-mysql-cloud mysql -uroot -ppw Core_ticketing -e "
INSERT INTO integration_outbox(event_id,aggregate_id,branch_id,harbor_id,destination_queue,payload,status,created_at,next_attempt_at)
VALUES('55555555-2222-3333-4444-555555555555','broken',1,10,
  'FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010','\"not-json\"','PENDING',NOW(),NOW())"
sleep 10
docker exec dss-mysql-local mysql -uroot -ppw -t Core_ticketing -e \
  "SELECT event_id,status,error_message FROM integration_inbox WHERE aggregate_id IN ('broken','UNKNOWN')"
```

| Cek | Nilai benar |
|---|---|
| baris inbox baru | `REJECTED` dengan `Payload JSON tidak valid: …` atau tertulis `UNKNOWN` pada `aggregate_id` |
| log consumer | satu baris `Event dock_ship ditolak`, tidak berulang |

Catatan: payload `"not-json"` adalah JSON string valid tetapi bukan objek event, sehingga masuk jalur `REJECTED` dengan alasan `Event dock_ship tidak lengkap`. Untuk menguji JSON benar-benar rusak, kirim teks mentah ke queue (mis. lewat `artemis` console) dengan isi `{rusak`.

### 5.11 Uji C8 — broker mati

```bash
docker stop dss-artemis
# ubah data cloud sehingga muncul outbox baru
docker exec dss-mysql-cloud mysql -uroot -ppw Core_ticketing -e "
UPDATE dock_ship SET gs_regu='B' WHERE id='e2e-dock-001';
INSERT INTO integration_outbox(event_id,aggregate_id,branch_id,harbor_id,destination_queue,payload,status,created_at,next_attempt_at)
SELECT '66666666-2222-3333-4444-555555555555','e2e-dock-001',1,10,
  'FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010',payload,'PENDING',NOW(),NOW()
FROM integration_outbox WHERE event_id='44444444-2222-3333-4444-555555555555'"
sleep 30
docker exec dss-mysql-cloud mysql -uroot -ppw -t Core_ticketing -e "
SELECT event_id,status,retry_count,LEFT(last_error,60) AS err FROM integration_outbox
WHERE event_id='66666666-2222-3333-4444-555555555555'"
```

| Cek | Nilai benar |
|---|---|
| status | `RETRY` |
| `retry_count` | naik (≥1) |
| `last_error` | terisi, bukan NULL |

Nyalakan kembali:

```bash
docker start dss-artemis
sleep 45
docker exec dss-mysql-cloud mysql -uroot -ppw -t Core_ticketing -e "
SELECT event_id,status,retry_count FROM integration_outbox WHERE event_id='66666666-2222-3333-4444-555555555555'"
docker exec dss-mysql-local mysql -uroot -ppw -t Core_ticketing -e \
  "SELECT id,gs_regu FROM dock_ship WHERE id='e2e-dock-001'"
```

| Cek | Nilai benar |
|---|---|
| status outbox | `PUBLISHED` |
| `dock_ship.gs_regu` | `B` |

### 5.12 Uji C9 — database lokal mati

```bash
docker stop dss-mysql-local
# buat event baru di cloud dengan cara yang sama seperti C8 (event_id berbeda)
sleep 20
docker start dss-mysql-local
sleep 60
```

| Cek | Nilai benar |
|---|---|
| pesan tidak hilang | setelah MySQL hidup, inbox berisi `SUCCESS` untuk event tersebut |
| log consumer | ada kegagalan koneksi saat mati, lalu pulih tanpa intervensi |

### 5.13 Uji C10 — consumer mati

```bash
docker stop dss-apps      # mematikan consumer dan publisher sekaligus
# buat 3 event baru di cloud
docker start dss-apps
sleep 90
```

| Cek | Nilai benar |
|---|---|
| ketiga event | diproses, inbox `SUCCESS` |
| `dock_ship` | berisi update terakhir |

Catatan: `dss-apps` menjalankan kedua aplikasi. Untuk menguji consumer saja, jalankan consumer di container terpisah.

### 5.14 Uji C11 — outbox tertahan `PROCESSING`

```bash
docker exec dss-mysql-cloud mysql -uroot -ppw Core_ticketing -e "
UPDATE integration_outbox SET status='PROCESSING',
  processing_started_at=DATE_SUB(NOW(), INTERVAL 10 MINUTE)
 WHERE event_id='66666666-2222-3333-4444-555555555555'"
sleep 70
docker exec dss-mysql-cloud mysql -uroot -ppw -t Core_ticketing -e "
SELECT event_id,status,LEFT(last_error,60) FROM integration_outbox
 WHERE event_id='66666666-2222-3333-4444-555555555555'"
```

| Cek | Nilai benar |
|---|---|
| dalam ±60 detik | status kembali `RETRY` |
| `last_error` | `Tertahan di PROCESSING melewati batas waktu, dijadwalkan ulang` |
| log publisher | `1 baris integration_outbox tertahan di PROCESSING dijadwalkan ulang` |
| setelah itu | `PUBLISHED` |

### 5.15 Uji C12 — beban

```bash
docker exec dss-mysql-cloud mysql -uroot -ppw Core_ticketing -e "
UPDATE dock_ship SET gs_regu='LOAD' WHERE id='e2e-dock-001'"
```

Untuk 500 baris, ulangi pola insert outbox dengan `payload` yang `aggregate_id`-nya berbeda, atau gunakan prosedur yang menyisipkan 500 event sekaligus. Catat waktu total dari `now()` sampai semua `PUBLISHED` dan inbox `SUCCESS`.

| Cek | Nilai benar |
|---|---|
| seluruh outbox | `PUBLISHED` |
| jumlah inbox `SUCCESS` | sesuai jumlah event |
| checksum tiap baris | cloud = lokal |

### 5.16 Verifikasi checksum

```bash
docker exec dss-mysql-cloud mysql -uroot -ppw -N -B Core_ticketing -e "
SELECT MD5(CONCAT_WS('|', id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,
  gs_shift,gs_regu,gs_rekap,dock_time,created_at,pend_hewan,pend_curah,pend_pos,updated_at,id_pkk,approved_by_operator,
  manifest_approved_at,manifest_document_url,approve_manifest,tootlip))
FROM dock_ship WHERE id='e2e-dock-001'"

docker exec dss-mysql-local mysql -uroot -ppw -N -B Core_ticketing -e "
SELECT MD5(CONCAT_WS('|', id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,
  gs_shift,gs_regu,gs_rekap,dock_time,created_at,pend_hewan,pend_curah,pend_pos,updated_at,id_pkk,approved_by_operator,
  manifest_approved_at,manifest_document_url,approve_manifest,tootlip))
FROM dock_ship WHERE id='e2e-dock-001'"
```

Dua nilai harus identik.

---

## 6. Tahap D — Penerimaan di staging (TIBCO EMS)

### 6.1 Persiapan

1. Minta administrator middleware membuat queue **persistent**:

```text
create queue FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010
create queue FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.011
create queue FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.010
create queue FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.011
```

Minta juga redelivery limit dan DLQ dikonfigurasi.

2. Pastikan JAR client TIBCO EMS versi Jakarta tersedia di folder `lib/` tiap server.
3. Terapkan migrasi di DB cloud dan DB setiap pelabuhan (bagian 5.2).
4. Pastikan DDL `dock_ship` produksi dipakai, bukan `test-dock-ship-schema.sql`.

### 6.2 Konfigurasi JNDI

```text
JMS_JNDI_INITIAL_CONTEXT_FACTORY=com.tibco.tibjms.naming.TibjmsInitialContextFactory
JMS_JNDI_PROVIDER_URL=tibjmsnaming://ems-host:7222
JMS_JNDI_CONNECTION_FACTORY=QueueConnectionFactory
```

Nilai `JMS_JNDI_CONNECTION_FACTORY` harus sesuai nama objek yang didaftarkan admin EMS. Jika berbeda dari `QueueConnectionFactory`, sesuaikan.

### 6.3 Jalankan aplikasi

Publisher:

```bash
java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ -cp cloud-publisher-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher
```

Consumer tiap pelabuhan:

```bash
java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ -cp local-consumer-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher
```

### 6.4 12 skenario penerimaan

| # | Skenario | Langkah | Hasil yang diharapkan |
|---|---|---|---|
| 1 | Data baru | buat `dock_ship` baru pelabuhan 10 via aplikasi online | outbox `PUBLISHED`; inbox 010 `SUCCESS`; checksum sama; pelabuhan 11 tidak menerima |
| 2 | Update data | ubah data yang sama | event baru `SUCCESS`; checksum tetap sama |
| 3 | Dua update dalam satu detik | panggil `enqueueCurrentState` dua kali cepat | kedua event `SUCCESS`; data lokal = update terakhir |
| 4 | Event dobel | `UPDATE integration_outbox SET status='PENDING', next_attempt_at=NOW() WHERE event_id='<ev>'` | inbox tetap 1 baris; data tidak berubah |
| 5 | Event lama terlambat | ulangi event skenario 1 (lebih tua) | inbox `IGNORED_OLD_EVENT`; data tetap terbaru |
| 6 | Event salah pelabuhan | `UPDATE integration_outbox SET destination_queue='…HARBOR.011', status='PENDING'` | inbox 011 `REJECTED`; pesan di error queue 011; `dock_ship` 011 tidak berubah; log tidak berulang |
| 7 | Kolom dilindungi | isi `id_pkk`/`manifest_document_url` lalu kirim update dengan `NULL` | nilai lokal tetap ada |
| 8 | EMS mati | hentikan EMS, ubah data, tunggu ±1 menit | outbox `RETRY`, `retry_count` naik, `last_error` terisi; setelah EMS hidup → `PUBLISHED` dan data sampai |
| 9 | DB lokal mati | hentikan MySQL lokal, ubah data, tunggu, nyalakan | pesan tidak hilang; setelah hidup → `SUCCESS` |
| 10 | Consumer lokal mati | hentikan consumer, ubah data 3 kali, nyalakan | ketiga event diproses; data = update terakhir |
| 11 | Publisher mati saat `PROCESSING` | set `PROCESSING` + `processing_started_at` 10 menit lalu | ±60 detik jadi `RETRY`, lalu `PUBLISHED`; log berisi peringatan tertahan |
| 12 | Beban | ubah ±500 baris `dock_ship` satu pelabuhan | semua outbox `PUBLISHED`; inbox `SUCCESS` sesuai; checksum seluruh baris cocok; catat waktu total |

### 6.5 Kriteria lulus staging

- Seluruh 12 skenario sesuai hasil yang diharapkan.
- Tidak ada baris outbox tertahan di `PENDING`/`RETRY`/`PROCESSING` setelah skenario selesai.
- Tidak ada pesan berulang terus di log consumer.
- Error queue hanya berisi event yang memang ditolak.
- Log tidak memuat password database, kredensial EMS, atau payload lengkap.

---

## 7. Formulir hasil uji

Isi saat eksekusi. Satu formulir per lingkungan.

```text
Lingkungan   : ................................
Tanggal      : ................................
Penguji      : ................................
Versi artefak: cloud-publisher 0.1.0-SNAPSHOT / local-consumer 0.1.0-SNAPSHOT
Broker       : Artemis 2.31.2 / TIBCO EMS ..........
```

| Tahap / Uji | Hasil | Catatan |
|---|---|---|
| A. `mvn clean verify` 88 test | ☐ lulus ☐ gagal | |
| B. `sh .e2e/up.sh` | ☐ lulus ☐ gagal | |
| C1 data baru | ☐ lulus ☐ gagal | |
| C2 duplikat | ☐ lulus ☐ gagal | |
| C3 event terlambat | ☐ lulus ☐ gagal | |
| C4 pelabuhan lain | ☐ lulus ☐ gagal | |
| C5 data lebih baru | ☐ lulus ☐ gagal | |
| C6 kolom terlindungi | ☐ lulus ☐ gagal | |
| C7 JSON rusak | ☐ lulus ☐ gagal | |
| C8 broker mati | ☐ lulus ☐ gagal | |
| C9 DB lokal mati | ☐ lulus ☐ gagal | |
| C10 consumer mati | ☐ lulus ☐ gagal | |
| C11 outbox `PROCESSING` | ☐ lulus ☐ gagal | |
| C12 beban | ☐ lulus ☐ gagal | waktu total: ...... |
| C13 checksum cocok | ☐ lulus ☐ gagal | |
| D. 12 skenario staging | ☐ lulus ☐ gagal | |

---

## 8. Bila uji gagal

### 8.1 Urutan diagnosis

```mermaid
flowchart TD
    A[Inbox kosong?] -->|ya| B{Cek outbox}
    B -->|PENDING / RETRY| C[Publisher atau broker]
    B -->|PROCESSING| D[Publisher mati setelah klaim]
    B -->|PUBLISHED| E[Consumer tidak menerima]
    E --> F{Queue sama?}
    F -->|tidak| G[Perbaiki SITE_BRANCH_ID / SITE_HARBOR_ID]
    F -->|ya| H[Consumer mati / listener tidak terhubung]
    A -->|tidak, REJECTED| I[Lihat error_message]
    A -->|tidak, IGNORED_OLD_EVENT| J[Cek urutan: expected]
    A -->|SUCCESS tapi data beda| K[Cek DDL lokal dan COALESCE]
```

### 8.2 Perintah diagnosis

```bash
# log
tail -50 .e2e/log/consumer.log
tail -50 .e2e/log/publisher.log

# broker
docker logs dss-artemis 2>&1 | tail -30

# outbox
docker exec dss-mysql-cloud mysql -uroot -ppw -t Core_ticketing -e \
  "SELECT event_id,status,retry_count,last_error FROM integration_outbox ORDER BY created_at DESC LIMIT 10"

# inbox
docker exec dss-mysql-local mysql -uroot -ppw -t Core_ticketing -e \
  "SELECT event_id,aggregate_id,status,error_message FROM integration_inbox ORDER BY processed_at DESC LIMIT 10"
```

### 8.3 Gejala umum

| Gejala | Sebab | Tindakan |
|---|---|---|
| consumer tidak pernah menerima | queue dari `SITE_BRANCH_ID`/`SITE_HARBOR_ID` beda dari `destination_queue` | bandingkan string persis, perhatikan padding `%03d` |
| inbox `REJECTED` pelabuhan lain | `SITE_HARBOR_ID`/`SITE_BRANCH_ID` salah | perbaiki env lalu restart consumer |
| outbox `PENDING` terus | publisher tidak jalan | cek proses dan `PUBLISHER_DELAY_MS` |
| outbox `RETRY` terus | broker mati atau queue belum dibuat | buat queue, cek `last_error` |
| `last_error` = `null` queue destination | kolom `destination_queue` kosong | perbaiki baris outbox |
| data lokal tetap tua | event `IGNORED_OLD_EVENT` | periksa `source_updated_at` event vs `integration_sync_state` |
| `id_pkk` hilang | DDL lokal tidak punya kolom | sinkronkan DDL dengan produksi |
| consumer crash saat start | variabel wajib kosong | `SITE_*`, `SPRING_DATASOURCE_*`, `JMS_JNDI_*` wajib terisi |

---

## 9. Batasan uji lokal

- Artemis bukan TIBCO EMS. Perilaku redelivery, TLS, dan DLQ produksi **tidak** identik.
- `test-dock-ship-schema.sql` berisi DDL dev ASDP (MariaDB 10.4.24, 2026-12-21). Tipe kolom memengaruhi `DockShipRowMapper`; ambil ulang DDL bila DB dev berubah.
- Tidak ada tabel master cabang di repo; `branch_id` hanya angka.
- Uji beban 500 baris di laptop mengukur fungsionalitas, bukan kapasitas produksi.
