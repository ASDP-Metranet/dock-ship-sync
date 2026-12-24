# TASK-2-c: Poller menangkap baris `updated_at` NULL dan melewati baris rusak

Plan induk: PLAN-2 · Jenis: kode · Eksekutor: Claude Code

## 0. Keputusan (mengalahkan teks lain di task ini)

- K1: jalur kedua `dock_ship_created`, query persis seperti PLAN-2 K1; checkpoint di `integration_poll_checkpoint` dengan
  `poller_name='dock_ship_created'` (kolom `last_updated_at` berisi `created_at`). Inisialisasi checkpoint di luar transaksi,
  kunci `FOR UPDATE`, lag, batch, dan aturan lewati-tanpa-routing sama dengan jalur `dock_ship`. `pollOnce()` = jumlah event kedua jalur.
- K2: kesalahan dari isi baris (pemetaan `DockShipRowMapper`, serialisasi JSON event) → `INSERT` ke `integration_poll_error`
  (`poller_name`, `dock_ship_id`, `source_changed_at`, `error_message` maks. 1000 karakter, `created_at=NOW()`), log WARN dengan id,
  baris dilewati, checkpoint tetap maju. Kesalahan lain (SQL outbox/checkpoint, koneksi) → seluruh batch rollback seperti sekarang.
- Perhatikan risiko rollback-only di PLAN-2 §6: exception yang melewati method `@Transactional` menandai transaksi luar walau ditangkap.
- K10: kontrak event tidak berubah. Resync (`DockShipResyncService`) tidak berubah.
- Istilah yang dipakai: `jalur dock_ship`, `jalur dock_ship_created`, `baris rusak`.

## 1. Kondisi awal (diukur, bukan diasumsikan)

- Branch dasar: `feature/p0-production-readiness` @ commit Akbar yang memuat hasil TASK-2-b (sudah diverifikasi silang).
- Hasil baseline yang diharapkan (`python3 tools/gate.py tasks/TASK-2-c.md --baseline`):
  - `suite-lama`: exit 0
  - `penerimaan-jalan`: exit 0 · `penerimaan-poller-error`: 0 · `penerimaan-poller-merah`: 8 (CreatedRow 5 + Poison 3)
    · `penerimaan-poller-jumlah`: 11
  - `penerimaan-lain-merah`: 13 (total; setelah task ini harus 5 = milik TASK-2-d)
  - `penerimaan-terkunci`: 0 · `slop-setup`: angka berapa pun (dipakai sebagai batas) · `ukuran-diff`: 0
- Bila baseline berbeda → BERHENTI, laporkan.

## 2. Tujuan & di luar lingkup

- Tujuan: `CreatedRowPollerAcceptanceTest` (7) dan `PoisonRowAcceptanceTest` (4) hijau; semua test lama tetap hijau;
  docs menjelaskan jalur `dock_ship_created`, tabel `integration_poll_error`, dan migrasi V5.
- Di luar lingkup: K3, K4, K5 (TASK-2-d); perubahan tes penerimaan; perubahan `shared-contract`.

## 3. Alat wajib & larangan substitusi

| Keperluan | Wajib pakai | Bila tidak tersedia |
|---|---|---|
| Build & tes | `mvn` + Docker, JDK 17 | BLOCKED |
| Skill eksekusi | superpowers:test-driven-development, superpowers:systematic-debugging, superpowers:verification-before-completion | Lanjut tanpa skill, sebutkan di laporan; gate tetap berlaku |
| Gaya bahasa docs | skill `humanizer` untuk paragraf docs yang baru ditulis | BLOCKED untuk langkah docs |

## 4. Langkah

1. Implementasi K1 di `DockShipChangePoller` (boleh memecah ke kelas baru di paket `cloud`). Tambah konstanta untuk nama jalur
   `dock_ship_created`.
2. Jalankan `mvn -B -pl cloud-publisher -am test -Dtest='CreatedRowPollerAcceptanceTest,DockShipChangePollerIntegrationTest' -Dsurefire.failIfNoSpecifiedTests=false`.
   ⏸ **CHECKPOINT 1**: tunjukkan hasil (7 + 8 hijau) dan diff `DockShipChangePoller`. Jalankan
   `python3 tools/gate.py tasks/TASK-2-c.md --only penerimaan-jalan,penerimaan-poller-error`. Tunggu persetujuan.
