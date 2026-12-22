# Deployment per Pelabuhan

## Cloud

Jalankan satu atau lebih instance `cloud-publisher`. Semua instance membaca tabel `integration_outbox` pada database online dan menerbitkan event ke queue berdasarkan lokasi data:

```text
branch_id=1, harbor_id=10
-> FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010
```

Perubahan bisnis dan pembuatan outbox harus berada dalam transaksi database yang sama. Dengan demikian data tidak hilang ketika database berhasil diperbarui tetapi EMS sedang tidak tersedia.

## Server lokal

Artefak `local-consumer` sama untuk semua pelabuhan. Yang berbeda hanya konfigurasi setiap server:

```text
Pelabuhan A: SITE_BRANCH_ID=1, SITE_HARBOR_ID=10, queue=...001...010
Pelabuhan B: SITE_BRANCH_ID=1, SITE_HARBOR_ID=11, queue=...001...011
```

Consumer melakukan pemeriksaan ulang `branch_id` dan `harbor_id` di dalam payload. Event untuk pelabuhan lain ditolak dan tidak ditulis ke `dock_ship` lokal. Event yang ditolak (pelabuhan lain, schema tidak didukung, JSON tidak valid) dicatat dengan status `REJECTED` di `integration_inbox`, diteruskan ke `DOCK_SHIP_ERROR_QUEUE` bila diisi, lalu di-acknowledge sehingga tidak dikirim ulang terus-menerus.

## Urutan instalasi

1. Buat queue persistent untuk setiap kombinasi cabang dan pelabuhan di TIBCO EMS.
2. Jalankan migrasi `integration_outbox`, `integration_poll_checkpoint`, indeks `dock_ship`, dan `integration_poll_error` (V1, V2, V3, V4, V5; koordinasikan V4 dengan DBA) di database cloud.
3. Jalankan migrasi `integration_inbox` dan `integration_sync_state` (V1, V2) pada setiap database lokal.
4. Konfigurasikan JNDI connection factory dan kredensial database melalui environment variable.
5. Deploy `local-consumer` pada masing-masing server lokal.
6. Deploy `cloud-publisher` dengan folder `lib/` berisi JAR client TIBCO EMS versi Jakarta menggunakan `PropertiesLauncher` (`java -Duser.timezone=Asia/Jakarta -Dloader.path=lib/ -cp cloud-publisher-0.1.0-SNAPSHOT.jar org.springframework.boot.loader.launch.PropertiesLauncher`).
7. Jalankan resync untuk pelabuhan baru setelah consumer-nya aktif agar data historis `dock_ship` terkirim ke DB lokal.
8. Uji satu ID `dock_ship` dan cocokkan seluruh kolom di cloud serta lokal.

## Batasan versi awal

- Arah sinkronisasi hanya cloud ke lokal.
- Hanya tabel `dock_ship` yang masuk scope.
- Penghapusan record belum dipropagasikan; event yang tersedia adalah `UPSERT`.
- Konflik perubahan lokal tidak dikirim kembali ke cloud.
- Urutan ditentukan oleh `source_updated_at`, lalu `occurred_at` bila sama. Event untuk `dock_ship.id` yang sama diproses bergantian karena baris `integration_sync_state` dikunci. Tetap disarankan menambahkan `sync_version BIGINT` yang selalu naik, karena `occurred_at` bergantung pada jam server publisher.
- Queue, user EMS, TLS, dan dead-letter queue disiapkan oleh administrator middleware.

## Operasional

- Pantau kedua baris `integration_poll_checkpoint` (`poller_name` = `dock_ship` dan `dock_ship_created`): bila `last_updated_at` salah satunya tertinggal jauh dari `NOW()`, periksa apakah poller macet atau mati. Pada jalur `dock_ship_created`, kolom itu berisi `created_at`.
- Pantau `integration_poll_error` dengan `SELECT * FROM integration_poll_error ORDER BY created_at DESC`. Setiap baris adalah `dock_ship` yang isinya tidak bisa dipetakan dan dilewati poller. Perbaiki datanya, lalu resync id tersebut.
- Pantau baris outbox yang gagal permanen (status `FAILED`, batas `PUBLISHER_MAX_RETRIES`):

  ```sql
  SELECT event_id,destination_queue,retry_count,last_error FROM integration_outbox WHERE status='FAILED';
  ```

  Setelah penyebabnya diperbaiki (misalnya queue belum dibuat), kirim ulang satu event dengan:

  ```sql
  UPDATE integration_outbox SET status='RETRY', retry_count=0, next_attempt_at=NOW() WHERE event_id=?;
  ```
- Jalankan kedua aplikasi dengan `-Duser.timezone=Asia/Jakarta`. Tanpa itu aplikasi menolak start dengan pesan yang memuat "zona waktu".
- DB dev ASDP adalah MariaDB 10.4. Test `cloud-publisher` berjalan di MariaDB 10.4, test `local-consumer` di MySQL 8.0.
- Gunakan perintah resync (`--sync.resync.enabled=true`) sebagai pemulihan bila ada perubahan yang terlewat oleh poller atau setelah DB lokal di-restore.
- Pantau jumlah outbox dengan status `PENDING`, `RETRY`, dan `PROCESSING`. Baris `PROCESSING` yang melewati `PUBLISHER_PROCESSING_TIMEOUT_SECONDS` (default 300) otomatis dikembalikan ke `RETRY`.
- Pantau baris `integration_inbox` berstatus `REJECTED` (kolom `error_message`).
- Pantau dead-letter queue dan kegagalan validasi lokasi.
- Simpan metrik `event_id`, `dock_ship.id`, queue tujuan, jumlah retry, dan latency.
- Jangan mencatat password database, kredensial EMS, atau seluruh payload ke log produksi.
