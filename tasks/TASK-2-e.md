# TASK-2-e: Harness e2e mengikuti PLAN-2 (V5, zona waktu, skenario S10)

Plan induk: PLAN-2 · Jenis: kode (skrip uji, spesifikasi terkunci untuk TASK-1-b) · Eksekutor: Claude Code

## 0. Keputusan (mengalahkan teks lain di task ini)

- K5: setiap JVM yang dijalankan harness (`apps.sh start`, `apps.sh resync`, `rehearsal.sh`) memakai `-Duser.timezone=Asia/Jakarta`;
  container DB latihan memakai `TZ=Asia/Jakarta`.
- K7: baris uji disalin dari pelabuhan `1011/348` lalu dipindah ke pelabuhan uji `001/123` (perilaku preflight/scenario hasil TASK-1-a tetap).
- K8: skenario baru **S10** dan total 12 pemeriksaan (S1–S10, G1, G2). Migrasi dev memuat V5 (`integration_poll_error`).
- K2/K4: G2 diperluas: tidak ada outbox queue pelabuhan uji berstatus `FAILED`, dan tidak ada baris `integration_poll_error` untuk id uji.
- Tulisan ke DB dev tetap dilarang di task ini (AGENTS.md §1.14): hanya mode `--verify` dan preflight yang boleh menyentuh DB dev/lokal.
  Uji penuh skenario dilakukan di lingkungan latihan (`rehearsal.sh`), bukan di DB dev.
- Istilah yang dipakai: `S10`, `jalur dock_ship_created`, `lingkungan latihan`.

## 1. Kondisi awal (diukur, bukan diasumsikan)

- Branch dasar: `feature/p0-production-readiness` @ commit Akbar yang memuat hasil TASK-1-a (harness, `docs/ddl/dock_ship-dev.sql`)
  **dan** hasil TASK-2-d, keduanya sudah diverifikasi silang. JAR TIBCO ada di `EMS_LIB_DIR`.
- `out/state.env` belum ada.
- Hasil baseline yang diharapkan (`python3 tools/gate.py tasks/TASK-2-e.md --baseline`):
  - `harness-sintaks`: exit 0 · `preflight`: 0 · `check-merah`: 11 · `check-cakupan`: 11
  - `migrate-v5`: 0 · `apps-tz`: 0 · `latihan-tz`: 0 · `latihan-hasil`: None
  - `aplikasi-tidak-jalan`: 0 · `rahasia`: 0 · `kode-tidak-berubah`: 0
- Bila baseline berbeda → BERHENTI, laporkan.

## 2. Tujuan & di luar lingkup

- Tujuan: harness mendukung V5, zona waktu, dan S10; `check.sh` merah dengan benar (`GAGAL=12`); seluruh S1–S10, G1, G2 LULUS
  di lingkungan latihan (MariaDB 10.4 + MySQL 8 + Artemis, data salinan dev).
- Di luar lingkup: menjalankan migrasi atau skenario di DB dev/EMS staging (TASK-1-b), perubahan kode aplikasi.

## 3. Alat wajib & larangan substitusi

| Keperluan | Wajib pakai | Bila tidak tersedia |
|---|---|---|
| Skrip | bash 3.2-kompatibel, klien `mysql`, Docker untuk `rehearsal.sh` | BLOCKED |
| Skill eksekusi | superpowers:executing-plans, superpowers:systematic-debugging, superpowers:verification-before-completion | Lanjut tanpa skill, sebutkan di laporan; gate tetap berlaku |

## 4. Langkah

1. `migrate.sh`: objek ke-5 `integration_poll_error` di `--verify dev` dan di `migrate.sh dev` (memakai file V5 asli). `preflight.sh` P8 ikut melaporkannya.
2. `apps.sh`: `-Duser.timezone=Asia/Jakarta` di semua perintah `java`. `rehearsal.sh`: container DB latihan dengan `TZ=Asia/Jakarta`,
   migrasi latihan memuat V5.
3. `scenario.sh S10`: salin baris sumber ke id uji baru (aturan id yang sama, ditulis ke `out/test-ids.txt` sebelum `INSERT`),
   set `branch_id`/`harbor_id` ke pelabuhan uji, `updated_at = NULL`, `created_at = NOW()`; tunggu maks. 120 dtk sampai outbox id itu `PUBLISHED`.
   Simpan `S10_ID` dan event id-nya di `out/state.env`. `scenario.sh all` menjalankan S1–S10 berurutan.
4. `check.sh`:
   - **S10 LULUS** bila: baris dev id S10 masih `updated_at IS NULL`; tepat 1 event outbox untuk id itu, `PUBLISHED`;
     inbox lokal `SUCCESS`; checksum dev = lokal.
   - **G2** ditambah: tidak ada outbox queue pelabuhan uji berstatus `FAILED`; tidak ada `integration_poll_error` dengan `dock_ship_id`
     di `out/test-ids.txt` (bila tabel belum ada → G2 GAGAL dengan alasan `V5 belum diterapkan`).
   - Urutan baris S1…S10, G1, G2; tanpa `state.env` semuanya `GAGAL (belum dijalankan)` dan baris terakhir `GAGAL=12`.
   - Bagian INFO ditambah: jumlah baris `integration_poll_error` (semua id) dan jumlah outbox `FAILED` per queue.
