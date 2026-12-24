# TASK-<nomor>: <judul singkat, satu hasil>

Plan induk: PLAN-<nomor> · Jenis: <kode | API | UI | desain | dokumen | data> · Eksekutor: <Claude Code | Gemini>

## 0. Keputusan (mengalahkan teks lain di task ini)
<!-- Salin dari plan HANYA keputusan yang relevan. Sebut juga keputusan lama yang dibatalkan. -->
- K1: <...> (menggantikan: <...>)
- Istilah/nama yang dipakai: `<...>` · yang TIDAK boleh dipakai: `<...>`

## 1. Kondisi awal (diukur, bukan diasumsikan)
- Branch dasar: `<base>` @ `<commit sha>` — commit ini SUDAH memuat file task ini dan spesifikasi terkunci.
- Hasil baseline yang diharapkan (dari `gate.py --baseline`):
  - `<gate>`: <nilai/status>, mis. "acceptance: 0 passed, 6 failed (fitur belum ada)"
- Kondisi khusus: <mis. "endpoint /v1/orders sudah dipakai mobile app versi 3.2, jangan ubah responsnya">
- Bila baseline berbeda dari daftar di atas → BERHENTI, laporkan.

## 2. Tujuan & di luar lingkup
- Tujuan: <hasil yang bisa diamati>
- Di luar lingkup: <...>

## 3. Alat wajib & larangan substitusi
| Keperluan | Wajib pakai | Bila tidak tersedia |
|---|---|---|
| <mis. tes UI> | `npx playwright test` | BLOCKED, jangan ganti dengan cek manual lewat browser |
| Skill eksekusi | <mis. superpowers:test-driven-development, superpowers:verification-before-completion> | Lanjut tanpa skill, sebutkan di laporan; gate tetap berlaku |
| Gaya bahasa (dokumen untuk manusia) | skill `humanizer` sebagai langkah terakhir | BLOCKED: jangan menulis ulang gaya tanpa skill ini |
| Navigasi kode | `graphify query` / `graphify-out/GRAPH_REPORT.md` | Lanjut dengan membaca kode; catat di "Asumsi" |

## 4. Langkah
1. <langkah kecil, satu hasil yang bisa dicek>
2. <...>
   ⏸ **CHECKPOINT 1**: tunjukkan <hasil langkah 1–2, mis. satu endpoint/satu layar/satu bagian>
   dan jalankan `python3 tools/gate.py tasks/TASK-<nomor>.md --only <nama-gate>`. Tunggu persetujuan.
3. <terapkan pola yang sudah disetujui ke sisanya>
4. Jalankan gate penuh. Tulis laporan sesuai AGENTS.md §2.

## 5. Contoh (wajib untuk perubahan yang bersifat kualitatif)
- ✅ Benar: <contoh kecil input → output yang diharapkan>
- ❌ Salah, jangan begini: <contoh perubahan permukaan yang tampak benar tapi tidak memenuhi tujuan>

## 6. Scope
```scope
base: <branch atau sha>
allow:
  - <path yang boleh diubah, glob, mis. src/order/**>
protect:
  - <path terkunci, mis. tests/acceptance/order/**>
# waive: label pelemahan yang SENGAJA diizinkan, beri alasan di komentar
# waive:
#   - lint-suppress   # alasan: ...
# ignore: hasil samping build tambahan yang tidak dihitung
```

## 7. Gerbang
<!-- Setiap target "harus naik/lulus" didampingi minimal satu pagar "tidak boleh memburuk". -->
<!-- Syarat: exit=N | contains=teks | absent=teks | max=N | min=N | eq=N | max=baseline | max=baseline+10% -->
<!-- Untuk max/min/eq, yang dinilai adalah ANGKA TERAKHIR di stdout perintah. -->
```gates
- name: <nama-gate>
  run: <perintah>
  pass: exit=0
- name: <pagar>
  run: <perintah yang mencetak satu angka>
  pass: max=baseline
```

## 8. Definisi selesai
- [ ] `python3 tools/gate.py tasks/TASK-<nomor>.md` → LULUS
- [ ] Semua checkpoint disetujui
- [ ] Laporan sesuai AGENTS.md §2, bagian "TIDAK dikerjakan" dan "Deviasi" terisi
