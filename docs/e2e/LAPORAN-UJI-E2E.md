---
title: "Laporan Uji End-to-End dock-ship-sync"
subtitle: "Oracle dev ASDP, DB lokal pelabuhan, dan TIBCO EMS staging"
author: "Akbar"
date: "2026-12-23"
lang: id
toc-title: "Daftar Isi"
---

# Riwayat Dokumen {-}

| Versi | Tanggal | Penyusun | Keterangan |
|---|---|---|---|
| 1.0 | 2026-12-23 | Akbar | Uji e2e ulang setelah PLAN-4 |

# Pendahuluan

Dokumen ini mencatat hasil uji end-to-end ulang sistem `dock-ship-sync` setelah pelebaran kolom `branch_id` dan `harbor_id` pada tabel `dock_ship` menjadi `NUMBER(10)` (PLAN-4). Selain merekam hasil 14 pemeriksaan otomatis dan 1 observasi gangguan DB lokal, dokumen ini memaparkan alur kerja sistem beserta diagramnya agar pembaca di luar tim pengembang dapat memahami mekanisme sinkronisasi tanpa harus membaca kode sumber.

Ruang lingkup uji mencakup sinkronisasi satu arah tabel `dock_ship` dari DB dev Oracle ASDP (berperan sebagai DB cloud) ke DB lokal pelabuhan (`local-oracle`) melalui TIBCO EMS staging pada pelabuhan uji `001/123`. Seluruh skenario dijalankan menggunakan harness `.e2e/staging/` tanpa mengubah kode aplikasi maupun skrip pengujian.

| Istilah | Pengertian |
|---|---|
| DB cloud / DB dev | Basis data Oracle pusat tempat aplikasi tiket menulis tabel `dock_ship`. Dalam uji ini peran DB cloud dijalankan oleh DB dev Oracle ASDP. |
| DB lokal | Basis data Oracle pada server pelabuhan tempat `local-consumer` menyimpan salinan `dock_ship`. Dalam uji ini dijalankan di container `local-oracle`. |
| Outbox | Tabel `integration_outbox` di DB cloud yang menampung event perubahan sebelum dikirim ke TIBCO EMS. |
| Inbox | Tabel `integration_inbox` di DB lokal yang mencatat setiap `event_id` yang pernah diproses consumer untuk mencegah duplikasi dan merekam penolakan. |
| Checkpoint | Tabel `integration_poll_checkpoint` di DB cloud yang menyimpan posisi terakhir poller per jalur (`dock_ship` dan `dock_ship_created`). |
| Resync | Mode CLI pada `cloud-publisher` (`--sync.resync.enabled=true`) untuk memasukkan ulang baris `dock_ship` ke outbox saat initial load atau pemulihan data. |
| Queue pelabuhan | Queue persistent TIBCO EMS tujuan masing-masing pelabuhan dengan pola `BRANCH.%03d.HARBOR.%03d` di bawah prefix `FERIZY.DOCK_SHIP`. |
| Queue error | Queue opsional (`DOCK_SHIP_ERROR_QUEUE`) untuk menampung salinan pesan yang ditolak permanen oleh `local-consumer`. |

# Gambaran Sistem

![Arsitektur sinkronisasi dock-ship-sync dari DB cloud ke DB lokal pelabuhan lewat TIBCO EMS](diagram/01-arsitektur.png){width=100%}

`dock-ship-sync` menyinkronkan data tabel `dock_ship` secara satu arah dari DB cloud Oracle 23ai ke DB lokal Oracle 23ai di setiap pelabuhan melalui TIBCO EMS. Sistem terdiri dari tiga modul Maven: `shared-contract` (kontrak event JSON versi 1 dan pembentuk nama queue), `cloud-publisher` (poller, pengirim outbox, dan perintah resync), serta `local-consumer` (penerima pesan per pelabuhan yang menerapkan upsert ke DB lokal).

Setiap pelabuhan memakai artefak `local-consumer` yang sama dan hanya dibedakan lewat konfigurasi `SITE_BRANCH_ID` dan `SITE_HARBOR_ID`. Perubahan dari aplikasi tiket dideteksi secara bertahap di DB cloud, diterbitkan ke queue pelabuhan terkait, lalu diterapkan secara idempoten di DB lokal tanpa menimpa kolom manifest yang sudah terisi.

# Proses dalam dock-ship-sync

Bab ini merinci tujuh proses utama dalam `dock-ship-sync` sesuai implementasi pada modul `shared-contract`, `cloud-publisher`, dan `local-consumer`, serta migrasi skema Oracle cloud V1-V6 dan lokal V1-V3.

## Deteksi perubahan di DB cloud

![Alur deteksi perubahan dock_ship pada dua jalur poller di DB cloud](diagram/02-deteksi-perubahan.png){height=78%}

`DockShipChangePoller` membaca perubahan `dock_ship` secara berkala (jeda `sync.poller.delay-ms`, default 5000 ms; batas batch `sync.poller.batch-size`, default 500 baris) lewat dua jalur terpisah yang masing-masing dicatat di `integration_poll_checkpoint`:

- Jalur `dock_ship` memantau baris dengan `updated_at` terisi memakai urutan keyset `(updated_at, id)`. Trigger `trg_dock_ship_updated_at` (migrasi cloud V5) dipasang hanya di DB cloud agar setiap operasi `UPDATE` mengisi `updated_at` dengan jam WIB saat ini.
- Jalur `dock_ship_created` memantau baris baru dengan `updated_at IS NULL` memakai urutan keyset `(created_at, id)`. Jalur ini memastikan baris hasil `INSERT` yang belum pernah di-`UPDATE` tetap tersinkron.
- Setiap koneksi JDBC mengatur sesi `NLS_SORT=BINARY` dan `NLS_COMP=BINARY` lewat properti `connection-init-sql` Hikari agar urutan `ORDER BY id` selalu konsisten dengan perbandingan keyset `id > ?`.
- Baris `integration_poll_checkpoint` dikunci `SELECT ... FOR UPDATE` per `poller_name` agar hanya satu instance publisher yang memproses jalur yang sama pada satu waktu; nilai `last_id` awal berupa satu spasi `' '` karena Oracle memperlakukan string kosong sebagai `NULL`. Pembacaan ditunda selama `sync.poller.lag-seconds` (env `POLLER_LAG_SECONDS`, default 10 detik) agar transaksi yang belum commit tidak terlewat.
- Baris tanpa `branch_id` atau `harbor_id` dilewati dengan log `WARN`. Baris yang isinya gagal dipetakan (`RowContentException`) dicatat ke `integration_poll_error` lalu dilewati supaya checkpoint tetap maju. Baris valid disisipkan ke `integration_outbox` dengan status `PENDING`.

