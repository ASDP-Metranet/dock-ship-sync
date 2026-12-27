---
title: "Panduan Penggunaan dock-ship-sync"
subtitle: "Sinkronisasi dock_ship dari Oracle cloud ke Oracle pelabuhan lewat TIBCO EMS"
author: "Akbar"
date: "2026-12-27"
lang: id
toc-title: "Daftar Isi"
header-includes:
  - \usepackage{etoolbox}
  - \AtBeginEnvironment{longtable}{\footnotesize\sloppy}
  - \renewcommand{\_}{\textunderscore\allowbreak}
---

# Riwayat Dokumen {-}

| Versi | Tanggal | Penyusun | Keterangan |
|---|---|---|---|
| 1.0 | 2026-12-27 | Akbar | Panduan pertama setelah migrasi Oracle dan perbaikan poller (PLAN-6) |

# Pendahuluan

Panduan ini disusun bagi tim operasional, administrator basis data (DBA), dan administrator middleware ASDP untuk memasang, menjalankan, memantau, dan memulihkan layanan `dock-ship-sync` di lingkungan produksi maupun staging. Seluruh perintah, query SQL, dan nama variabel lingkungan di dalam dokumen ini diselaraskan dengan kode sumber terbaru.

| Istilah | Pengertian |
|---|---|
| DB cloud | Basis data Oracle 23ai pusat tempat aplikasi tiket menulis tabel `dock_ship`. |
| DB pelabuhan | Basis data Oracle 23ai di server pelabuhan tempat `local-consumer` menyimpan salinan `dock_ship`. |
| Outbox | Tabel `integration_outbox` di DB cloud yang menampung event perubahan sebelum dikirim ke TIBCO EMS. |
| Inbox | Tabel `integration_inbox` di DB pelabuhan yang mencatat setiap `event_id` yang pernah diproses untuk mencegah duplikasi dan merekam penolakan. |
| Checkpoint | Tabel `integration_poll_checkpoint` di DB cloud yang menyimpan posisi terakhir pembacaan poller per jalur (`dock_ship` dan `dock_ship_created`). |
| Baca ulang | Pembacaan tambahan di belakang checkpoint dalam jendela `POLLER_RESCAN_SECONDS` untuk menangkap transaksi yang commit lebih lambat dari `POLLER_LAG_SECONDS`. |
| Resync | Mode CLI pada `cloud-publisher` (`--sync.resync.enabled=true`) untuk memasukkan ulang baris `dock_ship` ke outbox saat initial load atau pemulihan. |
| Queue pelabuhan | Queue persistent TIBCO EMS tujuan masing-masing pelabuhan dengan pola `BRANCH.%03d.HARBOR.%03d` di bawah prefix `FERIZY.DOCK_SHIP`. |
| Queue error | Queue opsional (`DOCK_SHIP_ERROR_QUEUE`) untuk menampung salinan pesan yang ditolak permanen oleh `local-consumer`. |

# Gambaran Sistem

![Arsitektur sinkronisasi dock-ship-sync dari DB cloud ke DB pelabuhan lewat TIBCO EMS](panduan/diagram/01-arsitektur.png){width=100%}

`dock-ship-sync` menyinkronkan data tabel `dock_ship` secara satu arah dari DB cloud (Oracle Database 23ai) ke DB pelabuhan (Oracle Database 23ai) di masing-masing cabang dan pelabuhan melalui TIBCO EMS. Sistem terdiri dari dua layanan utama yang dibangun dari repositori yang sama: `cloud-publisher` di sisi cloud dan `local-consumer` di tiap server pelabuhan.

Di sisi cloud, `cloud-publisher` memantau perubahan tabel `dock_ship` secara berkala melalui poller, menyimpannya ke tabel `integration_outbox`, lalu menerbitkan pesan JSON ke queue pelabuhan tujuan di TIBCO EMS. Di sisi pelabuhan, `local-consumer` membaca pesan dari queue pelabuhannya sendiri, memeriksa kecocokan cabang dan pelabuhan, mencegah duplikasi lewat `integration_inbox`, dan menerapkan data terbaru ke `dock_ship` di DB pelabuhan tanpa mengakses DB cloud secara langsung.

# Persiapan

## Prasyarat

Sebelum pemasangan dilakukan, pastikan komponen berikut tersedia di server cloud dan server pelabuhan:

| Komponen | Versi / Ketentuan | Catatan |
|---|---|---|
| Java Runtime / JDK | Java 17 | Aplikasi wajib dijalankan dengan argumen `-Duser.timezone=Asia/Jakarta` |
| Basis data | Oracle Database 23ai | Berlaku untuk DB cloud dan DB pelabuhan (driver runtime `ojdbc11`) |
| Client TIBCO EMS | Versi Jakarta sesuai standar ASDP | Ditaruh di folder `lib/` di luar JAR aplikasi; tidak disertakan di repositori |
| Klien SQL | `sqlplus` | Digunakan untuk menjalankan file migrasi SQL secara manual |
| Broker TIBCO EMS | Queue persistent per pelabuhan | Disiapkan oleh administrator middleware beserta user, hak akses, batas redelivery, dan DLQ |

