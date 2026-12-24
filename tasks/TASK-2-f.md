# TASK-2-f: Harness e2e mode Docker (cloud-publisher, local-consumer, local-mysql) + S11, G3, probe DB lokal mati

Plan induk: PLAN-2 (K11, K12, K13) · Jenis: kode (skrip uji) · Eksekutor: **Gemini (Antigravity)** · Verifikator: Claude Code, sesi baru

## 0. Keputusan (mengalahkan teks lain di task ini)

- K11: aplikasi e2e jalan sebagai container lewat file baru `.e2e/staging/docker-compose.e2e.yml`. Mode lama (menjalankan `java`
  langsung di Mac dengan `nohup`) **dihapus** dari `apps.sh`.
- K11: **antarmuka `apps.sh` yang lama tetap sama** (`build`, `start publisher|consumer`, `stop publisher|consumer|all`, `status`,
  `resync --id <id>`, `resync --harbor --since <waktu>`), sehingga `scenario.sh` S1–S10 tidak perlu diubah. Perintah baru ditambahkan (§4 langkah 2).
- K11: file compose **tidak boleh** berisi nilai: semua nilai memakai `${NAMA}`. `apps.sh` membaca `staging.env` (lewat `load_env` di `lib.sh`)
  lalu mengekspor variabel di §4 langkah 1 sebelum memanggil `docker compose`. Tidak memakai `--env-file` untuk staging.env.
- K12: skenario baru **S11** dan pemeriksaan baru **G3**; total pemeriksaan **14** (S1–S11, G1, G2, G3). **PROBE-DBLOKAL** hanya INFO.
- K5: zona waktu `Asia/Jakarta` di entrypoint (`-Duser.timezone`) dan env `TZ` di ketiga container.
- K13: Anda (Gemini) tidak commit, tidak push, tidak mengubah konfigurasi git (AGENTS.md §1.12).
- Larangan khusus task ini:
  - tidak mengubah logika pemeriksaan S1–S10, G1, G2 di `check.sh` dan logika skenario S1–S10 di `scenario.sh`;
  - tidak menulis ke DB dev ASDP (AGENTS.md §1.14). Uji penuh hanya di **lingkungan latihan** (`rehearsal.sh`);
  - tidak menambah Dockerfile, tidak build/push image;
  - tidak mengubah file di `shared-contract/`, `cloud-publisher/`, `local-consumer/`, `docs/ddl/`, `tasks/`, `tools/`, `AGENTS.md`.
- Istilah yang dipakai: `container`, `project compose`, `lingkungan latihan`, `PROBE-DBLOKAL`. Yang TIDAK boleh dipakai: "MySQL di Mac" untuk DB lokal e2e, `DOCK_SHIP_QUEUE`.

## 1. Kondisi awal (diukur, bukan diasumsikan)

- Branch dasar: `feature/p0-production-readiness` @ commit Akbar yang memuat file task ini (di atas `076b8bc` hasil TASK-2-e).
- `.e2e/staging/staging.env` ada. Bagian DB lokal sudah diganti sesuai `staging.env.example` baru: `LOCAL_DB_HOST=127.0.0.1`,
  `LOCAL_DB_PORT=3319`, `LOCAL_DB_USER=root`, `LOCAL_DB_PASSWORD` terisi (minimal 8 karakter). Docker Desktop hidup.
- Tidak ada container berlabel project `dss-e2e` atau `dss-rh` (`docker ps -a --filter label=com.docker.compose.project=dss-e2e`).
- `.e2e/staging/out/state.env` tidak ada. Hasil latihan TASK-2-e sudah dipindah ke `.e2e/staging/out/rehearsal/check-latihan-task-2-e.txt`,
  jadi `.e2e/staging/out/rehearsal/check-latihan.txt` tidak ada.
