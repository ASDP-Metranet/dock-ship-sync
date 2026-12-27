# PLAN-6: Tutup celah poller dan resync (commit terlambat, resync `updated-since`, baris tanpa tanggal)

> Yang dieksekusi adalah `tasks/TASK-8.md`.

## 1. Tujuan

Review menemukan tiga celah yang masih ada di commit `627efa3`:

| # | Celah | Kapan terjadi |
|---|---|---|
| B1 | `DockShipChangePoller` melewatkan perubahan | Transaksi commit lebih lambat dari lag (default 10 detik), sementara checkpoint sudah maju melewati `updated_at`/`created_at` baris itu |
| B2 | Resync `updated-since` melewatkan baris baru | `updated_at` masih NULL, jadi tidak lolos `updated_at >= ?` |
| B3 | Baris tanpa tanggal tidak pernah terkirim | `updated_at` dan `created_at` sama-sama NULL; DDL mengizinkannya |

Plan ini menutup ketiganya tanpa mengubah arsitektur (poller tetap sumber event, kontrak event tetap).

```mermaid
flowchart LR
  A[Jalur keyset biasa\nmaju dari checkpoint] --> C[(integration_outbox\n+ source_changed_at)]
  B[Baca ulang di belakang checkpoint\njendela POLLER_RESCAN_SECONDS] -->|hanya yang belum ada di outbox| C
  D[Deteksi baris tanpa tanggal] --> E[(integration_poll_error\npoller dock_ship_no_date)]
```

## 2. Keputusan

| # | Keputusan | Menggantikan | Alasan singkat |
|---|---|---|---|
| K1 | **B1 — baca ulang jendela tumpang tindih.** Setiap jalur poller (`dock_ship`, `dock_ship_created`), di transaksi yang sama setelah checkpoint diperbarui, menjalankan query baca ulang (§4.4) untuk baris **di belakang checkpoint** yang waktu perubahannya masih di dalam jendela `lag + rescan` detik terakhir dan **belum pernah masuk outbox** dengan waktu perubahan yang sama, serta belum tercatat di `integration_poll_error` dengan waktu itu. Baris yang ditemukan diantrekan seperti jalur biasa (aturan baris rusak dan tanpa routing sama). Properti `sync.poller.rescan-seconds` (env `POLLER_RESCAN_SECONDS`, default 300; 0 = mati). Checkpoint tidak dimundurkan. | Hanya lag 10 detik | Menangkap commit terlambat tanpa trigger/antrean baru; pilihan Akbar 2026-12-26 |
| K2 | `integration_outbox` mendapat kolom `source_changed_at TIMESTAMP(0)` dan indeks `(aggregate_id, source_changed_at)` (migrasi cloud V7, §4.2). Semua jalur yang membuat baris outbox (poller, baca ulang, resync, `enqueueCurrentState`) mengisinya dengan `COALESCE(updated_at, created_at)` dari isi baris yang diantrekan. Baris outbox lama bernilai NULL. | — | Kunci pencegah duplikat untuk K1 |
| K3 | **B2 — resync** memakai `COALESCE(updated_at, created_at) >= ?` untuk opsi `updated-since` (kedua query di `DockShipResyncService`). Baris yang kedua tanggalnya NULL tidak ikut filter ini; resync per id atau per pelabuhan tanpa `updated-since` tetap mengirimnya. | `updated_at >= ?` | Baris yang belum pernah diubah harus ikut |
| K4 | **B3 — baris tanpa tanggal.** (a) `dock_ship.created_at` diberi default jam WIB saat ini lewat migrasi cloud V8 (§4.2), **tanpa** `NOT NULL` supaya INSERT aplikasi lain tidak gagal; DDL terkunci ikut diperbarui (§4.1). (b) Jalur `dock_ship_created`, dalam transaksinya, mencatat baris yang `updated_at` dan `created_at`-nya NULL ke `integration_poll_error` dengan `poller_name='dock_ship_no_date'`, satu kali per baris (§4.4), dengan log WARN. Baris itu tidak masuk outbox otomatis; operator mengirimnya lewat resync per id. | Baris tanpa tanggal diam-diam tidak terkirim | Default menutup INSERT yang tidak menyebut kolom; deteksi menutup INSERT dengan NULL eksplisit |
| K5 | Kontrak event (`shared-contract`), queue, dan sisi `local-consumer` tidak berubah. DB lokal tidak mendapat migrasi baru (consumer selalu mengisi `created_at` dari event). | — | — |
| K6 | Resync berkala sebagai jaring pengaman **tidak** dikerjakan; dicatat di `docs/TINDAK-LANJUT.md` untuk diputuskan tim. | — | Belum diputuskan |
| K7 | Format SQL dicek dengan `tools/sql_format_check.py` (blok PL/SQL `DECLARE ... END;` diizinkan). Eksekutor Gemini, verifikator Claude; eksekutor tidak commit. | gate `format-sql` berbasis grep | V7 memakai blok PL/SQL |