## Variabel lingkungan cloud-publisher

Konfigurasi `cloud-publisher` diberikan lewat variabel lingkungan. Gunakan placeholder koneksi sesuai lingkungan target.

| Variabel | Wajib | Default | Arti singkat |
|--------------------------------------|---------------|------------------|----------------------------------------|
| `SPRING_DATASOURCE_URL` | Ya | - | URL JDBC Oracle cloud (`jdbc:oracle:thin:@//<host-db>:<port>/<service>`) |
| `SPRING_DATASOURCE_USERNAME` | Ya | - | User login DB cloud |
| `SPRING_DATASOURCE_PASSWORD` | Ya | - | Password user DB cloud |
| `SPRING_DATASOURCE_HIKARI_SCHEMA` | Tidak | User login | Nama schema pemilik tabel bila berbeda dari user login |
| `JMS_CONNECTION_FACTORY_CLASS` | Mode langsung | Kosong | Kelas factory TIBCO EMS (lihat contoh di subbab Koneksi TIBCO EMS) |
| `JMS_SERVER_URL` | Mode langsung | Kosong | Alamat broker EMS (`tcp://<host-ems>:<port>`) |
| `JMS_JNDI_INITIAL_CONTEXT_FACTORY` | Mode JNDI | Kosong | Kelas InitialContextFactory JNDI |
| `JMS_JNDI_PROVIDER_URL` | Mode JNDI | Kosong | URL penyedia JNDI EMS |
| `JMS_JNDI_CONNECTION_FACTORY` | Mode JNDI | Kosong | Nama ConnectionFactory di JNDI |
| `JMS_USERNAME` | Tidak | Kosong | Username EMS bila autentikasi aktif |
| `JMS_PASSWORD` | Tidak | Kosong | Password EMS bila autentikasi aktif |
| `JMS_JNDI_EXTRA_PROPERTIES_FILE` | Tidak | Kosong | Path file `.properties` tambahan untuk JNDI/TLS |
| `PUBLISHER_DELAY_MS` | Tidak | `1000` | Jeda siklus pengiriman `OutboxPublisher` (ms) |
| `PUBLISHER_PROCESSING_TIMEOUT_SECONDS` | Tidak | `300` | Batas waktu baris `PROCESSING` sebelum dikembalikan ke `RETRY` (detik) |
| `PUBLISHER_STUCK_CHECK_DELAY_MS` | Tidak | `60000` | Jeda pengecekan `requeueStuck` (ms) |
| `PUBLISHER_MAX_RETRIES` | Tidak | `20` | Batas percobaan kirim sebelum outbox berstatus `FAILED` |
| `SYNC_EXPECTED_TIME_ZONE` | Tidak | `Asia/Jakarta` | Zona waktu wajib JVM saat start |
| `SYNC_SCHEDULING_ENABLED` | Tidak | `true` | Mengaktifkan scheduler poller dan publisher |
| `POLLER_ENABLED` | Tidak | `true` | Mengaktifkan `DockShipChangePoller` |
| `POLLER_DELAY_MS` | Tidak | `5000` | Jeda siklus poller (ms) |
| `POLLER_LAG_SECONDS` | Tidak | `10` | Jeda tunda pembacaan poller agar transaksi selesai commit (detik) |
| `POLLER_BATCH_SIZE` | Tidak | `500` | Jumlah baris maksimal per batch poller |
| `POLLER_RESCAN_SECONDS` | Tidak | `300` | Jendela baca ulang di belakang checkpoint (detik); `0` untuk mematikan |
| `RESYNC_BATCH_SIZE` | Tidak | `500` | Jumlah baris maksimal per batch perintah resync |

## Variabel lingkungan local-consumer

Artefak `local-consumer` sama untuk semua pelabuhan dan dibedakan lewat variabel berikut:

| Variabel | Wajib | Default | Arti singkat |
|--------------------------------------|---------------|------------------|----------------------------------------|
| `SITE_BRANCH_ID` | Ya | - | Kode cabang pelabuhan (angka, mendukung 4 digit seperti `1011`) |
| `SITE_HARBOR_ID` | Ya | - | Kode pelabuhan (angka); bersama cabang membentuk nama queue utama otomatis |
| `DOCK_SHIP_ERROR_QUEUE` | Tidak | Kosong | Nama queue error untuk meneruskan event `REJECTED` |
| `DOCK_SHIP_LISTENER_CONCURRENCY` | Tidak | `1-4` | Jumlah thread listener JMS paralel |
| `SYNC_EXPECTED_TIME_ZONE` | Tidak | `Asia/Jakarta` | Zona waktu wajib JVM saat start |
| `SPRING_DATASOURCE_URL` | Ya | - | URL JDBC DB pelabuhan (`jdbc:oracle:thin:@//<host-db>:<port>/<service>`) |
| `SPRING_DATASOURCE_USERNAME` | Ya | - | User login DB pelabuhan |
| `SPRING_DATASOURCE_PASSWORD` | Ya | - | Password user DB pelabuhan |
| `SPRING_DATASOURCE_HIKARI_SCHEMA` | Tidak | User login | Nama schema pemilik tabel bila berbeda dari user login |
| `JMS_CONNECTION_FACTORY_CLASS` | Mode langsung | Kosong | Kelas factory TIBCO EMS (harus berpasangan dengan `JMS_SERVER_URL`) |
| `JMS_SERVER_URL` | Mode langsung | Kosong | Alamat broker EMS (`tcp://<host-ems>:<port>`) |
| `JMS_JNDI_INITIAL_CONTEXT_FACTORY` | Mode JNDI | Kosong | Kelas InitialContextFactory JNDI |
| `JMS_JNDI_PROVIDER_URL` | Mode JNDI | Kosong | URL penyedia JNDI EMS |
| `JMS_JNDI_CONNECTION_FACTORY` | Mode JNDI | Kosong | Nama ConnectionFactory di JNDI |
| `JMS_USERNAME` | Tidak | Kosong | Username EMS bila autentikasi aktif |
| `JMS_PASSWORD` | Tidak | Kosong | Password EMS bila autentikasi aktif |
| `JMS_JNDI_EXTRA_PROPERTIES_FILE` | Tidak | Kosong | Path file `.properties` tambahan untuk JNDI/TLS |

