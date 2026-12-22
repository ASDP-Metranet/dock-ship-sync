# PLAN-2: Pengerasan sinkronisasi sebelum dijalankan terus-menerus

> Implementation plan = gambaran besar + pembagian task. Plan TIDAK dieksekusi langsung;
> yang dieksekusi adalah file `TASK-*.md` yang diturunkan dari plan ini.

## 1. Tujuan

Hasil TASK-1-a (preflight ke DB dev, latihan lokal dengan DDL dan data asli) menemukan enam celah yang aman untuk
uji e2e sekali jalan tapi berbahaya bila sinkronisasi berjalan terus-menerus. Plan ini menutup keenamnya dengan
test merah lebih dulu, lalu implementasi, lalu memperbarui harness e2e supaya TASK-1-b menguji kode yang sudah diperbaiki.
Hasil akhirnya: baris baru yang `updated_at`-nya NULL ikut tersinkron, satu baris rusak tidak menghentikan poller,
koneksi EMS dipakai ulang, retry punya batas, aplikasi menolak jalan dengan zona waktu yang salah, dan test berjalan
di atas DDL dev dan MariaDB 10.4 seperti DB dev.

```mermaid
flowchart LR
  A[TASK-2-a\nskema test = DDL dev\nMariaDB 10.4, TZ WIB] --> B[TASK-2-b\ntes penerimaan MERAH\n+ migrasi V5]
  B --> C[TASK-2-c\npoller: created_at\n+ baris rusak]
  C --> D[TASK-2-d\nJMS cache, batas retry,\npenjaga zona waktu]
  D --> E[TASK-2-e\nharness e2e: V5, TZ, S10]
  T1a[TASK-1-a selesai\n+ di-commit] --> E
  E --> F[TASK-2-f\nharness mode Docker\nS11, G3, probe]
  F --> T1b[TASK-1-b\ne2e DB dev + EMS staging]
```

## 2. Keputusan