- `AGENTS.md` yang berlaku: **DSS-R3**.
- Hasil baseline yang diharapkan (`python3 tools/gate.py tasks/TASK-2-f.md --baseline`):
  - `harness-sintaks`: exit ≠ 0 (compose belum ada) · `compose-valid`: exit ≠ 0 · `compose-var-lengkap`: 0 atau None
  - `compose-tanpa-nilai`: 0 atau None · `compose-tz`: None · `preflight`: angka berapa pun · `jvm-langsung-dihapus`: ≥ 2 · `apps-perintah-baru`: 0
  - `check-merah`: 12 · `check-cakupan`: 12 · `check-hapus-baris`: 0 · `scenario-hapus-baris`: 0
  - `latihan-hasil`: None · `latihan-lengkap`: None · `latihan-probe`: None · `latihan-mode-docker`: None
  - `aplikasi-tidak-jalan`: 0 · `container-tersisa`: 0 · `rahasia`: 0 · `kode-tidak-berubah`: 0
- Bila baseline berbeda → BERHENTI, laporkan.

## 2. Tujuan & di luar lingkup

- Tujuan: `apps.sh` mengendalikan tiga container; `check.sh` memeriksa 14 hal dan merah dengan benar (`GAGAL=14`) sebelum dijalankan;
  latihan penuh di lingkungan latihan dengan mode Docker menghasilkan 14 LULUS dan satu baris `PROBE-DBLOKAL`.
- Di luar lingkup: e2e ke DB dev/EMS staging (TASK-1-b), perubahan kode aplikasi, memperbaiki perilaku consumer bila PROBE-DBLOKAL
  menunjukkan pesan hilang (cukup dilaporkan), dokumentasi `docs/`.

## 3. Alat wajib & larangan substitusi

| Keperluan | Wajib pakai | Bila tidak tersedia |
|---|---|---|
| Container | Docker Desktop + `docker compose` v2 | BLOCKED; jangan kembali ke mode `java` langsung |
| Klien DB di Mac | `mysql` (sudah dipakai `lib.sh`) | BLOCKED |
| Build | JDK 17 + `mvn` (AGENTS.md §4) | BLOCKED |
| Skill eksekusi | superpowers (executing-plans, systematic-debugging, verification-before-completion) | Lanjut tanpa skill, sebutkan di laporan; gate tetap berlaku |
| Pengaturan Antigravity | Artifact Review Policy = Request Review | Minta Akbar mengaturnya dulu |

## 4. Langkah