## Koneksi TIBCO EMS

Kedua aplikasi mendukung dua mode koneksi ke TIBCO EMS:

1. **Mode langsung**: isi `JMS_CONNECTION_FACTORY_CLASS` dan `JMS_SERVER_URL` secara bersamaan. Aplikasi membuat instance `ConnectionFactory` lewat reflection tanpa JNDI. Mode ini dipakai bila alamat internal pada factory JNDI broker tidak dapat dijangkau dari server aplikasi.

```text
JMS_CONNECTION_FACTORY_CLASS=com.tibco.tibjms.TibjmsConnectionFactory
JMS_SERVER_URL=tcp://<host-ems>:<port>
```

2. **Mode JNDI**: kosongkan kedua variabel mode langsung lalu isi ketiga variabel `JMS_JNDI_*`. Mengisi hanya salah satu dari dua variabel mode langsung membuat aplikasi menolak start.

Bila broker mewajibkan autentikasi, isi `JMS_USERNAME` dan `JMS_PASSWORD`. Untuk TLS pada mode JNDI, arahkan `JMS_JNDI_EXTRA_PROPERTIES_FILE` ke file `.properties` eksternal tanpa menyimpan password di dalamnya:

```properties
com.tibco.tibjms.naming.security_protocol=ssl
com.tibco.tibjms.naming.ssl_enable_verify_host=true
com.tibco.tibjms.naming.ssl_trusted_certs=/etc/ferizy/ems-ca.pem
```

# Pemasangan

![Urutan pemasangan dock-ship-sync dari persiapan database sampai verifikasi](panduan/diagram/03-urutan-pemasangan.png){width=95%}

## Menyiapkan database cloud

Seluruh file SQL memakai garis miring `/` pada baris tersendiri sebagai penutup statement dan aman dijalankan lebih dari satu kali (idempoten).

1. Koordinasikan terlebih dahulu dengan DBA ASDP dan pemilik aplikasi tiket untuk pemasangan indeks `V4`, trigger `V5`, serta perubahan kolom pada `V6` sampai `V8` di Oracle produksi.
2. Jalankan `docs/ddl/dock_ship-oracle.sql` (lewati bila tabel `dock_ship` sudah ada), lalu jalankan 8 file migrasi di direktori `cloud-publisher/src/main/resources/db/migration/` secara berurutan pada schema target DB cloud:
   - `V1__create_integration_outbox.sql`
   - `V2__create_integration_poll_checkpoint.sql`
   - `V3__create_integration_poll_error.sql`
   - `V4__add_dock_ship_updated_at_index.sql`
   - `V5__create_dock_ship_updated_at_trigger.sql`
   - `V6__widen_dock_ship_branch_harbor.sql`
   - `V7__add_outbox_source_changed_at.sql`
   - `V8__default_dock_ship_created_at.sql`
3. Jalankan setiap file lewat `sqlplus` dengan mengirim password melalui stdin (bukan argumen perintah agar tidak tampil di daftar proses):

```bash
{
  printf 'SET DEFINE OFF SQLBLANKLINES ON\nWHENEVER SQLERROR EXIT FAILURE\n'
  printf 'CONNECT %s/"%s"@//%s:1521/%s\n' "$DB_USER" "$DB_PASS" "$DB_HOST" "$DB_SERVICE"
  cat cloud-publisher/src/main/resources/db/migration/V1__create_integration_outbox.sql
  printf '\nEXIT\n'
} | sqlplus -S -L /nolog
```

## Menyiapkan database pelabuhan

DB pelabuhan tidak boleh dipasangi trigger `trg_dock_ship_updated_at` agar kolom `updated_at` di pelabuhan selalu identik dengan nilai dari DB cloud.

1. Jalankan `docs/ddl/dock_ship-oracle.sql` (lewati bila tabel `dock_ship` sudah ada), lalu jalankan 3 file migrasi di direktori `local-consumer/src/main/resources/db/migration/` secara berurutan pada schema target DB pelabuhan lewat `sqlplus`:
   - `V1__create_integration_inbox.sql`
   - `V2__create_integration_sync_state.sql`
   - `V3__widen_dock_ship_branch_harbor.sql`
