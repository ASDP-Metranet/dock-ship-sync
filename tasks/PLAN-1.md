# PLAN-1: Uji e2e dock-ship-sync dengan DB dev dan TIBCO EMS staging

> Implementation plan = gambaran besar + pembagian task. Plan TIDAK dieksekusi langsung;
> yang dieksekusi adalah file `TASK-*.md` yang diturunkan dari plan ini.

## 1. Tujuan

Membuktikan rantai `dock-ship-sync` hasil P0 (poller, resync, kredensial EMS, PropertiesLauncher) berjalan di
lingkungan nyata, bukan hanya di Testcontainers/Artemis: `cloud-publisher` membaca `dock_ship` di DB dev ASDP,
mengirim event ke TIBCO EMS staging ASDP, dan `local-consumer` untuk satu pelabuhan uji menulisnya ke MySQL lokal
di Mac Akbar. Hasil akhirnya: harness e2e di `.e2e/staging/`, DDL `dock_ship` dev yang tercatat di
`docs/ddl/dock_ship-dev.sql`, dan laporan `docs/e2e/HASIL-E2E-DEV-STAGING.md` dengan semua skenario §4 LULUS.

```mermaid
flowchart LR
  subgraph DEV["DB dev ASDP (cloud)"]
    DS[(dock_ship)] --> P[poller] --> OB[(integration_outbox)]
  end
  OB --> PUB[cloud-publisher\ndi Mac] --> EMS[[TIBCO EMS staging\nqueue pelabuhan uji]]
  EMS --> CON[local-consumer\ndi Mac] --> LDB[(MySQL lokal\ndock_ship + inbox)]
```

## 2. Keputusan

| # | Keputusan | Menggantikan | Alasan singkat |
|---|---|---|---|
| K1 | DB cloud = DB dev ASDP (Core_ticketing dev, dipakai bersama tim). DB lokal = MySQL di Mac Akbar. | MySQL container di `.e2e/up.sh` (untuk uji ini saja) | Permintaan Akbar 2026-12-21 |
| K2 | Broker = TIBCO EMS staging ASDP, lewat JNDI + `JMS_USERNAME`/`JMS_PASSWORD` (+ file properti TLS bila perlu). | Artemis | Tidak ada EMS dev; akses staging sudah diberikan |
| K3 | Poller **nyala penuh** selama uji. Perubahan `dock_ship` pelabuhan lain di DB dev ikut masuk outbox dan dikirim. Tidak dihentikan; jumlahnya dicatat di laporan. | Opsi poller terbatas/mati | Keputusan Akbar 2026-12-21 |
| K4 | Pelabuhan uji = `E2E_BRANCH_ID`/`E2E_HARBOR_ID` di `staging.env`. Queue utama dan queue error pelabuhan itu sudah dibuat admin EMS. | — | Jawaban Akbar 2026-12-21 |
| K5 | Migrasi DB dev: V1–V3 diterapkan, lalu V4 (index `(updated_at, id)` pada `dock_ship`) dengan CHECKPOINT tepat sebelum `ALTER`. V4 dilewati bila sudah ada index yang kolom pertamanya `updated_at`. Migrasi idempoten: objek yang sudah ada tidak dibuat ulang. | "koordinasikan V4 dengan DBA" (untuk dev) | Keputusan Akbar 2026-12-21 |
| K6 | Data uji di DB dev = salinan satu baris nyata milik pelabuhan uji (baris sumber) dengan id baru yang mengikuti pola id yang sudah ada; nilai kolom lain tetap dari baris sumber kecuali yang diubah skenario (`updated_at`, `gs_regu` ke nilai yang memang sudah dipakai pelabuhan itu). Id uji dicatat di `.e2e/staging/out/test-ids.txt`. Hanya baris uji yang boleh di-UPDATE/DELETE. | seed sembarang | Preferensi Akbar: data uji di DB dev bersama mengikuti konvensi aplikasi |
| K7 | Event sintetis (S4, S5, S6) hanya ditulis ke `integration_outbox` (tabel milik aplikasi ini), dengan `destination_queue` = queue pelabuhan uji. | — | Tidak menyentuh data bisnis untuk skenario negatif |
| K8 | DB lokal: bila belum ada `dock_ship`, dibuat dari `docs/ddl/dock_ship-dev.sql`. Bila sudah ada dan DDL-nya berbeda dari dev (setelah dinormalisasi), BERHENTI dan tanya Akbar. | `test-dock-ship-schema.sql` | Checksum hanya bermakna bila tipe kolom sama |
| K9 | Rahasia hanya di `.e2e/staging/staging.env` (di-ignore git). Klien `mysql` memakai `--defaults-extra-file` mode 600 di `.e2e/staging/out/`, tidak pernah `-p<password>` di argumen. `no-secrets.sh` harus `TEMUAN=0`. | — | AGENTS.md §1.13 |
| K10 | TASK-1-a dan TASK-1-b dikerjakan Claude Code (DB bersama, infra staging, penilaian). Verifikasi silang tiap task oleh Antigravity di sesi baru memakai `tasks/_VERIFIKASI.md`. | — | Tabel pembagian kit |
| K11 | Eksekutor tidak commit/push. Akbar meng-commit hasil TASK-1-a sebelum TASK-1-b dimulai, author `Akbar <akbar.tahir89@gmail.com>`, tanpa `Co-Authored-By`. | — | AGENTS.md §1.12 |
| K12 | Skenario yang butuh mematikan infrastruktur bersama (EMS staging mati) tidak diuji di sini; sudah dicakup harness Artemis (`docs/MANUAL-TEST.md` C8–C9). | 12 skenario staging di MANUAL-TEST §6.4 (sebagian) | EMS staging bukan milik tim |
| K13 | Bila skenario gagal karena bug aplikasi, eksekutor BERHENTI dan melapor dengan bukti (log, query). Perbaikan kode = task baru. | — | Lingkup task ini uji, bukan perbaikan |

