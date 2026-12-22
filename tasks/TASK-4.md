# TASK-4: Penyelesaian — koneksi langsung ke TIBCO EMS, lalu e2e DB dev + EMS staging

> **Fase B dan C DIBATALKAN (2026-12-22), diganti `tasks/TASK-5.md` Fase C dan D (PLAN-3 K18). Fase A selesai di commit 6caa109.**

Jenis: kode + skrip uji + uji e2e + dokumen · Eksekutor: **Gemini (Antigravity)** · Verifikator: Claude (perencana)
Menggantikan: TASK-1-b (tidak dieksekusi lagi). Keputusan lengkap ada di §0; tidak ada file plan terpisah.

Task ini terdiri dari tiga fase berurutan. Kerjakan satu fase sampai checkpoint-nya disetujui sebelum lanjut.

| Fase | Isi | Checkpoint |
|---|---|---|
| A | Mode koneksi langsung di kode (tes dulu, lalu implementasi) | CP1 (tes merah), CP2 (tes hijau) |
| B | Harness e2e memakai mode langsung + latihan penuh lokal | CP3 |
| C | E2E ke DB dev dan EMS staging, laporan, bersih-bersih | CP4 (sebelum V4), CP5 (setelah S1), CP6 (sebelum bersih-bersih) |

## 0. Keputusan (mengalahkan teks lain di task ini)

Latar: uji 2026-12-22 dari Mac Akbar membuktikan lookup JNDI `QueueConnectionFactory` di EMS staging berhasil, tetapi factory itu
membawa alamat `tcp://worker02.ocp-qa.dc2.asdp.id:31000` (host internal OpenShift) yang tidak terjangkau, dan alamat itu tidak bisa
ditimpa (`setServerUrl` → `Server URL already set`). Membuat factory langsung `new TibjmsConnectionFactory("tcp://10.1.58.105:31000")`
(cara service Settler) berhasil, dan queue `FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.123` serta queue error-nya ada (0 pesan).

**Kode (Fase A)**
- D1: properti baru di kedua aplikasi: `jms.connection-factory-class` (env `JMS_CONNECTION_FACTORY_CLASS`) dan `jms.server-url`
  (env `JMS_SERVER_URL`), default kosong.
- D2: keduanya terisi → **mode langsung**: `Class.forName(nama, true, cl)` dengan `cl` = classloader konteks thread (bila null:
  classloader kelas helper), `getConstructor(String.class).newInstance(serverUrl)`, hasilnya harus `instanceof jakarta.jms.ConnectionFactory`.
  JNDI tidak disentuh.
- D3: keduanya kosong → **mode JNDI** seperti sekarang. Di kedua `application.yml`, `jms.jndi.initial-context-factory`, `jms.jndi.provider-url`,
  `jms.jndi.connection-factory` diberi default kosong (`${JMS_JNDI_INITIAL_CONTEXT_FACTORY:}` dst.); di mode JNDI ketiganya wajib, yang
  kosong → gagal start dengan pesan yang menyebut nama env-nya.
- D4: hanya satu dari dua env D1 terisi → gagal start, pesan memuat `JMS_CONNECTION_FACTORY_CLASS` dan `JMS_SERVER_URL`. Kelas tidak
  ditemukan / tanpa konstruktor `(String)` / bukan `ConnectionFactory` → gagal start, pesan memuat nama kelasnya.
- D5: urutan pembungkus tidak berubah: factory (langsung atau JNDI) → adapter kredensial → `CachingConnectionFactory` hanya untuk
  `JmsTemplate`. Listener consumer tetap tanpa cache.
- D6: tanpa `import com.tibco...`/`org.apache.activemq...` di `src/main`, tanpa dependency baru.
- D7: log INFO satu baris saat start, tanpa password: `Koneksi JMS mode langsung: kelas=<nama>, server=<url>` atau
  `Koneksi JMS mode JNDI: provider=<url>, factory=<nama>`.