2. Pastikan ketiga tabel (`DOCK_SHIP`, `INTEGRATION_INBOX`, `INTEGRATION_SYNC_STATE`) tersedia dan presisi `BRANCH_ID` serta `HARBOR_ID` bernilai `10`.

## Menjalankan cloud-publisher

1. Salin `cloud-publisher-0.1.0-SNAPSHOT.jar` ke server cloud dan siapkan folder `lib/` berisi JAR client TIBCO EMS versi Jakarta.
2. Tetapkan variabel lingkungan DB cloud dan TIBCO EMS.
3. Jalankan aplikasi dengan `PropertiesLauncher` (jangan memakai `java -jar` karena JAR di `lib/` tidak akan dimuat) dan argumen zona waktu wajib:

```bash
java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ \
  -cp cloud-publisher-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher
```

4. Periksa log aplikasi sampai muncul `Koneksi JMS mode langsung` (atau `mode JNDI`) dan `Started CloudPublisherApplication` tanpa exception.

## Menjalankan local-consumer

1. Salin `local-consumer-0.1.0-SNAPSHOT.jar` dan folder `lib/` berisi JAR client TIBCO EMS versi Jakarta ke server pelabuhan.
2. Siapkan konfigurasi lingkungan pelabuhan dengan placeholder sesuai server target:

```text
SITE_BRANCH_ID=1
SITE_HARBOR_ID=10
DOCK_SHIP_ERROR_QUEUE=FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.010
SPRING_DATASOURCE_URL=jdbc:oracle:thin:@//<host-db-pelabuhan>:1521/<service>
SPRING_DATASOURCE_USERNAME=CORE_TICKETING
SPRING_DATASOURCE_PASSWORD=<password>
SPRING_DATASOURCE_HIKARI_SCHEMA=CORE_TICKETING
JMS_CONNECTION_FACTORY_CLASS=com.tibco.tibjms.TibjmsConnectionFactory
JMS_SERVER_URL=tcp://<host-ems>:<port>
```

3. Jalankan aplikasi dengan `PropertiesLauncher` dan `-Duser.timezone=Asia/Jakarta`:

```bash
java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ \
  -cp local-consumer-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher
```

4. Periksa log sampai muncul `Started LocalConsumerApplication` tanpa galat koneksi.

## Verifikasi setelah pemasangan

Setelah kedua layanan aktif dan resync initial load dijalankan, lakukan verifikasi pada satu ID `dock_ship` uji:

1. Cek status outbox di DB cloud:

```sql
SELECT event_id, aggregate_id, destination_queue, status, retry_count, last_error,
       created_at, published_at
FROM integration_outbox
ORDER BY created_at DESC FETCH FIRST 20 ROWS ONLY;
```

2. Cek status inbox dan sync state di DB pelabuhan:

```sql
SELECT event_id, aggregate_id, status, error_message, processed_at
FROM integration_inbox
ORDER BY processed_at DESC FETCH FIRST 20 ROWS ONLY;

SELECT aggregate_id, last_event_id, source_updated_at, occurred_at, applied_at
FROM integration_sync_state
WHERE aggregate_id = '<id-dock-ship>';
```

3. Pastikan hasil memenuhi seluruh kriteria berikut:

| Pemeriksaan | Kondisi berhasil |
|---|---|
| `integration_outbox` | Status `PUBLISHED`, `last_error` kosong (`NULL`) |
| `integration_inbox` pelabuhan tujuan | 1 baris `SUCCESS` per event |
| `integration_inbox` pelabuhan lain | Tidak ada baris untuk ID tersebut |
| `integration_sync_state` | `last_event_id`, `source_updated_at`, `occurred_at`, `applied_at` terisi |
| Isi 26 kolom `dock_ship` | Identik antara DB cloud dan DB pelabuhan |

# Penggunaan Sehari-hari

## Alur data normal

![Alur data normal sisi cloud dari DB cloud sampai TIBCO EMS](panduan/diagram/02-alur-data.png){width=85%}

![Alur data normal sisi pelabuhan dari TIBCO EMS sampai DB pelabuhan](panduan/diagram/02b-alur-data-pelabuhan.png){width=85%}

Dalam operasi harian, aplikasi tiket menulis `INSERT` dan `UPDATE` ke tabel `dock_ship` di DB cloud seperti biasa. Saat terjadi `UPDATE`, trigger `trg_dock_ship_updated_at` otomatis mengisi kolom `updated_at` dengan jam WIB saat ini.

`DockShipChangePoller` pada `cloud-publisher` membaca perubahan setiap `POLLER_DELAY_MS` (default 5000 ms) lewat dua jalur terpisah yang posisinya disimpan di `integration_poll_checkpoint`:

1. Jalur `dock_ship` membaca baris yang memiliki `updated_at`, urut `(updated_at, id)`.
2. Jalur `dock_ship_created` membaca baris baru dengan `updated_at IS NULL`, urut `(created_at, id)`.