| # | Keputusan | Menggantikan | Alasan singkat |
|---|---|---|---|
| K1 | Baris dengan `updated_at IS NULL` ditangkap jalur poller kedua bernama `dock_ship_created`, dibaca dengan keyset `(created_at, id)` dan checkpoint sendiri di `integration_poll_checkpoint` (kolom `last_updated_at` menyimpan nilai `created_at`). Query: `WHERE updated_at IS NULL AND created_at <= DATE_SUB(NOW(), INTERVAL <lag> SECOND) AND (created_at > ? OR (created_at = ? AND id > ?)) ORDER BY created_at, id LIMIT <batch>`. Lag, batch, inisialisasi checkpoint (`INSERT IGNORE ... DATE_SUB(NOW(), INTERVAL lag SECOND)` di luar transaksi), kunci `FOR UPDATE`, dan aturan lewati-tanpa-routing sama dengan jalur `dock_ship`. `pollOnce()` menjalankan kedua jalur dan mengembalikan jumlah totalnya. DDL `dock_ship` tidak diubah. | Hanya jalur `updated_at` | 33 dari 94 baris dev ber-`updated_at` NULL; `created_at` sudah ber-index (`idx_dock_ship_cover`) |
| K2 | Kesalahan yang berasal dari **isi satu baris** (pemetaan kolom ke payload, mis. nilai di luar rentang Integer, atau serialisasi JSON) dicatat ke tabel baru `integration_poll_error` (migrasi V5, §4), baris itu dilewati, checkpoint tetap maju, baris lain di batch tetap masuk outbox. Kesalahan lain (SQL ke outbox/checkpoint, koneksi DB) tetap membatalkan seluruh batch seperti sekarang. | Satu baris rusak membatalkan batch selamanya | Satu baris tidak boleh menghentikan semua pelabuhan |
| K3 | `JmsTemplate` di cloud-publisher dan `JmsTemplate` error queue di local-consumer memakai `org.springframework.jms.connection.CachingConnectionFactory` yang membungkus ConnectionFactory hasil JNDI (dan adapter kredensial bila ada). Listener container consumer tetap memakai ConnectionFactory tanpa cache. | Koneksi baru per kiriman | Tidak menghabiskan koneksi EMS; tanpa dependency baru (spring-jms) |
| K4 | Batas retry outbox `sync.max-retries` (env `PUBLISHER_MAX_RETRIES`, default 20). Setelah kiriman gagal, bila `retry_count` yang baru `>= sync.max-retries` maka status menjadi `FAILED` (bukan `RETRY`), `last_error` terisi, dan log ERROR memuat `event_id`. Baris `FAILED` tidak pernah diambil `publishBatch` maupun `requeueStuck`. Batas redelivery dan DLQ di sisi consumer diatur admin EMS (tindak lanjut, bukan kode). | Retry tanpa batas | Masalah permanen harus terlihat, bukan diulang diam-diam |
| K5 | Kedua aplikasi menolak start bila zona waktu JVM (`TimeZone.getDefault().getID()`) tidak sama dengan `sync.expected-time-zone` (env `SYNC_EXPECTED_TIME_ZONE`, default `Asia/Jakarta`); pesan error memuat frasa `zona waktu`. Semua perintah jalan di docs dan skrip memakai `-Duser.timezone=Asia/Jakarta`. Surefire di POM induk memakai `-Duser.timezone=Asia/Jakarta`. | Zona waktu JVM bebas | `created_at`/`dock_time` bertipe TIMESTAMP; DB dev memakai WIB |
| K6 | Skema test `dock_ship` di kedua modul diganti DDL dev (§4) dengan `CREATE TABLE IF NOT EXISTS`. Test cloud-publisher memakai `mariadb:10.4` (lewat `MySQLContainer` dengan `DockerImageName.parse("mariadb:10.4").asCompatibleSubstituteFor("mysql")`); test local-consumer tetap `mysql:8.0`. Semua container DB test memakai env `TZ=Asia/Jakarta`. Bila `asCompatibleSubstituteFor` tidak berjalan, boleh menambah dependency **test-scope** `org.testcontainers:mariadb` (versi dari BOM yang sudah ada) dan dicatat di Deviasi; dependency lain tidak. | `test-dock-ship-schema.sql` perkiraan, MySQL 8 untuk cloud | DB dev = MariaDB 10.4.24 dengan tipe kolom yang jauh berbeda |
| K7 | Baris uji e2e boleh disalin dari pelabuhan lain yang punya data (`1011/348`) lalu dipindah ke pelabuhan uji `001/123` (keputusan Akbar 2026-12-22). | PLAN-1 K6 "salinan baris nyata milik pelabuhan uji" | Pelabuhan `001/123` tidak punya baris di DB dev, sementara queue EMS-nya sudah ada |
| K8 | E2E menambah skenario **S10**: baris uji baru dengan `updated_at` NULL tersinkron lewat jalur `dock_ship_created`. Migrasi dev memuat V5. Jumlah pemeriksaan akhir ditetapkan K12. | 11 pemeriksaan di PLAN-1 | Membuktikan K1 di lingkungan nyata |
| K9 | Semua task PLAN-2 dikerjakan Claude Code (keputusan Akbar 2026-12-22). Verifikasi silang tiap task oleh Antigravity di sesi baru dengan `tasks/_VERIFIKASI.md`. Eksekutor tidak commit; Akbar commit setelah verifikasi, author `Akbar <akbar.tahir89@gmail.com>`, tanpa `Co-Authored-By`. | — | — |
| K10 | Kontrak event (`shared-contract`) tidak berubah. | — | Publisher dan consumer harus tetap kompatibel |
| K11 | E2E menjalankan aplikasi sebagai container lewat `.e2e/staging/docker-compose.e2e.yml` (project `dss-e2e`): `cloud-publisher` dan `local-consumer` memakai image `eclipse-temurin:17-jre`, JAR hasil build di-mount read-only, JAR TIBCO dari `EMS_LIB_DIR` di-mount ke `/app/lib`, entrypoint `java -Duser.timezone=Asia/Jakarta -Dloader.path=/app/lib -cp /app/app.jar org.springframework.boot.loader.launch.PropertiesLauncher`, env `TZ=Asia/Jakarta`, `restart: unless-stopped`. DB lokal = container `local-mysql` (`mysql:8.0`, `TZ=Asia/Jakarta`, port `127.0.0.1:${LOCAL_DB_PORT}`, volume bernama). Semua nilai (termasuk rahasia) diekspor `apps.sh` dari `staging.env` sebagai variabel lingkungan sebelum memanggil `docker compose`; file compose hanya berisi `${...}`. Tanpa Dockerfile dan tanpa push image. Mode menjalankan JVM langsung di Mac (`nohup java`) dihapus. | PLAN-1 K1 (DB lokal = MySQL di Mac), `apps.sh` mode JVM langsung | Keputusan Akbar 2026-12-22: bentuk mendekati deploy, dan skenario gangguan bisa diuji tanpa menyentuh infrastruktur ASDP |
| K12 | Skenario tambahan berkat container: **S11** publisher putus jaringan lalu pulih (`docker network disconnect/connect`; selama putus tidak ada event baru, setelah pulih perubahan tersinkron tanpa restart), dan **G3** tidak ada restart container `cloud-publisher`/`local-consumer` selama uji. Total pemeriksaan: S1–S11, G1, G2, G3 = **14**. **Probe DB lokal mati** (`local-mysql` dihentikan saat event datang) dijalankan dan dilaporkan sebagai INFO, tidak dihitung lulus/gagal, lalu baris uji dipulihkan dengan resync per ID. | 12 pemeriksaan (K8) | Probe kemungkinan besar memperlihatkan pesan habis jatah redelivery saat DB lokal mati; temuannya menjadi bahan task perbaikan, bukan penghalang e2e |
| K13 | TASK-2-f dikerjakan Gemini (Antigravity), diverifikasi Claude Code di sesi baru. Gemini juga memverifikasi task yang dikerjakan Claude Code (TASK-1-a, TASK-2-a s.d. 2-e). Tidak ada yang memverifikasi pekerjaannya sendiri. | K9 untuk TASK-2-f | Keputusan Akbar 2026-12-22 |

