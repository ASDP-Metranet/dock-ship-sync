# TASK-9: Panduan penggunaan dock-ship-sync (Word dan PDF)

Plan induk: PLAN-7 · Jenis: dokumen · Eksekutor: Gemini (Antigravity) · Verifikator: Claude (chat perencana)

## 0. Keputusan (mengalahkan teks lain di task ini)

- PLAN-7 K1: sumber `docs/PANDUAN-PENGGUNAAN.md` + `docs/panduan/diagram/*.mmd`/`*.png` di repo; DOCX dan PDF hanya di `.e2e/staging/out/laporan/`.
- PLAN-7 K2–K3: gaya rapi standar, Bahasa Indonesia; alat hanya lewat Docker dengan perintah PLAN-7 §4.3.
- PLAN-7 K4: tanpa host, IP, service name, user, password, atau nama schema nyata; contoh memakai placeholder.
- PLAN-7 K5: isi mengikuti kode di commit dasar; bila dokumen lama bertentangan dengan kode, ikuti kode dan catat di laporan.
- PLAN-7 K6: `fontSize` 20px di setiap diagram, terbaca di A4 tegak; kode panjang tidak inline di kalimat.
- AGENTS.md §1 berlaku (tanpa commit; hanya file di `allow`).
- Istilah dipakai: "DB cloud", "DB pelabuhan", "baca ulang", "resync", "queue pelabuhan", "queue error". Tidak dipakai: MySQL, MariaDB, `local-mysql`, `NOW_WIB`.

## 1. Kondisi awal (diukur, bukan diasumsikan)

- Branch `feature/p0-production-readiness` @ commit yang memuat `tasks/PLAN-7.md`, `tasks/TASK-9.md`, `tools/doc_coverage_check.py`, dan `README.md` baru
  (`git log -1 -- tasks/TASK-9.md`).
- Baseline `python3 tools/gate.py tasks/TASK-9.md --baseline`: semua gate dokumen GAGAL (file belum ada), `kode-tetap` 0, `dokumen-lain-tetap` 0.
- Bila baseline berbeda → BERHENTI, laporkan.

## 2. Tujuan & di luar lingkup

- Tujuan: panduan penggunaan DOCX + PDF sesuai PLAN-7 §4.1, dengan 6 diagram, semua variabel lingkungan dan semua migrasi tercantum.
- Di luar lingkup: PLAN-7 §3.

## 3. Alat wajib & larangan substitusi

| Keperluan | Wajib pakai | Bila tidak tersedia |
|---|---|---|
| Diagram → PNG | `minlag/mermaid-cli` lewat Docker | BLOCKED |
| DOCX dan PDF | `pandoc/extra:3.5` lewat Docker, template `eisvogel` untuk PDF | BLOCKED |
| Sumber isi | `README.md`, `docs/SETUP.md`, `docs/DEPLOYMENT.md`, `application.yml` kedua modul, migrasi, dan kelas `DockShipChangePoller`, `OutboxPublisher`, `DockShipResyncService`, `DockShipSynchronizer`, `RejectedEventHandler` | — |
| Gaya bahasa | skill `humanizer` sebagai langkah terakhir, hanya untuk prosa (bukan perintah, query, nama variabel, atau angka) | BLOCKED untuk langkah itu |

## 4. Langkah

1. Baca sumber isi di §3. Tulis 6 diagram PLAN-7 §4.2 di `docs/panduan/diagram/`, lalu render PNG (perintah §4.3).
2. Tulis kerangka `docs/PANDUAN-PENGGUNAAN.md` (front matter + semua heading §4.1), lalu isi lengkap bab **Gambaran Sistem** dan **Penggunaan Sehari-hari**.
   Jalankan perintah PDF §4.3.

⏸ **CP1**: tunjukkan PNG `01-arsitektur.png`, `02-alur-data.png`, `05-alur-pemulihan.png`, isi kedua bab, nomor halaman PDF yang memuat ketiga diagram itu, dan
`python3 tools/gate.py tasks/TASK-9.md --only diagram-jumlah,diagram-png,diagram-font,heading-lengkap,tanpa-rahasia`. Tunggu persetujuan.