## Outbox dan pengiriman ke TIBCO EMS

![Diagram status baris pada tabel integration_outbox](diagram/03-status-outbox.png){width=100%}

`OutboxPublisher` mengambil maksimal 100 baris `integration_outbox` berstatus `PENDING` atau `RETRY` dengan `next_attempt_at` sudah melewati atau sama dengan jam WIB saat ini setiap `sync.publisher-delay-ms` (default 1000 ms):

- Setiap baris diklaim dengan mengubah status menjadi `PROCESSING` dan mencatat waktu klaim (`processing_started_at`, jam WIB saat ini), lalu dikirim ke TIBCO EMS melalui `jms.convertAndSend` dengan properti JMS `event_id`. Bila pengiriman berhasil, status berubah menjadi `PUBLISHED`, `published_at` diisi, dan `last_error` dikosongkan.
- Bila pengiriman gagal dan `retry_count + 1 < sync.max-retries` (env `PUBLISHER_MAX_RETRIES`, default 20), status kembali ke `RETRY`, `retry_count` bertambah 1, `last_error` diisi (maksimal 1000 karakter), dan `next_attempt_at` digeser dengan backoff eksponensial hingga maksimal 300 detik.
- Bila `retry_count + 1 >= sync.max-retries`, status ditetapkan menjadi `FAILED` dan log `ERROR` mencatat `event_id` agar pengiriman ulang dilakukan secara manual oleh operator setelah gangguan diperbaiki.
- Pekerjaan terjadwal `requeueStuck` berjalan setiap `sync.stuck-check-delay-ms` (default 60000 ms) untuk mengembalikan baris `PROCESSING` yang melewati batas waktu (`sync.processing-timeout-seconds`, default 300 detik) atau tanpa stempel waktu klaim ke status `RETRY`.

![Urutan pengiriman satu event di sisi cloud dari aplikasi tiket sampai TIBCO EMS](diagram/04-alur-event.png){width=100%}

![Urutan penerimaan satu event di sisi pelabuhan dari TIBCO EMS sampai commit DB lokal dan acknowledge](diagram/04b-alur-event-lokal.png){width=100%}

## Routing queue per pelabuhan

Penentuan tujuan pesan dikerjakan oleh `QueueRouter` melalui `DockShipQueueName.from(branchId, harborId)` di modul `shared-contract` dengan pola:

```text
FERIZY.DOCK_SHIP.BRANCH.%03d.HARBOR.%03d
```

Kode di bawah tiga digit diberi padding nol di depan, sedangkan kode empat digit dipertahankan utuh seperti contoh berikut:

| `branch_id` | `harbor_id` | Nama Queue |
|---|---|---|
| 1 | 123 | `FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.123` |
| 1011 | 348 | `FERIZY.DOCK_SHIP.BRANCH.1011.HARBOR.348` |

Di sisi pelabuhan, `local-consumer` membentuk nama queue yang didengarkannya secara otomatis dari `SITE_BRANCH_ID` dan `SITE_HARBOR_ID` (bean `dockShipQueueName`), sehingga tidak diperlukan konfigurasi nama queue terpisah.

## Penerimaan dan penerapan di DB lokal

![Alur keputusan penerimaan pesan di local-consumer](diagram/05-penerimaan-lokal.png){height=78%}

`DockShipListener` membaca pesan JSON dari queue pelabuhan dan meneruskannya ke `DockShipSynchronizer.synchronize` dalam satu transaksi basis data:

- Pesan JSON yang rusak atau tidak lolos `DockShipEventValidator` (misalnya versi schema tidak didukung atau `branch_id` dan `harbor_id` tidak sesuai `SITE_BRANCH_ID` dan `SITE_HARBOR_ID`) ditangani oleh `RejectedEventHandler.reject`. Event dicatat di `integration_inbox` berstatus `REJECTED`, diteruskan ke `sync.error-queue` (`DOCK_SHIP_ERROR_QUEUE`) bila diisi, lalu di-acknowledge agar tidak diulang terus-menerus.
- Untuk event valid, `integration_sync_state` baris `aggregate_id` terkait dikunci dengan `SELECT ... FOR UPDATE` supaya listener paralel (`sync.listener-concurrency`, default `1-4`) memproses ID yang sama secara berurutan. Jika `event_id` sudah tercatat di `integration_inbox`, event dikembalikan sebagai `DUPLICATE` tanpa penulisan ulang.
- `EventOrdering.isStale` membandingkan `(source_updated_at, occurred_at)` terhadap `integration_sync_state` (atau `dock_ship.updated_at` lokal bila state belum ada). Event yang lebih tua dicatat sebagai `IGNORED_OLD_EVENT` di `integration_inbox` tanpa mengubah `dock_ship`.
- Event terbaru diterapkan melalui `MERGE INTO dock_ship` yang menggunakan `COALESCE` untuk melindungi kolom manifest lokal (`id_pkk`, `approved_by_operator`, `manifest_approved_at`, `manifest_document_url`, `approve_manifest`, `tootlip`), lalu `integration_sync_state` diperbarui dan `integration_inbox` dicatat sebagai `SUCCESS`. Setelah transaksi DB lokal di-commit, pesan di-acknowledge ke TIBCO EMS. DB lokal tidak memakai trigger `trg_dock_ship_updated_at`.

## Resync untuk initial load dan pemulihan

![Alur resync satu ID dan per pelabuhan melalui CLI cloud-publisher](diagram/06-resync.png){height=78%}

`DockShipResyncService` dijalankan sebagai perintah CLI pada `cloud-publisher` dengan argumen `--sync.resync.enabled=true` (scheduler dan koneksi JMS otomatis nonaktif):