1. **Buat `.e2e/staging/docker-compose.e2e.yml`** dengan isi berikut (nama service, image, path dalam container, dan nama variabel **persis**):

   ```yaml
   # Dijalankan hanya lewat .e2e/staging/apps.sh, yang mengekspor semua variabel di bawah dari staging.env.
   # Jangan menulis nilai di file ini.
   services:
     local-mysql:
       image: mysql:8.0
       environment:
         TZ: Asia/Jakarta
         MYSQL_ROOT_PASSWORD: ${LOCAL_DB_PASSWORD}
         MYSQL_DATABASE: ${LOCAL_DB_NAME}
       ports:
         - "127.0.0.1:${LOCAL_DB_PORT}:3306"
       volumes:
         - local-mysql-data:/var/lib/mysql
       healthcheck:
         test: ["CMD-SHELL", "mysqladmin ping -h 127.0.0.1 -uroot -p$$MYSQL_ROOT_PASSWORD --silent"]
         interval: 5s
         timeout: 5s
         retries: 30
     cloud-publisher:
       image: eclipse-temurin:17-jre
       entrypoint: ["java", "-Duser.timezone=Asia/Jakarta", "-Dloader.path=/app/lib", "-cp", "/app/app.jar",
                    "org.springframework.boot.loader.launch.PropertiesLauncher"]
       restart: unless-stopped
       environment:
         TZ: Asia/Jakarta
         SPRING_DATASOURCE_URL: ${DSS_DEV_DB_URL}
         SPRING_DATASOURCE_USERNAME: ${DEV_DB_USER}
         SPRING_DATASOURCE_PASSWORD: ${DEV_DB_PASSWORD}
         PUBLISHER_STUCK_CHECK_DELAY_MS: "10000"
         PUBLISHER_PROCESSING_TIMEOUT_SECONDS: "60"
         JMS_JNDI_INITIAL_CONTEXT_FACTORY: ${JMS_JNDI_INITIAL_CONTEXT_FACTORY}
         JMS_JNDI_PROVIDER_URL: ${DSS_JMS_PROVIDER_URL}
         JMS_JNDI_CONNECTION_FACTORY: ${JMS_JNDI_CONNECTION_FACTORY}
         JMS_USERNAME: ${JMS_USERNAME}
         JMS_PASSWORD: ${JMS_PASSWORD}
         JMS_JNDI_EXTRA_PROPERTIES_FILE: ${DSS_JNDI_EXTRA_IN_CONTAINER}
       volumes:
         - ${DSS_PUB_JAR}:/app/app.jar:ro
         - ${DSS_EMS_LIB}:/app/lib:ro
         - ${DSS_JNDI_EXTRA_FILE}:/app/jndi-extra.properties:ro
     local-consumer:
       image: eclipse-temurin:17-jre
       entrypoint: ["java", "-Duser.timezone=Asia/Jakarta", "-Dloader.path=/app/lib", "-cp", "/app/app.jar",
                    "org.springframework.boot.loader.launch.PropertiesLauncher"]
       restart: unless-stopped
       depends_on:
         local-mysql:
           condition: service_healthy
       environment:
         TZ: Asia/Jakarta
         SPRING_DATASOURCE_URL: jdbc:mysql://local-mysql:3306/${LOCAL_DB_NAME}
         SPRING_DATASOURCE_USERNAME: ${LOCAL_DB_USER}
         SPRING_DATASOURCE_PASSWORD: ${LOCAL_DB_PASSWORD}
         SITE_BRANCH_ID: ${E2E_BRANCH_ID}
         SITE_HARBOR_ID: ${E2E_HARBOR_ID}
         DOCK_SHIP_ERROR_QUEUE: ${DSS_ERROR_QUEUE}
         JMS_JNDI_INITIAL_CONTEXT_FACTORY: ${JMS_JNDI_INITIAL_CONTEXT_FACTORY}
         JMS_JNDI_PROVIDER_URL: ${DSS_JMS_PROVIDER_URL}
         JMS_JNDI_CONNECTION_FACTORY: ${JMS_JNDI_CONNECTION_FACTORY}
         JMS_USERNAME: ${JMS_USERNAME}
         JMS_PASSWORD: ${JMS_PASSWORD}
         JMS_JNDI_EXTRA_PROPERTIES_FILE: ${DSS_JNDI_EXTRA_IN_CONTAINER}
       volumes:
         - ${DSS_CON_JAR}:/app/app.jar:ro
         - ${DSS_EMS_LIB}:/app/lib:ro
         - ${DSS_JNDI_EXTRA_FILE}:/app/jndi-extra.properties:ro
   volumes:
     local-mysql-data:
   ```

   Buat juga `.e2e/staging/compose-check.env` (di-commit, **tanpa** nilai asli) berisi setiap variabel yang dipakai file compose dengan
   nilai contoh palsu (mis. `DEV_DB_PASSWORD=contoh-bukan-rahasia`, `DSS_PUB_JAR=/tmp/app.jar`). File ini hanya untuk gate `compose-valid`.