**Harness (Fase B)**
- D8: `staging.env.example` berisi `JMS_CONNECTION_FACTORY_CLASS=com.tibco.tibjms.TibjmsConnectionFactory` dan
  `JMS_SERVER_URL=tcp://10.1.58.105:31000`. Compose meneruskan `JMS_CONNECTION_FACTORY_CLASS: ${JMS_CONNECTION_FACTORY_CLASS}` dan
  `JMS_SERVER_URL: ${DSS_JMS_SERVER_URL}` ke kedua aplikasi; `apps.sh` mengekspor `DSS_JMS_SERVER_URL` dengan aturan host yang sama seperti
  `DSS_JMS_PROVIDER_URL` (`127.0.0.1`/`localhost` → `host.docker.internal`). Lingkungan latihan memakai mode langsung dengan kelas
  `org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory`. Preflight memeriksa host:port dari `JMS_SERVER_URL` bila terisi.

**E2E (Fase C), keputusan lama yang tetap berlaku**
- D9: cloud = DB dev ASDP (dipakai bersama tim); lokal = container `local-mysql`; aplikasi jalan sebagai container (`docker-compose.e2e.yml`,
  project `dss-e2e`) dan hanya dikendalikan lewat `apps.sh`.
- D10: poller nyala penuh; event pelabuhan lain yang ikut terkirim tidak dihentikan atau dihapus dari EMS, jumlahnya dicatat di laporan.
- D11: migrasi DB dev V1–V3 dan V5, lalu V4 (index `(updated_at, id)` pada `dock_ship`) dengan checkpoint tepat sebelum `ALTER`;
  V4 dilewati bila index setara sudah ada.
- D12: tulisan ke `dock_ship` dev hanya untuk baris uji (id di `out/test-ids.txt`): salinan baris pelabuhan `1011/348` yang dipindah ke
  pelabuhan uji `001/123`. Baris milik tim tidak boleh di-UPDATE/DELETE (AGENTS.md §1.14). Event sintetis hanya ke `integration_outbox`,
  tujuan hanya queue pelabuhan uji.
- D13: 14 pemeriksaan (S1–S11, G1–G3) harus LULUS; PROBE-DBLOKAL hanya INFO. EMS staging dan infrastruktur bersama lain tidak dimatikan.
- D14: skenario gagal karena bug aplikasi di luar mode koneksi → BERHENTI dan laporkan bukti; jangan melonggarkan `check.sh`/`scenario.sh`.

**Umum**
- D15: tidak ada rahasia, host, atau IP di chat, laporan, atau file yang tidak di-ignore. Tidak commit, push, atau mengubah konfigurasi git.
- Istilah: `mode langsung`, `mode JNDI`, `baris uji`, `pelabuhan uji`, `lingkungan latihan`. Jangan memakai `DOCK_SHIP_QUEUE` atau `java -jar`.

## 1. Kondisi awal (diukur, bukan diasumsikan)

- Branch dasar: `feature/p0-production-readiness` @ commit Akbar yang memuat hasil TASK-2-f dan file task ini. `AGENTS.md` = DSS-R4.
- `.e2e/staging/staging.env` (milik Akbar) sudah berisi DB lokal container (`LOCAL_DB_PORT=3319`, `LOCAL_DB_USER=root`) dan dua baris
  mode langsung (`JMS_CONNECTION_FACTORY_CLASS`, `JMS_SERVER_URL`). `.e2e/staging/lib/tibjms-10.2.1.jar` ada. VPN tersambung, Docker hidup.
- `.e2e/staging/out/rehearsal/check-latihan.txt` tidak ada (hasil TASK-2-f sudah dipindah menjadi `check-latihan-task-2-f.txt`);
  `.e2e/staging/out/state.env` dan `out/test-ids.txt` tidak ada; tidak ada container project `dss-e2e`/`dss-rh`.