- Mode satu ID (`--sync.resync.dock-ship-id=<id>`) mengambil kondisi terkini satu baris `dock_ship` lalu memasukkannya ke `integration_outbox` dengan status `PENDING`.
- Mode per pelabuhan (`--sync.resync.branch-id` dan `--sync.resync.harbor-id`, dengan opsi `--sync.resync.updated-since` berformat `yyyy-MM-ddTHH:mm:ss`) membaca `dock_ship` secara bertahap dengan keyset `ORDER BY id` dan ukuran batch `sync.resync.batch-size` (env `RESYNC_BATCH_SIZE`, default 500) dalam transaksi per batch.
- Seluruh event yang dibuat oleh resync selanjutnya diambil dan diterbitkan ke TIBCO EMS oleh instance `cloud-publisher` yang sedang berjalan.

## Penanganan kegagalan

Sistem memisahkan kegagalan permanen dan sementara di kedua sisi agar gangguan satu baris atau jaringan tidak menghentikan sinkronisasi:

- Di DB cloud, baris rusak diisolasi ke `integration_poll_error`; gangguan sementara EMS diulang lewat status `RETRY` dengan backoff eksponensial hingga `sync.max-retries` (default 20) sebelum masuk `FAILED`; baris yang tertahan di `PROCESSING` akibat publisher berhenti mendadak dikembalikan ke `RETRY` oleh `requeueStuck` setelah `sync.processing-timeout-seconds` (default 300 detik).
- Di sisi lokal, event tidak valid atau salah pelabuhan dicatat `REJECTED` dan diteruskan ke `sync.error-queue` bila aktif. Sebaliknya, gangguan sementara seperti DB lokal tidak terjangkau dibiarkan melempar exception sehingga sesi JMS melakukan rollback dan broker mengirim ulang pesan.
- Kedua aplikasi memeriksa zona waktu JVM saat start terhadap `sync.expected-time-zone` (default `Asia/Jakarta`) dan menolak start bila tidak dijalankan dengan `-Duser.timezone=Asia/Jakarta`.

## Model data

![Model data tabel dock_ship dan tabel integrasi di DB cloud dan DB lokal](diagram/07-model-data.png){width=100%}

Skema Oracle 23ai terdiri dari tujuh tabel lintas dua basis data (migrasi cloud V1-V6 dan lokal V1-V3):

- DB cloud memiliki `dock_ship` (kolom `branch_id` dan `harbor_id` bertipe `NUMBER(10)` sejak V6, indeks `idx_dock_ship_updated_at_id` dari V4, serta trigger `trg_dock_ship_updated_at` dari V5), `integration_outbox` (V1), `integration_poll_checkpoint` (V2), dan `integration_poll_error` (V3).
- DB lokal memiliki `dock_ship` (presisi `branch_id` dan `harbor_id` `NUMBER(10)` sejak V3, tanpa trigger), `integration_inbox` (V1), dan `integration_sync_state` (V2).

# Lingkungan Uji

![Topologi uji end-to-end dengan Oracle dev ASDP, local-oracle, dan TIBCO EMS staging](diagram/08-topologi-uji.png){height=78%}

Uji dijalankan pada 23 Desember 2026 dari mesin macOS dengan Docker Desktop (alokasi memori ~7 GiB) yang terhubung ke jaringan internal ASDP melalui VPN. Aplikasi mendukung dua mode koneksi TIBCO EMS (mode langsung dan mode JNDI); seluruh pengujian ini menggunakan **mode langsung** (`JMS_CONNECTION_FACTORY_CLASS` dan `JMS_SERVER_URL`).

| Komponen | Spesifikasi / Versi | Peran dalam Uji |
|---|---|---|
| DB dev Oracle | Oracle Database versi `23.26.3.0.0` | DB cloud tempat baris uji `dock_ship`, outbox, checkpoint, poll error, dan trigger berada |
| DB lokal (`local-oracle`) | Oracle Free 23ai versi `23.26.4.0.0` (`gvenzl/oracle-free:23-slim-faststart`, `arm64`) | DB lokal pelabuhan untuk `dock_ship`, inbox, dan sync state |
| Aplikasi `cloud-publisher` dan `local-consumer` | Image `eclipse-temurin:17-jre` (`arm64`), Spring Boot `3.2.1`, Java 17, zona waktu `Asia/Jakarta` | Menjalankan poller, publisher, resync CLI, dan listener pelabuhan dalam Docker Compose (`dss-e2e`) |
| Broker TIBCO EMS staging | Client JAR `tibjms-10.2.1.jar`, mode koneksi langsung | Broker antrean pesan antara cloud dan lokal |
| Queue uji | Pelabuhan uji `001/123` (`BRANCH.001.HARBOR.123`) | Queue utama sinkronisasi pada seluruh skenario uji |

# Skenario dan Test Case

![Alur pelaksanaan pengujian end-to-end dari preflight sampai bersih-bersih](diagram/09-alur-pengujian.png){width=95%}

Seluruh pengujian dijalankan dengan urutan preflight, verifikasi migrasi, build dan start container aplikasi, eksekusi S1-S11 dan `PROBE-DBLOKAL`, penilaian akhir (`check.sh --save`), lalu bersih-bersih data uji (`cleanup.sh --yes`).

## Ringkasan Test Case