Pembacaan ditunda sebesar `POLLER_LAG_SECONDS` (default 10 detik) agar transaksi yang sedang berjalan selesai commit lebih dulu. Setelah checkpoint maju, kedua jalur juga menjalankan **baca ulang** di belakang checkpoint dalam jendela `lag + POLLER_RESCAN_SECONDS` (default 300 detik; isi `0` untuk mematikan) supaya transaksi yang commit terlambat tetap tertangkap. Duplikasi dicegah oleh kolom `integration_outbox.source_changed_at`. Saat `cloud-publisher` pertama kali dijalankan, baris yang berubah dalam jendela `POLLER_RESCAN_SECONDS` sebelum checkpoint awal juga ikut terkirim; untuk memuat seluruh data historis tetap digunakan resync.

Setelah event masuk `integration_outbox` dengan status `PENDING`, `OutboxPublisher` mengirimnya ke queue pelabuhan di TIBCO EMS lalu mengubah statusnya menjadi `PUBLISHED`. Di server pelabuhan, `local-consumer` memvalidasi `branch_id` dan `harbor_id`, memeriksa duplikat di `integration_inbox` serta urutan versi di `integration_sync_state`, lalu menerapkan `MERGE INTO dock_ship` yang melindungi kolom manifest lokal (`id_pkk`, `approved_by_operator`, `manifest_approved_at`, `manifest_document_url`, `approve_manifest`, `tootlip`) dari nilai `NULL`.

## Menambah pelabuhan baru

![Tahapan menambahkan pelabuhan baru ke sinkronisasi dock-ship-sync](panduan/diagram/06-tambah-pelabuhan.png){width=95%}

Semua pelabuhan memakai file JAR `local-consumer` yang sama. Untuk menambahkan pelabuhan baru, jalankan langkah berikut secara berurutan:

1. Minta administrator TIBCO EMS membuat queue persistent utama dan queue error (opsional) sesuai format cabang dan pelabuhan:

```text
create queue FERIZY.DOCK_SHIP.BRANCH.<BBB>.HARBOR.<HHH>
create queue FERIZY.DOCK_SHIP.ERROR.BRANCH.<BBB>.HARBOR.<HHH>
```

   Kode di bawah tiga digit diberi nol di depan (misalnya cabang `1`, pelabuhan `10` menjadi `BRANCH.001.HARBOR.010`), sedangkan kode empat digit ditulis utuh (misalnya cabang `1011`, pelabuhan `348` menjadi `BRANCH.1011.HARBOR.348`).

2. Siapkan DB pelabuhan dengan menjalankan `docs/ddl/dock_ship-oracle.sql` (jika tabel `dock_ship` belum ada) dan migrasi lokal V1 sampai V3 lewat `sqlplus`.
3. Siapkan konfigurasi lingkungan `local-consumer` untuk pelabuhan tersebut, terutama `SITE_BRANCH_ID`, `SITE_HARBOR_ID`, koneksi DB pelabuhan, dan koneksi TIBCO EMS. Nama queue utama dibentuk otomatis dari `SITE_BRANCH_ID` dan `SITE_HARBOR_ID`.
4. Jalankan `local-consumer` dengan `PropertiesLauncher` dan `-Duser.timezone=Asia/Jakarta`, lalu pastikan log menampilkan `Started LocalConsumerApplication` tanpa galat koneksi.
5. Jalankan perintah resync per pelabuhan dari sisi cloud untuk initial load data historis.
6. Verifikasi satu ID `dock_ship` sudah masuk ke `dock_ship` dan `integration_inbox` di DB pelabuhan dengan status `SUCCESS`.

## Resync untuk initial load dan pemulihan

Resync dijalankan sebagai perintah CLI sekali jalan menggunakan JAR `cloud-publisher` dengan argumen `--sync.resync.enabled=true`. Pada mode ini, scheduler dan koneksi JMS otomatis nonaktif; resync hanya memasukkan event ke `integration_outbox`, lalu instance `cloud-publisher` yang sedang berjalan akan mengirimkannya ke TIBCO EMS.

Untuk initial load atau pemulihan satu pelabuhan (opsi `--sync.resync.updated-since` menyaring dengan `COALESCE(updated_at, created_at) >= ?` sehingga baris baru yang `updated_at`-nya `NULL` tetap ikut):

```bash
java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ \
  -cp cloud-publisher-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher \
  --sync.resync.enabled=true \
  --sync.resync.branch-id=1 \
  --sync.resync.harbor-id=10 \
  --sync.resync.updated-since=2026-12-01T00:00:00
```

Hapus argumen `--sync.resync.updated-since` bila ingin mengirim seluruh baris pada pelabuhan tersebut. Untuk mengirim ulang satu baris `dock_ship` tertentu:

```bash
java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ \
  -cp cloud-publisher-0.1.0-SNAPSHOT.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher \
  --sync.resync.enabled=true \
  --sync.resync.dock-ship-id=<id-dock-ship>
```

Perintah keluar dengan exit code `0` bila selesai tanpa galat dan mencetak jumlah event yang dibuat di log.

## Mengirim ulang event FAILED

![Diagram status baris pada tabel integration_outbox termasuk pemulihan manual dari FAILED](panduan/diagram/04-status-outbox.png){width=100%}