## 3. Di luar lingkup

- Antrean perubahan berbasis trigger, `ORA_ROWSCN`, atau CDC. Resync berkala (K6).
- Mengubah perilaku baris tanpa routing (tetap dilewati dengan log WARN; baca ulang tidak mengambilnya).
- Skenario e2e baru di harness; perilaku baru dibuktikan dengan tes penerimaan. E2E cukup latihan regresi 14/14 dan migrasi DB dev.

## 4. Spesifikasi yang dikunci

### 4.1 DDL `dock_ship` Oracle (`docs/ddl/dock_ship-oracle.sql`, isi persis)

```sql
-- DDL dock_ship untuk Oracle Database 23ai (PLAN-3 K3, PLAN-4 K1, PLAN-6 K4), dikonversi dari DDL DB dev lama (berkas dock_ship-dev.sql).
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
  created_at TIMESTAMP(0) DEFAULT CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0)),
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

### 4.2 Migrasi cloud baru (`cloud-publisher/src/main/resources/db/migration/`, isi persis)

`V7__add_outbox_source_changed_at.sql`
```sql
-- PLAN-6 K2: waktu perubahan sumber per event, yaitu COALESCE(updated_at, created_at) baris saat diantrekan, sebagai kunci pencegah duplikat saat baca ulang.
-- Bisa dijalankan dua kali: kolom hanya ditambahkan bila belum ada di schema aktif.
DECLARE
  n NUMBER;
BEGIN
  SELECT COUNT(*) INTO n FROM all_tab_columns
   WHERE owner = SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')
     AND table_name = 'INTEGRATION_OUTBOX' AND column_name = 'SOURCE_CHANGED_AT';
  IF n = 0 THEN
    EXECUTE IMMEDIATE 'ALTER TABLE integration_outbox ADD (source_changed_at TIMESTAMP(0))';
  END IF;
END;
/
CREATE INDEX IF NOT EXISTS idx_outbox_source_changed ON integration_outbox (aggregate_id, source_changed_at)
/
```

`V8__default_dock_ship_created_at.sql`
```sql
-- PLAN-6 K4: created_at diisi jam WIB saat INSERT yang tidak menyebut kolom itu.
-- Tidak dijadikan NOT NULL supaya INSERT aplikasi lain tidak gagal. Bisa dijalankan dua kali.
ALTER TABLE dock_ship MODIFY (created_at DEFAULT CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0)))
/
```

### 4.3 Konfigurasi

`cloud-publisher/src/main/resources/application.yml`, di bawah `sync.poller`, setelah `batch-size`:
```yaml
    # Jendela baca ulang di belakang checkpoint untuk transaksi yang commit terlambat (PLAN-6 K1). 0 = mati.
    rescan-seconds: ${POLLER_RESCAN_SECONDS:300}
```

### 4.4 Query baru (inti, boleh dirapikan tanpa mengubah arti)

`<NOW>` = `CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0))` (PLAN-3 K7). Untuk jalur `dock_ship_created`, ganti `d.updated_at`
dengan `d.created_at` dan tambahkan `d.updated_at IS NULL`.

Baca ulang jalur `dock_ship` (parameter: `lag + rescan`, checkpoint `last_updated_at` dua kali, checkpoint `last_id`, batch):
```sql
SELECT d.id, d.updated_at AS changed_at, d.branch_id, d.harbor_id
FROM dock_ship d
WHERE d.updated_at > <NOW> - NUMTODSINTERVAL(?, 'SECOND')
  AND (d.updated_at < ? OR (d.updated_at = ? AND d.id <= ?))
  AND d.branch_id IS NOT NULL AND d.harbor_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM integration_outbox o WHERE o.aggregate_id = d.id AND o.source_changed_at = d.updated_at)
  AND NOT EXISTS (SELECT 1 FROM integration_poll_error e WHERE e.dock_ship_id = d.id AND e.source_changed_at = d.updated_at)
ORDER BY d.updated_at, d.id FETCH FIRST ? ROWS ONLY
```
Baris yang ditemukan baca ulang dicatat log INFO `Baca ulang menemukan baris yang commit terlambat: poller={}, id={}, changed_at={}`.

Deteksi baris tanpa tanggal (di transaksi jalur `dock_ship_created`, parameter: batch):
```sql
SELECT d.id FROM dock_ship d
WHERE d.updated_at IS NULL AND d.created_at IS NULL
  AND NOT EXISTS (SELECT 1 FROM integration_poll_error e WHERE e.dock_ship_id = d.id AND e.poller_name = 'dock_ship_no_date')