## 3. Di luar lingkup

- Perubahan kode aplikasi di `shared-contract/`, `cloud-publisher/`, `local-consumer/`.
- Task 6 plan P0 (DDL produksi). DDL dev hanya dicatat dan perbedaannya dilaporkan.
- Purge/hapus pesan di EMS staging (termasuk pesan untuk queue pelabuhan lain akibat K3). Cukup dilaporkan.
- Deploy ke server staging ASDP, push, dan pull request.
- Menghapus tabel `integration_*` di DB dev setelah uji. Tabel tetap ada; isinya dilaporkan.

## 4. Kontrak & spesifikasi yang dikunci

- Input lingkungan: `.e2e/staging/staging.env.example` (perencana, terkunci).
- Pagar rahasia: `.e2e/staging/no-secrets.sh` (perencana, terkunci).
- Penilai skenario: `.e2e/staging/check.sh` — ditulis di TASK-1-a sesuai tabel di bawah, disetujui di CHECKPOINT,
  di-commit Akbar, lalu terkunci di TASK-1-b.
- DDL dev: `docs/ddl/dock_ship-dev.sql` — ditulis preflight di TASK-1-a, terkunci di TASK-1-b.

Istilah: **baris uji** = baris `dock_ship` di DB dev yang dibuat harness (id di `out/test-ids.txt`).
**checksum** = `MD5(CONCAT_WS('|', <26 kolom kontrak>))` dihitung di DB masing-masing; 26 kolom kontrak = kolom
`INSERT` di `local-consumer/.../DockShipSynchronizer.java`.