- Sebelum baseline jalankan `bash .e2e/staging/apps.sh up-db`.
- Hasil baseline yang diharapkan (`python3 tools/gate.py tasks/TASK-4.md --baseline`):
  - `suite-penuh`: exit 0 · `penerimaan-jumlah`: 18 · `penerimaan-error`: 0 · `penerimaan-merah`: 0 · `tanpa-import-vendor`: 0
  - `compose-valid`: exit 0 · `compose-var-lengkap`: 0 · `compose-mode-langsung`: 0 · `env-contoh-mode-langsung`: 0 · `docs-env`: 0
  - `preflight-b`/`preflight-c`: None · `latihan-hasil`/`latihan-lengkap`: None · `latihan-mode-langsung`: 0 atau None · `container-latihan-tersisa`: 0
  - `migrasi-dev`: 5 · `migrasi-lokal`: None · `hasil-e2e`/`hasil-e2e-lengkap`/`probe-tercatat`: None · `sisa-data-uji`: 0 · `container-e2e-tersisa`: 1 (`local-mysql`)
  - `laporan-ada`: None · `aplikasi-tidak-jalan`: 0 · `rahasia`: 0 · `terkunci-tidak-berubah`: 0
- Bila baseline berbeda → BERHENTI, laporkan.

## 2. Tujuan & di luar lingkup

- Tujuan: kedua aplikasi bisa terhubung ke EMS dengan mode langsung (terbukti tes + latihan); e2e ke DB dev dan EMS staging lulus 14/14;
  laporan `docs/e2e/HASIL-E2E-DEV-STAGING.md`; baris uji dibersihkan; semua container uji dihapus.
- Di luar lingkup: TLS, setting reconnect TIBCO, mengubah konfigurasi EMS server, menghapus mode JNDI, purge EMS, menghapus tabel
  `integration_*` di DB dev.

## 3. Alat wajib & larangan substitusi

| Keperluan | Wajib pakai | Bila tidak tersedia |
|---|---|---|
| Build & tes | JDK 17 + `mvn` + Docker | BLOCKED |
| Container, DB, skenario | `docker compose` v2 lewat `apps.sh`, skrip `.e2e/staging/*.sh` | BLOCKED; jangan menjalankan SQL tulis ke DB dev di luar skrip |
| Skill eksekusi | superpowers (test-driven-development, systematic-debugging, verification-before-completion) | Lanjut tanpa skill, sebutkan di laporan; gate tetap berlaku |
| Gaya bahasa docs/laporan | skill `humanizer` untuk paragraf baru di docs dan untuk laporan e2e | BLOCKED untuk langkah tulisan |
| Antigravity | Artifact Review Policy = Request Review | Minta Akbar mengaturnya |

## 4. Langkah

### Fase A — kode

A1. Tulis dua kelas tes penerimaan baru (nama persis). Aplikasi dijalankan di dalam test dengan
`new SpringApplicationBuilder(<Aplikasi>.class).web(WebApplicationType.NONE).properties(...).run()` (pola `CloudTimeZoneGuardAcceptanceTest`),
supaya gagal start tercatat sebagai assertion. Container dan DB mengikuti tes penerimaan yang ada (MariaDB 10.4 untuk cloud, MySQL 8 untuk
local, keduanya `TZ=Asia/Jakarta`, Artemis 2.31.2). Mode langsung di test: kelas `org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory`,
URL `tcp://<host>:<port Artemis>`, properti JNDI kosong kecuali disebut lain. Konteks yang terlanjur start ditutup di `finally`.

- `cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/DirectConnectionModeAcceptanceTest.java`
  (`sync.scheduling.enabled=false`, `sync.poller.enabled=false`):
  - `startsAndPublishesInDirectMode`: start tanpa exception (`assertThat(<exception>).isNull()`); insert satu baris `dock_ship` (DDL dev),
    `enqueueCurrentState`, `publishBatch()` → outbox `PUBLISHED`; pesan diterima di `FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010` lewat
    `ActiveMQConnectionFactory` buatan test dengan properti `event_id` yang sama.
  - `rejectsHalfConfiguredDirectMode`: JNDI Artemis valid, hanya `jms.server-url` terisi → exception yang rantai penyebabnya memuat `JMS_CONNECTION_FACTORY_CLASS`.
  - `rejectsUnknownFactoryClass`: JNDI Artemis valid, `jms.connection-factory-class=com.example.TidakAda`, `jms.server-url` terisi →
    exception yang rantai penyebabnya memuat `com.example.TidakAda`.
