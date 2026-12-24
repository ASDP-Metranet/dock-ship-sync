# TASK-2-d: Koneksi JMS di-cache, batas retry outbox, penjaga zona waktu

Plan induk: PLAN-2 · Jenis: kode + docs · Eksekutor: Claude Code

## 0. Keputusan (mengalahkan teks lain di task ini)

- K3: `JmsTemplate` cloud-publisher dan `JmsTemplate` error queue local-consumer memakai `CachingConnectionFactory`
  (dari `spring-jms`) yang membungkus ConnectionFactory JNDI / adapter kredensial. `jmsListenerContainerFactory` consumer
  tetap memakai ConnectionFactory tanpa cache. Tidak ada dependency baru.
- K4: `sync.max-retries` (`PUBLISHER_MAX_RETRIES`, default 20). Kiriman gagal dan `retry_count` baru `>= max` → `status='FAILED'`,
  `last_error` terisi, log ERROR memuat `event_id`. `publishBatch` dan `requeueStuck` tidak pernah menyentuh `FAILED`.
- K5: kedua aplikasi gagal start bila `TimeZone.getDefault().getID()` ≠ `sync.expected-time-zone` (`SYNC_EXPECTED_TIME_ZONE`,
  default `Asia/Jakarta`); pesan memuat `zona waktu`, nilai yang diharapkan, dan nilai JVM, serta saran `-Duser.timezone=Asia/Jakarta`.
  Semua perintah menjalankan aplikasi di docs dan skrip memakai `-Duser.timezone=Asia/Jakarta`.
- K10: kontrak event tidak berubah.
- Istilah yang dipakai: `FAILED`, `penjaga zona waktu`. Yang TIDAK boleh dipakai: `DEAD`, `ERROR` sebagai status outbox.

## 1. Kondisi awal (diukur, bukan diasumsikan)

- Branch dasar: `feature/p0-production-readiness` @ commit Akbar yang memuat hasil TASK-2-c (sudah diverifikasi silang).
- Hasil baseline yang diharapkan (`python3 tools/gate.py tasks/TASK-2-d.md --baseline`):
  - `suite-penuh`: exit ≠ 0 (5 tes penerimaan masih merah)
  - `penerimaan-jumlah`: 18 · `penerimaan-error`: 0 · `penerimaan-merah`: 5
  - `docs-perintah-java`: 6 · `docs-tz-lengkap`: 6 · `docs-env`: 0 · `skrip-tz`: 0 · `penerimaan-terkunci`: 0
- Bila baseline berbeda → BERHENTI, laporkan.

## 2. Tujuan & di luar lingkup

- Tujuan: 18 tes penerimaan hijau; `mvn clean verify` hijau seluruhnya; docs, `.env.example`, dan skrip `.e2e/` Artemis
  konsisten dengan K4 dan K5.
- Di luar lingkup: harness `.e2e/staging/` (TASK-2-e), konfigurasi EMS, perubahan tes penerimaan.

## 3. Alat wajib & larangan substitusi

| Keperluan | Wajib pakai | Bila tidak tersedia |
|---|---|---|
| Build & tes | `mvn` + Docker, JDK 17 | BLOCKED |
| Skill eksekusi | superpowers:test-driven-development, superpowers:verification-before-completion | Lanjut tanpa skill, sebutkan di laporan; gate tetap berlaku |
| Gaya bahasa docs | skill `humanizer` untuk paragraf docs yang baru ditulis | BLOCKED untuk langkah docs |

## 4. Langkah

1. K3 di `cloud-publisher/.../config/JmsConfig.java` dan `local-consumer/.../JmsConfig.java`. Pastikan test lama
   (`JmsConfigTest`, `JmsCredentialsIntegrationTest`) tetap hijau.
2. K4 di `OutboxPublisher` + `sync.max-retries` di `cloud-publisher/src/main/resources/application.yml`.
   ⏸ **CHECKPOINT 1**: jalankan `mvn -B -pl cloud-publisher -am test -Dtest='PublisherConnectionAcceptanceTest,OutboxRetryLimitAcceptanceTest,CloudPublisherIntegrationTest' -Dsurefire.failIfNoSpecifiedTests=false`,
   tunjukkan hasil dan diff `OutboxPublisher`. Tunggu persetujuan.
3. K5 di kedua aplikasi (cara bebas: bean, listener, atau initializer), properti `sync.expected-time-zone` di kedua `application.yml`.
4. Skrip harness Artemis: `.e2e/run-app.sh` menjalankan `spring-boot:run` dengan `-Dspring-boot.run.jvmArguments=-Duser.timezone=Asia/Jakarta`;
   `.e2e/up.sh` menyalakan container MySQL dengan `-e TZ=Asia/Jakarta`.