| # | Skenario | Aksi (oleh `scenario.sh`) | LULUS bila (dinilai `check.sh`) |
|---|---|---|---|
| S1 | Baris baru lewat poller | Salin baris sumber ke id uji baru, `updated_at = NOW()` | Dalam 120 dtk: outbox untuk id uji `PUBLISHED`; inbox lokal `SUCCESS`; checksum dev = lokal |
| S2 | Update lewat poller | Baris uji: `updated_at = NOW()` (≥2 dtk setelah S1) dan `gs_regu` ke nilai lain yang sudah dipakai pelabuhan uji (bila tidak ada, hanya `updated_at`) | Event baru `SUCCESS`; checksum sama; `integration_sync_state.source_updated_at` = `updated_at` dev |
| S3 | Event duplikat | Event S1 di outbox dikembalikan ke `PENDING` | Baris inbox untuk event itu tetap 1; checksum tetap sama |
| S4 | Event terlambat | Outbox baru: payload event S1 (lebih tua), `event_id` baru | Inbox `IGNORED_OLD_EVENT`; checksum tetap sama |
| S5 | Event pelabuhan lain | Outbox baru ke queue pelabuhan uji, payload `data.harbor_id` = pelabuhan lain, `data.id` baru | Inbox `REJECTED`, `error_message` memuat `pelabuhan lain`; id itu tidak ada di `dock_ship` lokal; baris log `Event dock_ship ditolak` bertambah tepat 1 |
| S6 | Kolom terlindungi | Outbox baru: payload terbaru dengan `id_pkk` dan `manifest_document_url` = null, `source_updated_at` sama, `occurred_at` lebih baru | Inbox `SUCCESS`; `id_pkk` dan `manifest_document_url` lokal sama dengan dev |
| S7 | Resync | Resync CLI per ID (id uji), lalu per pelabuhan uji dengan `--sync.resync.updated-since=<waktu mulai uji>` | Dua run exit 0, log `Resync selesai: 1 event dibuat` dan `Resync selesai: N event dibuat` (N ≥ 1); event baru `PUBLISHED` dan inbox `SUCCESS`; checksum sama |
| S8 | Consumer mati | Stop consumer; ubah baris uji 3× (jeda ≥2 dtk, `gs_regu` bergantian dari nilai yang ada); tunggu ketiganya `PUBLISHED`; start consumer | Semua event baru `SUCCESS` atau `IGNORED_OLD_EVENT`, tidak ada `REJECTED`; checksum akhir sama |
| S9 | Outbox tertahan `PROCESSING` | Publisher jalan dengan `PUBLISHER_STUCK_CHECK_DELAY_MS=10000`, `PUBLISHER_PROCESSING_TIMEOUT_SECONDS=60`; satu event S8 diset `PROCESSING` dengan `processing_started_at = NOW() - INTERVAL 10 MINUTE` | Dalam 120 dtk kembali `PUBLISHED`; log publisher memuat `tertahan di PROCESSING`; baris inbox event itu tetap 1 |
| G1 | Tidak ada rahasia bocor | — | `no-secrets.sh` → `TEMUAN=0` (dan log aplikasi sudah ada) |
| G2 | Tidak ada yang tertinggal/berulang | — | Tidak ada outbox ke queue pelabuhan uji berstatus `PENDING`/`RETRY`/`PROCESSING`; jumlah baris log `Event dock_ship ditolak` = jumlah inbox `REJECTED` |

Sebelum skenario dijalankan (`out/state.env` belum ada), `check.sh` wajib mencetak 11 baris berawalan
`S1`…`S9`, `G1`, `G2` dengan hasil `GAGAL (belum dijalankan)` dan baris terakhir `GAGAL=11`.

## 5. Pembagian task

| Task | Jenis | Eksekutor | Bergantung pada | Gerbang utama |
|---|---|---|---|---|
| TASK-1-a | Harness e2e + preflight (spesifikasi `check.sh` merah) | Claude Code | `staging.env` diisi Akbar | preflight `PREFLIGHT_GAGAL=0`, `check.sh` → `GAGAL=11`, DDL dev tercatat, suite 68 test lulus |
| (Akbar) | Review + commit hasil TASK-1-a | Akbar | a | — |
| TASK-1-a-v | Verifikasi silang | Antigravity, sesi baru (`_VERIFIKASI.md`) | a | gate ulang + review diff |
| TASK-1-b | Migrasi + eksekusi S1–S9 + laporan + bersih-bersih | Claude Code | a di-commit | `check-final` `GAGAL=0`, migrasi lengkap, data uji 0, `TEMUAN=0`, slop laporan |
| TASK-1-b-v | Verifikasi silang | Antigravity, sesi baru (`_VERIFIKASI.md`) | b | gate ulang + review laporan dan log |

## 6. Risiko & titik rawan

- **DB dev bersama.** Salah query UPDATE/DELETE bisa merusak data tim. Semua tulisan ke `dock_ship` dev wajib
  difilter `id IN (<id uji>)`; ada CHECKPOINT sebelum V4 dan sebelum bersih-bersih.
- **K3 poller penuh.** Event pelabuhan lain bisa menumpuk di queue EMS staging yang tidak dikonsumsi, atau
  `RETRY` terus bila queue-nya tidak ada (publisher tidak punya batas retry). Dicatat per queue di laporan.
- **DDL dev berbeda dari kontrak.** Bila salah satu dari 26 kolom kontrak tidak ada, publisher gagal membaca baris;
  preflight harus menangkapnya sebelum apa pun dijalankan.
- **Zona waktu.** Bila `updated_at` dev bertipe `TIMESTAMP` (bukan `DATETIME`), konversi Connector/J bisa menggeser
  jam; checksum S1 akan menangkapnya. Laporkan tipe kolomnya.
- **JAR TIBCO.** Harus versi Jakarta (`jakarta.jms.*`). JAR versi `javax.jms` akan gagal saat start (ClassCastException/NoClassDefFoundError).
- **Jaringan.** DB dev dan EMS staging harus terjangkau dari Mac; preflight memeriksa sebelum apa pun dijalankan.