- `local-consumer/src/test/java/com/asdp/ferizy/dockshipsync/local/acceptance/LocalDirectConnectionModeAcceptanceTest.java`:
  - `consumesInDirectModeWithoutJndi`: start `LocalConsumerApplication` mode langsung, JNDI kosong, `site.branch-id=1`, `site.harbor-id=10`,
    tanpa exception; kirim satu event valid (bentuk seperti `LocalConsumerIntegrationTest`) ke `FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010`
    → dalam 30 dtk inbox event itu `SUCCESS`.

⏸ **CP1**: sebelum menyentuh `src/main`, jalankan
`mvn -B -pl cloud-publisher,local-consumer -am clean test -Dtest='*DirectConnectionModeAcceptanceTest' -Dsurefire.failIfNoSpecifiedTests=false -Dmaven.test.failure.ignore=true`.
Tunjukkan keempat test **gagal karena assertion** (bukan error) beserta pesannya. Tunggu persetujuan.

A2. Implementasi:
- `shared-contract/src/main/java/com/asdp/ferizy/dockshipsync/contract/DirectConnectionFactory.java` (JDK saja):
  `public static Object create(String className, String serverUrl)` sesuai D2, `IllegalStateException` berpesan sesuai D4.
  Unit test `shared-contract/src/test/java/com/asdp/ferizy/dockshipsync/contract/DirectConnectionFactoryTest.java` (JUnit 5): kelas contoh
  dengan konstruktor `(String)` → objek dibuat dan menyimpan URL; kelas tidak ada → pesan memuat nama kelas; tanpa konstruktor `(String)` → pesan memuat nama kelas.
- `JmsConfig` di `cloud-publisher` dan `local-consumer`: pilih mode sesuai D1–D4, cek `instanceof ConnectionFactory`, log D7, pembungkus D5.
  Kedua `application.yml`: default kosong untuk properti JNDI (D3) dan `connection-factory-class: ${JMS_CONNECTION_FACTORY_CLASS:}`,
  `server-url: ${JMS_SERVER_URL:}` di bawah `jms`.

⏸ **CP2**: `mvn -B -q clean verify` hijau; tunjukkan jumlah test, 22 tes penerimaan hijau, dan diff kedua `JmsConfig`. Jalankan
`python3 tools/gate.py tasks/TASK-4.md --only suite-penuh,penerimaan-jumlah,penerimaan-error,penerimaan-merah,semua-test-gagal,tanpa-import-vendor`. Tunggu persetujuan.

### Fase B — harness dan latihan

B1. `.e2e/staging/staging.env.example`: tambah dua baris D8 dengan komentar singkat (factory JNDI staging membawa alamat internal OpenShift).
B2. `docker-compose.e2e.yml`, `compose-check.env` (nilai palsu), `apps.sh`: sesuai D8.
B3. `preflight.sh`: bila `JMS_SERVER_URL` terisi, P10 dan P12 memeriksa host:port dari `JMS_SERVER_URL`, dan P3 memeriksa JAR di
    `EMS_LIB_DIR` memuat kelas `JMS_CONNECTION_FACTORY_CLASS`. Bila kosong, perilaku lama.
B4. `rehearsal.sh`: `rehearsal.env` ditambah `JMS_CONNECTION_FACTORY_CLASS=org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory`
    dan `JMS_SERVER_URL=tcp://127.0.0.1:<P_EMS>`.
B5. Docs: `docs/SETUP.md` §4 (dua mode, kapan mode langsung, contoh nilai staging), `.env.example`, `docs/DEPLOYMENT.md` (server pelabuhan
    memakai mode langsung karena factory JNDI staging membawa alamat internal OpenShift). Humanizer untuk paragraf baru saja.
