# Ferizy Dock Ship Sync

Implementasi sinkronisasi satu arah tabel `dock_ship` dari Oracle Database 23ai di sisi cloud ke satu server lokal Oracle 23ai per pelabuhan.

## Architecture

```text
Cloud DB (Oracle 23ai) + Outbox -> Cloud Publisher -> TIBCO EMS queue per harbor
                                                          |
             +--------------------------------------------+--------------------------------------------+
             v                                            v                                            v
       Harbor A queue                               Harbor B queue                               Harbor C queue
       Local Consumer A                             Local Consumer B                             Local Consumer C
       Local DB A (Oracle 23ai)                     Local DB B (Oracle 23ai)                     Local DB C (Oracle 23ai)
```

Repositori ini terdiri dari tiga modul Maven:

- `shared-contract`: kontrak event JSON versi 1, utilitas nama queue, `JndiEnvironment`, dan `DirectConnectionFactory`.
- `cloud-publisher`: membaca perubahan `dock_ship` per `(updated_at, id)` dan `(created_at, id)` ke `integration_outbox`, mengklaim outbox, dan menerbitkan pesan JMS persistent.
- `local-consumer`: memvalidasi pelabuhan tujuan, melakukan deduplikasi lewat inbox, dan melakukan `MERGE` upsert ke `dock_ship` lokal.

Publisher dan consumer dideploy terpisah. Semua pelabuhan memakai artefak `local-consumer` yang sama dengan perbedaan konfigurasi `SITE_BRANCH_ID`, `SITE_HARBOR_ID`, dan datasource lokal.

## Prerequisites

- Java 17
- Maven 3.9+
- Oracle Database 23ai (cloud dan lokal)
- TIBCO EMS Jakarta client libraries di lingkungan deploy (mode koneksi langsung lewat `JMS_CONNECTION_FACTORY_CLASS` + `JMS_SERVER_URL`, atau mode JNDI)

Repositori tidak menyertakan JAR proprietary TIBCO EMS. Jalankan `cloud-publisher` dan `local-consumer` memakai `PropertiesLauncher` dengan `-Dloader.path=lib/` menunjuk direktori JAR client TIBCO EMS versi Jakarta, dan selalu sertakan `-Duser.timezone=Asia/Jakarta`. Kedua aplikasi menolak start bila zona waktu JVM berbeda dari `SYNC_EXPECTED_TIME_ZONE` (default `Asia/Jakarta`).

## Build

```bash
mvn clean verify
```

## Tests

`mvn clean verify` menjalankan 107 tes unit, integrasi, dan penerimaan (28 tes penerimaan). Tes integrasi menjalankan Oracle Free 23ai (`gvenzl/oracle-free:23-slim-faststart`) dan ActiveMQ Artemis melalui Testcontainers, sehingga Docker harus aktif.

Tanpa JDK 17 lokal, jalankan dari root repositori lewat container Maven. PowerShell:

```powershell
docker run --rm -v //var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -v "${PWD}:/workspace" -v "$env:USERPROFILE\.m2\repository:/root/.m2/repository" -w /workspace maven:3.9.9-eclipse-temurin-17 mvn -B clean verify
```

macOS / Linux:

```bash
docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -v "$PWD:/workspace" -v "$HOME/.m2/repository:/root/.m2/repository" -w /workspace maven:3.9.9-eclipse-temurin-17 mvn -B clean verify
```

DDL `dock_ship` untuk tes (`src/test/resources/test-dock-ship-schema.sql` di kedua modul) disalin langsung dari [`docs/ddl/dock_ship-oracle.sql`](docs/ddl/dock_ship-oracle.sql).

## Database migrations

Format semua file SQL mengikuti aturan `sqlplus` dan `spring.sql.init.separator=/` (tiap statement diakhiri baris `/`).

- DDL `dock_ship`: `docs/ddl/dock_ship-oracle.sql`
- Cloud: `cloud-publisher/src/main/resources/db/migration/V1__create_integration_outbox.sql`, `V2__create_integration_poll_checkpoint.sql`, `V3__create_integration_poll_error.sql`, `V4__add_dock_ship_updated_at_index.sql` (koordinasikan dengan DBA), `V5__create_dock_ship_updated_at_trigger.sql` (hanya cloud; perlu persetujuan DBA di produksi)
- Lokal: `local-consumer/src/main/resources/db/migration/V1__create_integration_inbox.sql`, `V2__create_integration_sync_state.sql`

Panduan pemasangan tersedia di [`docs/DEPLOYMENT.md`](docs/DEPLOYMENT.md), contoh payload di [`docs/EVENT_EXAMPLE.json`](docs/EVENT_EXAMPLE.json), panduan setup di [`docs/SETUP.md`](docs/SETUP.md), dan panduan uji di [`docs/TESTING.md`](docs/TESTING.md) serta [`docs/MANUAL-TEST.md`](docs/MANUAL-TEST.md).

## Important design decisions

- Change capture: `cloud-publisher` memantau `dock_ship` lewat dua jalur dengan checkpoint terpisah di `integration_poll_checkpoint` (`last_id` awal `' '`): `dock_ship` membaca `(updated_at, id)` dan `dock_ship_created` membaca `(created_at, id)` untuk baris dengan `updated_at IS NULL`. Checkpoint dikunci `SELECT ... FOR UPDATE`.
- Trigger `trg_dock_ship_updated_at` (V5 cloud) hanya dipasang di DB cloud agar setiap `UPDATE` mengisi `updated_at` jam WIB; DB lokal tidak memakai trigger supaya nilai `updated_at` tetap sama dengan cloud.
- Waktu "sekarang" di seluruh SQL memakai `CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0))`. Setiap koneksi Hikari menjalankan `ALTER SESSION SET NLS_SORT=BINARY NLS_COMP=BINARY`.
- Baris rusak yang gagal dipetakan dicatat di `integration_poll_error` lalu dilewati tanpa menghentikan batch.
- Sinkronisasi hanya satu arah (cloud ke lokal), dengan queue persistent terpisah per pelabuhan.
- `dock_ship.id` bertipe `VARCHAR2(100 CHAR)` dan tidak pernah dipetakan ke angka.
- Pengurutan event memakai `source_updated_at` lalu `occurred_at` terhadap `integration_sync_state` (dikunci `FOR UPDATE`), dengan perlindungan kolom manifest (`id_pkk`, `approved_by_operator`, `manifest_approved_at`, `manifest_document_url`, `approve_manifest`, `tootlip`) dari penimpaan `NULL` lewat `COALESCE` pada `MERGE`.
- Nama kolom fisik `tootlip` dipertahankan sesuai DDL.

## Local consumer deployment example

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
JMS_SERVER_URL=tcp://ems-host:31000
```

## Integration point in the online application

Bila aplikasi bisnis ingin mengirim event instan di transaksi yang sama dengan pembaruan `dock_ship`, panggil `DockShipOutboxService.enqueueCurrentState(id, eventType)`:

```java
@Transactional
public void updateDockShip(DockShipCommand command) {
    dockShipBusinessRepository.update(command);
    dockShipOutboxService.enqueueCurrentState(command.id(), DockShipEventType.UPSERT);
}
```

Server lokal tidak boleh mengakses database cloud secara langsung.