2. **Ubah `.e2e/staging/apps.sh`** (hapus semua `nohup`, `java`, `kill`, pid-file). Tambahkan fungsi `compose_env` yang, setelah `load_env`, mengekspor:
   - `DSS_PROJECT` = `${E2E_COMPOSE_PROJECT:-dss-e2e}` (dipakai sebagai `-p`);
   - `DSS_PUB_JAR`, `DSS_CON_JAR` = path **absolut** JAR hasil `build` (`$(pwd)/cloud-publisher/target/cloud-publisher-*-SNAPSHOT.jar`, dst.);
   - `DSS_EMS_LIB` = path absolut `EMS_LIB_DIR`;
   - `DSS_JNDI_EXTRA_FILE` = path absolut `JMS_JNDI_EXTRA_PROPERTIES_FILE` bila terisi, selain itu path absolut file kosong
     `$OUT_DIR/jndi-extra-kosong.properties` (dibuat bila belum ada); `DSS_JNDI_EXTRA_IN_CONTAINER` = `/app/jndi-extra.properties` bila terisi, selain itu kosong;
   - `DSS_DEV_DB_URL` = `jdbc:mysql://<host>:$DEV_DB_PORT/$DEV_DB_NAME`, dan `DSS_JMS_PROVIDER_URL` = `JMS_JNDI_PROVIDER_URL`, dengan aturan:
     host `127.0.0.1` atau `localhost` diganti `host.docker.internal` (perlu untuk lingkungan latihan); host lain apa adanya;
   - `DSS_ERROR_QUEUE` = `$(error_queue)`; serta `export` biasa untuk `DEV_DB_USER DEV_DB_PASSWORD LOCAL_DB_NAME LOCAL_DB_USER LOCAL_DB_PASSWORD LOCAL_DB_PORT
     E2E_BRANCH_ID E2E_HARBOR_ID JMS_JNDI_INITIAL_CONTEXT_FACTORY JMS_JNDI_CONNECTION_FACTORY JMS_USERNAME JMS_PASSWORD`.
   - `dc` = `docker compose -p "$DSS_PROJECT" -f .e2e/staging/docker-compose.e2e.yml`. Pemetaan nama: `publisher` → service `cloud-publisher`,
     `consumer` → service `local-consumer`.

   Perintah (nama persis; tampilkan semuanya di pesan `usage`):
   - `build` — tetap `mvn -B -DskipTests package`.
   - `up-db` — `dc up -d local-mysql`, tunggu sampai health `healthy` (maks. 150 dtk).
   - `start publisher|consumer` — `dc up -d --no-deps <service>` (consumer: `dc up -d local-consumer` supaya `depends_on` berlaku), lalu tunggu maks. 120 dtk
     sampai jumlah baris `Started CloudPublisherApplication` / `Started LocalConsumerApplication` di log container bertambah dibanding sebelum start;
     bila tidak, cetak 30 baris terakhir log container dan exit 1.
   - `stop publisher|consumer|all` — `dc stop <service>` (`all` = kedua aplikasi; `local-mysql` tetap hidup).
   - `status` — satu baris per aplikasi (`BERJALAN`/`BERHENTI`) berdasarkan `dc ps --status running --services`, baris terakhir `BERJALAN=<n>` (hanya dua aplikasi dihitung).
   - `logs` — tulis `$OUT_DIR/publisher.log` dan `$OUT_DIR/consumer.log` dari `dc logs --no-color --no-log-prefix <service>`. Bila container
     service itu tidak ada, file lama **tidak** ditimpa.
   - `resync --id <id>` / `resync --harbor --since <waktu>` — `dc run --rm --no-deps cloud-publisher <argumen --sync.resync.* yang sama seperti sekarang>`,
     output ke `$OUT_DIR/resync-<n>.log`, kembalikan exit code container, cetak baris `Resync selesai`.
   - `net-off publisher` / `net-on publisher` — `docker network disconnect|connect "${DSS_PROJECT}_default" <id container dari dc ps -q cloud-publisher>`.
   - `restarts` — cetak `RestartCount` container `cloud-publisher` dan `local-consumer` (`docker inspect -f '{{.RestartCount}}'`), baris terakhir = jumlah keduanya.
   - `down` — `dc down -v` (menghapus container dan volume DB lokal).
   - `config` — `dc config -q` (memeriksa file compose dengan variabel yang sudah diekspor).

3. **`lib.sh`**: bila perlu, tambahkan fungsi kecil yang dipakai bersama (mis. `refresh_logs` = `bash .e2e/staging/apps.sh logs >/dev/null 2>&1`).
   Jangan mengubah `load_env`, `read_env_file`, `write_cnf`, `sql_*`, `test_queue`, `error_queue`, `safe_id`.

