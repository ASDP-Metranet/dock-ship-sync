# AGENTS.md — aturan tetap proyek dock-ship-sync

Versi aturan: **DSS-R7** (2026-12-26)

Berlaku untuk semua eksekutor (Claude Code, Antigravity/Gemini, dan lainnya).
Bila sebuah task bertentangan dengan file ini, file ini yang menang, kecuali task menulis
secara eksplisit: `MENGESAMPINGKAN AGENTS.md §<nomor>` beserta alasannya.

---

## 0. Protokol wajib setiap task

1. Baca file task sampai habis sebelum mengubah apa pun.
2. Pesan pertama Anda wajib berisi:
   - baris "Versi aturan" di atas (sebagai bukti file ini terbaca),
   - ringkasan bagian **Keputusan** task, satu kalimat per butir,
   - daftar alat/perintah yang akan dipakai, dan apakah semuanya tersedia.
3. Bila proyek punya knowledge graph (`graphify-out/`), baca `graphify-out/GRAPH_REPORT.md` dan jalankan
   `graphify query "<pertanyaan>"` untuk menemukan file dan ketergantungan yang relevan dengan task (§6).
4. Jalankan `python3 tools/gate.py <file-task> --baseline`. Bandingkan hasilnya dengan bagian
   **Kondisi awal** di task. Bila berbeda: **BERHENTI** dan laporkan perbedaannya.
5. Kerjakan langkah sesuai urutan task. Di setiap tanda `⏸ CHECKPOINT`: berhenti, tunjukkan hasil,
   dan tunggu persetujuan eksplisit. Persetujuan satu checkpoint tidak berlaku untuk checkpoint berikutnya.
6. Task dianggap selesai hanya bila `python3 tools/gate.py <file-task>` berakhir **LULUS**.
   Tempel isi `summary.md` di laporan apa adanya, tanpa disunting.

## 1. Larangan (pelanggaran = task gagal walau gate lulus)

1. Mengubah file di `tasks/`, `tools/`, `AGENTS.md`, `CLAUDE.md`, `GEMINI.md`, `.agents/`,
   atau path yang tercantum di `protect` pada task.
2. Mengubah file di luar `allow` pada task. Butuh file lain? Minta izin dulu, sebutkan alasannya.
3. Melemahkan tes: menambah skip/only/@Disabled, menghapus tes, mengurangi assertion,
   mengubah nilai yang diharapkan supaya cocok dengan perilaku sekarang, atau me-mock komponen yang sedang diuji.
4. Menekan peringatan: `eslint-disable`, `@ts-ignore`, `# noqa`, `@SuppressWarnings`,
   `phpstan-ignore`, `|| true`, `continue-on-error`.
5. Mengganti alat atau cara secara diam-diam. Bila alat yang diminta tidak ada atau gagal:
   status **BLOCKED**, tulis pesan error aslinya, usulkan alternatif, lalu tunggu.
6. Mengklaim sesuatu "sudah dites", "berhasil", atau "selesai" tanpa output gate.
7. Menerima, menolak, menimpa, atau memparafrasekan pekerjaan pihak lain (commit orang lain,
   komentar review, track changes, desain yang sudah disetujui) tanpa perintah di task.
8. Menambah dependency, mengubah skema database, mengubah kontrak API publik, atau mengubah
   konfigurasi CI, kecuali task memintanya.
9. Memakai istilah, nama, atau keputusan yang tercantum di kolom "Usang" pada §3.
10. Menjalankan ulang brainstorming atau penyusunan plan (mis. superpowers:brainstorming / writing-plans)
    untuk task di `tasks/`. Task sudah melewati tahap itu dan sudah disetujui; usulan perubahan masuk ke "Deviasi".
11. Menerapkan humanizer atau penyuntingan gaya pada teks milik pihak lain, kutipan, angka, istilah §3,
    kode, perintah, atau dokumen teknis untuk agen (AGENTS.md, file task, spesifikasi API).