B6. Latihan penuh, perintah persis:
```
bash .e2e/staging/rehearsal.sh up --reuse 1011 348 1 123
bash .e2e/staging/rehearsal.sh run apps.sh up-db
bash .e2e/staging/rehearsal.sh run preflight.sh
bash .e2e/staging/rehearsal.sh run migrate.sh dev --with-v4
bash .e2e/staging/rehearsal.sh run migrate.sh local
bash .e2e/staging/rehearsal.sh run apps.sh build
bash .e2e/staging/rehearsal.sh run apps.sh start consumer
bash .e2e/staging/rehearsal.sh run apps.sh start publisher
bash .e2e/staging/rehearsal.sh run scenario.sh all
bash .e2e/staging/rehearsal.sh run check.sh | tee .e2e/staging/out/rehearsal/check-latihan.txt
bash .e2e/staging/rehearsal.sh run apps.sh logs
bash .e2e/staging/rehearsal.sh run apps.sh stop all
bash .e2e/staging/rehearsal.sh down
```
Skenario gagal → systematic-debugging; penyebab di harness yang diizinkan → perbaiki dan ulangi; penyebab di mode koneksi → perbaiki
kode Fase A; penyebab lain di aplikasi → BERHENTI dan laporkan.

⏸ **CP3**: tunjukkan `check-latihan.txt` (14 LULUS, `GAGAL=0`, baris `MODE docker` dan `PROBE-DBLOKAL`) dan baris `Koneksi JMS mode langsung`
dari `.e2e/staging/out/rehearsal/out/publisher.log` dan `consumer.log`. Jalankan `bash .e2e/staging/apps.sh up-db && bash .e2e/staging/preflight.sh`
dengan `staging.env` asli, simpan outputnya: `bash .e2e/staging/preflight.sh | tee .e2e/staging/out/preflight-b.txt` (harus `PREFLIGHT_GAGAL=0`). Tunggu persetujuan.

### Fase C — e2e DB dev + EMS staging

C0. Periksa hak tulis akun DB dev **tanpa menampilkan isinya**:
`bash -c '. .e2e/staging/lib.sh; load_env; sql_dev "SHOW GRANTS"' | grep -ciE 'ALL PRIVILEGES|CREATE|ALTER'`.
Hasil 0 → akun belum bisa menulis: **BERHENTI**, status `BLOCKED (Fase C: akun DB dev hanya baca)`, laporkan hasil Fase A dan B.
C1. `bash .e2e/staging/preflight.sh | tee .e2e/staging/out/preflight-c.txt` → `PREFLIGHT_GAGAL=0`, dan baris sumber sama dengan `.e2e/staging/out/source-id.txt`. Bila beda, BERHENTI dan tanya.
C2. `bash .e2e/staging/migrate.sh dev` (V1–V3 dan V5, tanpa V4), lalu `bash .e2e/staging/migrate.sh --verify dev`.

⏸ **CP4 (sebelum V4)**: tunjukkan output `--verify dev`, `SHOW INDEX FROM dock_ship` dev, jumlah baris `dock_ship` dev, dan pernyataan `ALTER`
V4 (atau alasan dilewati). Tunggu persetujuan, lalu `bash .e2e/staging/migrate.sh dev --with-v4`.

C3. `bash .e2e/staging/migrate.sh local`, lalu `bash .e2e/staging/migrate.sh --verify local | tee .e2e/staging/out/migrasi-lokal.txt` (harus `BELUM=0`).
C4. `bash .e2e/staging/apps.sh build`, `apps.sh start consumer`, `apps.sh start publisher`. Periksa 60 dtk pertama `apps.sh logs`: baris
    `Koneksi JMS mode langsung` di kedua log, tidak ada exception koneksi EMS, listener consumer terhubung ke queue pelabuhan uji.
C5. `bash .e2e/staging/scenario.sh S1`, lalu `bash .e2e/staging/check.sh S1`.

⏸ **CP5**: tunjukkan output `check.sh S1`, baris outbox dan inbox untuk id uji, dan kedua checksum. Tunggu persetujuan.

C6. `scenario.sh S2` … `scenario.sh S11` berurutan, lalu `scenario.sh PROBE-DBLOKAL`. Setelah tiap skenario `check.sh <ID>`. Gagal →
    systematic-debugging; penyebab di harness → perbaiki skrip yang diizinkan, catat di Deviasi, ulangi; penyebab di aplikasi/lingkungan → BERHENTI (D14).
