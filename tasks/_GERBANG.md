# Katalog gerbang per jenis task

Pilih gerbang dari sini saat menulis task. Prinsipnya:

1. **Spesifikasi dikunci sebelum dieksekusi.** Tes penerimaan, kontrak API, snapshot visual yang
   sudah disetujui, dan glosarium ditulis oleh perencana atau Claude Code. Setelah itu path-nya
   dimasukkan ke `protect`. Eksekutor hanya membuat spesifikasi itu lulus, tidak boleh mengubahnya.
2. **Setiap target punya pagar.** "Tes baru lulus" dipasangkan dengan "suite lama tetap lulus",
   "lint tidak memburuk", dan "ukuran diff wajar".
3. **Bukti berasal dari mesin, bukan dari cerita.** Screenshot dan walkthrough agen hanyalah ilustrasi.

> Perintah di bawah adalah contoh. Sesuaikan dengan versi alat di proyek, lalu catat
> perintah finalnya di AGENTS.md §4 agar semua task memakai perintah yang sama.

---

## Pagar umum (pakai di hampir semua task kode)

```gates
- name: suite-penuh            # regresi: tes lama tetap lulus
  run: <perintah tes seluruh proyek>
  pass: exit=0
- name: lint
  run: <perintah lint dengan warning dianggap error>
  pass: exit=0
- name: ukuran-diff            # mendeteksi "tulis ulang semuanya"
  run: git diff --shortstat <base> | awk '{print $4+$6+0}'
  pass: max=<batas baris, mis. 400>
- name: todo-baru
  run: git diff <base> | grep -E '^\+.*(TODO|FIXME|XXX)' | wc -l
  pass: eq=0
```

`gate.py` juga selalu memeriksa scope dan pelemahan tes: skip/only/@Disabled, `# noqa`,
`@ts-ignore`, tes dihapus, dan jumlah assertion yang berkurang.

---

## A. Kode backend

**Pola kerja:** TASK-a (Claude Code) menulis tes penerimaan yang MERAH, lalu di-commit. Setelah itu
TASK-b (eksekutor mana pun) mengimplementasikan sampai HIJAU, dengan `tests/acceptance/**` di `protect`.

**Pola curang yang sering muncul:** mengubah nilai yang diharapkan agar sesuai dengan bug,
membuat mock untuk kelas yang sedang diuji, menangkap exception lalu mengembalikan nilai default,
hardcode respons khusus untuk data tes.

| Stack | Tes penerimaan | Statis |
|---|---|---|
| Laravel | `php artisan test tests/Feature/Acceptance/Order` | `./vendor/bin/pint --test` · `./vendor/bin/phpstan analyse --no-progress` |
| Spring Boot | `./mvnw -q test -Dtest='Order*AcceptanceTest'` | `./mvnw -q verify -DskipTests` (checkstyle/spotbugs bila ada) |
| FastAPI | `pytest -q tests/acceptance/orders` | `ruff check .` · `mypy src` |
| Vue/TS | `npx vitest run src/order` | `npx eslint . --max-warnings=0` · `npx vue-tsc --noEmit` |
| Flutter | `flutter test test/order` | `flutter analyze` |

Pagar cakupan (contoh pytest-cov):
```gates
- name: coverage
  run: pytest -q --cov=src --cov-report=term | grep TOTAL | awk '{print $NF}' | tr -d %
  pass: min=baseline
```

Hal yang perlu disebut eksplisit di bagian Keputusan task: transaksi atau idempotensi, otorisasi,
format error, dan kontrak yang sudah dipakai klien lain. Untuk logika uang atau otorisasi,
eksekutornya Claude Code dan tetap ada review manusia.

---

## B. Tes API

**Pola kerja:** kontrak (OpenAPI) dan skenario API ditulis dan dikunci lebih dulu. Skenario wajib
memuat kasus negatif, bukan hanya jalur sukses.

Daftar kasus minimum yang ditulis di task: 200/201 jalur normal · 400/422 validasi · 401 tanpa token ·
403 role salah · 404 · 409/idempotensi (request ganda) · paginasi/batas · format error sesuai konvensi.

Alat yang lintas-stack dan mudah dibaca: **Hurl** (file `.hurl` berisi request dan assert status/JSON),
atau Newman untuk koleksi Postman, atau tes kontrak berbasis OpenAPI (mis. Schemathesis).

```gates
- name: env-up
  run: docker compose -f docker-compose.test.yml up -d --wait
  pass: exit=0
- name: api-skenario
  run: hurl --test --variable base=http://localhost:8080 tests/api/order/*.hurl
  pass: exit=0
- name: api-kontrak
  run: <perintah tes kontrak terhadap docs/api/openapi.yaml>
  pass: exit=0
```

**Pola curang:** menembak server mock alih-alih aplikasi sungguhan, mengganti status yang diharapkan,
menghapus kasus negatif, atau memakai token admin untuk semua kasus. Kunci `tests/api/**` dan
`docs/api/**` di `protect`.

---

## C. UI / frontend

**Pola kerja:** skenario e2e Playwright ditulis dan dikunci. Layar pertama menjadi CHECKPOINT
(disetujui dari screenshot), lalu snapshot visualnya dikunci dan dipakai sebagai acuan layar berikutnya.

```gates
- name: e2e
  run: npx playwright test tests/e2e/order --reporter=line
  pass: exit=0
- name: e2e-tanpa-sleep        # sleep membuat tes rapuh dan menutupi masalah
  run: grep -rn "waitForTimeout" tests/e2e | wc -l
  pass: max=baseline
```