ORDER BY d.id FETCH FIRST ? ROWS ONLY
```
Tiap id dicatat ke `integration_poll_error` (`poller_name='dock_ship_no_date'`, `source_changed_at` NULL,
`error_message='updated_at dan created_at kosong; baris tidak terbaca poller, kirim lewat resync per id'`, `created_at=<NOW>`) dan log WARN.

### 4.5 Tes penerimaan baru (paket `acceptance`, cloud-publisher, schema sendiri lewat `OracleTestDatabase`)

Properti umum: `sync.scheduling.enabled=false`, `sync.poller.lag-seconds=0`. Waktu "sekarang" di test = jam WIB dari DB (`<NOW>`).

| Kelas | Test | Yang dibuktikan |
|---|---|---|
| `LateCommitRescanAcceptanceTest` (`rescan-seconds=300`) | `barisUpdateYangCommitTerlambatTetapTerkirim` | `pollOnce()` (inisialisasi), tunggu ≥1,1 detik; INSERT baris A (`updated_at`=sekarang), `pollOnce()` → A di outbox. INSERT baris B dengan `updated_at` = sekarang − 30 detik (di belakang checkpoint). `pollOnce()` → B tepat 1 baris outbox dengan `source_changed_at` = `updated_at` B. `pollOnce()` sekali lagi → B dan A tetap masing-masing 1 baris |
| `LateCommitRescanAcceptanceTest` | `barisBaruYangCommitTerlambatTetapTerkirim` | Sama untuk jalur `dock_ship_created`: setelah checkpoint jalur itu maju, INSERT baris C dengan `updated_at` NULL dan `created_at` = sekarang − 30 detik → setelah `pollOnce()` tepat 1 baris outbox dengan `source_changed_at` = `created_at` C; `pollOnce()` lagi tetap 1 |
| `RescanDisabledAcceptanceTest` (`rescan-seconds=0`) | `bacaUlangMatiBarisTerlambatTidakDiambil` | Urutan sama dengan test pertama → B **tidak** masuk outbox (membuktikan properti 0 mematikan baca ulang) |
| `NoDateRowAcceptanceTest` (`rescan-seconds=300`) | `barisTanpaTanggalDicatatSekali` | INSERT baris D dengan `updated_at` dan `created_at` NULL eksplisit; `pollOnce()` dua kali → tepat 1 baris `integration_poll_error` (`poller_name='dock_ship_no_date'`, `dock_ship_id`=D); tidak ada outbox untuk D |
| `ResyncUpdatedSinceAcceptanceTest` | `barisYangBelumPernahDiubahIkutResync` | Pelabuhan sama: X (`updated_at` NULL, `created_at` = sekarang − 1 jam), Y (`updated_at` = sekarang − 1 jam), Z (`updated_at` NULL, `created_at` = sekarang − 3 hari). Resync per pelabuhan dengan `updated-since` = sekarang − 2 jam → outbox memuat X dan Y, tidak memuat Z; `source_changed_at` X = `created_at` X |
| `OutboxSourceChangedMigrationAcceptanceTest` | `v7DanV8BisaDijalankanDuaKali` | DDL + V1–V8 dijalankan dua kali (ScriptUtils, separator `/`) tanpa error; kolom `SOURCE_CHANGED_AT` dan indeks `IDX_OUTBOX_SOURCE_CHANGED` ada; `data_default` `CREATED_AT` tidak kosong; INSERT `dock_ship` tanpa menyebut `created_at` → `created_at` ±5 detik dari jam WIB sekarang; trigger `TRG_DOCK_SHIP_UPDATED_AT` `VALID` |

Jumlah setelah PLAN-6: tes penerimaan 32 + 6 = **38**; seluruh test minimal **117**.

## 5. Pembagian task

| Task | Eksekutor | Gerbang utama |
|---|---|---|
| TASK-8 Fase A: tes + DDL + migrasi (MERAH) | Gemini | 6 tes baru gagal karena fitur belum ada; §4 persis; CP1 |
| TASK-8 Fase B: implementasi (HIJAU) | Gemini | 38 tes penerimaan, suite penuh hijau, tes lama tidak diubah; CP2 |
| TASK-8 Fase C: harness, docs, latihan, migrasi DB dev | Gemini | latihan 14/14; `--verify dev` `BELUM=0`; CP3–CP4 |
| Verifikasi | Claude | tiap CP |

## 6. Risiko

- Baca ulang menambah satu query per jalur per siklus (default tiap 5 detik) atas baris yang berubah dalam ±5 menit terakhir, memakai indeks `idx_dock_ship_updated_at_id`/`idx_dock_ship_cover` dan `idx_outbox_source_changed`. Bebannya kecil untuk volume `dock_ship`.
- Transaksi yang commit lebih lambat dari `lag + rescan` tetap terlewat; nilainya bisa dinaikkan lewat `POLLER_RESCAN_SECONDS`, dan resync tetap menjadi jalan pemulihan.
- Setelah deploy, baris outbox lama punya `source_changed_at` NULL; baris yang berubah dalam 5 menit sebelum deploy bisa terkirim sekali lagi. Consumer idempoten terhadap isi yang sama, jadi aman.
- Tes lama yang dikunci bisa terpengaruh perilaku baru. Bila ada yang gagal karena itu: BERHENTI dan laporkan, jangan ubah tes lama.