Kiriman ke TIBCO EMS yang gagal diulang otomatis dengan jeda bertambah (maksimal 300 detik). Setelah gagal sebanyak `PUBLISHER_MAX_RETRIES` kali (default 20), status baris di `integration_outbox` berubah menjadi `FAILED` dan tidak dikirim ulang otomatis. Untuk memulihkannya:

1. Periksa daftar event `FAILED` beserta alasan kegagalan di kolom `last_error`:

```sql
SELECT event_id, aggregate_id, destination_queue, retry_count, last_error
FROM integration_outbox
WHERE status = 'FAILED'
ORDER BY created_at DESC;
```

2. Perbaiki penyebab kegagalan (misalnya queue belum dibuat di TIBCO EMS atau hak akses user EMS belum diberikan).
3. Kembalikan status event ke `RETRY` agar diambil ulang oleh `OutboxPublisher`:

```sql
UPDATE integration_outbox
SET status = 'RETRY',
    retry_count = 0,
    next_attempt_at = CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0))
WHERE event_id = '<event_id>';
COMMIT;
```

4. Pantau kembali baris tersebut sampai statusnya berubah menjadi `PUBLISHED` dan `published_at` terisi.

## Menangani baris di integration_poll_error

Poller tidak berhenti saat menemukan baris `dock_ship` yang bermasalah; baris tersebut dicatat ke `integration_poll_error` lalu dilewati. Periksa daftar baris yang tercatat dengan query:

```sql
SELECT id, poller_name, dock_ship_id, source_changed_at, error_message, created_at
FROM integration_poll_error
ORDER BY created_at DESC;
```

Ada dua kategori temuan yang perlu dibedakan:

1. **Baris tanpa tanggal (`poller_name = 'dock_ship_no_date'`)**: kolom `updated_at` dan `created_at` keduanya `NULL` (misalnya hasil `INSERT` eksplisit `NULL` dari aplikasi lain). Baris ini dicatat satu kali tanpa masuk outbox otomatis. Kirim baris tersebut lewat resync per ID (`--sync.resync.enabled=true --sync.resync.dock-ship-id=<id>`), atau isi `created_at`/`updated_at` bila memang perlu diperbaiki di sumber.
2. **Baris gagal dipetakan (`poller_name` = `dock_ship` atau `dock_ship_created`)**: isi kolom pada baris tersebut tidak dapat dipetakan ke payload event. Perbaiki nilai kolom yang rusak pada tabel `dock_ship` di DB cloud sesuai pesan di `error_message`, lalu kirim ulang baris tersebut lewat resync per ID.

# Pemantauan

## Query pemantauan

Jalankan query berikut secara berkala pada DB cloud untuk memantau kesehatan poller dan outbox:

```sql
-- 1. Posisi checkpoint poller (bandingkan dengan jam WIB saat ini)
SELECT poller_name, last_updated_at, last_id, updated_at
FROM integration_poll_checkpoint
ORDER BY poller_name;

-- 2. Jumlah outbox per status
SELECT status, COUNT(*) AS jumlah
FROM integration_outbox
GROUP BY status
ORDER BY status;

-- 3. Daftar outbox yang gagal permanen (FAILED)
SELECT event_id, aggregate_id, destination_queue, retry_count, last_error, created_at
FROM integration_outbox
WHERE status = 'FAILED'
ORDER BY created_at DESC;

-- 4. Daftar baris bermasalah / tanpa tanggal di integration_poll_error
SELECT id, poller_name, dock_ship_id, source_changed_at, error_message, created_at
FROM integration_poll_error
ORDER BY created_at DESC FETCH FIRST 50 ROWS ONLY;
```

Pada DB pelabuhan, pantau event yang ditolak dengan query:

```sql
-- 5. Daftar event REJECTED di DB pelabuhan
SELECT event_id, aggregate_id, error_message, processed_at
FROM integration_inbox
WHERE status = 'REJECTED'
ORDER BY processed_at DESC FETCH FIRST 50 ROWS ONLY;
```

## Indikator kondisi sehat

| Indikator | Nilai normal | Tindakan bila tidak normal |
|---|---|---|
| `integration_poll_checkpoint` (`dock_ship`, `dock_ship_created`) | `updated_at` terus maju mendekati jam WIB saat ada perubahan | Periksa apakah `cloud-publisher` hidup, `POLLER_ENABLED=true`, dan koneksi DB cloud normal |
| Outbox `PENDING` / `RETRY` | Cepat turun menuju 0 | Periksa konektivitas `cloud-publisher` ke TIBCO EMS dan cek kolom `last_error` |
| Outbox `PROCESSING` | Kosong atau hanya beberapa detik | Tunggu `PUBLISHER_PROCESSING_TIMEOUT_SECONDS` (300 dtk) agar `requeueStuck` mengembalikan ke `RETRY`, lalu cek log publisher |
| Outbox `FAILED` | 0 baris | Perbaiki penyebab di `last_error` lalu jalankan `UPDATE` ke `RETRY` (lihat subbab Mengirim ulang event FAILED) |
| `integration_poll_error` | 0 baris baru | Tangani `dock_ship_no_date` atau baris rusak lalu jalankan resync per ID |
| `integration_inbox` `REJECTED` | 0 baris | Periksa `error_message`, konfigurasi `SITE_BRANCH_ID`/`SITE_HARBOR_ID`, dan isi queue error bila aktif |