3. Lengkapi semua bab sesuai PLAN-7 §4.1, termasuk Lampiran A (semua variabel) dan Lampiran B (semua migrasi). Isi Riwayat Dokumen: versi 1.0, tanggal, penyusun Akbar,
   keterangan "Panduan pertama setelah migrasi Oracle dan perbaikan poller (PLAN-6)".
4. Humanizer untuk prosa saja.
5. Jalankan ulang ketiga perintah §4.3 (PNG, DOCX, PDF). Buka PDF dan periksa: tidak ada teks keluar margin, diagram terbaca, keterangan gambar tidak menimpa footer.
6. Gate penuh `python3 tools/gate.py tasks/TASK-9.md`. Laporan sesuai AGENTS.md §2: path, ukuran, jumlah halaman PDF, dan halaman tiap diagram.

## 5. Contoh

- ✅ Benar ("Mengirim ulang event FAILED"): langkah bernomor — cek penyebab di `last_error`, perbaiki, jalankan query UPDATE ke `RETRY` per `event_id` dalam blok kode,
  lalu cek status berubah menjadi `PUBLISHED`.
- ❌ Salah: paragraf umum "hubungi admin bila ada error" tanpa query atau langkah yang bisa dijalankan.
- ✅ Benar (contoh konfigurasi): `JMS_SERVER_URL=tcp://<host-ems>:<port>`.
- ❌ Salah: menyalin alamat EMS atau DB dari `staging.env`, `preflight*.txt`, atau laporan lain.

## 6. Scope
```scope
base: feature/p0-production-readiness
allow:
  - docs/PANDUAN-PENGGUNAAN.md
  - docs/panduan/diagram/**
protect:
  - shared-contract/**
  - cloud-publisher/**
  - local-consumer/**
  - .e2e/**
  - README.md
  - docs/SETUP.md
  - docs/DEPLOYMENT.md
  - docs/TESTING.md
  - docs/MANUAL-TEST.md
  - docs/TINDAK-LANJUT.md
  - docs/e2e/**
  - docs/ddl/**
ignore:
  - docs/superpowers/*
  - .idea/*
  - '**/.DS_Store'
```