| ID TC | Kode | Ringkasan Skenario | Status |
|---|---|---|---|
| TC-E2E-01 | S1 | Baris uji baru (`updated_at NULL`) tersinkron ke DB lokal | LULUS |
| TC-E2E-02 | S2 | Perubahan baris uji memicu trigger `updated_at` WIB dan tersinkron | LULUS |
| TC-E2E-03 | S3 | Pengiriman ulang event S1 tidak menggandakan baris inbox | LULUS |
| TC-E2E-04 | S4 | Event terlambat dengan payload lama diabaikan (`IGNORED_OLD_EVENT`) | LULUS |
| TC-E2E-05 | S5 | Event pelabuhan lain ditolak (`REJECTED`) dan tidak ditulis ke lokal | LULUS |
| TC-E2E-06 | S6 | Kolom `id_pkk` dan `manifest_document_url` tidak tertimpa `NULL` | LULUS |
| TC-E2E-07 | S7 | Resync per ID dan per pelabuhan mengirim ulang event hingga `SUCCESS` | LULUS |
| TC-E2E-08 | S8 | Tiga perubahan saat consumer mati diterima setelah consumer hidup kembali | LULUS |
| TC-E2E-09 | S9 | Outbox tertahan di `PROCESSING` dikembalikan ke `RETRY` lalu `PUBLISHED` | LULUS |
| TC-E2E-10 | S10 | Baris baru tanpa `UPDATE` tetap `updated_at NULL` di dev dan tersinkron | LULUS |
| TC-E2E-11 | S11 | Publisher tahan putus jaringan lalu pulih tanpa restart container | LULUS |
| TC-E2E-12 | G1 | Log aplikasi tersedia dan bebas rahasia (`no-secrets.sh` = 0) | LULUS |
| TC-E2E-13 | G2 | Tidak ada outbox tertinggal/`FAILED`, tanpa poll error, jumlah tolak cocok | LULUS |
| TC-E2E-14 | G3 | Total `RestartCount` container publisher dan consumer sama dengan 0 | LULUS |
| TC-E2E-15 | PROBE-DBLOKAL | Observasi gangguan DB lokal mati ~30 detik lalu pulih + resync | OBSERVASI (`TERKIRIM`) |

## Detail Test Case

### TC-E2E-01 - Baris baru (`updated_at NULL`) di DB cloud tersinkron ke DB lokal

- Skenario: S1: Sisipkan satu baris uji baru dengan `updated_at NULL` untuk pelabuhan uji `001/123` agar ditangkap jalur `dock_ship_created`.
- Tujuan: Membuktikan baris `dock_ship` hasil `INSERT` awal terdeteksi oleh poller jalur `dock_ship_created`, diterbitkan ke TIBCO EMS, dan tersimpan identik di DB lokal.
- Prasyarat: Preflight lulus (`PREFLIGHT_GAGAL=0`), objek migrasi DB dev dan DB lokal terverifikasi (`BELUM=0`), container `local-consumer` dan `cloud-publisher` berjalan.
- Langkah:
  1. Sisipkan satu baris uji baru (`branch_id=1`, `harbor_id=123`) ke `dock_ship` DB dev dengan `created_at` jam WIB saat ini dan `updated_at` bernilai `NULL`.
  2. Tunggu jalur `dock_ship_created` membuat event di `integration_outbox`, publisher mengirimnya ke queue pelabuhan uji `001/123`, dan consumer mencatatnya di `integration_inbox`.
  3. Jalankan `check.sh S1` untuk memverifikasi status outbox, status inbox, dan checksum 26 kolom.
- Hasil yang diharapkan: Event S1 berstatus `PUBLISHED` di `integration_outbox`, berstatus `SUCCESS` di `integration_inbox`, dan checksum 26 kolom `dock_ship` di DB dev sama dengan DB lokal.
- Hasil aktual: `S1 LULUS outbox PUBLISHED, inbox SUCCESS, checksum dev = lokal (0D2732D4)`
- Status: LULUS

### TC-E2E-02 - Perubahan baris uji memicu trigger `updated_at` WIB dan tersinkron

- Skenario: S2: Ubah kolom `gs_regu` pada baris uji di DB dev sehingga trigger `trg_dock_ship_updated_at` mengisi `updated_at` dan jalur `dock_ship` mendeteksi perubahan.
- Tujuan: Membuktikan perubahan `UPDATE` pada `dock_ship` mengisi `updated_at` WIB, membentuk event baru, dan memperbarui `integration_sync_state` serta `dock_ship` lokal.
- Prasyarat: TC-E2E-01 selesai dan baris uji S1 sudah ada di DB dev dan DB lokal.
- Langkah:
  1. Jalankan `UPDATE dock_ship` pada baris uji untuk menukar nilai `gs_regu` (`A` menjadi `B`).
  2. Tunggu jalur `dock_ship` membuat event baru, menerbitkannya ke TIBCO EMS, dan consumer memprosesnya.
  3. Jalankan `check.sh S2` untuk memverifikasi ID event baru, status outbox dan inbox, kecocokan `integration_sync_state.source_updated_at` dengan `dock_ship.updated_at` DB dev, dan checksum 26 kolom.
- Hasil yang diharapkan: Event S2 berbeda dari S1, outbox `PUBLISHED`, inbox `SUCCESS`, `source_updated_at` lokal sama dengan `updated_at` DB dev, dan checksum 26 kolom sama.
- Hasil aktual: `S2 LULUS event b289009c-fc6d-4a0b-af8e-9610926b4004 SUCCESS, checksum sama (0D2732D4), source_updated_at=2026-12-23 12:08:13`
- Status: LULUS

### TC-E2E-03 - Pengiriman ulang event yang sama ditangani idempoten oleh inbox

- Skenario: S3: Kembalikan baris outbox event S1 ke status `PENDING` agar publisher mengirim ulang `event_id` yang sudah pernah diproses consumer.
- Tujuan: Membuktikan mekanisme deduplikasi `integration_inbox` mencegah penulisan ganda saat broker atau publisher mengirim ulang pesan yang sama.
- Prasyarat: Event S1 sudah berstatus `PUBLISHED` di DB dev dan `SUCCESS` di DB lokal.
- Langkah:
  1. Ubah baris `integration_outbox` untuk `event_id` S1 kembali ke `status='PENDING'`, `retry_count=0`, `published_at=NULL`, `processing_started_at=NULL`.
  2. Tunggu `OutboxPublisher` menerbitkan ulang event S1 hingga `PUBLISHED` dan beri waktu consumer menerima pesan duplikat.
  3. Jalankan `check.sh S3` untuk memeriksa `published_at` baru, jumlah baris `integration_inbox` untuk `event_id` S1, status inbox, dan checksum 26 kolom.
- Hasil yang diharapkan: Event S1 terbukti dikirim ulang (`PUBLISHED`), `integration_inbox` tetap berisi tepat 1 baris berstatus `SUCCESS`, dan checksum 26 kolom tetap sama.
- Hasil aktual: `S3 LULUS event S1 dikirim ulang, inbox tetap 1 baris, checksum sama (0D2732D4)`
- Status: LULUS