## 3. Di luar lingkup

- Mengubah DDL `dock_ship` di DB dev/produksi (mis. default `updated_at`).
- Event DELETE, monitoring/alert eksternal, metrik.
- Konfigurasi redelivery/DLQ di EMS (diminta ke admin EMS).
- Menjalankan e2e terhadap DB dev/EMS staging (itu TASK-1-b).
- Push dan pull request.

## 4. Kontrak & spesifikasi yang dikunci

**DDL `dock_ship` dev** (diambil preflight 2026-12-21, MariaDB 10.4.24). Skema test kedua modul memakai isi ini persis,
dengan `CREATE TABLE IF NOT EXISTS` dan komentar header `-- DDL dock_ship dari DB dev ASDP (MariaDB 10.4.24), diambil 2026-12-21. Jangan diganti perkiraan.`:

```sql
CREATE TABLE IF NOT EXISTS `dock_ship` (
  `id` char(100) NOT NULL,
  `branch_id` int(3) unsigned zerofill DEFAULT NULL,
  `harbor_id` int(3) unsigned zerofill DEFAULT NULL,
  `route_id` int(6) unsigned zerofill DEFAULT NULL,
  `ship_id` int(11) DEFAULT NULL,
  `dock_id` int(11) DEFAULT NULL,
  `dock_price` double(16,2) NOT NULL,
  `ship_grt` double(16,2) NOT NULL,
  `bea_call` int(1) NOT NULL DEFAULT 1,
  `bea_sandar` double(16,2) NOT NULL COMMENT 'jasa sandar * grt kapal',
  `bea_kepil` int(11) DEFAULT 0,
  `gs_shift` varchar(50) DEFAULT NULL,
  `gs_regu` varchar(50) DEFAULT NULL,
  `gs_rekap` date DEFAULT NULL,
  `dock_time` timestamp NULL DEFAULT NULL,
  `created_at` timestamp NOT NULL DEFAULT current_timestamp(),
  `pend_hewan` double unsigned DEFAULT NULL,
  `pend_curah` double unsigned DEFAULT NULL,
  `pend_pos` double unsigned DEFAULT NULL,
  `updated_at` datetime DEFAULT NULL ON UPDATE current_timestamp(),
  `approve_manifest` tinyint(1) DEFAULT NULL,
  `tootlip` tinyint(1) DEFAULT NULL,
  `id_pkk` varchar(100) DEFAULT NULL,
  `approved_by_operator` varchar(120) DEFAULT NULL,
  `manifest_approved_at` datetime DEFAULT NULL,
  `manifest_document_url` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`id`) USING BTREE,
  KEY `dock_ship_searching` (`gs_rekap`,`gs_shift`,`gs_regu`,`branch_id`,`harbor_id`,`route_id`,`ship_id`),
  KEY `idx_dock_ship_cover` (`created_at`,`branch_id`,`ship_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8 ROW_FORMAT=COMPACT;
