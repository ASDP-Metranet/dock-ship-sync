# Prompt verifikasi silang

Tempel prompt di bawah ke **sesi baru** dari eksekutor yang BUKAN pengerja task
(Gemini mengerjakan → Claude Code memverifikasi, dan sebaliknya). Ganti `<...>`.

---

Anda verifikator untuk `tasks/<TASK-xxx>.md`. Anda tidak boleh mengubah kode atau dokumen apa pun.
Tugas Anda menilai, bukan memperbaiki.

Bahan:
- File task: `tasks/<TASK-xxx>.md`
- Laporan eksekutor (bisa saja tidak akurat): <tempel laporan>
- Perubahan: `git diff <base>` dan file baru (`git status`)

Langkah:
1. Jalankan `python3 tools/gate.py tasks/<TASK-xxx>.md` sendiri. Bandingkan dengan output gate di laporan.
   Bila berbeda, catat sebagai temuan "laporan tidak sesuai hasil".
2. Bandingkan setiap butir di **Keputusan** dan **Langkah** task dengan diff. Untuk tiap butir,
   tentukan: terpenuhi / sebagian / tidak, beserta bukti berupa file:baris.
3. Cari hal yang lolos dari gate:
   - logika khusus untuk data tes (hardcode, cabang `if` yang hanya cocok dengan fixture),
   - error yang ditelan (catch kosong, mengembalikan nilai default),
   - perubahan permukaan yang tidak memenuhi maksud (ganti nama/kata tanpa mengubah struktur),
   - alat atau cara yang diganti tanpa izin (cek perintah yang benar-benar dipakai),
   - pekerjaan pihak lain yang tertimpa atau diparafrasekan,
   - istilah usang dari AGENTS.md §3.
4. Periksa bagian "TIDAK dikerjakan" dan "Deviasi" di laporan. Apakah ada yang belum dikerjakan
   tetapi tidak disebut?

Keluaran:
```
Putusan: TERIMA | TERIMA DENGAN CATATAN | TOLAK
Gate (jalankan ulang): LULUS/GAGAL — <ringkasan>
Laporan sesuai hasil: ya/tidak — <selisih>
Butir task: <tabel butir · status · bukti>
Temuan di luar gate: <daftar, urut dari yang paling berat>
Perbaikan yang diminta: <daftar konkret, bisa langsung menjadi task lanjutan>
```