5. ⏸ **CHECKPOINT 1**: tunjukkan diff `check.sh` dan `scenario.sh` untuk S10/G2, lalu output `bash .e2e/staging/check.sh` (harus `GAGAL=12`).
   Jalankan `python3 tools/gate.py tasks/TASK-2-e.md --only harness-sintaks,check-merah,check-cakupan`. Tunggu persetujuan.
6. Latihan penuh: `rehearsal.sh up 1011 348 1 123`, lalu lewat `rehearsal.sh run`: `migrate.sh dev --with-v4`, `migrate.sh local`,
   `apps.sh build`, `apps.sh start consumer`, `apps.sh start publisher`, `scenario.sh all`, lalu
   `rehearsal.sh run check.sh | tee .e2e/staging/out/rehearsal/check-latihan.txt`. Setelah itu `apps.sh stop all` dan `rehearsal.sh down`.
   Skenario gagal → systematic-debugging; penyebab di harness → perbaiki dan ulangi; penyebab di aplikasi → BERHENTI dan laporkan.
7. Jalankan gate penuh. Tulis laporan sesuai AGENTS.md §2, sertakan isi `check-latihan.txt`.

## 5. Contoh

- ✅ Benar: S10 LULUS karena event berasal dari baris yang `updated_at`-nya tetap NULL di dev, dan checksum lokal sama.
- ❌ Salah: `scenario.sh S10` mengisi `updated_at = NOW()` "supaya cepat tertangkap" (yang teruji jalur lama, bukan `dock_ship_created`).
- ❌ Salah: `check.sh` G2 melewati pemeriksaan `integration_poll_error` bila tabel tidak ada dan menganggapnya LULUS.

## 6. Scope
```scope
base: feature/p0-production-readiness
allow:
  - .e2e/staging/lib.sh
  - .e2e/staging/preflight.sh
  - .e2e/staging/migrate.sh
  - .e2e/staging/apps.sh
  - .e2e/staging/scenario.sh
  - .e2e/staging/check.sh
  - .e2e/staging/cleanup.sh
  - .e2e/staging/rehearsal.sh
protect:
  - .e2e/staging/no-secrets.sh
  - .e2e/staging/staging.env.example
  - docs/ddl/**
  - shared-contract/**
  - cloud-publisher/**
  - local-consumer/**
ignore:
  - docs/superpowers/*
```

## 7. Gerbang
```gates
- name: harness-sintaks
  run: for f in lib preflight migrate apps scenario check cleanup rehearsal no-secrets; do bash -n ".e2e/staging/$f.sh" || exit 1; done
  pass: exit=0
- name: preflight
  run: bash .e2e/staging/preflight.sh
  pass: eq=0
  timeout: 300
- name: check-merah
  run: test ! -f .e2e/staging/out/state.env && bash .e2e/staging/check.sh
  pass: eq=12
- name: check-cakupan
  run: bash .e2e/staging/check.sh | grep -cE '^(S([1-9]|10)|G[12]) (LULUS|GAGAL)'
  pass: eq=12
- name: migrate-v5
  run: grep -c 'integration_poll_error' .e2e/staging/migrate.sh
  pass: min=1
- name: apps-tz
  run: grep -c 'user.timezone=Asia/Jakarta' .e2e/staging/apps.sh
  pass: min=2
- name: latihan-tz
  run: grep -c 'TZ=Asia/Jakarta' .e2e/staging/rehearsal.sh
  pass: min=2
- name: latihan-hasil
  run: test -f .e2e/staging/out/rehearsal/check-latihan.txt && tail -n 1 .e2e/staging/out/rehearsal/check-latihan.txt
  pass: eq=0
- name: latihan-lengkap
  run: grep -cE '^(S([1-9]|10)|G[12]) LULUS' .e2e/staging/out/rehearsal/check-latihan.txt
  pass: eq=12
- name: aplikasi-tidak-jalan
  run: bash .e2e/staging/apps.sh status
  pass: eq=0
- name: rahasia
  run: bash .e2e/staging/no-secrets.sh
  pass: eq=0
- name: kode-tidak-berubah
  run: git diff --name-only feature/p0-production-readiness -- shared-contract cloud-publisher local-consumer docs/ddl | wc -l
  pass: eq=0
```

## 8. Definisi selesai
- [ ] `python3 tools/gate.py tasks/TASK-2-e.md` → LULUS
- [ ] CHECKPOINT 1 disetujui
- [ ] Laporan sesuai AGENTS.md §2 dengan isi `check-latihan.txt`, bagian "TIDAK dikerjakan" dan "Deviasi" terisi