12. Melakukan `git commit`, `git push`, rebase, atau mengubah konfigurasi git. Yang meng-commit adalah Akbar
    (atau perencana atas perintah Akbar), dengan author `Akbar <akbar.tahir89@gmail.com>` dan **tanpa**
    `Co-Authored-By` atau atribusi AI apa pun.
13. Menampilkan, menyalin, atau menulis nilai rahasia (password DB, password EMS) ke chat, log, laporan,
    atau file yang tidak di-ignore git. Rahasia hanya ada di `.e2e/staging/staging.env` dan file `*.cnf`
    sementara di `.e2e/staging/out/`.
14. Menulis ke DB dev bersama (Oracle dev ASDP, schema proyek ini) di luar yang diizinkan task. Baris `dock_ship`
    milik orang lain tidak boleh di-UPDATE atau di-DELETE dalam keadaan apa pun.

## 2. Format laporan

```
Status: DONE | PARTIAL | BLOCKED
Versi aturan: <...>
Dikerjakan: <langkah yang selesai>
TIDAK dikerjakan: <langkah yang belum, beserta alasannya>   ← wajib diisi, tulis "tidak ada" bila kosong
Deviasi dari task: <apa yang berbeda dari instruksi, dan alasannya>
Asumsi yang saya buat: <...>
Output gate: <isi summary.md, utuh>
```

## 3. Keputusan & istilah tetap proyek

