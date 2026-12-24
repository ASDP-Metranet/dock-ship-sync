# TASK-7: Uji e2e ulang dan laporan Word/PDF

Plan induk: PLAN-5 · Jenis: uji e2e + dokumen · Eksekutor: Gemini (Antigravity) · Verifikator: Claude (chat perencana)

## 0. Keputusan (mengalahkan teks lain di task ini)

- PLAN-5 K1: 14 pemeriksaan (S1–S11, G1–G3) + `PROBE-DBLOKAL` di Oracle dev + `local-oracle` + TIBCO EMS staging, pelabuhan uji `001/123`. Harness tidak diubah.
- PLAN-5 K2: gaya rapi standar, struktur QA skenario → test case, Bahasa Indonesia; struktur bab persis PLAN-5 §4.1.
- PLAN-5 K3: sumber (`docs/e2e/LAPORAN-UJI-E2E.md`, `docs/e2e/diagram/*.mmd` + `*.png`) di repo; DOCX dan PDF hanya di `.e2e/staging/out/laporan/`.
- PLAN-5 K4: alat dokumen hanya lewat Docker (`minlag/mermaid-cli`, `pandoc/extra:3.5`), perintah persis PLAN-5 §4.3.
- PLAN-5 K5: tanpa host, IP, service name, user, password di laporan; hasil uji ditempel apa adanya.
- AGENTS.md §1.12–§1.14 berlaku (tanpa commit; tanpa rahasia; hanya baris uji di DB dev).
- Istilah dipakai: "DB cloud"/"DB dev" (Oracle dev ASDP), "DB lokal" (`local-oracle`), `TC-E2E-NN`. Tidak dipakai: MySQL, MariaDB, `local-mysql`, JNDI sebagai mode e2e.

## 1. Kondisi awal (diukur, bukan diasumsikan)

- Branch `feature/p0-production-readiness` @ commit yang memuat `tasks/PLAN-5.md` dan `tasks/TASK-7.md` (`git log -1 -- tasks/TASK-7.md`); commit sebelumnya `7506aa4`.
- Baseline `python3 tools/gate.py tasks/TASK-7.md --baseline`: semua gate GAGAL atau bernilai lama kecuali `rahasia` (0), `kode-tetap` (0), `harness-tetap` (0).
  `check-final-baru`: 1 (file `check-final.txt` masih dari TASK-5).
- `docs/e2e/HASIL-E2E-DEV-STAGING.md` (hasil TASK-5) tetap ada dan tidak diubah.
- Bila baseline berbeda → BERHENTI, laporkan.

## 2. Tujuan & di luar lingkup

- Tujuan: hasil e2e baru 14/14 dengan data uji bersih, dan laporan DOCX + PDF yang menjelaskan proses sistem dengan 9 diagram dan 15 test case.
- Di luar lingkup: PLAN-5 §3.

## 3. Alat wajib & larangan substitusi

| Keperluan | Wajib pakai | Bila tidak tersedia |
|---|---|---|
| Uji e2e | harness `.e2e/staging/` (apps.sh, preflight.sh, migrate.sh, scenario.sh, check.sh, cleanup.sh), VPN, `staging.env` asli | BLOCKED |
| Diagram → PNG | `minlag/mermaid-cli` lewat Docker (boleh `--platform linux/amd64`) | BLOCKED; jangan menggambar manual atau memakai layanan online |
| DOCX dan PDF | `pandoc/extra:3.5` lewat Docker, template `eisvogel` untuk PDF | BLOCKED; jangan memakai LibreOffice/Word/alat lain |
| Gaya bahasa | skill `humanizer` sebagai langkah terakhir untuk teks laporan (bukan untuk tempelan hasil uji, kode, nama tabel, atau angka) | BLOCKED untuk langkah itu |
| Skill | superpowers:systematic-debugging, superpowers:verification-before-completion | Lanjut, sebut di laporan |

## 4. Langkah

### Fase A — uji e2e ulang

A0. Simpan hasil lama tanpa menghapus: bila ada, `mv .e2e/staging/out/check-final.txt .e2e/staging/out/check-final-task5.txt`
    dan `mv .e2e/staging/out/test-ids.txt .e2e/staging/out/test-ids-task5.txt` (hanya bila `cleanup.sh --verify` = `SISA=0`; bila tidak, BERHENTI).