### TC-E2E-04 - Event terlambat diabaikan tanpa menimpa data terbaru

- Skenario: S4: Kirim event sintetis dengan `event_id` baru tetapi membawa payload versi lama dari event S1.
- Tujuan: Membuktikan `EventOrdering.isStale` menolak pembaruan dari event yang lebih lama dibanding versi terbaru di `integration_sync_state`.
- Prasyarat: Baris uji di DB lokal sudah memuat versi S2 yang lebih baru dari S1.
- Langkah:
  1. Sisipkan baris sintetis baru ke `integration_outbox` menggunakan salinan payload event S1 dengan `event_id` baru.
  2. Tunggu event berstatus `PUBLISHED` dan masuk ke `integration_inbox`.
  3. Jalankan `check.sh S4` untuk memeriksa status outbox, status inbox, dan checksum 26 kolom.
- Hasil yang diharapkan: Outbox berstatus `PUBLISHED`, inbox mencatat `IGNORED_OLD_EVENT`, dan checksum 26 kolom tetap mengikuti data terbaru.
- Hasil aktual: `S4 LULUS inbox IGNORED_OLD_EVENT, checksum tetap sama (0D2732D4)`
- Status: LULUS

### TC-E2E-05 - Event pelabuhan lain ditolak permanen

- Skenario: S5: Kirim event sintetis ke queue pelabuhan uji `001/123` tetapi dengan `data.harbor_id=124` dan ID baris baru.
- Tujuan: Membuktikan `DockShipEventValidator` dan `RejectedEventHandler` menolak event milik pelabuhan lain, mencatatnya di inbox dan log, tanpa menulis ke `dock_ship` lokal.
- Prasyarat: `local-consumer` berjalan untuk `SITE_BRANCH_ID=1`, `SITE_HARBOR_ID=123`.
- Langkah:
  1. Catat jumlah baris log `Event dock_ship ditolak` di `consumer.log`, lalu sisipkan event sintetis ke `integration_outbox` menuju queue `001/123` dengan `data.harbor_id=124` dan ID uji baru.
  2. Tunggu event `PUBLISHED` dan masuk `integration_inbox`.
  3. Jalankan `check.sh S5` untuk memeriksa status inbox, isi `error_message`, ketiadaan ID di `dock_ship` lokal, dan penambahan log penolakan.
- Hasil yang diharapkan: Inbox berstatus `REJECTED` dengan pesan memuat `pelabuhan lain`, ID baru tidak ada di `dock_ship` lokal, dan baris log `Event dock_ship ditolak` bertambah tepat 1.
- Hasil aktual: `S5 LULUS REJECTED dengan 'pelabuhan lain', id tidak ada di lokal, log ditolak bertambah 1`
- Status: LULUS

### TC-E2E-06 - Kolom manifest lokal terlindungi dari nilai `NULL`

- Skenario: S6: Isi `id_pkk` dan `manifest_document_url` pada baris uji lalu kirim event sintetis yang lebih baru dengan kedua kolom tersebut bernilai `NULL`.
- Tujuan: Membuktikan klausa `COALESCE` pada `MERGE INTO dock_ship` mempertahankan kolom manifest lokal saat event berikutnya membawa nilai `NULL`.
- Prasyarat: Baris uji S1 sudah tersinkron di DB lokal.
- Langkah:
  1. Perbarui `id_pkk` (`PKK-E2E-001`) dan `manifest_document_url` (URL dokumen manifest uji) pada baris uji di DB dev dan tunggu tersinkron ke DB lokal.
  2. Sisipkan event sintetis ke `integration_outbox` dengan `occurred_at` maju 1 detik serta `data.id_pkk=NULL` dan `data.manifest_document_url=NULL`.
  3. Tunggu event `PUBLISHED` dan masuk inbox, lalu jalankan `check.sh S6`.
- Hasil yang diharapkan: Event sintetis berstatus `SUCCESS` di `integration_inbox`, dan nilai `id_pkk` serta `manifest_document_url` di DB lokal tetap sama dengan DB dev.
- Hasil aktual: `S6 LULUS event SUCCESS; id_pkk dan manifest_document_url lokal sama dengan dev`
- Status: LULUS

### TC-E2E-07 - Resync per ID dan per pelabuhan berhasil menyinkronkan ulang

- Skenario: S7: Jalankan perintah CLI resync untuk satu ID dan untuk satu pelabuhan sejak waktu mulai pengujian.
- Tujuan: Membuktikan mode resync CLI keluar dengan exit code 0, membuat event di `integration_outbox`, dan seluruh event diproses hingga `SUCCESS`.
- Prasyarat: Instance `cloud-publisher` dan `local-consumer` aktif; baris uji sudah ada di DB dev.
- Langkah:
  1. Jalankan `apps.sh resync --id <TEST_ID>` dan catat exit code serta lognya.
  2. Jalankan `apps.sh resync --harbor --since <RUN_STARTED_AT>` dan catat exit code serta lognya.
  3. Tunggu minimal 2 event hasil resync berstatus `PUBLISHED` dan masuk `integration_inbox`, lalu jalankan `check.sh S7`.
- Hasil yang diharapkan: Kedua perintah resync keluar dengan exit code 0 (`Resync selesai: 1 event dibuat` per ID dan minimal 1 event per pelabuhan), kedua event `PUBLISHED` dan `SUCCESS`, serta checksum 26 kolom sama.
- Hasil aktual: `S7 LULUS dua resync exit 0 (per id: 1 event, per pelabuhan: 1 event), 2 event SUCCESS, checksum sama (0D2732D4)`
- Status: LULUS

### TC-E2E-08 - Antrean event saat consumer berhenti diproses setelah consumer hidup lagi

- Skenario: S8: Hentikan `local-consumer`, buat tiga perubahan baris uji berturut-turut sampai ketiganya terbit ke TIBCO EMS, lalu nyalakan lagi `local-consumer`.
- Tujuan: Membuktikan pesan tetap tersimpan di queue persistent TIBCO EMS selama consumer mati dan seluruhnya diproses tanpa penolakan setelah consumer aktif kembali.
- Prasyarat: Baris uji ada di DB dev dan `cloud-publisher` berjalan.
- Langkah:
  1. Hentikan container `local-consumer` dengan `apps.sh stop consumer`.
  2. Lakukan `UPDATE` `gs_regu` pada baris uji sebanyak 3 kali berturut-turut dan pastikan ketiga event mencapai status `PUBLISHED` di outbox.
  3. Nyalakan kembali `local-consumer` dengan `apps.sh start consumer`, tunggu ketiga event masuk `integration_inbox`, lalu jalankan `check.sh S8`.
