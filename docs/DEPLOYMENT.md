# Deployment per Pelabuhan

## Cloud

Jalankan satu atau lebih instance `cloud-publisher` terhadap Oracle Database 23ai cloud. Semua instance membaca `integration_outbox` dan menerbitkan event ke queue berdasarkan lokasi data:

```text
branch_id=1, harbor_id=10
-> FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010
```

Setiap koneksi JDBC menjalankan `ALTER SESSION SET NLS_SORT=BINARY NLS_COMP=BINARY` lewat `spring.datasource.hikari.connection-init-sql` agar urutan `ORDER BY id` dan perbandingan `id > ?` pada poller serta resync konsisten. Bila pemilik tabel berbeda dari user login Oracle, isi env `SPRING_DATASOURCE_HIKARI_SCHEMA`.

Trigger `trg_dock_ship_updated_at` (migrasi cloud V5) hanya dipasang di DB cloud untuk mengisi `updated_at` dengan jam WIB setiap kali baris `dock_ship` di-`UPDATE`. Di produksi, koordinasikan pemasangan V4 (indeks) dan V5 (trigger) dengan DBA serta pemilik aplikasi tiket. DB lokal tidak boleh memakai trigger ini karena `updated_at` lokal harus mengikuti nilai dari cloud.

## Server lokal

Artefak `local-consumer` sama untuk semua pelabuhan. Yang berbeda hanya konfigurasi setiap server:

```text
Pelabuhan A: SITE_BRANCH_ID=1, SITE_HARBOR_ID=10, queue=...001...010
Pelabuhan B: SITE_BRANCH_ID=1, SITE_HARBOR_ID=11, queue=...001...011
```

Untuk lingkungan staging ASDP, baik `cloud-publisher` maupun `local-consumer` memakai mode koneksi EMS langsung (`JMS_CONNECTION_FACTORY_CLASS` dan `JMS_SERVER_URL`) karena factory JNDI di server EMS staging membawa alamat internal OpenShift yang tidak terjangkau dari luar klaster. Mode JNDI tetap tersedia bila kedua variabel mode langsung dikosongkan.

Consumer memeriksa ulang `branch_id` dan `harbor_id` di payload. Event pelabuhan lain, schema tidak didukung, atau JSON rusak dicatat sebagai `REJECTED` di `integration_inbox`, diteruskan ke `DOCK_SHIP_ERROR_QUEUE` bila diisi, lalu di-acknowledge agar tidak dikirim ulang terus-menerus.

## Urutan instalasi

1. Buat queue persistent untuk setiap kombinasi cabang dan pelabuhan di TIBCO EMS (plus queue error bila dipakai).
2. Di Oracle cloud, jalankan `docs/ddl/dock_ship-oracle.sql` (bila tabel belum ada), lalu migrasi cloud V1 sampai V8 lewat `sqlplus` (`V1__create_integration_outbox.sql`, `V2__create_integration_poll_checkpoint.sql`, `V3__create_integration_poll_error.sql`, `V4__add_dock_ship_updated_at_index.sql`, `V5__create_dock_ship_updated_at_trigger.sql`, `V6__widen_dock_ship_branch_harbor.sql`, `V7__add_outbox_source_changed_at.sql`, `V8__default_dock_ship_created_at.sql`).
3. Di Oracle lokal tiap pelabuhan, jalankan `docs/ddl/dock_ship-oracle.sql` (bila belum ada), lalu migrasi lokal V1 sampai V3 lewat `sqlplus` (`V1__create_integration_inbox.sql`, `V2__create_integration_sync_state.sql`, `V3__widen_dock_ship_branch_harbor.sql`).
4. Set konfigurasi JDBC Oracle (`jdbc:oracle:thin:@//host:port/service`, kredensial, dan `SPRING_DATASOURCE_HIKARI_SCHEMA` bila perlu) serta koneksi EMS (mode langsung atau JNDI).
5. Deploy `local-consumer` pada masing-masing server lokal dengan `PropertiesLauncher` dan `-Duser.timezone=Asia/Jakarta`.
6. Deploy `cloud-publisher` dengan folder `lib/` berisi JAR client TIBCO EMS versi Jakarta:
   ```bash
   java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ -cp cloud-publisher-0.1.0-SNAPSHOT.jar \
     org.springframework.boot.loader.launch.PropertiesLauncher
   ```
