# Tindak lanjut terbuka

Per 23 Desember 2026, setelah pindah ke Oracle (PLAN-3/TASK-5) dan pelebaran `branch_id`/`harbor_id` (PLAN-4/TASK-6).
Kode dan e2e di Oracle dev + TIBCO EMS staging sudah lulus. Yang tersisa di bawah ini perlu keputusan atau tindakan pihak lain
sebelum rollout ke produksi.

```mermaid
flowchart LR
  A[DDL produksi\ntim migrasi] --> B[Persetujuan DBA\nV4, V5, V6]
  B --> D[Rollout produksi]
  C[Konfigurasi EMS\nadmin TIBCO] --> D
```

| # | Tindak lanjut | Pihak | Kenapa penting |
|---|---|---|---|
| 1 | Cocokkan `docs/ddl/dock_ship-oracle.sql` dengan DDL `dock_ship` produksi dari tim migrasi Ferizy. | Tim migrasi data, tim kita | DDL kita rancangan sendiri karena Oracle dev belum punya tabelnya. Bila produksi memakai tipe lain (mis. `DATE` alih-alih `TIMESTAMP`, presisi angka berbeda), poller dan mapper perlu dicek ulang. |
| 2 | Minta persetujuan DBA untuk indeks V4 (`idx_dock_ship_updated_at_id`), trigger V5 (`trg_dock_ship_updated_at`), dan `ALTER` V6 di Oracle produksi. Trigger juga perlu disetujui pemilik aplikasi tiket. | DBA ASDP, pemilik aplikasi tiket | Tanpa trigger, perubahan `dock_ship` yang tidak mengisi `updated_at` tidak ikut tersinkron. Indeks V4 menjaga query poller tetap ringan. |
| 3 | Tanyakan `maxRedelivery` dan dead-letter queue untuk tiap queue pelabuhan. | Admin TIBCO EMS | Probe DB lokal mati di e2e hanya membuktikan gangguan sekitar 30 detik aman. Gangguan lebih lama bisa menghabiskan jatah redelivery, dan event bisa hilang bila tidak ada DLQ. |
| 4 | Siapkan queue `FERIZY.DOCK_SHIP.BRANCH.%03d.HARBOR.%03d` dan queue error-nya untuk semua pasangan cabang–pelabuhan produksi, termasuk kode 4 digit (mis. `BRANCH.1011`). | Admin TIBCO EMS | Saat ini baru queue pelabuhan uji `001/123` yang dibuat di staging. |
| 5 | Perbaiki pengecekan memori di `.e2e/staging/rehearsal.sh`: cek memori Docker yang tersisa, bukan total. | Tim kita | Latihan sempat gagal karena Artemis kena OOM saat container proyek lain ikut berjalan, padahal pengecekan total (≥ 6 GiB) lolos. |
| 6 | Konfirmasi verifikasi silang oleh Gemini untuk TASK-1-a dan TASK-2-a s.d. 2-e. | Akbar | Task itu dikerjakan Claude Code; hasil verifikasi silangnya belum tercatat. |
| 7 | Putuskan perlu tidaknya resync berkala sebagai jaring pengaman di luar baca ulang `POLLER_RESCAN_SECONDS`. | Tim kita | Baca ulang hanya menangkap transaksi yang commit dalam jendela `lag + rescan`; transaksi lebih lama atau gangguan panjang tetap butuh resync, belum diputuskan apakah perlu dijadwalkan rutin. |

Catatan lingkungan:
- Oracle dev ASDP melaporkan versi `23.26.3.0.0`, sedangkan test otomatis memakai Oracle Free 23ai (`gvenzl/oracle-free:23-slim-faststart`). Semua test dan e2e lulus di keduanya.
- Kedua aplikasi memakai `spring.jdbc.getParameterType.ignore=true` (lihat `docs/DEPLOYMENT.md`) untuk menghindari bug metadata parameter di `ojdbc11` 23.3.