- Hasil yang diharapkan: Ketiga event berstatus `PUBLISHED` dan masuk inbox sebagai `SUCCESS` atau `IGNORED_OLD_EVENT` tanpa `REJECTED`, serta checksum akhir 26 kolom sama.
- Hasil aktual: `S8 LULUS 3 event diterima setelah consumer hidup lagi, tanpa REJECTED, checksum akhir sama (0D2732D4)`
- Status: LULUS

### TC-E2E-09 - Outbox tertahan di `PROCESSING` dipulihkan oleh `requeueStuck`

- Skenario: S9: Simulasikan event yang tertahan di status `PROCESSING` selama 10 menit agar dipulihkan otomatis ke `RETRY` lalu dikirim ulang.
- Tujuan: Membuktikan pekerjaan terjadwal `requeueStuck` mengembalikan outbox yang tertahan melebihi `sync.processing-timeout-seconds` tanpa menimbulkan duplikasi di inbox.
- Prasyarat: Event terakhir S8 sudah tercatat di `integration_outbox` dan `integration_inbox`.
- Langkah:
  1. Catat jumlah kemunculan `tertahan di PROCESSING` di `publisher.log`.
  2. Ubah baris outbox event terakhir S8 menjadi `status='PROCESSING'` dengan `processing_started_at` dimundurkan 600 detik.
  3. Tunggu event kembali berstatus `PUBLISHED`, lalu jalankan `check.sh S9`.
- Hasil yang diharapkan: Event kembali `PUBLISHED`, log publisher mencatat pesan baru `tertahan di PROCESSING`, dan `integration_inbox` tetap berisi 1 baris untuk event tersebut.
- Hasil aktual: `S9 LULUS event kembali PUBLISHED, log 'tertahan di PROCESSING' muncul, inbox tetap 1 baris`
- Status: LULUS

### TC-E2E-10 - Jalur `dock_ship_created` menyinkronkan baris `updated_at NULL` tanpa `UPDATE`

- Skenario: S10: Sisipkan baris uji baru kedua dengan `updated_at NULL` dan biarkan tanpa `UPDATE` untuk menguji jalur `dock_ship_created` secara terisolasi.
- Tujuan: Membuktikan baris yang tidak pernah di-`UPDATE` tetap memiliki `updated_at NULL` di DB dev, menghasilkan tepat 1 event outbox, dan tersinkron identik ke DB lokal.
- Prasyarat: Kedua aplikasi aktif dan jalur `dock_ship_created` berjalan.
- Langkah:
  1. Sisipkan baris uji baru kedua (`branch_id=1`, `harbor_id=123`) ke `dock_ship` DB dev dengan `updated_at NULL` dan `created_at` jam WIB saat ini.
  2. Tunggu event masuk `integration_outbox` (`PUBLISHED`) dan `integration_inbox` (`SUCCESS`).
  3. Jalankan `check.sh S10` untuk memeriksa `updated_at` tetap `NULL` di DB dev, jumlah event outbox tepat 1, status inbox `SUCCESS`, dan checksum 26 kolom.
- Hasil yang diharapkan: `updated_at` tetap `NULL` di DB dev, tepat 1 event `PUBLISHED`, inbox `SUCCESS`, dan checksum 26 kolom DB dev sama dengan DB lokal.
- Hasil aktual: `S10 LULUS updated_at tetap NULL di dev, 1 event PUBLISHED, inbox SUCCESS, checksum dev = lokal (4A64CD11)`
- Status: LULUS

### TC-E2E-11 - Publisher pulih otomatis setelah jaringan terputus sementara

- Skenario: S11: Putus jaringan container `cloud-publisher`, ubah baris uji di DB dev saat jaringan terputus, lalu sambung kembali jaringan.
- Tujuan: Membuktikan `cloud-publisher` tidak crash (`RestartCount` tetap 0) saat koneksi ke DB dev dan EMS terputus, dan segera melanjutkan sinkronisasi setelah jaringan pulih.
- Prasyarat: Kedua aplikasi berjalan dalam container `dss-e2e`.
- Langkah:
  1. Catat `RestartCount` container `cloud-publisher` dan jumlah baris `integration_outbox` untuk baris uji, lalu putus jaringan publisher (`apps.sh net-off publisher`) dan tunggu 20 detik.
  2. Ubah baris uji di DB dev, tunggu 40 detik, dan catat jumlah baris `integration_outbox` selama jaringan terputus.
  3. Sambungkan kembali jaringan (`apps.sh net-on publisher`), tunggu event baru `PUBLISHED` dan masuk inbox, lalu jalankan `check.sh S11`.
- Hasil yang diharapkan: Jumlah outbox tidak bertambah selama jaringan putus, event baru `PUBLISHED` dan masuk inbox (`SUCCESS`/`IGNORED_OLD_EVENT`) setelah pulih, `RestartCount` tetap sama, dan checksum 26 kolom sama.
- Hasil aktual: `S11 LULUS outbox tetap saat putus (10), event 37eb3e0d-b7f3-4c80-8f11-5cd45cf39115 SUCCESS setelah pulih, RestartCount publisher tetap 0, checksum sama (0D2732D4)`
- Status: LULUS

### TC-E2E-12 - Pemeriksaan kebersihan log dan larangan kebocoran rahasia

- Skenario: G1: Periksa keberadaan log aplikasi dan pindai seluruh artefak keluaran terhadap kebocoran rahasia.
- Tujuan: Membuktikan password DB dan kredensial EMS tidak tercatat di log maupun file keluaran.
- Prasyarat: Skenario S1-S11 telah berjalan dan menghasilkan `publisher.log` serta `consumer.log`.
- Langkah:
  1. Pastikan `publisher.log` dan `consumer.log` tersedia di direktori keluaran.
  2. Jalankan `no-secrets.sh` melalui `check.sh G1`.
