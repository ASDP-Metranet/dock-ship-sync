# PLAN-5: Uji e2e ulang (DB dev + DB lokal + TIBCO EMS) dan laporan Word/PDF

> Yang dieksekusi adalah `tasks/TASK-7.md`.

## 1. Tujuan

Menjalankan ulang uji end-to-end lengkap pada commit terbaru (setelah PLAN-4) dengan Oracle dev ASDP sebagai DB cloud, container
`local-oracle` sebagai DB lokal pelabuhan, dan TIBCO EMS staging sebagai broker, lalu menyusun **laporan uji** dalam bentuk Word dan PDF.
Laporan juga menjelaskan semua proses di dock-ship-sync dengan diagram lengkap, supaya pembaca di luar tim bisa memahami sistemnya
tanpa membaca kode.

## 2. Keputusan

| # | Keputusan | Alasan singkat |
|---|---|---|
| K1 | Cakupan uji = 14 pemeriksaan penuh (S1–S11, G1–G3) + `PROBE-DBLOKAL` sebagai observasi, dengan harness `.e2e/staging/` apa adanya, pada pelabuhan uji `001/123` (keputusan Akbar 2026-12-23). Harness tidak diubah; bila gagal karena harness atau aplikasi: BERHENTI dan laporkan. | Harness sudah terbukti di TASK-5/TASK-6 |
| K2 | Laporan memakai **gaya rapi standar**, tanpa template FSD: halaman judul, daftar isi, heading bernomor, tabel. Test case memakai struktur QA **skenario → test case** (aturan dokumen ASDP). Bahasa Indonesia. | Keputusan Akbar 2026-12-23 |
| K3 | Sumber laporan disimpan di repo dan di-commit: `docs/e2e/LAPORAN-UJI-E2E.md`, diagram Mermaid `docs/e2e/diagram/*.mmd`, dan PNG hasil render di folder yang sama. File **Word dan PDF hanya di Mac**, di `.e2e/staging/out/laporan/` (di-ignore git). | Keputusan Akbar 2026-12-23 |
| K4 | Semua alat pembuat dokumen dijalankan lewat **Docker**, tanpa memasang apa pun di Mac: `minlag/mermaid-cli` (diagram → PNG) dan `pandoc/extra:3.5` (Markdown → DOCX, dan → PDF dengan `xelatex` + template `eisvogel`). Bila image tidak punya varian arm64, boleh menambah `--platform linux/amd64`; selain itu tidak ada pengganti. | Keputusan Akbar 2026-12-23 |
| K5 | Laporan tidak memuat host, IP, service name, user, atau password. Hasil pemeriksaan ditempel apa adanya dari `check-final.txt`. | AGENTS.md §1.13 |
| K6 | Eksekutor Gemini, verifikator Claude (chat perencana); eksekutor tidak commit. | Sama dengan PLAN-3/PLAN-4 |

## 3. Di luar lingkup

- Perubahan kode, migrasi, atau harness. Skenario baru (mis. cabang 4 digit di EMS staging).
- Template FSD ASDP. Unggah ke Google Drive/Outline.

## 4. Spesifikasi laporan (dikunci)

### 4.1 Struktur bab (`docs/e2e/LAPORAN-UJI-E2E.md`)

Front matter YAML: `title: "Laporan Uji End-to-End dock-ship-sync"`, `subtitle: "Oracle dev ASDP, DB lokal pelabuhan, dan TIBCO EMS staging"`,
`author: "Akbar"`, `date` (tanggal uji), `lang: id`, `toc-title: "Daftar Isi"`. Heading ditulis **tanpa nomor** (pandoc menomori dengan `--number-sections`);
lampiran memakai `{-}` (tanpa nomor). Urutan dan teks heading persis:

```
# Riwayat Dokumen {-}
# Pendahuluan
# Gambaran Sistem
# Proses dalam dock-ship-sync
## Deteksi perubahan di DB cloud
## Outbox dan pengiriman ke TIBCO EMS
## Routing queue per pelabuhan
## Penerimaan dan penerapan di DB lokal
## Resync untuk initial load dan pemulihan
## Penanganan kegagalan
## Model data
# Lingkungan Uji
# Skenario dan Test Case
# Hasil Uji
# Temuan dan Tindak Lanjut
# Lampiran A. Hasil check-final.txt {-}
# Lampiran B. Cara Menjalankan Ulang {-}
```

Isi minimum per bab:
- **Pendahuluan**: tujuan dokumen, ruang lingkup uji, tabel istilah (outbox, inbox, checkpoint, resync, queue pelabuhan, queue error, DB cloud, DB lokal).
- **Gambaran Sistem**: diagram D1 dan 1–2 paragraf.
- **Setiap subbab Proses**: diagram (D2–D7, lihat §4.2), lalu penjelasan singkat (≤ 2 paragraf atau daftar pendek) yang menyebut tabel, status, dan konfigurasi yang benar-benar ada di kode
  (mis. `integration_outbox`, status `PENDING/PROCESSING/RETRY/PUBLISHED/FAILED`, `sync.max-retries`, `POLLER_LAG_SECONDS`, trigger `trg_dock_ship_updated_at`).
- **Lingkungan Uji**: diagram D8, tabel komponen (versi Oracle dev dan container, image aplikasi, JAR EMS, queue uji, mode koneksi), tanpa data rahasia.
- **Skenario dan Test Case**: diagram D9, tabel ringkas 15 baris (`| TC-E2E-01 | S1 | … |` s.d. `| TC-E2E-15 | PROBE-DBLOKAL | … |`), lalu 15 subbagian
  `### TC-E2E-NN — <judul>` berisi: Skenario, Tujuan, Prasyarat, Langkah, Hasil yang diharapkan, Hasil aktual (baris `check-final.txt` apa adanya), Status.
  Pemetaan: TC-E2E-01..11 = S1..S11, TC-E2E-12..14 = G1..G3, TC-E2E-15 = PROBE-DBLOKAL (observasi, tidak dihitung lulus/gagal).
- **Hasil Uji**: ringkasan angka (lulus/gagal, restart container), tabel status per TC, arti `PROBE-DBLOKAL` (hanya berlaku untuk DB lokal mati ± 30 detik).
- **Temuan dan Tindak Lanjut**: temuan uji ini + rujukan ke `docs/TINDAK-LANJUT.md` (ringkas, tanpa menyalin seluruhnya).
- **Lampiran A**: isi `check-final.txt` utuh dalam blok kode. **Lampiran B**: perintah menjalankan ulang uji dan membuat dokumen.

### 4.2 Diagram (`docs/e2e/diagram/`, Mermaid + PNG)

