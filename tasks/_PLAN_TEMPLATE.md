# PLAN-<nomor>: <judul fitur/perubahan>

> Implementation plan = gambaran besar + pembagian task. Plan TIDAK dieksekusi langsung;
> yang dieksekusi adalah file `TASK-*.md` yang diturunkan dari plan ini.

## 1. Tujuan
<Satu paragraf: masalah apa yang diselesaikan, untuk siapa, dan seperti apa hasil akhirnya.>

## 2. Keputusan
<!-- Semua keputusan yang sudah diambil, termasuk yang membatalkan keputusan lama. -->
| # | Keputusan | Menggantikan | Alasan singkat |
|---|---|---|---|
| K1 | | | |

## 3. Di luar lingkup
- <hal yang sengaja TIDAK dikerjakan di plan ini>

## 4. Kontrak & spesifikasi yang dikunci
<!-- Hal yang menjadi "kebenaran" bagi semua task: skema DB, OpenAPI, desain yang disetujui, tes penerimaan. -->
- OpenAPI: `docs/api/<file>.yaml` (versi/commit: …)
- Desain yang disetujui: <link Figma / folder screenshot acuan> (tanggal disetujui: …)
- Tes penerimaan: `tests/acceptance/<fitur>/` — ditulis di TASK-<n>-a, lalu dikunci.

## 5. Pembagian task

| Task | Jenis | Eksekutor | Bergantung pada | Gerbang utama |
|---|---|---|---|---|
| TASK-<n>-a | Tes penerimaan (spesifikasi) | Claude Code | — | tes ada & MERAH karena fitur belum ada |
| TASK-<n>-b | Implementasi backend | Gemini / Claude Code | a | tes penerimaan HIJAU, lint, scope |
| TASK-<n>-c | UI | Gemini | b | e2e + visual + a11y |
| TASK-<n>-v | Verifikasi silang | eksekutor lain, sesi baru | b, c | gate ulang + review diff |

Aturan pembagian: lihat bagian "Siapa mengerjakan apa" di README kit.

## 6. Risiko & titik rawan
- <mis. migrasi data tidak bisa di-rollback; logika uang/otorisasi; file dengan suntingan pihak lain>