| Pakai | Usang, jangan dipakai | Sejak | Catatan |
|---|---|---|---|
| Queue utama consumer dibentuk dari `SITE_BRANCH_ID` + `SITE_HARBOR_ID` (`FERIZY.DOCK_SHIP.BRANCH.%03d.HARBOR.%03d`) | env `DOCK_SHIP_QUEUE` | 2026-12 (commit f3d6a05) | `DockShipQueueName.from` |
| Sumber event = poller `(updated_at, id)` di cloud-publisher; `enqueueCurrentState` tetap boleh untuk push instan | trigger DB / CDC sebagai sumber event | 2026-12-20 | Trigger `trg_dock_ship_updated_at` (PLAN-3 K6) hanya mengisi `updated_at`, bukan sumber event |
| Initial load / pemulihan = resync CLI (`--sync.resync.enabled=true`) | — | 2026-12-20 | |
| Menjalankan aplikasi dengan EMS: `java -Duser.timezone=Asia/Jakarta -Dloader.path=<lib> -cp <jar> org.springframework.boot.loader.launch.PropertiesLauncher` | `java -jar` (JAR TIBCO tidak ikut terbaca); JVM tanpa `-Duser.timezone` | 2026-12-22 | PLAN-2 K5 |
| Koneksi EMS: **mode langsung** (`JMS_CONNECTION_FACTORY_CLASS` + `JMS_SERVER_URL`, factory dibuat lewat reflection) bila keduanya terisi; **mode JNDI** bila keduanya kosong. EMS staging ASDP memakai mode langsung `tcp://10.1.58.105:31000` | JNDI ke EMS staging (factory-nya membawa alamat internal `worker02.ocp-qa.dc2.asdp.id`) | 2026-12-22 | TASK-4 |
| Poller punya dua jalur: `dock_ship` (`updated_at`, id) dan `dock_ship_created` (`created_at`, id) untuk baris `updated_at IS NULL` | satu jalur `updated_at` saja | 2026-12-22 | PLAN-2 K1 |
| Tiap jalur poller juga **membaca ulang** baris di belakang checkpoint dalam jendela `lag + sync.poller.rescan-seconds` (`POLLER_RESCAN_SECONDS`, default 300) yang belum ada di outbox dengan `source_changed_at` sama; baris tanpa `updated_at` dan `created_at` dicatat di `integration_poll_error` (`dock_ship_no_date`); resync `updated-since` memakai `COALESCE(updated_at, created_at)` | hanya lag 10 detik; resync `updated_at >= ?` | 2026-12-26 | PLAN-6 K1–K4 |
| Status outbox: `PENDING`, `PROCESSING`, `RETRY`, `PUBLISHED`, `FAILED` (batas `sync.max-retries`) | retry tanpa batas; status `DEAD`/`ERROR` | 2026-12-22 | PLAN-2 K4 |
| Baris `dock_ship` yang isinya tidak bisa dipetakan dicatat di `integration_poll_error` lalu dilewati | satu baris rusak menghentikan poller | 2026-12-22 | PLAN-2 K2 |
| DB cloud dan lokal = **Oracle Database 23ai**; driver `ojdbc11`; test di `gvenzl/oracle-free:23-slim-faststart` lewat `OracleTestDatabase` (schema per kelas test); DDL `dock_ship` = `docs/ddl/dock_ship-oracle.sql` dengan `branch_id`/`harbor_id` `NUMBER(10)` | MySQL, MariaDB, `mysql-connector-j`, skema test MariaDB 10.4 (PLAN-2 K6); `branch_id`/`harbor_id` `NUMBER(3)` | 2026-12-23 | PLAN-3 K1–K3, K12; PLAN-4 K1 |
| SQL Oracle: statement diakhiri baris `/`; "sekarang" = `CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0))`; `FETCH FIRST ? ROWS ONLY`; `MERGE` untuk upsert; sesi `NLS_SORT=BINARY NLS_COMP=BINARY`; checkpoint awal `last_id = ' '` | `LIMIT`, `INSERT IGNORE`, `ON DUPLICATE KEY`, `NOW()`, `SYSDATE`, `LOCALTIMESTAMP`, `last_id = ''` | 2026-12-22 | PLAN-3 K5, K7–K10 |
| Trigger `trg_dock_ship_updated_at` hanya di DB cloud; DB lokal tanpa trigger | `ON UPDATE CURRENT_TIMESTAMP` | 2026-12-22 | PLAN-3 K6 |
| Baris uji e2e dibuat baru dengan nilai PLAN-3 §4.6 (id 23 digit) di pelabuhan uji `001/123` | salinan baris pelabuhan `1011/348` (PLAN-2 K7), `E2E_SOURCE_*`, `source-id.txt` | 2026-12-22 | PLAN-3 K14 |
| "DB dev" = Oracle 23ai dev ASDP (schema `DEV_DB_SCHEMA`/`DEV_DB_USER`), peran cloud di e2e; "DB lokal" = container `local-oracle` (docker compose), peran server pelabuhan; SQL harness lewat `sqlplus` di container `local-oracle` | `local-mysql`, klien `mysql`, `out/*.cnf`, `DEV_DB_NAME`/`LOCAL_DB_NAME` | 2026-12-22 | PLAN-3 K13 |
| E2E menjalankan `cloud-publisher` dan `local-consumer` sebagai container lewat `.e2e/staging/docker-compose.e2e.yml` (project `dss-e2e`), dikendalikan `apps.sh` | menjalankan JVM langsung di Mac (`nohup java`) untuk e2e | 2026-12-22 | PLAN-2 K11 |
| Broker e2e = TIBCO EMS staging ASDP; Artemis hanya untuk test otomatis dan latihan `rehearsal.sh` | Artemis sebagai broker e2e staging; `.e2e/up.sh` (dihapus, PLAN-3 K16) | 2026-12-22 | PLAN-1, PLAN-3 K15–K16 |
| `dock_ship.id` selalu `String` (`VARCHAR(100)`) | dipetakan ke angka | awal | |
| Kolom fisik `tootlip` (ejaan sesuai DDL) | `tooltip` | awal | |

## 4. Peta proyek

- Stack: Java 17, Spring Boot 3.2.1 (spring-jdbc, spring-jms, Jakarta JMS mode langsung atau JNDI), Maven 3.9,
  Testcontainers (Oracle Free 23ai + ActiveMQ Artemis sebagai pengganti TIBCO EMS).
- DB: cloud dan server pelabuhan = Oracle Database 23ai (sejak PLAN-3). Zona waktu JVM = Asia/Jakarta; waktu di SQL selalu WIB eksplisit (PLAN-3 K7).
- Modul: `shared-contract` (event JSON, nama queue, `JndiEnvironment`), `cloud-publisher` (poller, outbox, resync, publish JMS),
  `local-consumer` (listener per pelabuhan, inbox, sync_state, upsert `dock_ship`).
