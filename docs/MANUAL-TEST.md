# Tatacara Uji Manual — Ferizy Dock Ship Sync

Panduan menguji `dock-ship-sync` di atas Oracle Database 23ai, dari tes otomatis sampai penerimaan di staging dengan TIBCO EMS.

Dokumen pendamping: [`SETUP.md`](SETUP.md) (tatacara setup), [`TESTING.md`](TESTING.md) (ringkasan tes otomatis dan staging).

---

## 1. Ringkasan tahapan

| Tahap | Lingkungan | Broker | Tujuan |
|---|---|---|---|
| A | laptop (Testcontainers) | Artemis | memastikan kode lulus 107 tes di Oracle Free 23ai |
| B | laptop (`rehearsal.sh`) | Artemis | latihan penuh 14 pemeriksaan dengan dua container Oracle Free 23ai |
| C | staging | TIBCO EMS (mode langsung) | penerimaan terhadap Oracle dev ASDP + `local-oracle` |

---

## 2. Persiapan umum

### 2.1 Prasyarat

| Komponen | Kebutuhan |
|---|---|
| Docker | Desktop/Engine hidup, memori minimal 4 GiB (6 GiB untuk latihan `rehearsal.sh`) |
| JDK 17 + Maven 3.9+ | terpasang lokal (atau pakai container Maven) |
| Klien SQL | tidak perlu dipasang di Mac/host; harness memakai `sqlplus` di dalam container `local-oracle` |

### 2.2 Identitas uji latihan

| Parameter | Nilai |
|---|---|
| Pelabuhan uji | `E2E_BRANCH_ID=1`, `E2E_HARBOR_ID=123` |
| Queue utama | `FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.123` |
| Queue error | `FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.123` |
| Oracle cloud latihan | `dss-rh-cloud-oracle` port `1532` (`FREEPDB1`) |
| Oracle lokal latihan | `local-oracle` project `dss-rh` port `1533` (`FREEPDB1`) |
| Broker latihan | `dss-rh-ems` (Artemis) port `61626` |

---

## 3. Tahap A — Uji otomatis

Jalankan dari root repositori:

```bash
mvn -B clean verify
```

Hasil yang diharapkan: `BUILD SUCCESS`, 107 test (28 tes penerimaan), 0 failures, 0 errors:
- `shared-contract`: 10 test
- `cloud-publisher`: 63 test
- `local-consumer`: 34 test

Bila gagal, baca laporan `*.txt` di `*/target/surefire-reports/`.

---

## 4. Tahap B — Latihan penuh lokal (`rehearsal.sh`)

```bash
bash .e2e/staging/rehearsal.sh up
bash .e2e/staging/rehearsal.sh run apps.sh up-db
bash .e2e/staging/rehearsal.sh run preflight.sh
bash .e2e/staging/rehearsal.sh run migrate.sh dev
bash .e2e/staging/rehearsal.sh run migrate.sh local
bash .e2e/staging/rehearsal.sh run apps.sh build
bash .e2e/staging/rehearsal.sh run apps.sh start consumer
bash .e2e/staging/rehearsal.sh run apps.sh start publisher
bash .e2e/staging/rehearsal.sh run scenario.sh all
bash .e2e/staging/rehearsal.sh run check.sh
bash .e2e/staging/rehearsal.sh run apps.sh logs
bash .e2e/staging/rehearsal.sh run apps.sh stop all
bash .e2e/staging/rehearsal.sh down
```

Hasil yang diharapkan: 14 baris `LULUS` (S1–S11, G1–G3), `GAGAL=0`, baris `PROBE-DBLOKAL HASIL=TERKIRIM|HILANG`, dan baris `Koneksi JMS mode langsung` pada `publisher.log` serta `consumer.log` di `.e2e/staging/out/rehearsal/out/`.

---

## 5. Tahap C — Penerimaan staging (Oracle dev + TIBCO EMS)

### 5.1 Persiapan