7. Jalankan resync untuk pelabuhan baru setelah consumer aktif agar data historis `dock_ship` terkirim ke DB lokal.
8. Uji satu ID `dock_ship` dan cocokkan checksum 26 kolom antara cloud dan lokal.

## Catatan driver Oracle (`spring.properties`)

Kedua modul menyertakan `src/main/resources/spring.properties` berisi `spring.jdbc.getParameterType.ignore=true`. Pengaturan ini menghindari bug `OracleParameterMetaDataParser` (`IndexOutOfBoundsException`) pada `ojdbc11` 23.3 saat Spring `JdbcTemplate` mengikat parameter `null` tanpa tipe bersama literal `TIMESTAMP` pada statement `INSERT`. Jangan hapus file ini selama memakai driver `ojdbc11` versi tersebut.

## Batasan versi awal

- Arah sinkronisasi hanya cloud ke lokal.
- Hanya tabel `dock_ship` yang masuk cakupan.
- Penghapusan baris belum dipropagasikan; hanya event `UPSERT`.
- Konflik perubahan lokal tidak dikirim kembali ke cloud.
- Urutan ditentukan oleh `source_updated_at`, lalu `occurred_at` bila sama. Baris `integration_sync_state` dikunci `FOR UPDATE` agar pemrosesan per `dock_ship.id` berurutan. Penambahan `sync_version` monotonik tetap disarankan karena `occurred_at` bergantung pada jam server publisher.
- Queue, user EMS, TLS, dan dead-letter queue disiapkan administrator middleware.

## Operasional

- Pantau kedua baris `integration_poll_checkpoint` (`poller_name` = `dock_ship` dan `dock_ship_created`). Bila `last_updated_at` tertinggal jauh dari waktu WIB sekarang, periksa apakah poller macet atau mati.
- Pantau `integration_poll_error` dengan `SELECT * FROM integration_poll_error ORDER BY created_at DESC`. Perbaiki data baris yang dilewati, lalu jalankan resync untuk id tersebut. Bila muncul baris dengan `poller_name = 'dock_ship_no_date'` (`updated_at` dan `created_at` kosong), kirim baris tersebut lewat resync per id (`--sync.resync.enabled=true --sync.resync.dock-ship-id=<id>`).
- Jendela baca ulang di belakang checkpoint diatur lewat `POLLER_RESCAN_SECONDS` (default `300` detik; isi `0` untuk mematikan) agar transaksi yang commit lebih lambat dari `POLLER_LAG_SECONDS` tetap tertangkap. Saat `cloud-publisher` pertama kali jalan, baris yang berubah dalam jendela `POLLER_RESCAN_SECONDS` sebelum checkpoint awal juga ikut terkirim; initial load penuh tetap dijalankan lewat resync.
- Pantau baris outbox yang gagal permanen (status `FAILED`, batas `PUBLISHER_MAX_RETRIES`):

  ```sql
  SELECT event_id, destination_queue, retry_count, last_error FROM integration_outbox WHERE status = 'FAILED';
  ```

  Setelah penyebabnya diperbaiki, kirim ulang satu event dengan:

  ```sql
  UPDATE integration_outbox
  SET status = 'RETRY',
      retry_count = 0,
      next_attempt_at = CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0))
  WHERE event_id = :id;
  ```

- Jalankan kedua aplikasi dengan `-Duser.timezone=Asia/Jakarta`. Tanpa itu aplikasi menolak start dengan pesan yang memuat `zona waktu`.
- Gunakan perintah resync (`--sync.resync.enabled=true`) bila ada perubahan yang terlewat oleh poller atau setelah DB lokal dipulihkan.
- Pantau jumlah outbox berstatus `PENDING`, `RETRY`, dan `PROCESSING`. Baris `PROCESSING` yang melewati `PUBLISHER_PROCESSING_TIMEOUT_SECONDS` (default 300) dikembalikan otomatis ke `RETRY`.
- Pantau `integration_inbox` berstatus `REJECTED`, dead-letter queue, dan jangan mencatat password database, kredensial EMS, atau payload penuh ke log produksi.