## 7. Gerbang
```gates
- name: heading-lengkap
  run: grep -cxE '# (Riwayat Dokumen \{-\}|Pendahuluan|Gambaran Sistem|Persiapan|Pemasangan|Penggunaan Sehari-hari|Pemantauan|Troubleshooting|Lampiran A\. Daftar Variabel Lingkungan \{-\}|Lampiran B\. Daftar Migrasi Database \{-\})|## (Prasyarat|Variabel lingkungan cloud-publisher|Variabel lingkungan local-consumer|Koneksi TIBCO EMS|Menyiapkan database cloud|Menyiapkan database pelabuhan|Menjalankan cloud-publisher|Menjalankan local-consumer|Verifikasi setelah pemasangan|Alur data normal|Menambah pelabuhan baru|Resync untuk initial load dan pemulihan|Mengirim ulang event FAILED|Menangani baris di integration_poll_error|Query pemantauan|Indikator kondisi sehat)' docs/PANDUAN-PENGGUNAAN.md
  pass: eq=26
- name: tanpa-h3-di-bawah-h1
  run: awk '/^# /{h2=0} /^## /{h2=1} /^### /{if(!h2) n++} END{print n+0}' docs/PANDUAN-PENGGUNAAN.md
  pass: eq=0
- name: diagram-jumlah
  run: ls docs/panduan/diagram/*.mmd | grep -cE '/0(1-arsitektur|2-alur-data|3-urutan-pemasangan|4-status-outbox|5-alur-pemulihan|6-tambah-pelabuhan)\.mmd$'
  pass: eq=6
- name: diagram-png
  run: for f in docs/panduan/diagram/*.mmd; do test -s "${f%.mmd}.png" || echo HILANG; done | grep -c HILANG
  pass: eq=0
- name: diagram-font
  run: for f in docs/panduan/diagram/*.mmd; do head -1 "$f" | grep -q "fontSize': '20px'" || echo KURANG; done | grep -c KURANG
  pass: eq=0
- name: diagram-dirujuk
  run: grep -cE '!\[[^]]+\]\(panduan/diagram/0[1-6]-[a-z-]+\.png\)' docs/PANDUAN-PENGGUNAAN.md
  pass: min=6
- name: variabel-lengkap
  run: python3 tools/doc_coverage_check.py docs/PANDUAN-PENGGUNAAN.md env
  pass: eq=0
- name: migrasi-lengkap
  run: python3 tools/doc_coverage_check.py docs/PANDUAN-PENGGUNAAN.md migrasi
  pass: eq=0
- name: perintah-inti
  run: grep -cE 'PropertiesLauncher|--sync\.resync\.enabled=true|SET status = .RETRY.|dock_ship_no_date|POLLER_RESCAN_SECONDS' docs/PANDUAN-PENGGUNAAN.md
  pass: min=8
- name: tanpa-rahasia
  run: bash -c 'set -a; . .e2e/staging/staging.env; n=0; for v in "$DEV_DB_HOST" "$DEV_DB_USER" "$DEV_DB_SERVICE" "${DEV_DB_SCHEMA:-xx}" "10.1.58.105" "203.145.34.161" "SOADEV" "worker02.ocp"; do if [ ${#v} -ge 3 ] && grep -qiF -- "$v" docs/PANDUAN-PENGGUNAAN.md docs/panduan/diagram/*.mmd; then n=$((n+1)); fi; done; echo "BOCOR=$n"'
  pass: eq=0
- name: istilah-usang
  run: cat docs/PANDUAN-PENGGUNAAN.md docs/panduan/diagram/*.mmd | grep -ciE 'mysql|mariadb|local-mysql|NOW_WIB'
  pass: eq=0
- name: slop
  run: python3 tools/slop_check.py docs/PANDUAN-PENGGUNAAN.md --per-1000
  pass: max=3
- name: docx-ada
  run: test -s .e2e/staging/out/laporan/PANDUAN-PENGGUNAAN-DOCK-SHIP-SYNC.docx && test .e2e/staging/out/laporan/PANDUAN-PENGGUNAAN-DOCK-SHIP-SYNC.docx -nt docs/PANDUAN-PENGGUNAAN.md && echo 0 || echo 1
  pass: eq=0
- name: docx-gambar
  run: unzip -l .e2e/staging/out/laporan/PANDUAN-PENGGUNAAN-DOCK-SHIP-SYNC.docx | grep -c 'word/media/'
  pass: min=6
- name: pdf-ada
  run: test -s .e2e/staging/out/laporan/PANDUAN-PENGGUNAAN-DOCK-SHIP-SYNC.pdf && test .e2e/staging/out/laporan/PANDUAN-PENGGUNAAN-DOCK-SHIP-SYNC.pdf -nt docs/PANDUAN-PENGGUNAAN.md && echo 0 || echo 1
  pass: eq=0
- name: kode-tetap
  run: git diff --name-only HEAD -- shared-contract cloud-publisher local-consumer .e2e | wc -l
  pass: eq=0
- name: dokumen-lain-tetap
  run: git diff --name-only HEAD -- README.md docs/SETUP.md docs/DEPLOYMENT.md docs/TESTING.md docs/MANUAL-TEST.md docs/TINDAK-LANJUT.md docs/e2e docs/ddl | wc -l
  pass: eq=0
```

## 8. Definisi selesai
- [ ] `python3 tools/gate.py tasks/TASK-9.md` → LULUS; CP1 disetujui.
- [ ] DOCX dan PDF ada dan sudah diperiksa visual (§4 langkah 5); laporan menyebut path, ukuran, jumlah halaman, dan halaman tiap diagram.
- [ ] "TIDAK dikerjakan", "Deviasi", dan perbedaan dokumen lama vs kode (K5) tercatat.