A1. `bash .e2e/staging/apps.sh up-db && bash .e2e/staging/preflight.sh | tee .e2e/staging/out/preflight-e.txt` → `PREFLIGHT_GAGAL=0`.
A2. `bash .e2e/staging/migrate.sh --verify dev` → harus `BELUM=0` (objek sudah dibuat di TASK-5/TASK-6). Bila tidak, BERHENTI; jangan menjalankan `migrate.sh dev`.
A3. `bash .e2e/staging/migrate.sh local`, lalu `bash .e2e/staging/migrate.sh --verify local | tee .e2e/staging/out/migrasi-lokal-e.txt` → `BELUM=0`.
A4. `bash .e2e/staging/apps.sh build`, `apps.sh start consumer`, `apps.sh start publisher`; periksa 60 detik pertama `apps.sh logs`:
    `Koneksi JMS mode langsung` di kedua log, tanpa exception koneksi DB/EMS.
A5. `bash .e2e/staging/scenario.sh S1`, lalu `bash .e2e/staging/check.sh S1`.

⏸ **CP1**: tunjukkan `preflight-e.txt` (tanpa nilai rahasia), output `--verify dev`, `migrasi-lokal-e.txt`, dan output `check.sh S1`. Tunggu persetujuan.

A6. `scenario.sh S2` … `S11` berurutan, lalu `scenario.sh PROBE-DBLOKAL`; `check.sh <ID>` setelah tiap skenario. Gagal → systematic-debugging;
    penyebab di harness atau aplikasi → BERHENTI dan laporkan (harness dan kode tidak boleh diubah di task ini).
A7. `bash .e2e/staging/check.sh --save` → `out/check-final.txt`, `GAGAL=0`. Catat juga versi Oracle dev, versi Oracle container, nama JAR EMS, dan nama image
    untuk bab Lingkungan Uji (dari `preflight-e.txt` dan `docker image inspect`), tanpa alamat.
A8. `bash .e2e/staging/apps.sh stop all` (`local-oracle` tetap hidup).

⏸ **CP2 (sebelum bersih-bersih)**: tunjukkan `check-final.txt`, `out/test-ids.txt`, dan `cleanup.sh --verify`. Tunggu persetujuan, lalu
`bash .e2e/staging/cleanup.sh --yes`, `bash .e2e/staging/cleanup.sh --verify` (`SISA=0`), `bash .e2e/staging/apps.sh down`.

### Fase B — laporan Word dan PDF

B1. Baca kode dan migrasi yang relevan (poller, `OutboxPublisher`, `DockShipResyncService`, `DockShipListener`, `DockShipSynchronizer`, `RejectedEventHandler`,
    `QueueRouter`, migrasi cloud V1–V6 dan lokal V1–V3, `application.yml`), lalu tulis 9 diagram PLAN-5 §4.2 di `docs/e2e/diagram/`.
    Nama tabel, status, nama jalur poller, nama properti, dan nama queue di diagram harus sama persis dengan kode.
B2. Render PNG dengan loop `mermaid-cli` di PLAN-5 §4.3.
B3. Tulis kerangka `docs/e2e/LAPORAN-UJI-E2E.md` (front matter + semua heading §4.1) dan isi lengkap bab **Proses dalam dock-ship-sync** (7 subbab dengan diagram D2–D7)
    serta satu subbagian test case (`### TC-E2E-01 — …`). Jalankan perintah pandoc DOCX di §4.3.

⏸ **CP3**: tunjukkan PNG `01-arsitektur.png`, `03-status-outbox.png`, `04-alur-event.png`, isi bab Proses dan TC-E2E-01, serta
`python3 tools/gate.py tasks/TASK-7.md --only diagram-jumlah,diagram-png,heading-lengkap,laporan-tanpa-host`. Tunggu persetujuan.

B4. Lengkapi semua bab sesuai §4.1 (15 test case, Hasil Uji, Temuan, Lampiran A berisi `check-final.txt` utuh, Lampiran B). Isi "Riwayat Dokumen":
    versi 1.0, tanggal uji, penyusun Akbar, keterangan "Uji e2e ulang setelah PLAN-4".
