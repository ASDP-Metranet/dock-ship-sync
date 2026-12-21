# TASK-1-b: Eksekusi e2e S1–S10 (DB dev → EMS staging → DB lokal), laporan, dan bersih-bersih

Plan induk: PLAN-1 (diperbarui PLAN-2 K5, K7, K8) · Jenis: data (migrasi DB dev bersama) + uji e2e + dokumen · Eksekutor: Claude Code

## 0. Keputusan (mengalahkan teks lain di task ini)

- K1: cloud = DB dev ASDP (bersama tim); lokal = MySQL di Mac Akbar.
- K2: broker = TIBCO EMS staging ASDP; aplikasi dijalankan lewat `apps.sh` (PropertiesLauncher + `EMS_LIB_DIR`).
- K3: poller **nyala penuh**. Event pelabuhan lain yang ikut terkirim tidak dihentikan dan tidak dihapus dari EMS; jumlahnya dicatat di laporan.
- K4: pelabuhan uji dan queue-nya sesuai `staging.env`; queue utama dan queue error sudah dibuat admin EMS.
- K5: DB dev: V1–V3 dan V5, lalu V4 dengan CHECKPOINT tepat sebelum `ALTER`; V4 dilewati bila index setara sudah ada.
- K6 + PLAN-2 K7: tulisan ke `dock_ship` dev hanya untuk baris uji (id di `out/test-ids.txt`), mengikuti aturan id yang disetujui di TASK-1-a.
  Baris uji disalin dari pelabuhan `1011/348` lalu dipindah ke pelabuhan uji `001/123` (disetujui Akbar 2026-12-22).
- PLAN-2 K8: skenario S10 (baris baru dengan `updated_at` NULL lewat jalur `dock_ship_created`) dan total 12 pemeriksaan. Migrasi dev memuat V5.
- PLAN-2 K5: aplikasi dijalankan dengan `-Duser.timezone=Asia/Jakarta` (sudah diatur `apps.sh`).
- K7: event sintetis hanya di `integration_outbox`, tujuan hanya queue pelabuhan uji.
- K8: `dock_ship` lokal dibuat dari `docs/ddl/dock_ship-dev.sql` bila belum ada.
- K9: tidak ada rahasia di chat, log, laporan, atau file yang tidak di-ignore.
- K12: tidak mematikan EMS staging atau infrastruktur bersama lain.
- K13: skenario gagal karena bug aplikasi → BERHENTI, laporkan bukti; jangan memperbaiki kode atau melonggarkan `check.sh`.
- Istilah yang dipakai: `baris uji`, `baris sumber`, `checksum`, `DB dev`, `DB lokal`, `pelabuhan uji`.
  Yang TIDAK boleh dipakai: `DOCK_SHIP_QUEUE`, `java -jar` untuk menjalankan aplikasi.

## 1. Kondisi awal (diukur, bukan diasumsikan)

- Branch dasar: `feature/p0-production-readiness`; HEAD = commit Akbar yang memuat hasil TASK-1-a, TASK-2-a s.d. TASK-2-e,
  semuanya sudah diverifikasi silang (TERIMA). Akun DB dev di `staging.env` punya hak tulis (CREATE/ALTER untuk migrasi,
  INSERT/UPDATE/DELETE untuk baris uji); preflight tidak mengujinya, jadi bila migrasi gagal karena hak akses → BLOCKED.
- `out/test-ids.txt` dan `out/state.env` belum ada (bila ada dari percobaan lain → BERHENTI, tanya Akbar).
- Hasil baseline yang diharapkan (`python3 tools/gate.py tasks/TASK-1-b.md --baseline`):
  - `migrasi-dev`: sama dengan angka `BELUM` dari `migrate.sh --verify dev` di laporan TASK-2-e (maks. 5)
  - `migrasi-lokal`: sama dengan angka `BELUM` dari `migrate.sh --verify local` di laporan TASK-1-a (maks. 4)
  - `hasil-e2e`: nilai None (`out/check-final.txt` belum ada)
  - `sisa-data-uji`: 0 · `aplikasi-tidak-jalan`: 0 · `rahasia`: 0
  - `laporan-ada`: exit ≠ 0 (laporan belum ada)
  - `suite-penuh`: exit 0
- Bila baseline berbeda → BERHENTI, laporkan.

## 2. Tujuan & di luar lingkup

- Tujuan: migrasi DB dev dan DB lokal lengkap; S1–S10, G1, G2 LULUS dan hasilnya tersimpan di `out/check-final.txt`;
  laporan `docs/e2e/HASIL-E2E-DEV-STAGING.md`; baris uji dibersihkan; kedua aplikasi berhenti.
- Di luar lingkup: mengubah kode aplikasi, mengubah skrip yang terkunci (lihat §6), purge EMS, menghapus tabel `integration_*`
  di DB dev, commit/push.

## 3. Alat wajib & larangan substitusi

