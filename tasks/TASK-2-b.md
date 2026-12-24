# TASK-2-b: Tes penerimaan PLAN-2 (MERAH) + migrasi V5

Plan induk: PLAN-2 · Jenis: kode (spesifikasi terkunci) · Eksekutor: Claude Code

## 0. Keputusan (mengalahkan teks lain di task ini)

- K1: jalur poller `dock_ship_created` untuk `updated_at IS NULL`, keyset `(created_at, id)`, checkpoint sendiri; `pollOnce()` = total kedua jalur.
- K2: baris yang isinya tidak bisa dipetakan → dicatat di `integration_poll_error`, dilewati, checkpoint maju; kegagalan infrastruktur → batch rollback.
- K3: `JmsTemplate` publisher dan `JmsTemplate` consumer memakai `CachingConnectionFactory`; listener consumer tidak.
- K4: `sync.max-retries`; mencapai batas → `FAILED`; `FAILED` tidak pernah dikirim ulang atau di-requeue.
- K5: aplikasi gagal start bila zona waktu JVM ≠ `sync.expected-time-zone`; pesan memuat `zona waktu`.
- Task ini **hanya** menulis tes penerimaan dan file migrasi V5. Implementasi ada di TASK-2-c dan TASK-2-d.
- Istilah yang dipakai: `jalur dock_ship`, `jalur dock_ship_created`, `baris rusak`. Yang TIDAK boleh dipakai: nama status selain
  `PENDING`, `PROCESSING`, `RETRY`, `PUBLISHED`, `FAILED` untuk outbox.

## 1. Kondisi awal (diukur, bukan diasumsikan)

- Branch dasar: `feature/p0-production-readiness` @ commit Akbar yang memuat hasil TASK-2-a (sudah diverifikasi silang).
- Hasil baseline yang diharapkan (`python3 tools/gate.py tasks/TASK-2-b.md --baseline`):
  - `kompilasi`: exit 0 · `suite-lama`: exit 0
  - `penerimaan-jalan`: exit 0 · `penerimaan-jumlah`: -1 · `penerimaan-error`: -1 · `penerimaan-merah`: -1 (belum ada laporan)
  - `v5-ada`: exit ≠ 0 · `main-hanya-v5`: 0
- Bila baseline berbeda → BERHENTI, laporkan.

## 2. Tujuan & di luar lingkup

- Tujuan: 7 kelas tes penerimaan (18 test) dan V5, dengan 13 test gagal karena **assertion** (fitur belum ada), 5 test lulus
  sebagai pagar, dan 0 error (tidak ada error kompilasi, konteks, atau SQL).
- Di luar lingkup: kode `src/main/**` selain file V5, test lama, docs.

## 3. Alat wajib & larangan substitusi

| Keperluan | Wajib pakai | Bila tidak tersedia |
|---|---|---|
| Build & tes | `mvn` + Docker (MariaDB 10.4 untuk cloud, MySQL 8 untuk local, Artemis 2.31.2), JDK 17 | BLOCKED |
| Skill eksekusi | superpowers:test-driven-development (fase merah saja), superpowers:verification-before-completion | Lanjut tanpa skill, sebutkan di laporan; gate tetap berlaku |

## 4. Langkah

Aturan untuk semua kelas penerimaan:
- Lokasi: `cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/` dan
  `local-consumer/src/test/java/com/asdp/ferizy/dockshipsync/local/acceptance/`. Nama kelas dan nama method **persis** seperti di bawah.
- Container dan properti mengikuti pola test yang ada setelah TASK-2-a (MariaDB 10.4 + `TZ=Asia/Jakarta` untuk cloud,
  MySQL 8 + `TZ=Asia/Jakarta` untuk local, Artemis untuk yang butuh JMS). Schema-locations cloud: skema test + V1..V5.
- Tes hanya memakai API yang **sudah ada** (`DockShipChangePoller.pollOnce()`, `OutboxPublisher.publishBatch()/requeueStuck()`,
  `DockShipOutboxService`, bean Spring, `JdbcTemplate`, `SpringApplicationBuilder`) dan properti baru lewat string
  (`sync.max-retries`, `sync.expected-time-zone`). Jangan mereferensikan kelas/method/konstanta baru: kode harus tetap terkompilasi.
- Data uji memenuhi DDL dev (kolom `NOT NULL` diisi). Setiap test membersihkan datanya sendiri di `@BeforeEach`.
- Checkpoint di-set lewat SQL: `REPLACE INTO integration_poll_checkpoint(poller_name,last_updated_at,last_id,updated_at) VALUES('<nama>','2020-01-01 00:00:00','',NOW())`.

