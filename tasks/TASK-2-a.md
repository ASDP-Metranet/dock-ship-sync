# TASK-2-a: Skema test = DDL dev, test cloud-publisher di MariaDB 10.4, zona waktu WIB

Plan induk: PLAN-2 · Jenis: kode (test & build) · Eksekutor: Claude Code

## 0. Keputusan (mengalahkan teks lain di task ini)

- K6: `test-dock-ship-schema.sql` di kedua modul = DDL dev dari PLAN-2 §4 persis (dengan header yang ditentukan).
  Test cloud-publisher memakai `mariadb:10.4` lewat `MySQLContainer` + `asCompatibleSubstituteFor("mysql")`;
  local-consumer tetap `mysql:8.0`. Semua container DB test diberi `.withEnv("TZ", "Asia/Jakarta")`.
  Dependency test-scope `org.testcontainers:mariadb` hanya boleh ditambah bila cara substitusi gagal (catat di Deviasi).
- K5 (bagian build): surefire memakai `-Duser.timezone=Asia/Jakarta` lewat POM induk.
- K10: kode di `src/main/**` dan kontrak event tidak berubah di task ini.
- Istilah yang dipakai: `DDL dev`, `skema test`. Yang TIDAK boleh dipakai: `test-dock-ship-schema.sql` sebagai "perkiraan".

## 1. Kondisi awal (diukur, bukan diasumsikan)

- Branch dasar: `feature/p0-production-readiness` @ commit yang memuat `tasks/PLAN-2.md` dan file task ini.
- Working tree boleh berisi file untracked hasil TASK-1-a (`.e2e/staging/*.sh`, `docs/ddl/`) dan `docs/superpowers/`;
  semuanya di-`ignore` di scope dan tidak boleh disentuh.
- Hasil baseline yang diharapkan (`python3 tools/gate.py tasks/TASK-2-a.md --baseline`):
  - `suite-penuh`: exit 0 · `jumlah-test`: 68
  - `cloud-mariadb`: 0 · `cloud-mysql8`: 4 · `skema-dev`: 0 · `tz-surefire`: 0 · `tz-container`: 0
  - `main-tidak-berubah`: 0 · `ukuran-diff`: 0
- Bila baseline berbeda → BERHENTI, laporkan.

## 2. Tujuan & di luar lingkup

- Tujuan: seluruh test yang ada (68) hijau di atas DDL dev, dengan test cloud-publisher di MariaDB 10.4 dan JVM test
  berzona waktu Asia/Jakarta; plus 2 test baru yang membuktikan nilai kolom bertipe khusus DDL dev tidak berubah
  saat dibaca publisher dan saat ditulis consumer.
- Di luar lingkup: perubahan `src/main/**`, tes penerimaan PLAN-2 (TASK-2-b), docs.

## 3. Alat wajib & larangan substitusi

| Keperluan | Wajib pakai | Bila tidak tersedia |
|---|---|---|
| Build & tes | `mvn -B clean verify` dengan Docker hidup, JDK 17 (AGENTS.md §4) | BLOCKED |
| DB test cloud | Testcontainers `mariadb:10.4` | BLOCKED; jangan kembali ke `mysql:8.0` |
| Skill eksekusi | superpowers:executing-plans, superpowers:systematic-debugging, superpowers:verification-before-completion | Lanjut tanpa skill, sebutkan di laporan; gate tetap berlaku |

## 4. Langkah

1. POM induk: tambahkan konfigurasi `maven-surefire-plugin` di `<build><pluginManagement>` atau `<build><plugins>` dengan
   `<argLine>-Duser.timezone=Asia/Jakarta</argLine>`. Jangan mengubah versi Spring Boot atau Testcontainers.
2. Ganti isi `cloud-publisher/src/test/resources/test-dock-ship-schema.sql` dan `local-consumer/src/test/resources/test-dock-ship-schema.sql`
   dengan DDL dev dari PLAN-2 §4 beserta header komentarnya.
3. cloud-publisher: di setiap kelas test yang mendeklarasikan `MySQLContainer`, ganti image menjadi
   `DockerImageName.parse("mariadb:10.4").asCompatibleSubstituteFor("mysql")` dan tambah `.withEnv("TZ", "Asia/Jakarta")`.
   local-consumer: tetap `mysql:8.0`, tambah `.withEnv("TZ", "Asia/Jakarta")`.
4. Jalankan `mvn -B -pl cloud-publisher -am test -Dtest=CloudPublisherIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false`.
   ⏸ **CHECKPOINT 1**: tunjukkan hasilnya dan semua perubahan data uji yang diperlukan di kelas itu (lihat aturan di bawah).
   Jalankan `python3 tools/gate.py tasks/TASK-2-a.md --only tz-surefire,skema-dev,tz-container`. Tunggu persetujuan.
