@AGENTS.md

## Khusus Claude Code

- Aturan proyek ada di AGENTS.md (di-import di atas). Jangan menulis aturan proyek di file ini;
  tambahkan di AGENTS.md supaya eksekutor lain ikut membacanya.
- Saat berperan sebagai **perencana**: tulis task memakai `tasks/_TEMPLATE.md`, pilih gerbang dari
  `tasks/_GERBANG.md`, dan untuk task kode tulis tes penerimaan (merah) lebih dulu lalu cantumkan di `protect`.
- Saat berperan sebagai **verifikator**: ikuti `tasks/_VERIFIKASI.md` di sesi baru. Jangan mempercayai
  output gate yang ditempel di laporan; jalankan ulang.