4. **`preflight.sh`**: tambah dua cek di akhir (sebelum baris `PREFLIGHT_GAGAL=`), format sama dengan cek lain:
   - `P11`: `docker compose version` dan `docker info` berhasil → OK, selain itu GAGAL.
   - `P12`: dari container sementara di jaringan project (`docker network create` tidak boleh; pakai `docker run --rm --add-host=host.docker.internal:host-gateway eclipse-temurin:17-jre bash -c 'timeout 5 bash -c "exec 3<>/dev/tcp/<host>/<port>"'`)
     host:port DB dev (dari `DSS_DEV_DB_URL`) dan host:port EMS (dari `DSS_JMS_PROVIDER_URL`) terjangkau → OK; salah satu tidak → GAGAL dengan nama yang gagal (tanpa password).
   - Bila container `local-mysql` tidak hidup saat P4 memeriksa DB lokal, pesan GAGAL-nya menyarankan `apps.sh up-db`.

5. **`cleanup.sh --verify`**: bagian DB lokal hanya dihitung bila service `local-mysql` sedang berjalan; bila tidak, cetak
   `INFO DB lokal (container) sudah tidak ada, dihitung 0` dan lanjutkan. Baris terakhir tetap `SISA=<n>`.

6. **`scenario.sh`**: S1–S10 **tidak diubah**, kecuali satu hal: sebelum membaca file log (`log_count`), panggil `refresh_logs`.
   Tambahkan dua skenario baru:
   - **`S11`** (publisher putus jaringan lalu pulih), urutannya persis:
     1. catat `S11_RESTART_BEFORE` = output terakhir `apps.sh restarts` untuk publisher saja (boleh dihitung dari `docker inspect`);
     2. catat `S11_OB_BEFORE` = jumlah baris `integration_outbox` dengan `aggregate_id` = id baris uji S1;
     3. `apps.sh net-off publisher`, catat `S11_OFF_AT` (waktu DB dev); tunggu 20 dtk;
     4. `UPDATE dock_ship SET updated_at = NOW(), gs_regu = <nilai lain yang sudah ada di pelabuhan sumber> WHERE id = '<id baris uji S1>'` (pakai fungsi yang sudah dipakai S2/S8 untuk memilih nilai `gs_regu`);
     5. tunggu 40 dtk; catat `S11_OB_DURING` = jumlah baris outbox id itu (harus sama dengan `S11_OB_BEFORE`);
     6. `apps.sh net-on publisher`, catat `S11_ON_AT`; tunggu maks. 180 dtk sampai ada event baru untuk id itu yang `PUBLISHED` dan inbox-nya ada; simpan event id-nya `S11_EVENT_ID`.
     Semua nilai `S11_*` ditulis ke `out/state.env`.
   - **`PROBE-DBLOKAL`** (dijalankan setelah S11):
     1. `dc stop local-mysql` (lewat fungsi di `apps.sh` atau panggilan `docker compose` dengan project yang sama); catat waktu;
     2. `UPDATE` baris uji S1 sekali lagi seperti langkah S11.4; tunggu maks. 120 dtk sampai event baru `PUBLISHED`; simpan `PROBE_EVENT_ID`;
     3. tunggu 30 dtk; `dc start local-mysql`, tunggu `healthy`; tunggu maks. 180 dtk sampai inbox event itu ada;
     4. tulis ke `out/state.env`: `PROBE_DBLOKAL_HASIL=TERKIRIM` bila inbox event itu `SUCCESS`, selain itu `HILANG`; `PROBE_DBLOKAL_LOG_GAGAL` = jumlah baris
        log consumer sejak waktu langkah 1 yang memuat `CannotGetJdbcConnectionException` atau `Communications link failure`;
     5. pemulihan: `apps.sh resync --id <id baris uji S1>`, tunggu inbox event resync itu `SUCCESS` (maks. 120 dtk).
   - `scenario.sh all` = S1 … S10, S11, PROBE-DBLOKAL berurutan. `scenario.sh S11` dan `scenario.sh PROBE-DBLOKAL` bisa dijalankan sendiri.