5. Perbaiki test lain yang gagal karena skema baru, hanya dengan aturan berikut:
   - Boleh: melengkapi `INSERT` data uji supaya memenuhi kolom `NOT NULL` dan tipe DDL dev (mis. menambah `dock_price`, `ship_grt`, `bea_sandar`),
     dan menyesuaikan nilai yang diharapkan **hanya** bila tipe kolomnya berubah (mis. `gs_rekap` sekarang `date`, sehingga jamnya `00:00`;
     `double` mengubah skala `BigDecimal`, gunakan `isEqualByComparingTo`). Setiap penyesuaian dicatat di Deviasi: file, test, sebab tipe.
   - Tidak boleh: menghapus test/assertion, melonggarkan assertion menjadi `isNotNull`, `@Disabled`, atau mengubah `src/main/**`.
   - Bila sebuah test gagal karena perilaku aplikasi yang memang salah di DDL dev (bukan karena data uji), BERHENTI dan laporkan buktinya.
6. Tambah 2 test baru (nama persis):
   - `cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/DevSchemaPayloadIntegrationTest.java`, satu test
     `payloadKeepsDevColumnValues`: `INSERT` satu baris dengan SQL literal (`branch_id=1`, `harbor_id=123`, `route_id=1001`,
     `dock_price=1250000.5`, `gs_rekap='2026-12-17'`, `dock_time='2026-12-17 08:00:00'`, `created_at='2026-12-17 07:00:00'`,
     `updated_at='2026-12-17 10:29:58'`, kolom `NOT NULL` lain diisi), panggil `enqueueCurrentState`, baca `payload` dari outbox,
     lalu assert: `branch_id`=1, `harbor_id`=123, `route_id`=1001, `dock_price` sebanding 1250000.5, `gs_rekap`=2026-12-17T00:00,
     `dock_time`=2026-12-17T08:00, `created_at`=2026-12-17T07:00, `source_updated_at`=2026-12-17T10:29:58, `destination_queue`=`FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.123`.
   - `local-consumer/src/test/java/com/asdp/ferizy/dockshipsync/local/DevSchemaApplyIntegrationTest.java`, satu test
     `appliedRowKeepsDevColumnValues`: kirim event dengan nilai yang sama ke queue pelabuhan uji consumer, tunggu inbox `SUCCESS`,
     lalu `SELECT DATE_FORMAT(created_at,'%Y-%m-%d %H:%i:%s'), DATE_FORMAT(dock_time,...), gs_rekap, dock_price` dan assert sama persis dengan nilai sumber.
7. `mvn -B clean verify` → semua hijau. Jalankan gate penuh. Tulis laporan sesuai AGENTS.md §2.

## 5. Contoh

- ✅ Benar: test lama gagal karena `dock_price` NOT NULL → `INSERT` data uji ditambah `dock_price=1250000.00`; assertion tetap.
- ✅ Benar: `assertThat(gsRekap).isEqualTo(LocalDateTime.of(2026,12,8,10,0))` menjadi `...of(2026,12,8,0,0)` karena kolom kini `date`; dicatat di Deviasi.
- ❌ Salah: `assertThat(event.data().createdAt()).isEqualTo(...)` diganti `isNotNull()` karena jamnya bergeser 7 jam.
  Jam bergeser = masalah zona waktu, laporkan.
- ❌ Salah: `DockShipRowMapper` diubah supaya test lulus (`src/main` di luar lingkup).

## 6. Scope
```scope
base: feature/p0-production-readiness
allow:
  - pom.xml
  - cloud-publisher/pom.xml
  - local-consumer/pom.xml
  - cloud-publisher/src/test/**
  - local-consumer/src/test/**
protect:
  - shared-contract/**
  - cloud-publisher/src/main/**
  - local-consumer/src/main/**
ignore:
  - .e2e/staging/*
  - docs/ddl/*
  - docs/superpowers/*
```

## 7. Gerbang
```gates
- name: suite-penuh
  run: mvn -B -q clean verify
  pass: exit=0
  timeout: 2400
- name: jumlah-test
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*.xml' tests
  pass: min=70
- name: gagal-test
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*.xml' failures
  pass: eq=0
- name: cloud-mariadb
  run: grep -rl 'mariadb:10.4' cloud-publisher/src/test/java | wc -l
  pass: min=5
- name: cloud-mysql8
  run: grep -rl 'mysql:8.0' cloud-publisher/src/test/java | wc -l
  pass: eq=0
- name: skema-dev
  run: cat cloud-publisher/src/test/resources/test-dock-ship-schema.sql local-consumer/src/test/resources/test-dock-ship-schema.sql | grep -c 'unsigned zerofill'
  pass: eq=6
- name: tz-surefire
  run: grep -c 'user.timezone=Asia/Jakarta' pom.xml
  pass: min=1
- name: tz-container
  run: grep -rh 'withEnv("TZ", "Asia/Jakarta")' cloud-publisher/src/test/java local-consumer/src/test/java | wc -l
  pass: min=7
- name: main-tidak-berubah
  run: git diff --name-only feature/p0-production-readiness -- '*/src/main/*' | wc -l
  pass: eq=0
- name: ukuran-diff
  run: git diff --shortstat feature/p0-production-readiness | awk '{n=$4+$6} END {print n+0}'
  pass: max=500
```

## 8. Definisi selesai
- [ ] `python3 tools/gate.py tasks/TASK-2-a.md` → LULUS
- [ ] CHECKPOINT 1 disetujui
- [ ] Laporan sesuai AGENTS.md §2; setiap penyesuaian nilai yang diharapkan tercatat di Deviasi beserta sebab tipe kolomnya