B5. Humanizer untuk teks naratif saja. Angka, nama tabel/status/queue, dan tempelan hasil uji tidak boleh berubah.
B6. Jalankan ulang ketiga perintah §4.3 (PNG, DOCX, PDF).
B7. Gate penuh `python3 tools/gate.py tasks/TASK-7.md`. Laporan sesuai AGENTS.md §2: sebutkan path DOCX dan PDF beserta ukurannya, dan jumlah halaman PDF
    (cukup dilihat dari Preview di Mac).

## 5. Contoh

- ✅ Benar (subbab Proses): diagram status outbox, lalu 3–5 butir pendek: kapan baris pindah ke `RETRY`, berapa lama jedanya (backoff maks. 300 detik),
  kapan menjadi `FAILED` (`sync.max-retries`, default 20), dan siapa yang mengembalikan baris `PROCESSING` yang tertahan.
- ❌ Salah: paragraf umum tentang "pola outbox" yang tidak menyebut tabel, status, atau properti nyata dari kode; atau diagram dengan status yang tidak ada di kode.
- ✅ Benar (TC): "Hasil aktual" berisi baris `S3 LULUS ...` persis dari `check-final.txt`.
- ❌ Salah: meringkas atau menerjemahkan ulang baris hasil uji, atau menulis host/IP di bab Lingkungan Uji.

## 6. Scope
```scope
base: feature/p0-production-readiness
allow:
  - docs/e2e/LAPORAN-UJI-E2E.md
  - docs/e2e/diagram/**
protect:
  - shared-contract/**
  - cloud-publisher/**
  - local-consumer/**
  - .e2e/staging/*.sh
  - .e2e/staging/docker-compose.e2e.yml
  - .e2e/staging/staging.env.example
  - docs/e2e/HASIL-E2E-DEV-STAGING.md
  - docs/ddl/**
ignore:
  - docs/superpowers/*
  - .idea/*
```

## 7. Gerbang