C7. `bash .e2e/staging/check.sh --save` → `GAGAL=0`.
C8. Tulis `docs/e2e/HASIL-E2E-DEV-STAGING.md`, singkat:
    - Ringkasan 3–5 kalimat: tanggal, commit HEAD, pelabuhan uji, hasil (`GAGAL=0`).
    - Diagram alur mermaid: DB dev → poller → outbox → cloud-publisher (container) → EMS staging (queue pelabuhan uji) → local-consumer (container) → local-mysql.
    - Lingkungan: versi MariaDB dev dan MySQL container, image container, nama JAR EMS, nama queue uji, mode koneksi (langsung). **Tanpa** host, IP, user, password.
    - Tabel hasil S1–S11, G1–G3: tempel baris `check-final.txt` apa adanya; baris `PROBE-DBLOKAL` apa adanya + 1–2 kalimat artinya
      (termasuk bahwa hasil hanya berlaku untuk DB lokal mati sekitar 30 detik).
    - Temuan: perbedaan `docs/ddl/dock_ship-dev.sql` vs skema test, status V4, isi `integration_poll_error` dan outbox `FAILED`, event pelabuhan
      lain per queue (D10), alasan mode langsung (factory JNDI membawa alamat internal OpenShift, tanpa menulis nama host-nya), deviasi harness bila ada.
    - Tindak lanjut (maks. 5 butir): mis. tanyakan `maxRedelivery` queue pelabuhan ke admin EMS, purge queue pelabuhan lain, DDL produksi.
    Humanizer terakhir; angka, nama queue, status, dan tempelan `check-final.txt` tidak boleh berubah.
C9. `bash .e2e/staging/apps.sh stop all` (`local-mysql` tetap hidup).

⏸ **CP6 (sebelum bersih-bersih)**: tunjukkan isi `out/test-ids.txt`, `cleanup.sh --verify`, dan bagian INFO `check-final.txt`. Tunggu persetujuan,
lalu `bash .e2e/staging/cleanup.sh --yes`, `bash .e2e/staging/cleanup.sh --verify` (`SISA=0`), `bash .e2e/staging/apps.sh down`.

C10. Jalankan gate penuh `python3 tools/gate.py tasks/TASK-4.md`. Tulis laporan sesuai AGENTS.md §2.

## 5. Contoh

- ✅ Benar: `JMS_SERVER_URL` terisi tanpa `JMS_CONNECTION_FACTORY_CLASS` → gagal start: `Isi JMS_CONNECTION_FACTORY_CLASS dan JMS_SERVER_URL bersama-sama, atau kosongkan keduanya untuk memakai JNDI`.
- ❌ Salah: konfigurasi setengah diam-diam jatuh ke mode JNDI.
- ❌ Salah: `import com.tibco.tibjms.TibjmsConnectionFactory` di `src/main`.
- ❌ Salah: implementasi ditulis sebelum CP1, lalu tes dibuat menyesuaikan implementasi.
- ✅ Benar: S4 GAGAL di staging karena inbox `SUCCESS` → berhenti, laporkan event id, `source_updated_at` vs `integration_sync_state`, dan log.
- ❌ Salah: S4 GAGAL lalu `scenario.sh` diubah supaya event "lama" memakai waktu yang lebih baru.
- ✅ Benar (laporan): "Selama uji, poller mengirim 37 event untuk 4 queue pelabuhan lain; 12 masih `RETRY` di outbox dev."
- ❌ Salah (laporan): "Sinkronisasi berjalan mulus dan andal di seluruh lingkungan."