```

**Migrasi V5** (`cloud-publisher/src/main/resources/db/migration/V5__create_integration_poll_error.sql`, ditulis di TASK-2-b):

```sql
-- Baris dock_ship yang dilewati poller karena isinya tidak bisa dipetakan ke event (PLAN-2 K2).
CREATE TABLE integration_poll_error (
  id BIGINT NOT NULL AUTO_INCREMENT,
  poller_name VARCHAR(50) NOT NULL,
  dock_ship_id VARCHAR(100) NOT NULL,
  source_changed_at DATETIME NULL,
  error_message VARCHAR(1000) NOT NULL,
  created_at DATETIME NOT NULL,
  PRIMARY KEY (id),
  KEY idx_poll_error_dock_ship (dock_ship_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

`source_changed_at` = `updated_at` (jalur `dock_ship`) atau `created_at` (jalur `dock_ship_created`) dari baris yang dilewati.

**Properti baru** (`application.yml`): `sync.max-retries: ${PUBLISHER_MAX_RETRIES:20}` (cloud),
`sync.expected-time-zone: ${SYNC_EXPECTED_TIME_ZONE:Asia/Jakarta}` (cloud dan local).

**Tes penerimaan** (ditulis TASK-2-b, lalu dikunci): paket `com.asdp.ferizy.dockshipsync.cloud.acceptance` dan
`com.asdp.ferizy.dockshipsync.local.acceptance`, 7 kelas, 18 test. Daftar dan perkiraan status awalnya ada di TASK-2-b §4.

## 5. Pembagian task

| Task | Jenis | Eksekutor | Bergantung pada | Gerbang utama |
|---|---|---|---|---|
| TASK-2-a | Skema test = DDL dev, MariaDB 10.4, TZ WIB | Claude Code | — | suite lama hijau di skema baru, `src/main` tidak berubah |
| TASK-2-b | Tes penerimaan MERAH + migrasi V5 | Claude Code | a | 18 test, 13 gagal dengan assertion, 0 error |
| TASK-2-c | Implementasi K1 + K2 | Claude Code | b | kelas penerimaan poller hijau, suite lama hijau |
| TASK-2-d | Implementasi K3 + K4 + K5 + docs | Claude Code | c | 18 test penerimaan hijau, `mvn clean verify` hijau |
| TASK-2-e | Harness e2e: V5, `-Duser.timezone`, S10 (mode JVM langsung) | Claude Code | d, TASK-1-a di-commit | `check.sh` merah `GAGAL=12`; latihan 12 LULUS (selesai, commit `076b8bc`) |
| TASK-2-f | Harness mode Docker (K11), S11, G3, probe DB lokal (K12) | **Gemini (Antigravity)** | e | `check.sh` merah `GAGAL=14`; latihan 14 LULUS dalam container |
| TASK-2-*-v | Verifikasi silang tiap task | Antigravity (untuk task Claude Code) / Claude Code (untuk TASK-2-f), sesi baru | masing-masing | gate ulang + review diff |
| TASK-1-b | E2E DB dev + EMS staging, aplikasi dalam container | Claude Code | e | 14 pemeriksaan LULUS + hasil probe |

TASK-1-a (preflight) tetap dilanjutkan begitu JAR TIBCO tersedia; tidak bergantung pada PLAN-2.

## 6. Risiko & titik rawan

- **Rollback-only tersembunyi (K2).** `enqueueCurrentState` adalah method `@Transactional`. Exception yang melewati proxy
  transaksional menandai transaksi luar rollback-only walau ditangkap, sehingga commit gagal dengan `UnexpectedRollbackException`.
  Pemetaan baris harus dipisah dari penulisan outbox, atau dijalankan di luar proxy itu. Tes `PoisonRowAcceptanceTest` menangkap kesalahan ini.
- **Klasifikasi kesalahan (K2).** Terlalu luas = kesalahan koneksi DB ikut dilewati dan data hilang diam-diam. Tes
  `infrastructureFailureRollsBackBatch` menjaga ini.
- **Test lama di skema baru (K6).** Kolom `NOT NULL` (`dock_price`, `ship_grt`, `bea_sandar`) dan tipe `double`/`date`/`timestamp`
  bisa memaksa perubahan data uji. Assertion tidak boleh dilemahkan; perubahan nilai yang diharapkan hanya karena tipe kolom, dan dicatat satu per satu.
- **Zona waktu container.** Image MariaDB/MySQL default UTC; tanpa `TZ=Asia/Jakarta` nilai TIMESTAMP bergeser 7 jam di test.
- **Penjaga zona waktu (K5)** membuat aplikasi yang dijalankan tanpa `-Duser.timezone=Asia/Jakarta` gagal start. Ini disengaja; docs dan skrip harus konsisten.
- **VPN dan Docker (K11).** Container harus bisa menjangkau DB dev dan EMS staging (10.1.x.x) lewat VPN di Mac; sebagian klien VPN tidak
  meneruskan lalu lintas container. Preflight memeriksanya dari dalam container sebelum apa pun dijalankan.
- **Probe DB lokal mati (K12).** Listener memakai session transaksional; bila DB lokal mati, pesan di-rollback dan dikirim ulang terus
  sampai batas redelivery broker, lalu bisa pindah ke antrean undelivered. Bila probe membuktikan pesan hilang, perbaikannya task baru.
