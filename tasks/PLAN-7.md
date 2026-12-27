# PLAN-7: Panduan penggunaan dock-ship-sync (Word dan PDF)

> Yang dieksekusi adalah `tasks/TASK-9.md`.

## 1. Tujuan

Menyusun satu **panduan penggunaan** yang bisa diserahkan ke ASDP dan tim operasional: cara memasang, menjalankan, memantau, dan memulihkan
dock-ship-sync, lengkap dengan diagram. Isinya diringkas dari `README.md`, `docs/SETUP.md`, `docs/DEPLOYMENT.md`, dan kode, tetapi ditulis untuk
pembaca operasional (bukan developer): langkah bernomor, tabel, dan query siap pakai.

## 2. Keputusan

| # | Keputusan | Alasan singkat |
|---|---|---|
| K1 | Sumber: `docs/PANDUAN-PENGGUNAAN.md` dan diagram `docs/panduan/diagram/*.mmd` + PNG, di-commit. Word dan PDF hanya di Mac: `.e2e/staging/out/laporan/PANDUAN-PENGGUNAAN-DOCK-SHIP-SYNC.docx` dan `.pdf`. | Sama dengan PLAN-5 K3 (keputusan Akbar) |
| K2 | Gaya rapi standar (halaman judul, daftar isi, heading bernomor, tabel), Bahasa Indonesia, tanpa template FSD. | Sama dengan PLAN-5 K2 |
| K3 | Alat hanya lewat Docker: `minlag/mermaid-cli` dan `pandoc/extra:3.5` (boleh `--platform linux/amd64`), perintah §4.3. | Sama dengan PLAN-5 K4 |
| K4 | Panduan tidak memuat host, IP, service name, user, password, atau nama schema nyata; contoh memakai placeholder (`<host-ems>`, `<host-db>`, `CORE_TICKETING`). | AGENTS.md §1.13 |
| K5 | Isi harus sesuai kode dan dokumen yang ada (commit dasar task ini). Bila dokumen lama bertentangan dengan kode, ikuti kode dan catat di laporan. | Panduan menjadi acuan operasional |
| K6 | Setiap diagram memakai `%%{init: {'themeVariables': {'fontSize': '20px'}}}%%` di baris pertama dan harus terbaca di A4 tegak; diagram yang lebarnya > ±2 kali tingginya disusun vertikal. Kode panjang tidak ditulis inline di kalimat (pakai blok kode atau tabel). | Pelajaran dari TASK-7 |
| K7 | Eksekutor Gemini, verifikator Claude; eksekutor tidak commit. | Sama dengan plan sebelumnya |

## 3. Di luar lingkup

- Perubahan kode, migrasi, harness, atau dokumen lain di repo.
- Uji e2e baru. Unggah ke Google Drive/Outline.

## 4. Spesifikasi (dikunci)

### 4.1 Struktur bab (`docs/PANDUAN-PENGGUNAAN.md`)

Front matter YAML: `title: "Panduan Penggunaan dock-ship-sync"`, `subtitle: "Sinkronisasi dock_ship dari Oracle cloud ke Oracle pelabuhan lewat TIBCO EMS"`,
`author: "Akbar"`, `date` (tanggal penulisan), `lang: id`, `toc-title: "Daftar Isi"`. Heading tanpa nomor (pandoc menomori); bab tanpa nomor memakai `{-}`,
dan **semua** subjudul di dalam bab tanpa nomor juga memakai `{-}`. Tidak ada `###` langsung di bawah `#`. Urutan dan teks heading persis:

```
# Riwayat Dokumen {-}
# Pendahuluan
# Gambaran Sistem
# Persiapan
## Prasyarat
## Variabel lingkungan cloud-publisher
## Variabel lingkungan local-consumer
## Koneksi TIBCO EMS
# Pemasangan
## Menyiapkan database cloud
## Menyiapkan database pelabuhan
## Menjalankan cloud-publisher
## Menjalankan local-consumer
## Verifikasi setelah pemasangan
# Penggunaan Sehari-hari
## Alur data normal
## Menambah pelabuhan baru
## Resync untuk initial load dan pemulihan
## Mengirim ulang event FAILED
## Menangani baris di integration_poll_error
# Pemantauan
## Query pemantauan
## Indikator kondisi sehat
# Troubleshooting
# Lampiran A. Daftar Variabel Lingkungan {-}
# Lampiran B. Daftar Migrasi Database {-}
```

