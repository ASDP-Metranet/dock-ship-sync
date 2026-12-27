# Ferizy Dock Ship Sync

Sinkronisasi satu arah tabel `dock_ship` dari Oracle Database 23ai di sisi cloud ke Oracle 23ai lokal di setiap pelabuhan,
lewat TIBCO EMS dengan satu queue persistent per pelabuhan.

## Arsitektur

```mermaid
flowchart TB
  APP[Aplikasi tiket] -->|INSERT / UPDATE| CDB[(Oracle cloud\ndock_ship + tabel integrasi)]
  CDB --> PUB[cloud-publisher\npoller, outbox, resync]
  PUB --> EMS[[TIBCO EMS\nFERIZY.DOCK_SHIP.BRANCH.%03d.HARBOR.%03d]]
  EMS --> C1[local-consumer pelabuhan A] --> L1[(Oracle lokal A)]
  EMS --> C2[local-consumer pelabuhan B] --> L2[(Oracle lokal B)]
```

Repositori ini terdiri dari tiga modul Maven:

- `shared-contract`: kontrak event JSON versi 1, nama queue per pelabuhan, `JndiEnvironment`, dan `DirectConnectionFactory`.
- `cloud-publisher`: mendeteksi perubahan `dock_ship`, menulisnya ke `integration_outbox`, lalu menerbitkan pesan JMS persistent ke queue pelabuhan tujuan. Juga menyediakan perintah resync.
- `local-consumer`: menerima pesan untuk satu pelabuhan, memvalidasi pelabuhan tujuan, mencegah duplikat lewat inbox, lalu menerapkan `MERGE` ke `dock_ship` lokal.

Semua pelabuhan memakai artefak `local-consumer` yang sama; yang berbeda hanya `SITE_BRANCH_ID`, `SITE_HARBOR_ID`, dan datasource lokal.
Server lokal tidak pernah mengakses database cloud secara langsung.

## Cara kerja singkat

1. **Deteksi perubahan.** `DockShipChangePoller` membaca `dock_ship` lewat dua jalur dengan checkpoint terpisah di `integration_poll_checkpoint`:
   `dock_ship` untuk baris yang `updated_at`-nya terisi, urut `(updated_at, id)`, dan `dock_ship_created` untuk baris baru yang `updated_at`-nya NULL, urut `(created_at, id)`.
   Trigger `trg_dock_ship_updated_at` (hanya di DB cloud) mengisi `updated_at` dengan jam WIB pada setiap UPDATE.
2. **Baca ulang.** Setiap siklus, kedua jalur juga membaca ulang baris di belakang checkpoint dalam jendela `POLLER_RESCAN_SECONDS` (default 300 detik),
   supaya transaksi yang commit lebih lambat dari `POLLER_LAG_SECONDS` tetap terkirim. Duplikat dicegah lewat kolom outbox `source_changed_at`.
3. **Outbox dan pengiriman.** Event masuk `integration_outbox` berstatus `PENDING`, dikirim ke queue pelabuhan, lalu menjadi `PUBLISHED`.
   Kiriman gagal diulang dengan jeda bertambah (maks. 300 detik) dan menjadi `FAILED` setelah `PUBLISHER_MAX_RETRIES` kali.
4. **Penerapan di pelabuhan.** `local-consumer` menolak event untuk pelabuhan lain (`REJECTED`, opsional ke queue error), melewati event duplikat dan event yang lebih lama,
   lalu menerapkan event terbaru dengan `MERGE`. Kolom manifest lokal tidak tertimpa nilai NULL.
5. **Baris bermasalah.** Baris yang isinya tidak bisa dipetakan, atau yang `updated_at` dan `created_at`-nya sama-sama kosong (`dock_ship_no_date`),
   dicatat di `integration_poll_error` tanpa menghentikan poller, lalu dikirim lewat resync setelah diperbaiki.

## Prasyarat