7. **`check.sh`**: logika S1–S10, G1, G2 **tidak diubah**, kecuali memanggil `refresh_logs` sekali di awal `main`. Tambahkan:
   - **`S11`** LULUS bila semua benar: `S11_OB_DURING == S11_OB_BEFORE`; `S11_EVENT_ID` berstatus `PUBLISHED` di outbox dev; inbox lokal event itu `SUCCESS`
     (atau `IGNORED_OLD_EVENT` bila sudah tersusul event yang lebih baru); checksum dev = lokal untuk id baris uji S1; `RestartCount` publisher sekarang == `S11_RESTART_BEFORE`.
   - **`G3`** LULUS bila output terakhir `apps.sh restarts` = 0.
   - **INFO** (sebelum baris `GAGAL=`), tidak dihitung:
     - `MODE docker project=<DSS_PROJECT> restart_publisher=<n> restart_consumer=<n>`
     - `PROBE-DBLOKAL HASIL=<TERKIRIM|HILANG|BELUM> log_gagal_db=<n> event=<PROBE_EVENT_ID>`
     - jumlah baris `integration_poll_error` dan jumlah outbox `FAILED` per queue (bila sudah ada di versi sekarang, biarkan).
   - Urutan baris hasil: S1 … S10, S11, G1, G2, G3. Tanpa `out/state.env` semuanya `GAGAL (belum dijalankan)` dan baris terakhir `GAGAL=14`.

8. Jalankan `python3 tools/gate.py tasks/TASK-2-f.md --only harness-sintaks,compose-valid,compose-var-lengkap,compose-tanpa-nilai,compose-tz,jvm-langsung-dihapus,apps-perintah-baru,check-merah,check-cakupan,check-hapus-baris,scenario-hapus-baris`.
   ⏸ **CHECKPOINT 1**: tunjukkan output gate itu, isi `docker-compose.e2e.yml`, dan diff `apps.sh`, `check.sh`, `scenario.sh`. Tunggu persetujuan Akbar.

9. **`rehearsal.sh`** (mode Docker untuk lingkungan latihan):
   - Jangan lagi menyalakan container `dss-rh-local`; DB lokal latihan = service `local-mysql` dari compose dengan project `dss-rh`.
   - `rehearsal.env` ditambah `E2E_COMPOSE_PROJECT=dss-rh`, dan `LOCAL_DB_PORT=3318` tetap; `LOCAL_DB_PASSWORD` latihan minimal 8 karakter (ubah `PW` bila perlu).
   - `rehearsal.sh down` juga menjalankan `apps.sh down` dengan env latihan (menghapus container project `dss-rh`).
   - Container `dss-rh-dev` (MariaDB) dan `dss-rh-ems` (Artemis) tetap seperti sekarang.

10. **Latihan penuh**, perintah persis:
    ```
    bash .e2e/staging/rehearsal.sh up --reuse 1011 348 1 123      # tanpa --reuse bila belum pernah "up" (butuh VPN ke DB dev, baca saja)
    bash .e2e/staging/rehearsal.sh run apps.sh up-db
    bash .e2e/staging/rehearsal.sh run preflight.sh
    bash .e2e/staging/rehearsal.sh run migrate.sh dev --with-v4
    bash .e2e/staging/rehearsal.sh run migrate.sh local
    bash .e2e/staging/rehearsal.sh run apps.sh build
    bash .e2e/staging/rehearsal.sh run apps.sh start consumer
    bash .e2e/staging/rehearsal.sh run apps.sh start publisher
    bash .e2e/staging/rehearsal.sh run scenario.sh all
    bash .e2e/staging/rehearsal.sh run check.sh | tee .e2e/staging/out/rehearsal/check-latihan.txt
    bash .e2e/staging/rehearsal.sh run apps.sh stop all
    bash .e2e/staging/rehearsal.sh down
    ```
    Preflight latihan boleh GAGAL hanya di P3 (JAR TIBCO; latihan memakai JAR Artemis). Skenario gagal: pakai superpowers:systematic-debugging.
    Penyebab di harness → perbaiki skrip yang diizinkan, ulangi dari `rehearsal.sh down`. Penyebab di aplikasi → **BERHENTI** dan laporkan buktinya (log, query).
    `PROBE-DBLOKAL HASIL=HILANG` **bukan** kegagalan task: laporkan saja.