- Hasil yang diharapkan: Log aplikasi tersedia dan `no-secrets.sh` melaporkan `TEMUAN=0`.
- Hasil aktual: `G1 LULUS no-secrets.sh TEMUAN=0, log aplikasi ada`
- Status: LULUS

### TC-E2E-13 - Konsistensi outbox, poll error, dan pencatatan penolakan

- Skenario: G2: Verifikasi tidak ada sisa outbox tertunda atau gagal, tidak ada error polling untuk ID uji, dan jumlah log penolakan cocok dengan inbox `REJECTED`.
- Tujuan: Membuktikan seluruh event uji tuntas diproses dan tidak ada anomali yang terlewat di tabel integrasi.
- Prasyarat: Skenario S1-S11 telah selesai dijalankan.
- Langkah:
  1. Periksa jumlah `integration_outbox` untuk queue pelabuhan uji yang masih berstatus `PENDING`, `RETRY`, `PROCESSING`, atau `FAILED`.
  2. Periksa keberadaan tabel `integration_poll_error` dan pastikan 0 baris untuk seluruh ID uji.
  3. Bandingkan tambahan baris log `Event dock_ship ditolak` dengan tambahan baris `integration_inbox` berstatus `REJECTED`.
- Hasil yang diharapkan: Outbox tertinggal = 0, outbox `FAILED` = 0, `integration_poll_error` untuk ID uji = 0, dan tambahan log penolakan sama dengan tambahan inbox `REJECTED` (masing-masing 1 dari S5).
- Hasil aktual: `G2 LULUS tidak ada outbox tertinggal atau FAILED, tidak ada integration_poll_error untuk id uji; baris log ditolak (1) = inbox REJECTED (1)`
- Status: LULUS

### TC-E2E-14 - Stabilitas container aplikasi tanpa restart

- Skenario: G3: Periksa total `RestartCount` container `cloud-publisher` dan `local-consumer` selama seluruh pengujian.
- Tujuan: Membuktikan kedua aplikasi berjalan stabil dari awal hingga akhir tanpa crash atau restart otomatis.
- Prasyarat: Seluruh skenario uji telah selesai dijalankan.
- Langkah:
  1. Jalankan `apps.sh restarts` melalui `check.sh G3` untuk menjumlahkan `RestartCount` container `cloud-publisher` dan `local-consumer`.
- Hasil yang diharapkan: Total `RestartCount` sama dengan 0.
- Hasil aktual: `G3 LULUS total RestartCount publisher + consumer = 0`
- Status: LULUS

### TC-E2E-15 - Observasi gangguan DB lokal mati sementara (`PROBE-DBLOKAL`)

- Skenario: `PROBE-DBLOKAL`: Hentikan container `local-oracle` selama 30 detik tepat setelah mengubah baris uji di DB dev, lalu nyalakan kembali dan jalankan resync pemulihan.
- Tujuan: Mengamati perilaku redelivery TIBCO EMS dan `local-consumer` saat DB lokal tidak tersedia selama ±30 detik (observasi, tidak dihitung lulus/gagal).
- Prasyarat: Skenario S1-S11 selesai; `local-oracle`, `cloud-publisher`, dan `local-consumer` aktif.
- Langkah:
  1. Ubah baris uji di DB dev lalu segera hentikan container `local-oracle` selama 30 detik.
  2. Nyalakan kembali `local-oracle` lewat `apps.sh up-db`, tunggu event `PUBLISHED`, lalu amati apakah event muncul di `integration_inbox` berstatus `SUCCESS` (`TERKIRIM`) atau tidak (`HILANG`), serta hitung error koneksi DB di `consumer.log`.
  3. Jalankan `apps.sh resync --id <TEST_ID>` untuk memastikan pemulihan data tetap tuntas.
- Hasil yang diharapkan: Hasil observasi tercatat sebagai `TERKIRIM` atau `HILANG`, dan resync pemulihan berhasil menyinkronkan baris uji.
- Hasil aktual: `PROBE-DBLOKAL HASIL=TERKIRIM log_gagal_db=0 event=6604f1e3-f0ce-4449-97a8-3e1cb8f557e5`
- Status: OBSERVASI (`TERKIRIM`)

# Hasil Uji

Pengujian ulang pada 23 Desember 2026 menghasilkan **14 dari 14 pemeriksaan LULUS (`GAGAL=0`)** dengan total `RestartCount` container `cloud-publisher` = 0 dan `local-consumer` = 0. Setelah pengujian selesai, bersih-bersih data uji (`cleanup.sh --yes`) menghapus seluruh baris uji dari DB dev dan DB lokal hingga `cleanup.sh --verify` melaporkan `SISA=0`.

| Kategori | Jumlah | Keterangan |
|---|---|---|
| Pemeriksaan fungsional (S1-S11) | 11 / 11 LULUS | Seluruh checksum 26 kolom cocok antara DB dev dan DB lokal |
| Pemeriksaan gerbang operasional (G1-G3) | 3 / 3 LULUS | `no-secrets.sh` = 0 temuan, 0 outbox tertinggal/`FAILED`, 0 restart |
| Observasi gangguan (`PROBE-DBLOKAL`) | `TERKIRIM` | Event tetap masuk inbox lokal dengan `log_gagal_db=0` setelah DB lokal mati ±30 detik |

Arti hasil `PROBE-DBLOKAL`: nilai `TERKIRIM` pada pengujian ini **hanya membuktikan bahwa gangguan DB lokal berdurasi sekitar 30 detik aman** karena pesan masih tertahan atau dikirim ulang hingga DB lokal kembali aktif. Untuk gangguan DB lokal yang lebih lama dari batas `maxRedelivery` di TIBCO EMS, pesan dapat habis jatah pengiriman ulangnya atau dipindahkan ke dead-letter queue (DLQ); dalam kondisi tersebut pemulihan data tetap harus mengandalkan perintah resync CLI.

# Temuan dan Tindak Lanjut

Tidak ditemukan kegagalan aplikasi, migrasi, maupun harness pada putaran pengujian ini. Seluruh 14 pemeriksaan lulus pada percobaan pertama dengan data uji bersih dan tanpa kebocoran rahasia.

