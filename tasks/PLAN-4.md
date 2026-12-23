# PLAN-4: Perlebar `branch_id` dan `harbor_id` di `dock_ship` Oracle

> Implementation plan = gambaran besar + pembagian task. Yang dieksekusi adalah `tasks/TASK-6.md`.

## 1. Tujuan

DDL Oracle di PLAN-3 §4.1 memberi `branch_id` dan `harbor_id` tipe `NUMBER(3)`. Itu salah konversi: di MySQL, `int(3)` hanya
lebar tampilan, dan data asli punya kode cabang 4 digit (`1011` di DB dev MySQL). Akibatnya `1011` ditolak (`ORA-01438`) di
Oracle dev dan di latihan TASK-5. Plan ini memperlebar kedua kolom menjadi `NUMBER(10)` di DDL dan lewat migrasi untuk tabel
yang sudah terlanjur dibuat (DB dev Oracle dan DB lokal), lalu membuktikan cabang 4 digit tersinkron dari ujung ke ujung.

## 2. Keputusan

| # | Keputusan | Menggantikan | Alasan singkat |
|---|---|---|---|
| K1 | `dock_ship.branch_id` dan `dock_ship.harbor_id` = `NUMBER(10)` (setara `int` MySQL). DDL terkunci = PLAN-4 §4.1. | PLAN-3 §4.1 `NUMBER(3)` | Kode cabang 4 digit ada di data nyata |
| K2 | Tabel yang sudah ada diperlebar dengan migrasi baru: cloud `V6__widen_dock_ship_branch_harbor.sql`, lokal `V3__widen_dock_ship_branch_harbor.sql` (§4.2–§4.3). Memperlebar presisi `NUMBER` aman untuk tabel berisi data dan untuk kolom yang ber-indeks. Cloud V6 juga meng-compile ulang trigger `trg_dock_ship_updated_at` supaya statusnya pasti `VALID`. File V1–V5 cloud dan V1–V2 lokal tidak diubah. | — | DDL `CREATE TABLE IF NOT EXISTS` tidak mengubah tabel yang sudah ada |
| K3 | Kode Java tidak berubah. `DockShipRowMapper` sudah menerima `Number` sampai rentang `Integer`; nama queue memakai `%03d`, jadi cabang `1011` menjadi `FERIZY.DOCK_SHIP.BRANCH.1011.HARBOR.348`. Bila test membuktikan kode perlu diubah: BERHENTI dan laporkan. | — | — |
| K4 | Empat tes penerimaan baru (§4.4). Seed latihan dikembalikan ke `1011/348` (PLAN-3 K15). `migrate.sh --verify` memeriksa presisi kedua kolom di DB dev dan DB lokal. | Seed latihan `101/348` (deviasi TASK-5) | — |
| K5 | Eksekutor Gemini; Claude (chat perencana) memverifikasi tiap checkpoint. Eksekutor tidak commit (AGENTS.md §1.12). | — | Sama dengan PLAN-3 K17 |

## 3. Di luar lingkup

- Kolom lain di `dock_ship` (tidak ada bukti kebutuhan). DDL produksi tetap milik tim migrasi.
- Mengulang e2e penuh di DB dev; cukup migrasi + verifikasi di DB dev dan latihan penuh lokal.

## 4. Kontrak & spesifikasi yang dikunci

### 4.1 DDL `dock_ship` Oracle (`docs/ddl/dock_ship-oracle.sql`, isi persis)

```sql
-- DDL dock_ship untuk Oracle Database 23ai (PLAN-3 K3, PLAN-4 K1), dikonversi dari DDL DB dev lama (berkas dock_ship-dev.sql).
-- Format PLAN-3 K5: tiap statement diakhiri baris berisi garis miring saja. Dipakai test (spring.sql.init) dan harness (sqlplus).
CREATE TABLE IF NOT EXISTS dock_ship (
  id VARCHAR2(100 CHAR) NOT NULL,
  branch_id NUMBER(10),
  harbor_id NUMBER(10),
  route_id NUMBER(20),
  ship_id NUMBER(10),
  dock_id NUMBER(10),
  dock_price NUMBER(16,2) NOT NULL,
  ship_grt NUMBER(16,2) NOT NULL,
  bea_call NUMBER(10) DEFAULT 1 NOT NULL,
  bea_sandar NUMBER(16,2) NOT NULL,
  bea_kepil NUMBER(10) DEFAULT 0,
  gs_shift VARCHAR2(255 CHAR),
  gs_regu VARCHAR2(255 CHAR),
  gs_rekap TIMESTAMP(0),
  dock_time TIMESTAMP(0),
  created_at TIMESTAMP(0),
  pend_hewan NUMBER,
  pend_curah NUMBER,
  pend_pos NUMBER,
  updated_at TIMESTAMP(0),
  id_pkk VARCHAR2(100 CHAR),
  approved_by_operator VARCHAR2(120 CHAR),
  manifest_approved_at TIMESTAMP(0),
  manifest_document_url VARCHAR2(255 CHAR),
  approve_manifest NUMBER(1),
  tootlip NUMBER(1),
  CONSTRAINT pk_dock_ship PRIMARY KEY (id)
)
/
CREATE INDEX IF NOT EXISTS dock_ship_searching ON dock_ship (gs_rekap, gs_shift, gs_regu, branch_id, harbor_id, route_id, ship_id)
/
CREATE INDEX IF NOT EXISTS idx_dock_ship_cover ON dock_ship (created_at, branch_id, ship_id)
/
```