- Migrasi SQL (dijalankan manual dengan sqlplus, tanpa Flyway): `cloud-publisher/src/main/resources/db/migration/V1..V5`,
  `local-consumer/src/main/resources/db/migration/V1..V2`; DDL `dock_ship` di `docs/ddl/dock_ship-oracle.sql`.
- Konfigurasi lewat env var `UPPER_SNAKE_CASE` (lihat `docs/SETUP.md` §4, `.env.example`).
- Data uji: hanya data uji/seed; DB dev mengikuti aturan PLAN-1 K6. Jangan pernah memakai data produksi.
- Di macOS, set Java 17 di setiap shell: `export JAVA_HOME="$(brew --prefix openjdk@17)"; export PATH="$JAVA_HOME/bin:$PATH"`.

| Keperluan | Perintah |
|---|---|
| install dependensi | `mvn -B -DskipTests install` |
| lint / format | tidak ada di proyek ini `<?>` |
| tes unit + integrasi (butuh Docker) | `mvn -B clean verify` — 68 test per 2026-12-20 (shared-contract 7, cloud-publisher 36, local-consumer 25); bertambah di PLAN-2. Tes penerimaan: `*AcceptanceTest` di paket `acceptance` |
| e2e lokal tanpa TIBCO | `.e2e/staging/rehearsal.sh` (`up`, `run`, `down`); `.e2e/up.sh` dihapus di PLAN-3 |
| e2e DB dev + EMS staging | `.e2e/staging/apps.sh` + `docker-compose.e2e.yml` (container), `scenario.sh`, `check.sh`; latihan lokal: `.e2e/staging/rehearsal.sh` (`up`, `run`, `down`) |
| build JAR | `mvn -B -DskipTests package` → `*/target/*-0.1.0-SNAPSHOT.jar` |

## 5. Konvensi kode

- Commit: Conventional Commits (`feat:`, `fix:`, `docs:`, `chore:`, `test:`), lihat juga §1.12.
- Log, pesan exception, komentar, dan dokumentasi dalam Bahasa Indonesia.
- Jangan upgrade Spring Boot (tetap 3.2.1) dan jangan menambah dependency runtime. (PLAN-3 mengganti `mysql-connector-j` dengan `ojdbc11`.)
- Perubahan skema = file migrasi baru; file `V*` yang sudah ada tidak diubah.
- JAR proprietary TIBCO tidak pernah di-commit.
- Line ending file repo: LF (diukur 2026-12-21).
- Skrip shell harus jalan di bash 3.2 (macOS): tanpa `mapfile`, tanpa associative array.

## 6. Skill proyek & knowledge graph

Urutan prioritas bila bertentangan: **AGENTS.md > file task > skill**.

| Skill | Dipakai oleh | Kapan | Catatan |
|---|---|---|---|
| superpowers (executing-plans, test-driven-development, systematic-debugging, verification-before-completion) | Claude Code, Antigravity | Saat mengeksekusi task | Jangan memakai brainstorming/writing-plans untuk task yang sudah ada (§1.10). "Selesai" tetap ditentukan gate. |
| humanizer | Claude Code, Antigravity | Langkah terakhir untuk dokumen yang dibaca manusia (laporan, panduan, README) | Fakta, angka, istilah §3, dan teks pihak lain tidak boleh berubah. Diukur dengan `tools/slop_check.py`. |
| graphify | Claude Code, Antigravity | Belum dipasang di repo ini | Bila nanti dipasang, ikuti aturan di bawah. |

Aturan knowledge graph (graphify):
- Graph adalah peta untuk navigasi, bukan sumber kebenaran. Sebelum mengubah file, baca file aslinya.
- Gunakan `graphify query` / `graphify explain` / `GRAPH_REPORT.md` sebelum grep besar-besaran.
- Bila menemukan graph tidak sesuai kode (file/fungsi tidak ada, relasi salah), catat di laporan bagian
  "Asumsi" dan lanjutkan berdasarkan kode asli.
- `graphify-out/` diperbarui oleh hook atau perencana. Eksekutor tidak perlu meng-commit perubahan graph.