11. ⏸ **CHECKPOINT 2**: tunjukkan isi `check-latihan.txt` (14 baris hasil + bagian INFO + `GAGAL=`) dan 20 baris log consumer di sekitar waktu PROBE. Tunggu persetujuan.

12. Jalankan gate penuh `python3 tools/gate.py tasks/TASK-2-f.md`. Gate `preflight` memakai `staging.env` asli; bila gagal **hanya** karena P3/P4/P10/P12
    (JAR TIBCO belum ada atau VPN), tulis status **BLOCKED (lingkungan)** dan sebutkan baris P yang gagal. Tulis laporan sesuai AGENTS.md §2.

## 5. Contoh

- ✅ Benar: `apps.sh start consumer` → `docker compose -p dss-e2e -f .e2e/staging/docker-compose.e2e.yml up -d local-consumer`, lalu menunggu baris `Started LocalConsumerApplication` bertambah.
- ❌ Salah: `apps.sh start consumer` masih menjalankan `nohup java ...` "sebagai cadangan bila Docker gagal".
- ✅ Benar: compose memakai `SPRING_DATASOURCE_PASSWORD: ${DEV_DB_PASSWORD}`.
- ❌ Salah: compose memakai `env_file: staging.env` (semua rahasia masuk ke kedua container) atau menulis nilai langsung.
- ✅ Benar: S11 LULUS karena selama `net-off` jumlah outbox tetap, setelah `net-on` ada event baru yang sampai, dan `RestartCount` publisher tidak berubah.
- ❌ Salah: S11 memakai `apps.sh stop publisher`/`start publisher` (itu menguji restart, bukan pulih dari putus jaringan).
- ❌ Salah: mengubah `c_s5` atau fungsi checksum di `check.sh` supaya latihan lulus.
- ❌ Salah: PROBE diubah menjadi "matikan DB lokal sebelum event dikirim dan nyalakan sebelum consumer menerimanya" supaya hasilnya `TERKIRIM`.

## 6. Scope
```scope
base: feature/p0-production-readiness
allow:
  - .e2e/staging/docker-compose.e2e.yml
  - .e2e/staging/compose-check.env
  - .e2e/staging/apps.sh
  - .e2e/staging/lib.sh
  - .e2e/staging/preflight.sh
  - .e2e/staging/cleanup.sh
  - .e2e/staging/scenario.sh
  - .e2e/staging/check.sh
  - .e2e/staging/rehearsal.sh
protect:
  - .e2e/staging/no-secrets.sh
  - .e2e/staging/staging.env.example
  - .e2e/staging/migrate.sh
  - docs/**
  - shared-contract/**
  - cloud-publisher/**
  - local-consumer/**
ignore:
  - docs/superpowers/*
```