### 4.2 Migrasi cloud baru (isi persis)

`V6__widen_dock_ship_branch_harbor.sql`
```sql
-- PLAN-4 K2: kode cabang dan pelabuhan bisa 4 digit (mis. 1011). Memperlebar presisi aman untuk tabel berisi data.
-- Trigger di-compile ulang supaya statusnya pasti VALID setelah tabel diubah. Bisa dijalankan dua kali.
ALTER TABLE dock_ship MODIFY (branch_id NUMBER(10), harbor_id NUMBER(10))
/
ALTER TRIGGER trg_dock_ship_updated_at COMPILE
/
```

### 4.3 Migrasi lokal baru (isi persis)

`V3__widen_dock_ship_branch_harbor.sql`
```sql
-- PLAN-4 K2: kode cabang dan pelabuhan bisa 4 digit (mis. 1011). Memperlebar presisi aman untuk tabel berisi data.
-- DB lokal tidak punya trigger (PLAN-3 K6). Bisa dijalankan dua kali.
ALTER TABLE dock_ship MODIFY (branch_id NUMBER(10), harbor_id NUMBER(10))
/
```

### 4.4 Tes penerimaan baru (paket `acceptance`, schema sendiri lewat `OracleTestDatabase`)

| Kelas (modul) | Test | Yang dibuktikan |
|---|---|---|
| `BranchFourDigitAcceptanceTest` (cloud) | `cabangEmpatDigitMasukOutboxDenganQueueBenar` | Dengan skrip lengkap (DDL + V1–V6), lag 0: `pollOnce()` pertama (inisialisasi checkpoint), tunggu ≥1,1 detik, INSERT baris `branch_id=1011`, `harbor_id=348`, `updated_at` = sekarang (K7) → `pollOnce()` → tepat 1 baris outbox untuk id itu dengan `branch_id=1011`, `harbor_id=348`, `destination_queue='FERIZY.DOCK_SHIP.BRANCH.1011.HARBOR.348'`, dan payload JSON memuat `"branch_id":1011` |
| `WidenBranchHarborMigrationAcceptanceTest` (cloud) | `v6MemperlebarKolomTanpaMenghapusData` | Schema baru: buat `dock_ship` dengan DDL **lama** (salinan PLAN-3 §4.1, ditulis di dalam test sebagai string, `branch_id`/`harbor_id` `NUMBER(3)`), jalankan V5, INSERT satu baris `branch_id=123`; lalu jalankan V6 **dua kali** (ScriptUtils, separator `/`) → `user_tab_columns.data_precision` = 10 untuk `BRANCH_ID` dan `HARBOR_ID`; baris lama utuh (id dan `branch_id=123` sama); INSERT baris `branch_id=1011` berhasil; trigger `TRG_DOCK_SHIP_UPDATED_AT` `VALID` di `user_objects` |
| `BranchFourDigitLocalAcceptanceTest` (lokal) | `sinkronCabangEmpatDigit` | Dengan skrip lengkap (DDL + V1–V3): `DockShipSynchronizer.synchronize` dengan event `branch_id=1011`, `harbor_id=348` → hasil `APPLIED`, baris `dock_ship` tersimpan dengan `branch_id=1011`, `harbor_id=348` |
| `WidenBranchHarborLocalMigrationAcceptanceTest` (lokal) | `v3MemperlebarKolomTanpaMenghapusData` | Sama dengan versi cloud tanpa trigger: DDL lama + 1 baris `branch_id=123`, V3 dua kali → presisi 10, baris lama utuh, INSERT `1011` berhasil, `user_triggers` untuk `DOCK_SHIP` = 0 |

Jumlah setelah PLAN-4: tes penerimaan 28 + 4 = **32**; seluruh test minimal **111**.

## 5. Pembagian task

| Task | Eksekutor | Bergantung pada | Gerbang utama |
|---|---|---|---|
| TASK-6 Fase A: DDL, migrasi, tes (MERAH/HIJAU) | Gemini | commit plan ini | §4 sama persis, 32 tes penerimaan lulus; CP1 |
| TASK-6 Fase B: harness, latihan, migrasi DB dev | Gemini | A di-commit, VPN | latihan 14/14 dengan seed 1011/348; `--verify dev` dan lokal `BELUM=0` termasuk presisi; CP2–CP3 |
| Verifikasi | Claude | tiap CP | review diff + gate |

## 6. Risiko

- `ALTER TABLE ... MODIFY` di DB dev mengunci tabel sebentar; tabel masih kosong/kecil, jadi aman. Tetap ada checkpoint sebelum menjalankannya.
- Bila Oracle menolak `MODIFY` ke tipe yang sama saat dijalankan kedua kali, test idempotensi menangkapnya: BLOCKED dan laporkan (jangan ganti isi migrasi sendiri).