3. Implementasi K2. Pemetaan baris dan penulisan outbox dipisah supaya kesalahan pemetaan tidak menandai transaksi rollback-only
   (mis. petakan dulu lewat `DockShipRepository` di luar proxy `@Transactional`, lalu tulis outbox). Jangan menangkap `Exception`/`RuntimeException`
   secara umum: yang dilewati hanya kesalahan pemetaan/serialisasi isi baris. Tambah `integration_poll_error` ke schema-locations
   test lama yang memanggil poller bila diperlukan (hanya di `src/test/java` kelas non-penerimaan; catat di Deviasi).
4. Docs: `docs/SETUP.md` §5.1 (daftar migrasi cloud + V5) dan §9 (dua jalur poller, tabel `integration_poll_error`, cara memantaunya:
   `SELECT * FROM integration_poll_error ORDER BY created_at DESC`), `docs/DEPLOYMENT.md` (urutan migrasi + V5, pantau `integration_poll_error`
   dan kedua baris checkpoint), `README.md` (daftar migrasi dan "Important design decisions"). Jalankan humanizer pada paragraf baru saja.
5. Jalankan gate penuh. Tulis laporan sesuai AGENTS.md §2.

## 5. Contoh

- ✅ Benar: baris rusak di tengah batch → dua baris lain masuk outbox, satu baris di `integration_poll_error`, checkpoint di baris terakhir batch.
- ❌ Salah: `catch (RuntimeException e) { log.warn(...); continue; }` di sekitar seluruh `enqueueCurrentState` — kesalahan koneksi DB
  ikut dilewati dan `infrastructureFailureRollsBackBatch` gagal, atau commit gagal dengan `UnexpectedRollbackException`.
- ❌ Salah: jalur `dock_ship_created` memakai `COALESCE(updated_at, created_at)` di jalur yang sama (index tidak terpakai, menyimpang dari K1).

## 6. Scope
```scope
base: feature/p0-production-readiness
allow:
  - cloud-publisher/src/main/java/com/asdp/ferizy/dockshipsync/cloud/**
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/*.java
  - docs/SETUP.md
  - docs/DEPLOYMENT.md
  - README.md
protect:
  - shared-contract/**
  - local-consumer/**
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/**
  - cloud-publisher/src/main/resources/db/migration/**
  - cloud-publisher/src/test/resources/**
ignore:
  - .e2e/staging/*
  - docs/ddl/*
  - docs/superpowers/*
```

## 7. Gerbang
```gates
- name: suite-lama
  run: mvn -B -q clean verify -Dtest='!*AcceptanceTest' -Dsurefire.failIfNoSpecifiedTests=false
  pass: exit=0
  timeout: 2400
- name: penerimaan-jalan
  run: mvn -B -q -pl cloud-publisher,local-consumer -am test -Dtest='*AcceptanceTest' -Dsurefire.failIfNoSpecifiedTests=false -Dmaven.test.failure.ignore=true
  pass: exit=0
  timeout: 2400
- name: penerimaan-poller-error
  run: python3 tools/surefire_count.py 'cloud-publisher/target/surefire-reports/TEST-*acceptance.*Row*AcceptanceTest.xml' errors
  pass: eq=0
- name: penerimaan-poller-merah
  run: python3 tools/surefire_count.py 'cloud-publisher/target/surefire-reports/TEST-*acceptance.*Row*AcceptanceTest.xml' failures
  pass: eq=0
- name: penerimaan-poller-jumlah
  run: python3 tools/surefire_count.py 'cloud-publisher/target/surefire-reports/TEST-*acceptance.*Row*AcceptanceTest.xml' tests
  pass: eq=11
- name: penerimaan-lain-merah
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*AcceptanceTest.xml' failures
  pass: max=5
- name: penerimaan-terkunci
  run: git diff --name-only feature/p0-production-readiness -- '*/acceptance/*' '*/db/migration/*' | wc -l
  pass: eq=0
- name: slop-setup
  run: python3 tools/slop_check.py docs/SETUP.md
  pass: max=baseline
- name: ukuran-diff
  run: git diff --shortstat feature/p0-production-readiness | awk '{n=$4+$6} END {print n+0}'
  pass: max=400
```

## 8. Definisi selesai
- [ ] `python3 tools/gate.py tasks/TASK-2-c.md` → LULUS
- [ ] CHECKPOINT 1 disetujui
- [ ] Laporan sesuai AGENTS.md §2, bagian "TIDAK dikerjakan" dan "Deviasi" terisi