# Troubleshooting

![Pohon keputusan pemulihan gangguan operasional dock-ship-sync](panduan/diagram/05-alur-pemulihan.png){width=100%}

Gunakan tabel berikut untuk mendiagnosis dan menangani gejala gangguan operasional:

| Gejala | Kemungkinan sebab | Tindakan |
|--------------------------|----------------------------------|------------------------------------------|
| Aplikasi gagal start dengan pesan zona waktu | JVM tidak dijalankan dengan `-Duser.timezone=Asia/Jakarta` | Tambahkan `-Duser.timezone=Asia/Jakarta` pada perintah start |
| Aplikasi gagal start karena konfigurasi JMS | Hanya satu dari `JMS_CONNECTION_FACTORY_CLASS` atau `JMS_SERVER_URL` yang diisi, atau variabel JNDI kosong | Isi keduanya untuk mode langsung, atau kosongkan keduanya dan isi ketiga variabel `JMS_JNDI_*` |
| `ClassNotFoundException` class TIBCO EMS | Aplikasi dijalankan dengan `java -jar` atau JAR client EMS tidak ada di `lib/` | Jalankan lewat `PropertiesLauncher` dengan `-Dloader.path=lib/` dan pastikan JAR Jakarta EMS ada di `lib/` |
| TIBCO EMS tidak terjangkau | Gangguan jaringan/broker atau `JMS_SERVER_URL` salah | Perbaiki jaringan/broker; outbox di DB cloud otomatis retry hingga `PUBLISHER_MAX_RETRIES`, lalu kirim ulang baris `FAILED` bila batas terlampaui |
| Consumer tidak menerima pesan | Queue pelabuhan belum dibuat di EMS atau `SITE_BRANCH_ID` / `SITE_HARBOR_ID` salah | Pastikan queue pelabuhan (`BRANCH.%03d.HARBOR.%03d` di bawah `FERIZY.DOCK_SHIP`) sudah dibuat sesuai konfigurasi consumer |
| DB pelabuhan mati sementara | Server/layanan DB pelabuhan terhenti | Hidupkan kembali DB pelabuhan dan pastikan `local-consumer` terhubung; bila gangguan melewati batas redelivery EMS, jalankan resync per pelabuhan |
| Outbox tertahan di `PROCESSING` | Instance `cloud-publisher` berhenti mendadak setelah mengklaim baris | Tunggu `PUBLISHER_PROCESSING_TIMEOUT_SECONDS` (default 300 dtk); `requeueStuck` mengembalikan baris ke `RETRY` secara otomatis |
| Transaksi commit terlambat lebih dari jendela baca ulang | Transaksi di DB cloud terbuka lebih lama dari `POLLER_LAG_SECONDS + POLLER_RESCAN_SECONDS` | Jalankan resync per pelabuhan (dengan `--sync.resync.updated-since`) atau per ID, dan pertimbangkan menaikkan `POLLER_RESCAN_SECONDS` |
| Data DB pelabuhan tidak berubah setelah event masuk | Event lebih lama dari versi di `integration_sync_state` (`IGNORED_OLD_EVENT`) | Bandingkan `source_updated_at` event dengan `integration_sync_state` di DB pelabuhan |
| Kolom `id_pkk` atau URL manifest hilang | Diubah eksplisit di DB lokal atau DDL tidak sesuai (event `NULL` dilindungi `COALESCE`) | Periksa DDL `dock_ship` pelabuhan dan riwayat perubahan lokal |

Jangan mencatat password database, kredensial EMS, atau payload penuh pada log produksi.

# Lampiran A. Daftar Variabel Lingkungan {-}

Tabel berikut merangkum seluruh variabel lingkungan dari `cloud-publisher` dan `local-consumer`:

| Variabel | Modul | Wajib | Default | Properti `application.yml` |
|------------------------------------|-----------------|-------------|-----------------|---------------------------------|
| `SPRING_DATASOURCE_URL` | Keduanya | Ya | - | `spring.datasource.url` |
| `SPRING_DATASOURCE_USERNAME` | Keduanya | Ya | - | `spring.datasource.username` |
| `SPRING_DATASOURCE_PASSWORD` | Keduanya | Ya | - | `spring.datasource.password` |
| `SPRING_DATASOURCE_HIKARI_SCHEMA` | Keduanya | Tidak | User koneksi | `spring.datasource.hikari.schema` |
| `JMS_CONNECTION_FACTORY_CLASS` | Keduanya | Mode langsung | Kosong | `jms.connection-factory-class` |
| `JMS_SERVER_URL` | Keduanya | Mode langsung | Kosong | `jms.server-url` |
| `JMS_JNDI_INITIAL_CONTEXT_FACTORY` | Keduanya | Mode JNDI | Kosong | `jms.jndi.initial-context-factory` |
| `JMS_JNDI_PROVIDER_URL` | Keduanya | Mode JNDI | Kosong | `jms.jndi.provider-url` |
| `JMS_JNDI_CONNECTION_FACTORY` | Keduanya | Mode JNDI | Kosong | `jms.jndi.connection-factory` |
| `JMS_USERNAME` | Keduanya | Tidak | Kosong | `jms.username` |
| `JMS_PASSWORD` | Keduanya | Tidak | Kosong | `jms.password` |
| `JMS_JNDI_EXTRA_PROPERTIES_FILE` | Keduanya | Tidak | Kosong | `jms.jndi.extra-properties-file` |
| `SYNC_EXPECTED_TIME_ZONE` | Keduanya | Tidak | `Asia/Jakarta` | `sync.expected-time-zone` |
| `PUBLISHER_DELAY_MS` | `cloud-publisher` | Tidak | `1000` | `sync.publisher-delay-ms` |
| `PUBLISHER_PROCESSING_TIMEOUT_SECONDS` | `cloud-publisher` | Tidak | `300` | `sync.processing-timeout-seconds` |
| `PUBLISHER_STUCK_CHECK_DELAY_MS` | `cloud-publisher` | Tidak | `60000` | `sync.stuck-check-delay-ms` |
| `PUBLISHER_MAX_RETRIES` | `cloud-publisher` | Tidak | `20` | `sync.max-retries` |
| `SYNC_SCHEDULING_ENABLED` | `cloud-publisher` | Tidak | `true` | `sync.scheduling.enabled` |
| `POLLER_ENABLED` | `cloud-publisher` | Tidak | `true` | `sync.poller.enabled` |
| `POLLER_DELAY_MS` | `cloud-publisher` | Tidak | `5000` | `sync.poller.delay-ms` |
| `POLLER_LAG_SECONDS` | `cloud-publisher` | Tidak | `10` | `sync.poller.lag-seconds` |
| `POLLER_BATCH_SIZE` | `cloud-publisher` | Tidak | `500` | `sync.poller.batch-size` |
| `POLLER_RESCAN_SECONDS` | `cloud-publisher` | Tidak | `300` | `sync.poller.rescan-seconds` |
| `RESYNC_BATCH_SIZE` | `cloud-publisher` | Tidak | `500` | `sync.resync.batch-size` |
| `SITE_BRANCH_ID` | `local-consumer` | Ya | - | `site.branch-id` |
| `SITE_HARBOR_ID` | `local-consumer` | Ya | - | `site.harbor-id` |
| `DOCK_SHIP_ERROR_QUEUE` | `local-consumer` | Tidak | Kosong | `sync.error-queue` |
| `DOCK_SHIP_LISTENER_CONCURRENCY` | `local-consumer` | Tidak | `1-4` | `sync.listener-concurrency` |

# Lampiran B. Daftar Migrasi Database {-}

Seluruh file SQL dijalankan manual lewat `sqlplus` (tanpa Flyway) dan bersifat idempoten:

| Lokasi | File SQL | Fungsi |
|---------------------|--------------------------------------------|------------------------------------------|
| DB cloud & DB pelabuhan | `docs/ddl/dock_ship-oracle.sql` | Membuat tabel `dock_ship` beserta indeks dasar bila belum ada |
| DB cloud | `V1__create_integration_outbox.sql` | Membuat tabel `integration_outbox` beserta indeks publish dan processing |
| DB cloud | `V2__create_integration_poll_checkpoint.sql` | Membuat tabel `integration_poll_checkpoint` (`last_id` awal `' '`) |
| DB cloud | `V3__create_integration_poll_error.sql` | Membuat tabel `integration_poll_error` untuk mencatat baris yang dilewati poller |
| DB cloud | `V4__add_dock_ship_updated_at_index.sql` | Membuat indeks `idx_dock_ship_updated_at_id` pada `dock_ship(updated_at, id)` |
| DB cloud | `V5__create_dock_ship_updated_at_trigger.sql` | Membuat trigger `trg_dock_ship_updated_at` untuk mengisi `updated_at` jam WIB saat `UPDATE` (hanya DB cloud) |
| DB cloud | `V6__widen_dock_ship_branch_harbor.sql` | Memperlebar `branch_id` dan `harbor_id` ke `NUMBER(10)` dan meng-compile ulang trigger |
| DB cloud | `V7__add_outbox_source_changed_at.sql` | Menambah kolom `source_changed_at` dan indeks `idx_outbox_source_changed` pada `integration_outbox` |
| DB cloud | `V8__default_dock_ship_created_at.sql` | Memberi default jam WIB pada kolom `dock_ship.created_at` (tanpa `NOT NULL`) |
| DB pelabuhan | `V1__create_integration_inbox.sql` | Membuat tabel `integration_inbox` untuk idempotensi dan pencatatan penolakan |
| DB pelabuhan | `V2__create_integration_sync_state.sql` | Membuat tabel `integration_sync_state` untuk penguncian per ID dan urutan versi |
| DB pelabuhan | `V3__widen_dock_ship_branch_harbor.sql` | Memperlebar `branch_id` dan `harbor_id` ke `NUMBER(10)` di DB pelabuhan (tanpa trigger) |