Fase A: `preflight-e` … `aplikasi-tidak-jalan`. Fase B: `diagram-jumlah` … `pdf-ada`. `rahasia`, `kode-tetap`, `harness-tetap` untuk semua fase.
```gates
- name: preflight-e
  run: test -f .e2e/staging/out/preflight-e.txt && tail -n 1 .e2e/staging/out/preflight-e.txt
  pass: eq=0
- name: migrasi-dev
  run: bash .e2e/staging/migrate.sh --verify dev
  pass: eq=0
- name: migrasi-lokal
  run: test -f .e2e/staging/out/migrasi-lokal-e.txt && tail -n 1 .e2e/staging/out/migrasi-lokal-e.txt
  pass: eq=0
- name: check-final-baru
  run: test .e2e/staging/out/check-final.txt -nt tasks/TASK-7.md && echo 0 || echo 1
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
- name: diagram-jumlah
  run: ls docs/e2e/diagram/0[1-9]-*.mmd | grep -cE '/0(1-arsitektur|2-deteksi-perubahan|3-status-outbox|4-alur-event|5-penerimaan-lokal|6-resync|7-model-data|8-topologi-uji|9-alur-pengujian)\.mmd$'
  pass: eq=9
- name: diagram-png
  run: for f in docs/e2e/diagram/*.mmd; do test -s "${f%.mmd}.png" || echo HILANG; done | grep -c HILANG
  pass: eq=0
- name: diagram-dirujuk
  run: grep -cE '!\[[^]]+\]\(diagram/0[1-9]-[a-z-]+\.png\)' docs/e2e/LAPORAN-UJI-E2E.md
  pass: min=9
- name: heading-lengkap
  run: grep -cxE '# (Riwayat Dokumen \{-\}|Pendahuluan|Gambaran Sistem|Proses dalam dock-ship-sync|Lingkungan Uji|Skenario dan Test Case|Hasil Uji|Temuan dan Tindak Lanjut|Lampiran A\. Hasil check-final\.txt \{-\}|Lampiran B\. Cara Menjalankan Ulang \{-\})|## (Deteksi perubahan di DB cloud|Outbox dan pengiriman ke TIBCO EMS|Routing queue per pelabuhan|Penerimaan dan penerapan di DB lokal|Resync untuk initial load dan pemulihan|Penanganan kegagalan|Model data)' docs/e2e/LAPORAN-UJI-E2E.md
  pass: eq=17
- name: tc-ringkas
  run: grep -cE '^\| TC-E2E-(0[1-9]|1[0-5]) \|' docs/e2e/LAPORAN-UJI-E2E.md
  pass: eq=15
- name: tc-detail
  run: grep -cE '^### TC-E2E-(0[1-9]|1[0-5]) ' docs/e2e/LAPORAN-UJI-E2E.md
  pass: eq=15
- name: hasil-ditempel
  run: python3 -c "l=[x for x in open('.e2e/staging/out/check-final.txt').read().splitlines() if x.strip()]; d=open('docs/e2e/LAPORAN-UJI-E2E.md').read(); print(sum(1 for x in l if x not in d))"
  pass: eq=0
- name: laporan-tanpa-host
  run: bash -c 'set -a; . .e2e/staging/staging.env; n=0; for v in "$DEV_DB_HOST" "$DEV_DB_USER" "$DEV_DB_SERVICE" "10.1.58.105" "worker02.ocp"; do if [ ${#v} -ge 3 ] && grep -qiF -- "$v" docs/e2e/LAPORAN-UJI-E2E.md docs/e2e/diagram/*.mmd; then n=$((n+1)); fi; done; echo "BOCOR=$n"'
  pass: eq=0
- name: istilah-usang
  run: cat docs/e2e/LAPORAN-UJI-E2E.md docs/e2e/diagram/*.mmd | grep -ciE 'mysql|mariadb|local-mysql'
  pass: eq=0
- name: slop-laporan
  run: python3 tools/slop_check.py docs/e2e/LAPORAN-UJI-E2E.md --per-1000
  pass: max=3
- name: docx-ada
  run: test -s .e2e/staging/out/laporan/LAPORAN-UJI-E2E-DOCK-SHIP-SYNC.docx && test .e2e/staging/out/laporan/LAPORAN-UJI-E2E-DOCK-SHIP-SYNC.docx -nt docs/e2e/LAPORAN-UJI-E2E.md && echo 0 || echo 1
  pass: eq=0
- name: docx-gambar
  run: unzip -l .e2e/staging/out/laporan/LAPORAN-UJI-E2E-DOCK-SHIP-SYNC.docx | grep -c 'word/media/'
  pass: min=9
- name: docx-tc
  run: python3 tools/docx_stats.py .e2e/staging/out/laporan/LAPORAN-UJI-E2E-DOCK-SHIP-SYNC.docx term TC-E2E-
  pass: min=30
- name: pdf-ada
  run: test -s .e2e/staging/out/laporan/LAPORAN-UJI-E2E-DOCK-SHIP-SYNC.pdf && test .e2e/staging/out/laporan/LAPORAN-UJI-E2E-DOCK-SHIP-SYNC.pdf -nt docs/e2e/LAPORAN-UJI-E2E.md && echo 0 || echo 1
  pass: eq=0
- name: rahasia
  run: bash .e2e/staging/no-secrets.sh
  pass: eq=0
- name: kode-tetap
  run: git diff --name-only HEAD -- shared-contract cloud-publisher local-consumer | wc -l
  pass: eq=0
- name: harness-tetap
  run: git diff --name-only HEAD -- .e2e/staging docs/ddl docs/e2e/HASIL-E2E-DEV-STAGING.md | wc -l
  pass: eq=0
```

Catatan: `migrasi-dev` membaca DB dev langsung (butuh VPN; memakai fallback `docker run` bila `local-oracle` sudah dihapus).

## 8. Definisi selesai
- [ ] Gate Fase A dan B LULUS; CP1–CP3 disetujui.
- [ ] DOCX dan PDF ada di `.e2e/staging/out/laporan/` dan bisa dibuka; laporan AGENTS.md §2 menyebut path, ukuran, dan jumlah halaman PDF.
- [ ] "TIDAK dikerjakan" dan "Deviasi" terisi.