Isi minimum:
- **Pendahuluan**: tujuan panduan, pembaca yang dituju, tabel istilah (outbox, inbox, checkpoint, baca ulang, resync, queue pelabuhan, queue error, DB cloud, DB pelabuhan).
- **Gambaran Sistem**: diagram D1, peran tiap komponen dalam 1–2 paragraf.
- **Persiapan**: prasyarat (Java 17, Oracle 23ai, JAR client TIBCO EMS Jakarta, `-Duser.timezone=Asia/Jakarta`); tabel variabel per aplikasi (nama, wajib/tidak, default, arti singkat); dua mode koneksi EMS.
- **Pemasangan**: diagram D3, langkah bernomor per subbab dengan perintah persis (`sqlplus`, `java ... PropertiesLauncher`), urutan migrasi cloud V1–V8 dan pelabuhan V1–V3, catatan persetujuan DBA untuk V4, V5, V6–V8; verifikasi dengan query dan tabel kriteria.
- **Penggunaan Sehari-hari**: D2 di "Alur data normal" (termasuk baca ulang `POLLER_RESCAN_SECONDS` dan perilaku saat start pertama), D6 di "Menambah pelabuhan baru" (queue utama + error di EMS, konfigurasi consumer, resync per pelabuhan), perintah resync per id/per pelabuhan/`updated-since` (`COALESCE(updated_at, created_at)`), D4 dan query `UPDATE ... SET status='RETRY'` di "Mengirim ulang event FAILED", serta penanganan `dock_ship_no_date` dan baris rusak.
- **Pemantauan**: query siap pakai (checkpoint tertinggal, jumlah outbox per status, `FAILED`, `integration_poll_error`, inbox `REJECTED`), tabel indikator sehat (nilai normal dan tindakan bila tidak normal).
- **Troubleshooting**: D5, lalu tabel gejala → kemungkinan sebab → tindakan (minimal semua baris di `docs/SETUP.md` §12, ditambah EMS tidak terjangkau, DB pelabuhan mati, commit terlambat lebih dari jendela baca ulang).
- **Lampiran A**: semua variabel `docs/SETUP.md` §4.1–§4.2 dalam tabel. **Lampiran B**: semua file migrasi (DDL + cloud V1–V8 + lokal V1–V3) dengan fungsi masing-masing.

### 4.2 Diagram (`docs/panduan/diagram/`, Mermaid + PNG)

| File | Jenis | Isi |
|---|---|---|
| `01-arsitektur.mmd` | flowchart TB | Aplikasi tiket, Oracle cloud, cloud-publisher, TIBCO EMS (queue utama + error per pelabuhan), dua pelabuhan contoh dengan local-consumer + Oracle pelabuhan |
| `02-alur-data.mmd` | flowchart | Perubahan `dock_ship` → trigger (cloud) → poller dua jalur + baca ulang → outbox → EMS → consumer (validasi, duplikat, urutan, MERGE) → DB pelabuhan |
| `03-urutan-pemasangan.mmd` | flowchart | DB cloud (DDL + V1–V8) → DB pelabuhan (DDL + V1–V3) → queue EMS → start consumer → start publisher → resync per pelabuhan → verifikasi |
| `04-status-outbox.mmd` | stateDiagram-v2 | `PENDING` → `PROCESSING` → `PUBLISHED`/`RETRY`/`FAILED`; `FAILED` → `RETRY` lewat UPDATE manual operator |
| `05-alur-pemulihan.mmd` | flowchart | Pohon keputusan: gejala (outbox `FAILED`, `integration_poll_error`, `dock_ship_no_date`, data pelabuhan tertinggal, consumer/DB pelabuhan mati) → tindakan |
| `06-tambah-pelabuhan.mmd` | flowchart | Buat queue utama + error di EMS → siapkan DB pelabuhan → konfigurasi `SITE_BRANCH_ID`/`SITE_HARBOR_ID` → start consumer → resync per pelabuhan → verifikasi |

PNG dirender latar putih, skala 2, nama sama dengan `.mmd`. Di Markdown: `![<keterangan>](panduan/diagram/NN-nama.png){width=100%}`
(diagram tinggi boleh `{width=60%}`).

### 4.3 Perintah pembuatan dokumen (persis, dari root repo)

```
mkdir -p .e2e/staging/out/laporan
for f in docs/panduan/diagram/*.mmd; do
  docker run --rm -u "$(id -u):$(id -g)" -v "$PWD:/data" minlag/mermaid-cli -i "$f" -o "${f%.mmd}.png" -b white -s 2
done
docker run --rm --platform linux/amd64 -u "$(id -u):$(id -g)" -v "$PWD:/data" pandoc/extra:3.5 docs/PANDUAN-PENGGUNAAN.md \
  --resource-path=docs --toc --number-sections \
  -o .e2e/staging/out/laporan/PANDUAN-PENGGUNAAN-DOCK-SHIP-SYNC.docx
docker run --rm --platform linux/amd64 -u "$(id -u):$(id -g)" -v "$PWD:/data" pandoc/extra:3.5 docs/PANDUAN-PENGGUNAAN.md \
  --resource-path=docs --toc --number-sections --pdf-engine=xelatex --template eisvogel \
  -V titlepage=true -V toc-own-page=true -V lang=id -V geometry:margin=2.5cm \
  -o .e2e/staging/out/laporan/PANDUAN-PENGGUNAAN-DOCK-SHIP-SYNC.pdf
```
Bila container gagal hanya karena opsi `-u`, opsi itu boleh dihapus untuk perintah tersebut; catat di Deviasi.

## 5. Pembagian task

| Task | Eksekutor | Gerbang utama |
|---|---|---|
| TASK-9 | Gemini | struktur §4.1, 6 diagram, semua variabel dan migrasi tercantum, DOCX + PDF; CP1 (diagram + dua bab), CP2 (akhir) |
| Verifikasi | Claude | cek visual PDF + kecocokan isi dengan kode |

## 6. Risiko

- Isi `docs/SETUP.md` bisa tertinggal dari kode; K5 mengatur bahwa kode yang diikuti.
- Daftar isi DOCX baru tampil setelah Update Field di Word; PDF sudah lengkap.