## 6. Scope
```scope
base: feature/p0-production-readiness
allow:
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/DirectConnectionModeAcceptanceTest.java
  - local-consumer/src/test/java/com/asdp/ferizy/dockshipsync/local/acceptance/LocalDirectConnectionModeAcceptanceTest.java
  - shared-contract/src/main/java/com/asdp/ferizy/dockshipsync/contract/DirectConnectionFactory.java
  - shared-contract/src/test/java/com/asdp/ferizy/dockshipsync/contract/DirectConnectionFactoryTest.java
  - cloud-publisher/src/main/java/com/asdp/ferizy/dockshipsync/cloud/config/JmsConfig.java
  - cloud-publisher/src/main/resources/application.yml
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/config/JmsConfigTest.java
  - local-consumer/src/main/java/com/asdp/ferizy/dockshipsync/local/JmsConfig.java
  - local-consumer/src/main/resources/application.yml
  - local-consumer/src/test/java/com/asdp/ferizy/dockshipsync/local/JmsConfigTest.java
  - .e2e/staging/staging.env.example
  - .e2e/staging/docker-compose.e2e.yml
  - .e2e/staging/compose-check.env
  - .e2e/staging/apps.sh
  - .e2e/staging/lib.sh
  - .e2e/staging/preflight.sh
  - .e2e/staging/rehearsal.sh
  - .e2e/staging/cleanup.sh
  - docs/SETUP.md
  - docs/DEPLOYMENT.md
  - .env.example
  - docs/e2e/HASIL-E2E-DEV-STAGING.md
protect:
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/[!D]*
  - local-consumer/src/test/java/com/asdp/ferizy/dockshipsync/local/acceptance/ErrorQueue*
  - local-consumer/src/test/java/com/asdp/ferizy/dockshipsync/local/acceptance/LocalTimeZone*
  - '*/db/migration/*'
  - '*/src/test/resources/*'
  - .e2e/staging/check.sh
  - .e2e/staging/scenario.sh
  - .e2e/staging/migrate.sh
  - .e2e/staging/no-secrets.sh
  - docs/ddl/**
ignore:
  - docs/superpowers/*
```

## 7. Gerbang