1. Tulis `cloud-publisher/src/main/resources/db/migration/V5__create_integration_poll_error.sql` persis seperti PLAN-2 §4.
2. **`CreatedRowPollerAcceptanceTest`** (cloud; `sync.scheduling.enabled=false`, `sync.poller.lag-seconds=0`, `sync.poller.batch-size=2`;
   kedua checkpoint `dock_ship` dan `dock_ship_created` di-set ke 2020-01-01 di `@BeforeEach`):

   | Method | Isi | Status awal |
   |---|---|---|
   | `enqueuesNewRowWithNullUpdatedAt` | baris `updated_at` NULL, `created_at='2020-01-02 10:00:00'` → `pollOnce()==1`, outbox memuat id itu, checkpoint `dock_ship_created` = (2020-01-02 10:00:00, id) | MERAH |
   | `doesNotReenqueueCreatedRow` | seperti di atas → `pollOnce()==1` lalu `pollOnce()==0` | MERAH |
   | `updatedRowIsEnqueuedByMainStream` | baris dibuat & dipoll (1 event), lalu `UPDATE ... updated_at='2020-01-03 00:00:00'` → `pollOnce()==1`, total outbox id itu = 2 | MERAH |
   | `rowWithUpdatedAtIsEnqueuedOnlyOnce` | baris `created_at` dan `updated_at` sama-sama 2020-01-02 → `pollOnce()==1`, outbox id itu = 1 | HIJAU |
   | `createdStreamRespectsLag` | baris `updated_at` NULL dengan `created_at = NOW() + INTERVAL 1 HOUR` (lewat batas `NOW() - lag`) → `pollOnce()==0`, checkpoint `dock_ship_created` tetap 2020-01-01 | HIJAU |
   | `createdStreamSkipsRowsWithoutRouting` | baris `branch_id` NULL @2020-01-02 dan baris lengkap @2020-01-03, keduanya `updated_at` NULL → `pollOnce()==1`, outbox hanya baris lengkap, checkpoint `dock_ship_created`.`last_id` = id baris lengkap | MERAH |
   | `initializesCreatedCheckpointWhenMissing` | hapus kedua checkpoint, baris lama `updated_at` NULL @2020-01-02 → `pollOnce()==0`, baris checkpoint `dock_ship` dan `dock_ship_created` ada | MERAH |

3. **`PoisonRowAcceptanceTest`** (cloud; properti sama dengan kelas di atas, `batch-size=10`). Baris rusak = `branch_id=4000000000`
   (muat di `int unsigned`, di luar rentang Integer):

   | Method | Isi | Status awal |
   |---|---|---|
   | `poisonRowIsRecordedAndSkipped` | `ok1` @10:00, `rusak` @10:01, `ok2` @10:02 (jalur `dock_ship`) → `pollOnce()==2`; outbox = {ok1, ok2}; `integration_poll_error` 1 baris: `poller_name='dock_ship'`, `dock_ship_id='rusak'`, `source_changed_at=2020-01-02 10:01:00`, `error_message` memuat `melebihi rentang Integer`; checkpoint `last_id='ok2'` | MERAH |
   | `poisonRowInCreatedStreamIsRecordedAndSkipped` | sama, tapi ketiganya `updated_at` NULL dan waktunya di `created_at` → `poller_name='dock_ship_created'` | MERAH |
   | `poisonRowIsNotRetriedForever` | setelah skenario pertama, `pollOnce()==0` dan `integration_poll_error` tetap 1 baris | MERAH |
   | `infrastructureFailureRollsBackBatch` | `RENAME TABLE integration_outbox TO integration_outbox_x`; baris `ok1` → `pollOnce()` melempar exception; checkpoint tidak berubah; `integration_poll_error` kosong; tabel dikembalikan di `finally` | HIJAU |

4. ⏸ **CHECKPOINT 1**: jalankan
   `mvn -B -pl cloud-publisher -am clean test -Dtest='CreatedRowPollerAcceptanceTest,PoisonRowAcceptanceTest' -Dsurefire.failIfNoSpecifiedTests=false -Dmaven.test.failure.ignore=true`
   dan tunjukkan per test: lulus/gagal dan **pesan kegagalannya**. Yang MERAH harus gagal karena assertion (mis. `expected: 1 but was: 0`),
   bukan error. Status yang berbeda dari tabel → jelaskan sebabnya dan tunggu keputusan. Tunggu persetujuan.
5. **`PublisherConnectionAcceptanceTest`** (cloud, Artemis): `jmsTemplateCachesConnections` — `jmsTemplate.getConnectionFactory()`
   adalah `org.springframework.jms.connection.CachingConnectionFactory`, lalu `enqueueCurrentState` + `publishBatch()` untuk 5 baris → kelimanya `PUBLISHED`. Awal: MERAH.