- Java 17 dan Maven 3.9+
- Oracle Database 23ai (cloud dan lokal)
- JAR client TIBCO EMS versi Jakarta di lingkungan deploy. JAR proprietary ini tidak disertakan di repositori.
- Docker, untuk test otomatis dan latihan lokal

## Build dan test

```bash
mvn -B clean verify
```

Perintah ini menjalankan 117 test (38 tes penerimaan) di atas Oracle Free 23ai (`gvenzl/oracle-free:23-slim-faststart`) dan ActiveMQ Artemis
lewat Testcontainers, jadi Docker harus aktif. Tanpa JDK 17 lokal, jalankan lewat container Maven:

```bash
docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal \
  -v "$PWD:/workspace" -v "$HOME/.m2/repository:/root/.m2/repository" -w /workspace \
  maven:3.9.9-eclipse-temurin-17 mvn -B clean verify
```

Latihan end-to-end lengkap di mesin lokal tanpa TIBCO: `bash .e2e/staging/rehearsal.sh up` (lihat `docs/TESTING.md`).

## Migrasi database

Semua file SQL dijalankan manual dengan `sqlplus`; tiap statement diakhiri baris berisi `/` saja.

| Lokasi | File | Catatan |
|---|---|---|
| Cloud dan lokal | `docs/ddl/dock_ship-oracle.sql` | Tabel `dock_ship` bila belum ada |
| Cloud | `V1__create_integration_outbox.sql` | Outbox event |
| Cloud | `V2__create_integration_poll_checkpoint.sql` | Checkpoint poller |
| Cloud | `V3__create_integration_poll_error.sql` | Baris yang dilewati poller |
| Cloud | `V4__add_dock_ship_updated_at_index.sql` | Indeks `(updated_at, id)`; koordinasikan dengan DBA |
| Cloud | `V5__create_dock_ship_updated_at_trigger.sql` | Trigger `updated_at`; perlu persetujuan DBA di produksi |
| Cloud | `V6__widen_dock_ship_branch_harbor.sql` | `branch_id`/`harbor_id` menjadi `NUMBER(10)` |
| Cloud | `V7__add_outbox_source_changed_at.sql` | Kolom `source_changed_at` dan indeksnya |
| Cloud | `V8__default_dock_ship_created_at.sql` | Default `created_at` jam WIB |
| Lokal | `V1__create_integration_inbox.sql` | Inbox (idempotensi) |
| Lokal | `V2__create_integration_sync_state.sql` | Versi terakhir per `dock_ship` |
| Lokal | `V3__widen_dock_ship_branch_harbor.sql` | `branch_id`/`harbor_id` menjadi `NUMBER(10)` |

File cloud ada di `cloud-publisher/src/main/resources/db/migration/`, file lokal di `local-consumer/src/main/resources/db/migration/`.

## Menjalankan

Kedua aplikasi dijalankan dengan `PropertiesLauncher` supaya JAR client TIBCO EMS di `lib/` ikut terbaca, dan selalu dengan `-Duser.timezone=Asia/Jakarta`
(aplikasi menolak start bila zona waktu JVM berbeda dari `SYNC_EXPECTED_TIME_ZONE`):

```bash
java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ -cp cloud-publisher-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher
```

Contoh konfigurasi satu pelabuhan:

```text
SITE_BRANCH_ID=1
SITE_HARBOR_ID=10
# Queue utama otomatis menjadi FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010
DOCK_SHIP_ERROR_QUEUE=FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.010   # opsional
SPRING_DATASOURCE_URL=jdbc:oracle:thin:@//db-lokal:1521/FREEPDB1
SPRING_DATASOURCE_USERNAME=CORE_TICKETING
SPRING_DATASOURCE_PASSWORD=...
SPRING_DATASOURCE_HIKARI_SCHEMA=CORE_TICKETING
JMS_CONNECTION_FACTORY_CLASS=com.tibco.tibjms.TibjmsConnectionFactory
JMS_SERVER_URL=tcp://<host-ems>:<port>
```