## 7. Gerbang
```gates
- name: harness-sintaks
  run: test -f .e2e/staging/docker-compose.e2e.yml && test -f .e2e/staging/compose-check.env && for f in lib preflight migrate apps scenario check cleanup rehearsal no-secrets; do bash -n ".e2e/staging/$f.sh" || exit 1; done
  pass: exit=0
- name: compose-valid
  run: docker compose --env-file .e2e/staging/compose-check.env -p dss-e2e -f .e2e/staging/docker-compose.e2e.yml config -q
  pass: exit=0
- name: compose-var-lengkap
  run: docker compose --env-file .e2e/staging/compose-check.env -p dss-e2e -f .e2e/staging/docker-compose.e2e.yml config -q 2>&1 | grep -c 'not set'
  pass: eq=0
- name: compose-tanpa-nilai
  run: grep -iE 'PASSWORD|_USER|_URL|_HOST' .e2e/staging/docker-compose.e2e.yml | grep -v '^[[:space:]]*#' | grep -vc '\$'
  pass: eq=0
- name: compose-tz
  run: grep -c 'Asia/Jakarta' .e2e/staging/docker-compose.e2e.yml
  pass: min=5
- name: jvm-langsung-dihapus
  run: grep -v '^[[:space:]]*#' .e2e/staging/apps.sh | grep -cE 'nohup|java -|kill '
  pass: eq=0
- name: apps-perintah-baru
  run: bash .e2e/staging/apps.sh 2>&1 | grep -oE 'up-db|down|logs|net-off|net-on|restarts|config' | sort -u | wc -l
  pass: eq=7
- name: check-merah
  run: test ! -f .e2e/staging/out/state.env && bash .e2e/staging/check.sh
  pass: eq=14
- name: check-cakupan
  run: bash .e2e/staging/check.sh | grep -cE '^(S([1-9]|1[01])|G[1-3]) (LULUS|GAGAL)'
  pass: eq=14
- name: check-hapus-baris
  run: git diff -U0 feature/p0-production-readiness -- .e2e/staging/check.sh | grep -cE '^-[^-]'
  pass: max=15
- name: scenario-hapus-baris
  run: git diff -U0 feature/p0-production-readiness -- .e2e/staging/scenario.sh | grep -cE '^-[^-]'
  pass: max=15
- name: preflight
  run: bash .e2e/staging/apps.sh up-db >/dev/null 2>&1; bash .e2e/staging/preflight.sh
  pass: eq=0
  timeout: 400
- name: latihan-hasil
  run: test -f .e2e/staging/out/rehearsal/check-latihan.txt && tail -n 1 .e2e/staging/out/rehearsal/check-latihan.txt
  pass: eq=0
- name: latihan-lengkap
  run: grep -cE '^(S([1-9]|1[01])|G[1-3]) LULUS' .e2e/staging/out/rehearsal/check-latihan.txt
  pass: eq=14
- name: latihan-probe
  run: grep -cE '^PROBE-DBLOKAL HASIL=(TERKIRIM|HILANG)' .e2e/staging/out/rehearsal/check-latihan.txt
  pass: eq=1
- name: latihan-mode-docker
  run: grep -c '^MODE docker project=dss-rh' .e2e/staging/out/rehearsal/check-latihan.txt
  pass: eq=1
- name: aplikasi-tidak-jalan
  run: bash .e2e/staging/apps.sh status
  pass: eq=0
- name: container-tersisa
  run: docker ps -a --filter label=com.docker.compose.project=dss-rh -q | wc -l
  pass: eq=0
- name: rahasia
  run: bash .e2e/staging/no-secrets.sh
  pass: eq=0
- name: kode-tidak-berubah
  run: git diff --name-only feature/p0-production-readiness -- shared-contract cloud-publisher local-consumer docs .e2e/staging/migrate.sh | wc -l
  pass: eq=0
```

Catatan gate:
- `compose-tanpa-nilai`: setiap baris compose yang menyebut password/user/url/host harus memakai `${...}`.
- `check-hapus-baris` / `scenario-hapus-baris`: membatasi baris lama yang dihapus, supaya S1–S10 tidak dirombak.
- `preflight`: menyalakan `local-mysql` project `dss-e2e` (bukan menulis data). Setelah gate penuh, `bash .e2e/staging/apps.sh down` boleh dijalankan.

## 8. Definisi selesai
- [ ] `python3 tools/gate.py tasks/TASK-2-f.md` → LULUS, atau BLOCKED (lingkungan) dengan hanya `preflight` yang gagal karena P3/P4/P10/P12
- [ ] CHECKPOINT 1 dan 2 disetujui Akbar
- [ ] Laporan sesuai AGENTS.md §2, termasuk isi `check-latihan.txt` dan baris `PROBE-DBLOKAL`, bagian "TIDAK dikerjakan" dan "Deviasi" terisi