| Keperluan | Wajib pakai | Bila tidak tersedia |
|---|---|---|
| Semua operasi DB, aplikasi, skenario | skrip `.e2e/staging/*.sh` dari TASK-1-a | BLOCKED; jangan menjalankan SQL tulis ke DB dev secara manual di luar skrip |
| Java / build | JDK 17 + `mvn` (AGENTS.md §4) | BLOCKED |
| Skill eksekusi | superpowers:executing-plans, superpowers:systematic-debugging (saat skenario gagal), superpowers:verification-before-completion | Lanjut tanpa skill, sebutkan di laporan; gate tetap berlaku |
| Gaya bahasa laporan | skill `humanizer` sebagai langkah terakhir penulisan laporan | BLOCKED untuk langkah laporan: jangan menulis ulang gaya tanpa skill ini |

## 4. Langkah

1. `bash .e2e/staging/preflight.sh` → harus `PREFLIGHT_GAGAL=0` dan baris sumber sama dengan `out/source-id.txt` di TASK-1-a.
   Bila berbeda (mis. baris sumber sudah berubah), BERHENTI dan tanya.
2. `bash .e2e/staging/migrate.sh dev` (V1–V3 dan V5, tanpa V4), lalu `bash .e2e/staging/migrate.sh --verify dev`.
3. ⏸ **CHECKPOINT 1 (sebelum V4)**: tunjukkan output `migrate.sh --verify dev`, index yang sudah ada di `dock_ship` dev
   (`SHOW INDEX FROM dock_ship`), jumlah baris `dock_ship` dev, dan pernyataan `ALTER` V4 yang akan dijalankan (atau alasan dilewati).
   Tunggu persetujuan. Setelah disetujui: `bash .e2e/staging/migrate.sh dev --with-v4`.
4. `bash .e2e/staging/migrate.sh local`, lalu `bash .e2e/staging/migrate.sh --verify local` (harus `BELUM=0`).
5. `bash .e2e/staging/apps.sh build`, `start consumer`, lalu `start publisher`. Periksa 60 dtk pertama log keduanya: tidak ada
   exception koneksi EMS/JNDI dan listener consumer terhubung ke queue pelabuhan uji. Bila consumer gagal karena queue tidak ada
   atau tidak diizinkan → BLOCKED (minta Akbar konfirmasi ke admin EMS).
6. `bash .e2e/staging/scenario.sh S1`, lalu `bash .e2e/staging/check.sh S1`.
   ⏸ **CHECKPOINT 2**: tunjukkan output `check.sh S1`, baris outbox dan inbox untuk id uji, dan kedua checksum.
   Jalankan `python3 tools/gate.py tasks/TASK-1-b.md --only migrasi-dev,migrasi-lokal,rahasia`. Tunggu persetujuan.
7. Jalankan S2 sampai S10 berurutan (`scenario.sh S2` … `scenario.sh S10`). Setelah tiap skenario jalankan `check.sh <ID>`.
   Skenario GAGAL → pakai superpowers:systematic-debugging untuk menemukan penyebab dari log dan query, lalu:
   penyebab di harness (skrip tidak terkunci) → perbaiki skripnya, catat di "Deviasi", ulangi skenario itu;
   penyebab di aplikasi atau lingkungan → BERHENTI dan laporkan (K13).
8. `bash .e2e/staging/check.sh --save` → harus `GAGAL=0`. Jangan lanjut bila tidak.
9. Tulis `docs/e2e/HASIL-E2E-DEV-STAGING.md`, singkat, dengan isi:
   - Ringkasan 3–5 kalimat: tanggal, commit HEAD, pelabuhan uji, hasil (`GAGAL=0`).
   - Diagram alur (salin diagram mermaid dari PLAN-1 §1).
   - Lingkungan: versi MySQL dev/lokal, nama JAR EMS di `EMS_LIB_DIR`, nama queue uji. **Tanpa** host, IP, user, atau password.
   - Tabel hasil S1–S10, G1, G2: tempel baris dari `out/check-final.txt` apa adanya.
   - Temuan: perbedaan `docs/ddl/dock_ship-dev.sql` dengan `cloud-publisher/src/test/resources/test-dock-ship-schema.sql`,
     tipe `updated_at` dan `ON UPDATE CURRENT_TIMESTAMP`, status V4, isi `integration_poll_error` dan outbox `FAILED` (bagian INFO), hasil K3 (bagian INFO `check.sh`: jumlah event pelabuhan lain
     per queue dan statusnya, termasuk yang `RETRY`), dan deviasi harness bila ada.
   - Tindak lanjut (maks. 5 butir), mis. Task 6 P0, purge queue pelabuhan lain di EMS staging oleh admin.
   Terakhir jalankan skill `humanizer` pada laporan. Angka, nama queue, status, dan baris tempelan dari `check-final.txt`
   tidak boleh berubah.