Koneksi EMS punya dua mode: **mode langsung** (`JMS_CONNECTION_FACTORY_CLASS` + `JMS_SERVER_URL`, dipakai untuk EMS staging ASDP) atau **mode JNDI**
(kedua variabel itu kosong, tiga variabel `JMS_JNDI_*` diisi). Daftar lengkap variabel ada di `docs/SETUP.md` bagian 4.

## Resync (initial load dan pemulihan)

```bash
java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ -cp cloud-publisher-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher \
  --sync.resync.enabled=true --sync.resync.branch-id=1 --sync.resync.harbor-id=10 \
  [--sync.resync.updated-since=2026-01-01T00:00:00]
# satu baris saja: --sync.resync.enabled=true --sync.resync.dock-ship-id=<id>
```

Resync memasukkan event ke outbox lalu keluar; pengiriman dilakukan `cloud-publisher` yang sedang berjalan. Opsi `updated-since` menyaring dengan
`COALESCE(updated_at, created_at)`, sehingga baris yang belum pernah diubah ikut terkirim.

## Dokumentasi

| Dokumen | Isi |
|---|---|
| [`docs/PANDUAN-PENGGUNAAN.md`](docs/PANDUAN-PENGGUNAAN.md) | Panduan penggunaan dan operasional untuk tim operasional |
| [`docs/SETUP.md`](docs/SETUP.md) | Setup lengkap: variabel lingkungan, database, build, deploy, troubleshooting |
| [`docs/DEPLOYMENT.md`](docs/DEPLOYMENT.md) | Urutan instalasi per pelabuhan dan pemantauan harian |
| [`docs/TESTING.md`](docs/TESTING.md), [`docs/MANUAL-TEST.md`](docs/MANUAL-TEST.md) | Test otomatis, latihan lokal, dan uji e2e staging |
| [`docs/e2e/LAPORAN-UJI-E2E.md`](docs/e2e/LAPORAN-UJI-E2E.md) | Laporan uji e2e Oracle dev + DB lokal + TIBCO EMS staging, dengan diagram proses |
| [`docs/TINDAK-LANJUT.md`](docs/TINDAK-LANJUT.md) | Hal yang perlu diputuskan sebelum rollout produksi |
| [`docs/EVENT_EXAMPLE.json`](docs/EVENT_EXAMPLE.json) | Contoh payload event |

## Keputusan desain penting

- Sinkronisasi hanya satu arah (cloud ke pelabuhan), dengan queue persistent terpisah per pelabuhan.
- Sumber event adalah poller (keyset dua jalur + baca ulang), bukan trigger atau CDC. Trigger di DB cloud hanya mengisi `updated_at`; DB lokal tidak memakai trigger supaya `updated_at` lokal sama dengan cloud.
- Waktu "sekarang" di SQL selalu WIB eksplisit: `CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0))`. Setiap koneksi menjalankan `ALTER SESSION SET NLS_SORT=BINARY NLS_COMP=BINARY`.
- Urutan event ditentukan `source_updated_at` lalu `occurred_at` terhadap `integration_sync_state` (dikunci `FOR UPDATE`).
- `dock_ship.id` bertipe `VARCHAR2(100 CHAR)` dan tidak pernah dipetakan ke angka. Nama kolom fisik `tootlip` dipertahankan sesuai DDL.

## Titik integrasi di aplikasi bisnis

Bila aplikasi bisnis ingin mengirim event instan di transaksi yang sama dengan pembaruan `dock_ship`, panggil
`DockShipOutboxService.enqueueCurrentState(id, eventType)`:

```java
@Transactional
public void updateDockShip(DockShipCommand command) {
    dockShipBusinessRepository.update(command);
    dockShipOutboxService.enqueueCurrentState(command.id(), DockShipEventType.UPSERT);
}
```
