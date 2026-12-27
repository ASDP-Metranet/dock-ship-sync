# Panduan Testing Dock Ship Sync

Testing dibagi tiga tahap:

1. **Test otomatis** (`mvn clean verify`) memakai Docker: Oracle Free 23ai (`gvenzl/oracle-free:23-slim-faststart`) dan ActiveMQ Artemis sebagai pengganti TIBCO EMS.
2. **Latihan end-to-end lokal** lewat `.e2e/staging/rehearsal.sh` (dua container Oracle Free 23ai + Artemis + kedua aplikasi dalam container).
3. **Test end-to-end staging** terhadap Oracle dev ASDP + TIBCO EMS staging + container `local-oracle`.

---

## Tahap 1 — Test otomatis

### Prasyarat
- Docker Desktop berjalan.
- Java 17 + Maven 3.9+ (atau jalankan lewat container Maven, lihat `README.md`).

### Langkah
1. Jalankan `mvn -B clean verify` dari root repositori.
2. Hasil yang diharapkan: `BUILD SUCCESS`, 117 test lulus (38 tes penerimaan), 0 error, 0 failure:
   - `shared-contract`: 10 test (`DockShipQueueNameTest`, `JndiEnvironmentTest`, `DirectConnectionFactoryTest`).
   - `cloud-publisher`: 71 test (unit, integrasi Oracle Free 23ai + Artemis, dan 28 tes penerimaan termasuk `DirectConnectionModeAcceptanceTest`, `OracleUpdatedAtTriggerAcceptanceTest`, `OracleKeysetOrderAcceptanceTest`, `OracleMigrationIdempotencyAcceptanceTest`, `BranchFourDigitAcceptanceTest`, `WidenBranchHarborMigrationAcceptanceTest`, `LateCommitRescanAcceptanceTest`, `RescanDisabledAcceptanceTest`, `NoDateRowAcceptanceTest`, `ResyncUpdatedSinceAcceptanceTest`, `OutboxSourceChangedMigrationAcceptanceTest`).
   - `local-consumer`: 36 test (unit, integrasi Oracle Free 23ai + Artemis, dan 10 tes penerimaan termasuk `LocalDirectConnectionModeAcceptanceTest`, `LocalOracleUpsertAcceptanceTest`, `LocalOracleMigrationIdempotencyAcceptanceTest`, `BranchFourDigitLocalAcceptanceTest`, `WidenBranchHarborLocalMigrationAcceptanceTest`).
3. Bila gagal, periksa laporan di `*/target/surefire-reports/`.

`src/test/resources/test-dock-ship-schema.sql` di kedua modul adalah salinan persis `docs/ddl/dock_ship-oracle.sql`.

---

## Tahap 1b — Latihan end-to-end lokal (`rehearsal.sh`)

Latihan menjalankan seluruh skenario S1–S11, G1–G3, dan `PROBE-DBLOKAL` di laptop tanpa menyentuh DB dev atau EMS staging. Memori Docker Desktop minimal 6 GiB karena dua container Oracle Free berjalan bersamaan (`dss-rh-cloud-oracle` dan `local-oracle` pada project `dss-rh`).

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
bash .e2e/staging/rehearsal.sh run apps.sh stop all
bash .e2e/staging/rehearsal.sh down
```

Hasil yang diharapkan: 14 pemeriksaan (S1–S11, G1–G3) berstatus `LULUS` (`GAGAL=0`) dan satu baris `PROBE-DBLOKAL HASIL=TERKIRIM|HILANG`.

---

## Tahap 2 — Test end-to-end di staging (Oracle dev + TIBCO EMS)

### 2.1 Persiapan
1. Salin `.e2e/staging/staging.env.example` menjadi `.e2e/staging/staging.env` dan isi kredensial Oracle dev, container `local-oracle`, pelabuhan uji, dan TIBCO EMS (mode langsung).
2. Taruh JAR client TIBCO EMS versi Jakarta di `.e2e/staging/lib/`.
3. Nyalakan `local-oracle` dan jalankan preflight:
   ```bash
   bash .e2e/staging/apps.sh up-db
   bash .e2e/staging/preflight.sh
   ```
   Pastikan `PREFLIGHT_GAGAL=0`.
4. Terapkan migrasi lewat `migrate.sh dev` dan `migrate.sh local`, lalu verifikasi `migrate.sh --verify dev` dan `migrate.sh --verify local` (`BELUM=0`).
5. Build dan jalankan aplikasi:
   ```bash
   bash .e2e/staging/apps.sh build
   bash .e2e/staging/apps.sh start consumer
   bash .e2e/staging/apps.sh start publisher
   ```

### 2.2 Skenario (S1–S11, G1–G3, PROBE-DBLOKAL)
Jalankan per skenario dengan `bash .e2e/staging/scenario.sh <ID>` lalu cek dengan `bash .e2e/staging/check.sh <ID>`, dan simpan hasil akhir dengan `bash .e2e/staging/check.sh --save` (`GAGAL=0`).

### 2.3 Bersih-bersih
```bash
bash .e2e/staging/apps.sh stop all
bash .e2e/staging/cleanup.sh --yes
bash .e2e/staging/cleanup.sh --verify   # SISA=0
bash .e2e/staging/apps.sh down
```