Beberapa pekerjaan lintas tim tetap terbuka sebelum rollout produksi sebagaimana dirangkum pada `docs/TINDAK-LANJUT.md`:

- Pencocokan `docs/ddl/dock_ship-oracle.sql` dengan DDL `dock_ship` produksi milik tim migrasi data Ferizy.
- Persetujuan DBA ASDP dan pemilik aplikasi tiket untuk pemasangan indeks V4 (`idx_dock_ship_updated_at_id`), trigger V5 (`trg_dock_ship_updated_at`), dan pelebaran kolom V6 di Oracle produksi.
- Konfirmasi konfigurasi `maxRedelivery` dan dead-letter queue tiap queue pelabuhan kepada administrator TIBCO EMS, serta pembuatan queue utama dan queue error untuk seluruh kombinasi cabang-pelabuhan produksi (termasuk kode cabang empat digit seperti `BRANCH.1011`).
- Perbaikan pengecekan memori pada `.e2e/staging/rehearsal.sh` agar memeriksa memori Docker yang tersedia, bukan memori total.

# Lampiran A. Hasil check-final.txt {-}

```text
S1 LULUS outbox PUBLISHED, inbox SUCCESS, checksum dev = lokal (0D2732D4)
S2 LULUS event b289009c-fc6d-4a0b-af8e-9610926b4004 SUCCESS, checksum sama (0D2732D4), source_updated_at=2026-12-23 12:08:13
S3 LULUS event S1 dikirim ulang, inbox tetap 1 baris, checksum sama (0D2732D4)
S4 LULUS inbox IGNORED_OLD_EVENT, checksum tetap sama (0D2732D4)
S5 LULUS REJECTED dengan 'pelabuhan lain', id tidak ada di lokal, log ditolak bertambah 1
S6 LULUS event SUCCESS; id_pkk dan manifest_document_url lokal sama dengan dev
S7 LULUS dua resync exit 0 (per id: 1 event, per pelabuhan: 1 event), 2 event SUCCESS, checksum sama (0D2732D4)
S8 LULUS 3 event diterima setelah consumer hidup lagi, tanpa REJECTED, checksum akhir sama (0D2732D4)
S9 LULUS event kembali PUBLISHED, log 'tertahan di PROCESSING' muncul, inbox tetap 1 baris
S10 LULUS updated_at tetap NULL di dev, 1 event PUBLISHED, inbox SUCCESS, checksum dev = lokal (4A64CD11)
S11 LULUS outbox tetap saat putus (10), event 37eb3e0d-b7f3-4c80-8f11-5cd45cf39115 SUCCESS setelah pulih, RestartCount publisher tetap 0, checksum sama (0D2732D4)
G1 LULUS no-secrets.sh TEMUAN=0, log aplikasi ada
G2 LULUS tidak ada outbox tertinggal atau FAILED, tidak ada integration_poll_error untuk id uji; baris log ditolak (1) = inbox REJECTED (1)
G3 LULUS total RestartCount publisher + consumer = 0
MODE docker project=dss-e2e restart_publisher=0 restart_consumer=0
PROBE-DBLOKAL HASIL=TERKIRIM log_gagal_db=0 event=6604f1e3-f0ce-4449-97a8-3e1cb8f557e5
INFO outbox per destination_queue dan status untuk queue selain pelabuhan uji (tidak dihitung):
INFO   (tidak ada)
INFO outbox FAILED per destination_queue (tidak dihitung di sini; G2 memeriksa queue pelabuhan uji):
INFO   (tidak ada)
INFO integration_poll_error (semua id): 0 baris
GAGAL=0
```

# Lampiran B. Cara Menjalankan Ulang {-}

## Menjalankan ulang uji end-to-end {-}

Pastikan VPN tersambung, `.e2e/staging/staging.env` terisi, dan JAR client TIBCO EMS berada di `.e2e/staging/lib/`, lalu jalankan dari root repositori:

```bash
bash .e2e/staging/apps.sh up-db
bash .e2e/staging/preflight.sh | tee .e2e/staging/out/preflight-e.txt
bash .e2e/staging/migrate.sh --verify dev
bash .e2e/staging/migrate.sh local
bash .e2e/staging/migrate.sh --verify local | tee .e2e/staging/out/migrasi-lokal-e.txt
bash .e2e/staging/apps.sh build
bash .e2e/staging/apps.sh start consumer
bash .e2e/staging/apps.sh start publisher
bash .e2e/staging/scenario.sh all
bash .e2e/staging/check.sh --save
bash .e2e/staging/apps.sh stop all
bash .e2e/staging/cleanup.sh --yes
bash .e2e/staging/cleanup.sh --verify
bash .e2e/staging/apps.sh down
```

## Membangun ulang diagram, DOCX, dan PDF {-}

Jalankan dari root repositori dengan Docker (pada Apple Silicon, tambahkan `--platform linux/amd64` untuk `pandoc/extra:3.5`):

```bash
mkdir -p .e2e/staging/out/laporan
for f in docs/e2e/diagram/*.mmd; do
  docker run --rm -u "$(id -u):$(id -g)" -v "$PWD:/data" \
    minlag/mermaid-cli -i "$f" -o "${f%.mmd}.png" -b white -s 2
done
docker run --rm --platform linux/amd64 -u "$(id -u):$(id -g)" -v "$PWD:/data" \
  pandoc/extra:3.5 docs/e2e/LAPORAN-UJI-E2E.md \
  --resource-path=docs/e2e --toc --number-sections \
  -o .e2e/staging/out/laporan/LAPORAN-UJI-E2E-DOCK-SHIP-SYNC.docx
docker run --rm --platform linux/amd64 -u "$(id -u):$(id -g)" -v "$PWD:/data" \
  pandoc/extra:3.5 docs/e2e/LAPORAN-UJI-E2E.md \
  --resource-path=docs/e2e --toc --number-sections --pdf-engine=xelatex --template eisvogel \
  -V titlepage=true -V toc-own-page=true -V lang=id -V geometry:margin=2.5cm \
  -o .e2e/staging/out/laporan/LAPORAN-UJI-E2E-DOCK-SHIP-SYNC.pdf
```