10. `bash .e2e/staging/apps.sh stop all`.
11. ⏸ **CHECKPOINT 3 (sebelum bersih-bersih)**: tunjukkan isi `out/test-ids.txt`, output `cleanup.sh --verify`, dan bagian INFO
    `check-final.txt`. Tunggu persetujuan, lalu `bash .e2e/staging/cleanup.sh --yes` dan `bash .e2e/staging/cleanup.sh --verify` (harus `SISA=0`).
12. Jalankan gate penuh. Tulis laporan sesuai AGENTS.md §2.

## 5. Contoh (wajib untuk perubahan yang bersifat kualitatif)

- ✅ Benar: S4 GAGAL karena inbox berstatus `SUCCESS` (event lama menimpa data). Eksekutor berhenti, melaporkan event id,
  `source_updated_at` event vs `integration_sync_state`, dan baris log terkait, lalu menunggu.
- ❌ Salah: S4 GAGAL lalu eksekutor mengubah `scenario.sh` supaya event "lama" memakai `source_updated_at` yang lebih baru,
  sehingga skenarionya tidak lagi menguji event terlambat.
- ✅ Benar (laporan): "Selama uji, poller mengirim 37 event untuk 4 queue pelabuhan lain; 12 masih `RETRY` di outbox dev."
- ❌ Salah (laporan): "Sinkronisasi berjalan mulus dan andal di seluruh lingkungan." (tanpa angka, tidak bisa dicek).

## 6. Scope
```scope
base: feature/p0-production-readiness
allow:
  - docs/e2e/HASIL-E2E-DEV-STAGING.md
  - .e2e/staging/lib.sh
  - .e2e/staging/preflight.sh
  - .e2e/staging/migrate.sh
  - .e2e/staging/apps.sh
  - .e2e/staging/scenario.sh
  - .e2e/staging/cleanup.sh
protect:
  - .e2e/staging/check.sh
  - .e2e/staging/no-secrets.sh
  - .e2e/staging/staging.env.example
  - docs/ddl/**
  - shared-contract/**
  - cloud-publisher/**
  - local-consumer/**
ignore:
  - docs/superpowers/*
```

Perubahan pada skrip yang diizinkan hanya untuk memperbaiki harness (langkah 7) dan wajib dicatat di "Deviasi".
`preflight.sh` menimpa `docs/ddl/dock_ship-dev.sql`; isinya harus tetap sama dengan versi yang di-commit (gate `ddl-tetap`).

## 7. Gerbang
```gates
- name: migrasi-dev
  run: bash .e2e/staging/migrate.sh --verify dev
  pass: eq=0
- name: migrasi-lokal
  run: bash .e2e/staging/migrate.sh --verify local
  pass: eq=0
- name: hasil-e2e
  run: test -f .e2e/staging/out/check-final.txt && tail -n 1 .e2e/staging/out/check-final.txt
  pass: eq=0
- name: hasil-e2e-lengkap
  run: grep -cE '^(S([1-9]|10)|G[12]) LULUS' .e2e/staging/out/check-final.txt
  pass: eq=12
- name: sisa-data-uji
  run: bash .e2e/staging/cleanup.sh --verify
  pass: eq=0
- name: aplikasi-tidak-jalan
  run: bash .e2e/staging/apps.sh status
  pass: eq=0
- name: rahasia
  run: bash .e2e/staging/no-secrets.sh
  pass: eq=0
- name: ddl-tetap
  run: git diff --name-only feature/p0-production-readiness -- docs/ddl | wc -l
  pass: eq=0
- name: laporan-ada
  run: grep -c "GAGAL=0" docs/e2e/HASIL-E2E-DEV-STAGING.md
  pass: min=1
- name: laporan-tanpa-host
  run: bash -c 'set -a; . .e2e/staging/staging.env; n=0; for v in "$DEV_DB_HOST" "$LOCAL_DB_HOST" "$DEV_DB_USER" "$LOCAL_DB_USER" "$JMS_USERNAME"; do if [ ${#v} -ge 3 ] && grep -qF -- "$v" docs/e2e/HASIL-E2E-DEV-STAGING.md; then n=$((n+1)); fi; done; echo "BOCOR=$n"'
  pass: eq=0
- name: slop
  run: python3 tools/slop_check.py docs/e2e/HASIL-E2E-DEV-STAGING.md --per-1000
  pass: max=3
- name: suite-penuh
  run: mvn -B -q clean verify
  pass: exit=0
  timeout: 1800
- name: ukuran-diff
  run: git diff --shortstat feature/p0-production-readiness | awk '{n=$4+$6} END {print n+0}'
  pass: max=150
```

## 8. Definisi selesai
- [ ] `python3 tools/gate.py tasks/TASK-1-b.md` → LULUS
- [ ] CHECKPOINT 1–3 disetujui
- [ ] Laporan sesuai AGENTS.md §2, bagian "TIDAK dikerjakan" dan "Deviasi" terisi