1. Salin `.e2e/staging/staging.env.example` menjadi `.e2e/staging/staging.env` dan isi variabel Oracle dev, `local-oracle`, pelabuhan uji, dan TIBCO EMS mode langsung (`JMS_CONNECTION_FACTORY_CLASS`, `JMS_SERVER_URL`).
2. Pastikan JAR client TIBCO EMS versi Jakarta berada di `.e2e/staging/lib/`.
3. Nyalakan `local-oracle` dan jalankan preflight:
   ```bash
   bash .e2e/staging/apps.sh up-db
   bash .e2e/staging/preflight.sh
   ```
   Semua cek P1–P12 harus berakhir `PREFLIGHT_GAGAL=0`.

### 5.2 Migrasi

1. Cek objek yang belum ada:
   ```bash
   bash .e2e/staging/migrate.sh --verify dev
   bash .e2e/staging/migrate.sh --verify local
   ```
2. Terapkan migrasi (setelah persetujuan untuk DB dev bersama):
   ```bash
   bash .e2e/staging/migrate.sh dev
   bash .e2e/staging/migrate.sh local
   ```
3. Pastikan keduanya berakhir `BELUM=0`.

### 5.3 Jalankan aplikasi dan skenario

```bash
bash .e2e/staging/apps.sh build
bash .e2e/staging/apps.sh start consumer
bash .e2e/staging/apps.sh start publisher
```

Jalankan S1 hingga S11 dan `PROBE-DBLOKAL` berurutan:

```bash
bash .e2e/staging/scenario.sh S1 && bash .e2e/staging/check.sh S1
# lanjut S2..S11 dan PROBE-DBLOKAL
bash .e2e/staging/check.sh --save
```

Daftar pemeriksaan:

| ID | Yang diuji |
|---|---|
| S1 | Baris uji baru (id 23 digit, `updated_at` NULL) disinkronkan lewat jalur `dock_ship_created`, checksum 26 kolom sama |
| S2 | Pembaruan `gs_regu` memicu trigger `trg_dock_ship_updated_at` WIB dan disinkronkan lewat jalur `dock_ship` |
| S3 | Pengiriman ulang event S1 tetap 1 baris di `integration_inbox` (deduplikasi) |
| S4 | Event lebih tua dicatat `IGNORED_OLD_EVENT` tanpa menimpa data terbaru |
| S5 | Event pelabuhan lain dicatat `REJECTED` dan tidak masuk `dock_ship` lokal |
| S6 | Event dengan `id_pkk` dan `manifest_document_url` NULL tidak menimpa nilai yang sudah ada |
| S7 | Resync per ID dan per pelabuhan (`--since`) berhasil dengan exit code 0 |
| S8 | Consumer berhenti saat 3 update terjadi, lalu hidup kembali dan menerapkan semuanya |
| S9 | Outbox tertahan `PROCESSING` > batas waktu dikembalikan ke `RETRY` lalu `PUBLISHED` |
| S10 | Baris baru kedua dengan `updated_at` NULL tetap NULL di dev dan tersinkron 1 kali |
| S11 | Publisher putus jaringan lalu pulih tanpa restart container |
| G1 | `no-secrets.sh` bersih (`TEMUAN=0`) |
| G2 | Tidak ada outbox tertinggal/FAILED untuk queue pelabuhan uji, tidak ada `integration_poll_error` id uji |
| G3 | Total `RestartCount` kedua container = 0 |
| PROBE-DBLOKAL | Pengamatan INFO saat `local-oracle` mati ~30 detik lalu pulih lewat resync |

### 5.4 Bersih-bersih

```bash
bash .e2e/staging/apps.sh stop all
bash .e2e/staging/cleanup.sh --verify
bash .e2e/staging/cleanup.sh --yes
bash .e2e/staging/cleanup.sh --verify   # SISA=0
bash .e2e/staging/apps.sh down
```

---

## 6. Diagnosis cepat

```bash
# ambil log terbaru dari container
bash .e2e/staging/apps.sh logs
tail -50 .e2e/staging/out/publisher.log
tail -50 .e2e/staging/out/consumer.log
```

Periksa status outbox/inbox lewat `sqlplus` di container `local-oracle` menggunakan fungsi `sql_dev`/`sql_local` di `.e2e/staging/lib.sh` (jangan menulis password di argumen perintah).