| File | Jenis Mermaid | Isi |
|---|---|---|
| `01-arsitektur.mmd` | flowchart | Oracle cloud (`dock_ship`, tabel integration), cloud-publisher (poller, outbox publisher, resync CLI), TIBCO EMS (queue utama + queue error per pelabuhan), dua pelabuhan contoh masing-masing local-consumer + Oracle lokal |
| `02-deteksi-perubahan.mmd` | flowchart | Aplikasi tiket menulis `dock_ship` → trigger `updated_at` (cloud) → dua jalur poller `dock_ship` `(updated_at, id)` dan `dock_ship_created` `(created_at, id)` → checkpoint + lag → baris rusak ke `integration_poll_error` → outbox |
| `03-status-outbox.mmd` | stateDiagram-v2 | `PENDING` → `PROCESSING` → `PUBLISHED`; gagal → `RETRY` (backoff) → … → `FAILED` setelah `sync.max-retries`; `PROCESSING` tertahan → `RETRY` |
| `04-alur-event.mmd` | sequenceDiagram | Satu perubahan dari aplikasi tiket sampai baris tersimpan di DB lokal (poller, outbox, publisher, EMS, consumer, inbox, sync_state, MERGE) |
| `05-penerimaan-lokal.mmd` | flowchart | Keputusan consumer: pelabuhan lain → `REJECTED` (+ queue error); event sudah diproses → duplikat; event lebih lama → `IGNORED_OLD_EVENT`; selain itu MERGE → `SUCCESS` |
| `06-resync.mmd` | flowchart | Resync per id atau per pelabuhan (opsi `updatedSince`), batch keyset `id`, masuk outbox seperti event biasa |
| `07-model-data.mmd` | erDiagram | Cloud: `DOCK_SHIP`, `INTEGRATION_OUTBOX`, `INTEGRATION_POLL_CHECKPOINT`, `INTEGRATION_POLL_ERROR`; lokal: `DOCK_SHIP`, `INTEGRATION_INBOX`, `INTEGRATION_SYNC_STATE` (kolom kunci saja) |
| `08-topologi-uji.mmd` | flowchart | Mac (Docker: cloud-publisher, local-consumer, local-oracle; skrip harness), VPN, Oracle dev ASDP, TIBCO EMS staging — tanpa alamat |
| `09-alur-pengujian.mmd` | flowchart | preflight → migrasi verify → build/start → S1..S11 → probe → check → bersih-bersih |

Setiap diagram harus sesuai kode dan migrasi yang ada (nama tabel, status, nama jalur poller); bila ragu, baca kodenya.
PNG dirender dengan latar putih, skala 2, nama sama dengan file `.mmd`.

### 4.3 Perintah pembuatan dokumen (persis, dari root repo)

```
mkdir -p .e2e/staging/out/laporan
for f in docs/e2e/diagram/*.mmd; do
  docker run --rm -u "$(id -u):$(id -g)" -v "$PWD:/data" minlag/mermaid-cli -i "$f" -o "${f%.mmd}.png" -b white -s 2
done
docker run --rm -u "$(id -u):$(id -g)" -v "$PWD:/data" pandoc/extra:3.5 docs/e2e/LAPORAN-UJI-E2E.md \
  --resource-path=docs/e2e --toc --number-sections \
  -o .e2e/staging/out/laporan/LAPORAN-UJI-E2E-DOCK-SHIP-SYNC.docx
docker run --rm -u "$(id -u):$(id -g)" -v "$PWD:/data" pandoc/extra:3.5 docs/e2e/LAPORAN-UJI-E2E.md \
  --resource-path=docs/e2e --toc --number-sections --pdf-engine=xelatex --template eisvogel \
  -V titlepage=true -V toc-own-page=true -V lang=id -V geometry:margin=2.5cm \
  -o .e2e/staging/out/laporan/LAPORAN-UJI-E2E-DOCK-SHIP-SYNC.pdf
```
Di Markdown, gambar dirujuk `![<keterangan>](diagram/NN-nama.png){width=100%}`.
Bila container gagal hanya karena opsi `-u "$(id -u):$(id -g)"` (izin folder home di dalam image), opsi itu boleh dihapus untuk perintah tersebut; catat di Deviasi.

## 5. Pembagian task

| Task | Eksekutor | Gerbang utama |
|---|---|---|
| TASK-7 Fase A: e2e ulang | Gemini | 14/14 LULUS, data uji bersih; CP1–CP2 |
| TASK-7 Fase B: laporan | Gemini | struktur §4.1, 9 diagram, 15 TC, DOCX + PDF ada; CP3 |
| Verifikasi | Claude | tiap CP + dokumen akhir |

## 6. Risiko

- Daftar isi DOCX buatan pandoc berupa field: Word menampilkannya setelah "Update Field" (klik kanan → Update Field). PDF sudah berisi daftar isi.
- Image Docker untuk dokumen cukup besar (pandoc/extra ±1 GB); unduhan pertama butuh waktu.
- Memori Docker: bila container proyek lain (mis. Settler) aktif, e2e bisa OOM seperti TASK-6; hentikan sementara atas persetujuan Akbar.