Fase A: `suite-penuh` … `tanpa-import-vendor`. Fase B: `compose-valid` … `container-latihan-tersisa`. Fase C: `preflight-c` … `slop-laporan`
(kecuali `rahasia` dan `terkunci-tidak-berubah`, yang berlaku untuk semua fase).
```gates
- name: suite-penuh
  run: mvn -B -q clean verify
  pass: exit=0
  timeout: 2400
- name: penerimaan-jumlah
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*AcceptanceTest.xml' tests
  pass: eq=22
- name: penerimaan-error
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*AcceptanceTest.xml' errors
  pass: eq=0
- name: penerimaan-merah
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*AcceptanceTest.xml' failures
  pass: eq=0
- name: semua-test-gagal
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*.xml' failures
  pass: eq=0
- name: tanpa-import-vendor
  run: grep -rlE 'import (com\.tibco|org\.apache\.activemq)' shared-contract/src/main cloud-publisher/src/main local-consumer/src/main | wc -l
  pass: eq=0
- name: compose-valid
  run: docker compose --env-file .e2e/staging/compose-check.env -p dss-e2e -f .e2e/staging/docker-compose.e2e.yml config -q
  pass: exit=0
- name: compose-var-lengkap
  run: docker compose --env-file .e2e/staging/compose-check.env -p dss-e2e -f .e2e/staging/docker-compose.e2e.yml config -q 2>&1 | grep -c 'not set'
  pass: eq=0
- name: compose-mode-langsung
  run: grep -cE 'JMS_CONNECTION_FACTORY_CLASS: \$\{JMS_CONNECTION_FACTORY_CLASS\}|JMS_SERVER_URL: \$\{DSS_JMS_SERVER_URL\}' .e2e/staging/docker-compose.e2e.yml
  pass: eq=4
- name: env-contoh-mode-langsung
  run: grep -cE '^JMS_CONNECTION_FACTORY_CLASS=com\.tibco\.tibjms\.TibjmsConnectionFactory$|^JMS_SERVER_URL=tcp://10\.1\.58\.105:31000$' .e2e/staging/staging.env.example
  pass: eq=2
- name: docs-env
  run: cat docs/SETUP.md .env.example | grep -cE 'JMS_CONNECTION_FACTORY_CLASS|JMS_SERVER_URL'
  pass: min=4
- name: slop-setup
  run: python3 tools/slop_check.py docs/SETUP.md
  pass: max=baseline+3
- name: preflight-b
  run: test -f .e2e/staging/out/preflight-b.txt && tail -n 1 .e2e/staging/out/preflight-b.txt
  pass: eq=0
- name: latihan-hasil
  run: test -f .e2e/staging/out/rehearsal/check-latihan.txt && tail -n 1 .e2e/staging/out/rehearsal/check-latihan.txt
  pass: eq=0
- name: latihan-lengkap
  run: grep -cE '^(S([1-9]|1[01])|G[1-3]) LULUS' .e2e/staging/out/rehearsal/check-latihan.txt
  pass: eq=14
- name: latihan-mode-langsung
  run: cat .e2e/staging/out/rehearsal/out/publisher.log .e2e/staging/out/rehearsal/out/consumer.log | grep -c 'Koneksi JMS mode langsung'
  pass: min=2
- name: container-latihan-tersisa
  run: docker ps -a --filter label=com.docker.compose.project=dss-rh -q | wc -l
  pass: eq=0
- name: preflight-c
  run: test -f .e2e/staging/out/preflight-c.txt && tail -n 1 .e2e/staging/out/preflight-c.txt
  pass: eq=0
- name: migrasi-dev
  run: bash .e2e/staging/migrate.sh --verify dev
  pass: eq=0
- name: migrasi-lokal
  run: test -f .e2e/staging/out/migrasi-lokal.txt && tail -n 1 .e2e/staging/out/migrasi-lokal.txt
  pass: eq=0
- name: hasil-e2e
  run: test -f .e2e/staging/out/check-final.txt && tail -n 1 .e2e/staging/out/check-final.txt
  pass: eq=0
- name: hasil-e2e-lengkap
  run: grep -cE '^(S([1-9]|1[01])|G[1-3]) LULUS' .e2e/staging/out/check-final.txt
  pass: eq=14
- name: probe-tercatat
  run: grep -cE '^PROBE-DBLOKAL HASIL=(TERKIRIM|HILANG)' .e2e/staging/out/check-final.txt
  pass: eq=1
- name: container-e2e-tersisa
  run: docker ps -a --filter label=com.docker.compose.project=dss-e2e -q | wc -l
  pass: eq=0
- name: sisa-data-uji
  run: bash .e2e/staging/cleanup.sh --verify
  pass: eq=0
- name: aplikasi-tidak-jalan
  run: bash .e2e/staging/apps.sh status
  pass: eq=0
- name: rahasia
  run: bash .e2e/staging/no-secrets.sh
  pass: eq=0
- name: terkunci-tidak-berubah
  run: git diff --name-only feature/p0-production-readiness -- '*/db/migration/*' .e2e/staging/check.sh .e2e/staging/scenario.sh .e2e/staging/migrate.sh docs/ddl | wc -l
  pass: eq=0
- name: laporan-ada
  run: grep -c "GAGAL=0" docs/e2e/HASIL-E2E-DEV-STAGING.md
  pass: min=1
- name: laporan-tanpa-host
  run: bash -c 'set -a; . .e2e/staging/staging.env; n=0; for v in "$DEV_DB_HOST" "$DEV_DB_USER" "10.1.58.105" "worker02.ocp"; do if [ ${#v} -ge 3 ] && grep -qF -- "$v" docs/e2e/HASIL-E2E-DEV-STAGING.md; then n=$((n+1)); fi; done; echo "BOCOR=$n"'
  pass: eq=0
- name: slop-laporan
  run: python3 tools/slop_check.py docs/e2e/HASIL-E2E-DEV-STAGING.md --per-1000
  pass: max=3
```

Catatan: hasil preflight dinilai dari file yang ditulis saat langkahnya dijalankan (`out/preflight-b.txt` di CP3, `out/preflight-c.txt`
di C1), karena saat gate akhir container `local-mysql` sudah dihapus. Gate `migrasi-dev` membaca DB dev langsung, jadi butuh VPN.

## 8. Definisi selesai
- [ ] Fase A dan B: semua gerbang Fase A dan B LULUS, CP1–CP3 disetujui.
- [ ] Fase C: semua gerbang Fase C LULUS, CP4–CP6 disetujui. Bila C0 menemukan akun hanya baca: status `BLOCKED (Fase C)` dengan Fase A dan B selesai.
- [ ] Laporan sesuai AGENTS.md §2 (dengan `check-latihan.txt`, dan bila Fase C jalan, `check-final.txt`), "TIDAK dikerjakan" dan "Deviasi" terisi.