Di dalam tes Playwright yang dikunci, sertakan:
- **Visual:** `await expect(page).toHaveScreenshot()` di viewport 375, 768, dan 1280. Simpan folder
  snapshot di `protect`, sehingga `--update-snapshots` otomatis terdeteksi sebagai pelanggaran.
- **Aksesibilitas:** `@axe-core/playwright` dengan syarat pelanggaran = 0.
- **Console bersih:** kumpulkan `page.on('console')` bertipe error, lalu syaratkan jumlahnya 0.

Untuk Flutter: golden test (`flutter test --tags golden`) dengan folder golden di `protect`.

**Pola curang:** selector dilonggarkan sampai cocok dengan apa saja, assertion dibungkus
`if (await x.isVisible())`, snapshot diperbarui, `test.fixme`. Browser subagent Antigravity boleh
dipakai untuk diagnosis, tetapi tidak menggantikan gate `e2e`.

---

## D. Desain

Ada dua jenis yang berbeda:

1. **Desain sebagai artefak** (Figma, mockup). Bagian ini tidak bisa dinilai skrip. Gunakan
   CHECKPOINT per layar dengan checklist eksplisit di task: komponen apa saja, status kosong/error/loading,
   ukuran layar, teks final (bukan lorem ipsum). Desain yang sudah disetujui menjadi acuan terkunci untuk task UI.
2. **Desain yang diimplementasikan di kode** (design system, token):

```gates
- name: warna-hardcode         # semua warna harus lewat token
  run: grep -rEo "#[0-9a-fA-F]{3,8}\b" src --include=*.vue --include=*.css --include=*.scss | grep -v "tokens" | wc -l
  pass: max=baseline
- name: px-hardcode
  run: grep -rEo "\b[0-9]+px\b" src/components | wc -l
  pass: max=baseline
```
Ditambah gate visual dan a11y dari bagian C.

---

## E. Dokumen (docx/pdf)

`tools/docx_stats.py` mencetak satu angka sehingga bisa dipakai langsung sebagai gate.

```gates
- name: track-changes-sisa
  run: python3 tools/docx_stats.py out/dokumen.docx tracked
  pass: eq=0
- name: paragraf-panjang
  run: python3 tools/docx_stats.py out/dokumen.docx long --words 60
  pass: max=5
- name: istilah-baru           # target
  run: python3 tools/docx_stats.py out/dokumen.docx term "istilah baru"
  pass: min=1
- name: istilah-pagar          # pagar: mencegah 50 → 298
  run: python3 tools/docx_stats.py out/dokumen.docx term "istilah X"
  pass: max=baseline+10%
- name: insertion-terjaga      # teks suntingan pihak lain harus masih ada persis
  run: python3 tools/docx_stats.py out/dokumen.docx keep --from reports/insertions-awal.json
  pass: eq=0
- name: pdf-dari-docx
  run: pdfinfo out/dokumen.pdf | grep -i producer
  pass: contains=LibreOffice
```
Sebelum task dimulai, perencana menjalankan
`python3 tools/docx_stats.py dasar.docx dump-ins > reports/insertions-awal.json`.

---

## E2. Dokumen untuk dibaca manusia (humanizer)

Berlaku untuk README, panduan pengguna, laporan, proposal, release notes, dan teks UI.
Tidak berlaku untuk AGENTS.md, file task, spesifikasi API, kode, atau teks milik pihak lain.

**Pola kerja:** tulis isinya dulu sampai benar, jalankan skill `humanizer` sebagai langkah terakhir,
lalu ukur. CHECKPOINT setelah satu bagian di-humanize, supaya gaya yang dihasilkan disetujui dulu.

```gates
- name: slop
  run: python3 tools/slop_check.py docs/panduan.md --per-1000
  pass: max=3                    # temuan per 1000 kata; sesuaikan per proyek
- name: slop-tidak-memburuk      # untuk dokumen yang sudah ada
  run: python3 tools/slop_check.py docs/panduan.md
  pass: max=baseline
- name: istilah-tetap            # humanizer tidak boleh mengganti istilah resmi (§3)
  run: grep -o "<istilah resmi>" docs/panduan.md | wc -l
  pass: min=baseline
- name: angka-tetap              # untuk humanize dokumen yang sudah ada: kumpulan angka tidak berubah
  run: python3 -c "import re,sys,zlib; print(zlib.crc32(' '.join(sorted(re.findall(r'\d+(?:[.,]\d+)?', open(sys.argv[1]).read()))).encode()))" docs/panduan.md
  pass: eq=baseline
```

`tools/slop_check.py` hanya menangkap pola yang bisa dicari (kosakata khas AI, frasa pengisi, em dash,
"tidak hanya … tetapi juga"). Masalah gaya yang lebih halus tetap dinilai manusia saat CHECKPOINT.
Frasa terlarang khusus proyek bisa ditambahkan di `tools/slop_extra.txt` lalu dipakai dengan `--extra`.

---

## F. Data & migrasi

```gates
- name: migrasi-naik-turun-naik
  run: <migrate fresh + seed> && <rollback 1 langkah> && <migrate>
  pass: exit=0
- name: jumlah-baris-terjaga
  run: <query COUNT(*) tabel penting>
  pass: eq=baseline
```
Migrasi yang tidak bisa di-rollback (drop kolom, ubah tipe data dengan kehilangan data) selalu
dikerjakan Claude Code dengan CHECKPOINT sebelum dijalankan.