6. **`OutboxRetryLimitAcceptanceTest`** (cloud, Artemis, `sync.max-retries=2`, scheduler jarang seperti `CloudPublisherIntegrationTest`).
   Kiriman gagal dibuat dengan `destination_queue=''` (pola test yang sudah ada):

   | Method | Isi | Status awal |
   |---|---|---|
   | `reachingMaxRetriesMarksFailed` | baris `RETRY`, `retry_count=1`, `next_attempt_at=NOW()` → `publishBatch()` → `status='FAILED'`, `retry_count=2`, `last_error` tidak NULL | MERAH |
   | `belowMaxRetriesStaysRetry` | baris `PENDING`, `retry_count=0` → `publishBatch()` → `status='RETRY'`, `retry_count=1` | HIJAU |
   | `failedRowIsNeverResent` | baris `FAILED`, `next_attempt_at` kemarin, `processing_started_at` 1 jam lalu, tujuan queue valid → `publishBatch()` dan `requeueStuck()` → tetap `FAILED`, `published_at` NULL | HIJAU |

7. **`CloudTimeZoneGuardAcceptanceTest`** (cloud, MariaDB + Artemis): `refusesToStartWithWrongTimeZone` — jalankan
   `new SpringApplicationBuilder(CloudPublisherApplication.class).web(WebApplicationType.NONE).properties(<properti container yang valid>, "sync.scheduling.enabled=false", "sync.expected-time-zone=Pacific/Kiritimati").run()`;
   assert melempar exception yang rantai penyebabnya memuat `zona waktu`. Konteks yang terlanjur start ditutup di `finally`. Awal: MERAH.
8. **`ErrorQueueTemplateAcceptanceTest`** (local, MySQL 8 + Artemis): `errorQueueTemplateCachesButListenerDoesNot` —
   bean `JmsTemplate` memakai `CachingConnectionFactory`; ConnectionFactory milik bean `jmsListenerContainerFactory`
   (baca dengan `ReflectionTestUtils.getField(factory, "connectionFactory")`) **bukan** `CachingConnectionFactory`. Awal: MERAH.
9. **`LocalTimeZoneGuardAcceptanceTest`** (local): `refusesToStartWithWrongTimeZone`, pola sama dengan langkah 7 untuk
   `LocalConsumerApplication`. Awal: MERAH.
10. Jalankan gate penuh. Tulis laporan sesuai AGENTS.md §2, sertakan tabel 18 test dengan status dan pesan kegagalan masing-masing.

## 5. Contoh

- ✅ Benar (MERAH yang sah): `enqueuesNewRowWithNullUpdatedAt` gagal dengan `expected: 1 but was: 0` karena poller belum membaca `updated_at IS NULL`.
- ❌ Salah (MERAH palsu): test gagal dengan `Table 'integration_poll_error' doesn't exist` atau `NoSuchBeanDefinitionException`. Itu error, bukan spesifikasi.
- ❌ Salah: `assertThat(poller.pollOnce()).isGreaterThanOrEqualTo(0)` (tidak membuktikan apa pun).
- ❌ Salah: mereferensikan `DockShipChangePoller.CREATED_POLLER_NAME` yang belum ada, sehingga seluruh modul gagal kompilasi.

## 6. Scope
```scope
base: feature/p0-production-readiness
allow:
  - cloud-publisher/src/test/java/com/asdp/ferizy/dockshipsync/cloud/acceptance/**
  - local-consumer/src/test/java/com/asdp/ferizy/dockshipsync/local/acceptance/**
  - cloud-publisher/src/main/resources/db/migration/V5__create_integration_poll_error.sql
protect:
  - shared-contract/**
  - cloud-publisher/src/main/java/**
  - local-consumer/src/main/**
  - cloud-publisher/src/test/resources/**
  - local-consumer/src/test/resources/**
ignore:
  - .e2e/staging/*
  - docs/ddl/*
  - docs/superpowers/*
```

## 7. Gerbang
```gates
- name: kompilasi
  run: mvn -B -q -DskipTests clean install
  pass: exit=0
  timeout: 1200
- name: suite-lama
  run: mvn -B -q verify -Dtest='!*AcceptanceTest' -Dsurefire.failIfNoSpecifiedTests=false
  pass: exit=0
  timeout: 2400
- name: penerimaan-jalan
  run: mvn -B -q -pl cloud-publisher,local-consumer -am test -Dtest='*AcceptanceTest' -Dsurefire.failIfNoSpecifiedTests=false -Dmaven.test.failure.ignore=true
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
  pass: eq=13
- name: v5-ada
  run: grep -c 'CREATE TABLE integration_poll_error' cloud-publisher/src/main/resources/db/migration/V5__create_integration_poll_error.sql
  pass: eq=1
- name: main-hanya-v5
  run: git diff --name-only feature/p0-production-readiness -- '*/src/main/*' | wc -l
  pass: eq=0
```

Catatan: `main-hanya-v5` bernilai 0 karena V5 adalah file baru (untracked, tidak terlihat `git diff`); file baru lain di `src/main`
akan tertangkap scope `allow`/`protect`.

## 8. Definisi selesai
- [ ] `python3 tools/gate.py tasks/TASK-2-b.md` → LULUS
- [ ] CHECKPOINT 1 disetujui
- [ ] Laporan memuat tabel 18 test beserta pesan kegagalan, dan bagian "TIDAK dikerjakan" serta "Deviasi" terisi
