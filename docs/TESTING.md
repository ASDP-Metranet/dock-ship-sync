# Panduan Testing Dock Ship Sync

Testing dibagi dua tahap:

1. **Test otomatis** di laptop, memakai Docker (MySQL + ActiveMQ Artemis sebagai pengganti TIBCO EMS).
2. **Test end-to-end di staging**, memakai TIBCO EMS dan database yang sebenarnya.

---

## Tahap 1 — Test otomatis (laptop)

### Prasyarat
- Docker Desktop berjalan.
- Tidak perlu JDK/Maven lokal; build dijalankan di container.

### Langkah
1. Buka terminal di folder repository.
2. Jalankan (PowerShell; untuk macOS/Linux lihat `README.md` bagian Tests):
   ```powershell
   docker run --rm -v //var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -v "${PWD}:/workspace" -v "$env:USERPROFILE\.m2\repository:/root/.m2/repository" -w /workspace maven:3.9.9-eclipse-temurin-17 mvn -B clean verify
   ```
3. Tunggu ±3 menit. Hasil yang diharapkan: `BUILD SUCCESS` dan 88 test lulus:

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

4. Bila gagal, laporan detail ada di `*/target/surefire-reports/`.

> `src/test/resources/test-dock-ship-schema.sql` (di kedua modul) berisi DDL `dock_ship` dari DB dev ASDP. Ambil ulang bila DDL di DB dev berubah.

---
## Tahap 1b — End-to-end lokal satu perintah (tanpa TIBCO)

Harness `sh .e2e/up.sh` menjalankan seluruh rantai nyata: MySQL cloud, MySQL lokal,
ActiveMQ Artemis, `cloud-publisher`, dan `local-consumer`. Berbeda dengan test otomatis,
kedua aplikasi benar-benar jalan sebagai proses terpisah dan berkomunikasi lewat broker.

```bash
sh .e2e/up.sh     # infrastruktur + migrasi + aplikasi + skenario + tabel hasil
sh .e2e/down.sh   # hentikan dan hapus container
```

Sekali saja, agar dependensi tersedia offline di `~/.m2`:

```bash
REPO=$(cygpath -w "$PWD" 2>/dev/null || pwd)
M2=$(cygpath -w "$HOME/.m2/repository" 2>/dev/null || echo "$HOME/.m2/repository")
docker run --rm -v "$REPO":/workspace -v "$M2":/root/.m2/repository -w /workspace maven:3.9.9-eclipse-temurin-17 mvn -B -DskipTests install
```

Port yang dipakai: cloud `3307`, lokal `3308`, Artemis `61616`. Log ada di `.e2e/log/`.
Seed awal: `.e2e/cloud-seed.sql`; skenario tambahan: `.e2e/scenarios.sql`.

Hasil yang harus terlihat:

| Event | Status inbox | Arti |
|---|---|---|
| `1111…` | `SUCCESS` | data baru diterapkan |
| `1111…` dipublikasikan ulang | tetap 1 baris | dedup bekerja |
| `2222…` (lebih tua) | `IGNORED_OLD_EVENT` | urutan ditegakkan |
| `3333…` (harbor 11) | `REJECTED` | pelabuhan lain ditolak |
| `4444…` (lebih baru) | `SUCCESS` | data lokal jadi versi terbaru |

---

## Tahap 2 — Test end-to-end di staging

### 2.1 Persiapan

1. **TIBCO EMS** (oleh administrator middleware), contoh untuk dua pelabuhan:
   ```text
   create queue FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010
   create queue FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.011
   create queue FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.010
   create queue FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.011
   ```
   Pastikan queue bersifat persistent dan batas redelivery + dead-letter queue sudah diatur.
2. **Database cloud**: jalankan `V1__create_integration_outbox.sql`, `V2__add_outbox_processing_started_at.sql`, `V3__create_integration_poll_checkpoint.sql`, dan `V4__add_dock_ship_updated_at_index.sql` (koordinasikan V4 dengan DBA; lewati bila indeks setara sudah ada).
3. **Database lokal tiap pelabuhan**: jalankan `V1__create_integration_inbox.sql` lalu `V2__add_sync_state_and_inbox_error.sql`.
4. **Build JAR**: jalankan perintah Tahap 1; hasilnya di `cloud-publisher/target/` dan `local-consumer/target/`.
5. **Jalankan local-consumer** di setiap server pelabuhan (contoh pelabuhan 10):
   ```powershell
   $env:SITE_BRANCH_ID="1"; $env:SITE_HARBOR_ID="10"
   $env:DOCK_SHIP_ERROR_QUEUE="FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.010"
   $env:SPRING_DATASOURCE_URL="jdbc:mysql://localhost:3306/Core_ticketing"
   $env:SPRING_DATASOURCE_USERNAME="..."; $env:SPRING_DATASOURCE_PASSWORD="..."
   $env:JMS_JNDI_INITIAL_CONTEXT_FACTORY="com.tibco.tibjms.naming.TibjmsInitialContextFactory"
   $env:JMS_JNDI_PROVIDER_URL="tibjmsnaming://ems-host:7222"
   $env:JMS_JNDI_CONNECTION_FACTORY="QueueConnectionFactory"
   java "-Duser.timezone=Asia/Jakarta" "-Dloader.path=lib/" -cp local-consumer-0.1.0-SNAPSHOT.jar org.springframework.boot.loader.launch.PropertiesLauncher
   ```
   Queue utama dibentuk otomatis dari `SITE_BRANCH_ID` + `SITE_HARBOR_ID` (`FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010`).
   Folder `lib/` berisi JAR client TIBCO EMS versi Jakarta. Sesuaikan dengan standar deployment yang berlaku.