5. Docs: setiap perintah `java ... PropertiesLauncher` dan `java -jar` di `README.md`, `docs/SETUP.md`, `docs/DEPLOYMENT.md`,
   `docs/TESTING.md`, `docs/MANUAL-TEST.md` diberi `-Duser.timezone=Asia/Jakarta`. Tabel env var `docs/SETUP.md` §4 dan `.env.example`
   memuat `PUBLISHER_MAX_RETRIES` dan `SYNC_EXPECTED_TIME_ZONE`. `docs/DEPLOYMENT.md` bagian Operasional: pantau
   `SELECT event_id,destination_queue,retry_count,last_error FROM integration_outbox WHERE status='FAILED'`, dan cara mengirim ulang
   (`UPDATE ... SET status='RETRY', retry_count=0, next_attempt_at=NOW() WHERE event_id=?`). Catat bahwa DB dev ASDP adalah
   MariaDB 10.4 dan test cloud-publisher berjalan di MariaDB 10.4. Ubah juga jumlah test di docs ke angka hasil `mvn clean verify`
   (dari laporan surefire, bukan perkiraan). Jalankan humanizer pada paragraf baru saja.
6. Jalankan gate penuh. Tulis laporan sesuai AGENTS.md §2.

## 5. Contoh

- ✅ Benar: `max-retries=2`, baris `RETRY` dengan `retry_count=1` gagal lagi → `FAILED`, `retry_count=2`, log
  `ERROR ... event_id=<id> mencapai batas retry (2), status FAILED`.
- ❌ Salah: batas retry diterapkan dengan menyaring `WHERE retry_count < ?` di query `publishBatch` sehingga baris tetap `RETRY`
  selamanya (tidak terlihat sebagai gagal).
- ❌ Salah: listener consumer ikut dibungkus `CachingConnectionFactory` (redelivery dan transaksi session bisa berubah perilaku).
- ❌ Salah: penjaga zona waktu memanggil `TimeZone.setDefault(...)` diam-diam alih-alih menolak start.

## 6. Scope
```scope
base: feature/p0-production-readiness
allow:
  - cloud-publisher/src/main/**
  - local-consumer/src/main/**
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/*.java
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/config/*.java
  - local-consumer/src/test/java/com/asdp/ferizy/dockshipsync/local/*.java
  - README.md
  - docs/SETUP.md
  - docs/DEPLOYMENT.md
  - docs/TESTING.md
  - docs/MANUAL-TEST.md
  - .env.example
  - .e2e/run-app.sh
  - .e2e/up.sh
protect:
  - shared-contract/**
  - '*/acceptance/*'
  - '*/db/migration/*'
  - '*/src/test/resources/*'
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
- name: penerimaan-jumlah
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*AcceptanceTest.xml' tests
  pass: eq=18
- name: penerimaan-error
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*AcceptanceTest.xml' errors
  pass: eq=0
- name: penerimaan-merah
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*AcceptanceTest.xml' failures
  pass: eq=0
- name: semua-test-gagal
  run: python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*.xml' failures
  pass: eq=0
- name: docs-perintah-java
  run: grep -hE '^[[:space:]]*java ' README.md docs/*.md | wc -l
  pass: min=6
- name: docs-tz-lengkap
  run: grep -hE '^[[:space:]]*java ' README.md docs/*.md | grep -vc 'Duser.timezone=Asia/Jakarta'
  pass: eq=0
- name: docs-env
  run: cat docs/SETUP.md .env.example | grep -cE 'PUBLISHER_MAX_RETRIES|SYNC_EXPECTED_TIME_ZONE'
  pass: min=4
- name: skrip-tz
  run: cat .e2e/run-app.sh .e2e/up.sh | grep -c 'Asia/Jakarta'
  pass: min=2
- name: penerimaan-terkunci
  run: git diff --name-only feature/p0-production-readiness -- '*/acceptance/*' '*/db/migration/*' '*/src/test/resources/*' shared-contract | wc -l
  pass: eq=0
- name: slop-setup
  run: python3 tools/slop_check.py docs/SETUP.md
  pass: max=baseline+3
- name: ukuran-diff
  run: git diff --shortstat feature/p0-production-readiness | awk '{n=$4+$6} END {print n+0}'
  pass: max=500
```

Catatan `docs-tz-lengkap`: setiap baris docs yang diawali perintah `java ` harus memuat `-Duser.timezone=Asia/Jakarta`
di baris itu juga. `docs-perintah-java` memastikan perintah tidak dihapus supaya lolos (baseline 6 baris).

## 8. Definisi selesai
- [ ] `python3 tools/gate.py tasks/TASK-2-d.md` → LULUS
- [ ] CHECKPOINT 1 disetujui
- [ ] Laporan sesuai AGENTS.md §2, bagian "TIDAK dikerjakan" dan "Deviasi" terisi