6. **Jalankan cloud-publisher** dengan `PropertiesLauncher`, `-Duser.timezone=Asia/Jakarta`, dan `-Dloader.path=lib/` (sama seperti consumer), memakai env datasource cloud dan JNDI yang sama.
7. Cek log kedua aplikasi: tidak ada error saat start, listener terhubung ke queue.

### 2.2 Query bantu

Cloud — status outbox:
```sql
SELECT event_id, aggregate_id, destination_queue, status, retry_count, last_error, created_at, published_at
FROM integration_outbox ORDER BY created_at DESC LIMIT 20;
```

Lokal — hasil pemrosesan:
```sql
SELECT event_id, aggregate_id, status, error_message, processed_at
FROM integration_inbox ORDER BY processed_at DESC LIMIT 20;

SELECT * FROM integration_sync_state WHERE aggregate_id = '<id>';
```

Bandingkan isi baris (jalankan di cloud dan lokal, hasilnya harus sama):
```sql
SELECT MD5(CONCAT_WS('|', id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,
  gs_shift,gs_regu,gs_rekap,dock_time,created_at,pend_hewan,pend_curah,pend_pos,updated_at,id_pkk,approved_by_operator,
  manifest_approved_at,manifest_document_url,approve_manifest,tootlip)) AS checksum
FROM dock_ship WHERE id = '<id>';
```

### 2.3 Skenario

Centang setiap skenario setelah hasilnya sesuai.

| # | Skenario | Langkah | Hasil yang diharapkan |
|---|---|---|---|
| 1 | **Data baru** | Buat `dock_ship` baru untuk pelabuhan 10 lewat aplikasi online. | Outbox `PUBLISHED`; inbox pelabuhan 10 `SUCCESS`; checksum cloud = lokal; pelabuhan 11 tidak menerima apa pun. |
| 2 | **Update data** | Ubah data yang sama lewat aplikasi online. | Event baru `SUCCESS`; checksum tetap sama. |
| 3 | **Dua update dalam satu detik** | Ubah data dua kali secepat mungkin (atau lewat script yang memanggil `enqueueCurrentState` dua kali). | Kedua event `SUCCESS`; data lokal = update terakhir. |
| 4 | **Event dobel** | Di cloud: `UPDATE integration_outbox SET status='PENDING', next_attempt_at=NOW() WHERE event_id='<event skenario 2>';` | Pesan terkirim ulang; inbox tetap 1 baris untuk event itu; data tidak berubah. |
| 5 | **Event lama datang terlambat** | Jalankan ulang event dari skenario 1 (lebih lama) dengan query skenario 4. | Inbox status `IGNORED_OLD_EVENT`; data lokal tetap versi terbaru. |
| 6 | **Event salah pelabuhan** | Ambil satu event pelabuhan 10, lalu: `UPDATE integration_outbox SET destination_queue='FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.011', status='PENDING', next_attempt_at=NOW() WHERE event_id='<id>';` | Inbox pelabuhan 11 `REJECTED` dengan `error_message` "pelabuhan lain"; pesan ada di error queue pelabuhan 11; `dock_ship` pelabuhan 11 tidak berubah; log tidak berulang terus. |
| 7 | **Kolom dilindungi** | Isi `id_pkk`/`manifest_document_url` lalu update data lain di cloud dengan kolom tersebut NULL. | Nilai `id_pkk`/`manifest_document_url` di lokal tetap ada. |
| 8 | **EMS mati** | Hentikan EMS, ubah data di cloud, tunggu ±1 menit. | Outbox `RETRY`, `retry_count` naik, `last_error` terisi. Nyalakan EMS: status menjadi `PUBLISHED` dan data sampai di lokal. |
| 9 | **Database lokal mati** | Hentikan MySQL lokal, ubah data di cloud, tunggu, nyalakan kembali. | Pesan tidak hilang (redelivery); setelah MySQL hidup data diterapkan `SUCCESS`. |
| 10 | **Consumer lokal mati** | Hentikan `local-consumer`, ubah data 3 kali, nyalakan kembali. | Ketiga event diproses; data lokal = update terakhir. |
| 11 | **Publisher mati saat PROCESSING** | Simulasi: `UPDATE integration_outbox SET status='PROCESSING', processing_started_at=DATE_SUB(NOW(), INTERVAL 10 MINUTE) WHERE event_id='<id>';` | Dalam ±60 detik status menjadi `RETRY`, lalu `PUBLISHED`; log publisher berisi peringatan "tertahan di PROCESSING". |
| 12 | **Beban** | Ubah ±500 baris `dock_ship` sekaligus untuk satu pelabuhan. | Semua outbox `PUBLISHED`; jumlah inbox `SUCCESS` sesuai; checksum seluruh baris cocok; catat waktu total. |

### 2.4 Kriteria lulus
- Semua 12 skenario sesuai hasil yang diharapkan.
- Tidak ada baris outbox yang tertahan di `PENDING`/`RETRY`/`PROCESSING` setelah skenario selesai.
- Tidak ada pesan yang berulang terus di log consumer.
- Log tidak memuat password, kredensial EMS, atau payload lengkap.
