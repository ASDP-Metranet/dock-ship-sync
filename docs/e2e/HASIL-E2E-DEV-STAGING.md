# Hasil Uji End-to-End Oracle Dev dan TIBCO EMS Staging

## Ringkasan

Uji end-to-end dijalankan pada 2026-12-23 pada commit `a4a978e` di branch `feature/p0-production-readiness`. Target pengujian adalah pelabuhan uji `branch_id=1`, `harbor_id=123` dari Oracle Database 23ai dev ASDP melalui TIBCO EMS staging ke container `local-oracle`. Seluruh 14 pemeriksaan (S1 sampai S11 dan G1 sampai G3) berstatus `LULUS` dengan `GAGAL=0` dan nol restart container. Pengamatan `PROBE-DBLOKAL` mencatat hasil `TERKIRIM` untuk pemadaman DB lokal sekitar 30 detik.

## Alur pengujian

```mermaid
flowchart LR
  DEV["Oracle dev ASDP\ndock_ship + V1..V5"] --> POLLER["Poller\n(updated_at & created_at)"]
  POLLER --> OUTBOX["integration_outbox"]
  OUTBOX --> PUB["cloud-publisher\n(container)"]
  PUB --> EMS["TIBCO EMS staging\nqueue pelabuhan uji"]
  EMS --> CON["local-consumer\n(container)"]
  CON --> LOC["local-oracle\n(container)"]
```

## Lingkungan

| Komponen | Spesifikasi |
|---|---|
| DB dev (cloud) | Oracle Database `23.26.3.0.0` |
| DB lokal (container) | Oracle Database Free `23.26.4.0.0` (`gvenzl/oracle-free:23-slim-faststart`) |
| Runtime aplikasi | `eclipse-temurin:17-jre` (`-Duser.timezone=Asia/Jakarta`, `PropertiesLauncher`) |
| Klien EMS | `tibjms-10.2.1.jar` |
| Mode koneksi EMS | Mode langsung (`com.tibco.tibjms.TibjmsConnectionFactory`) |
| Queue utama uji | `FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.123` |
| Queue error uji | `FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.123` |

## Hasil pemeriksaan (`check-final.txt`)

```text
S1 LULUS outbox PUBLISHED, inbox SUCCESS, checksum dev = lokal (C64CB4B5)
S2 LULUS event ab124f72-b440-4014-8fa7-dd2e00de959a SUCCESS, checksum sama (C64CB4B5), source_updated_at=2026-12-23 00:46:10
S3 LULUS event S1 dikirim ulang, inbox tetap 1 baris, checksum sama (C64CB4B5)
S4 LULUS inbox IGNORED_OLD_EVENT, checksum tetap sama (C64CB4B5)
S5 LULUS REJECTED dengan 'pelabuhan lain', id tidak ada di lokal, log ditolak bertambah 1
S6 LULUS event SUCCESS; id_pkk dan manifest_document_url lokal sama dengan dev
S7 LULUS dua resync exit 0 (per id: 1 event, per pelabuhan: 1 event), 2 event SUCCESS, checksum sama (C64CB4B5)
S8 LULUS 3 event diterima setelah consumer hidup lagi, tanpa REJECTED, checksum akhir sama (C64CB4B5)
S9 LULUS event kembali PUBLISHED, log 'tertahan di PROCESSING' muncul, inbox tetap 1 baris
S10 LULUS updated_at tetap NULL di dev, 1 event PUBLISHED, inbox SUCCESS, checksum dev = lokal (DBBA1DBD)
S11 LULUS outbox tetap saat putus (10), event 49eef389-295f-4f51-a1b2-bd9fb5e09c21 SUCCESS setelah pulih, RestartCount publisher tetap 0, checksum sama (C64CB4B5)
G1 LULUS no-secrets.sh TEMUAN=0, log aplikasi ada
G2 LULUS tidak ada outbox tertinggal atau FAILED, tidak ada integration_poll_error untuk id uji; baris log ditolak (1) = inbox REJECTED (1)
G3 LULUS total RestartCount publisher + consumer = 0
MODE docker project=dss-e2e restart_publisher=0 restart_consumer=0
PROBE-DBLOKAL HASIL=TERKIRIM log_gagal_db=0 event=506e9a6a-cb75-4404-b3cf-e41ea496f00c
INFO outbox per destination_queue dan status untuk queue selain pelabuhan uji (tidak dihitung):
INFO   (tidak ada)
INFO outbox FAILED per destination_queue (tidak dihitung di sini; G2 memeriksa queue pelabuhan uji):
INFO   (tidak ada)
INFO integration_poll_error (semua id): 0 baris
GAGAL=0
```

Arti `PROBE-DBLOKAL`:

```text
PROBE-DBLOKAL HASIL=TERKIRIM log_gagal_db=0 event=506e9a6a-cb75-4404-b3cf-e41ea496f00c
```

Event tetap tersimpan di broker selama `local-oracle` mati sekitar 30 detik dan masuk `integration_inbox` berstatus `SUCCESS` setelah DB lokal menyala kembali. Hasil ini hanya berlaku untuk gangguan DB lokal berdurasi sekitar 30 detik dan tidak menjamin perilaku bila gangguan melampaui batas redelivery EMS.

## Temuan

- Enam objek dibuat di DB dev lewat `migrate.sh dev`: tabel `DOCK_SHIP`, `INTEGRATION_OUTBOX`, `INTEGRATION_POLL_CHECKPOINT`, `INTEGRATION_POLL_ERROR`, indeks `IDX_DOCK_SHIP_UPDATED_AT_ID`, dan trigger `TRG_DOCK_SHIP_UPDATED_AT` (`VALID` dan `ENABLED`).
- Tabel `integration_poll_error` berisi 0 baris; outbox berstatus `FAILED` sebanyak 0 baris; outbox ke queue pelabuhan lain sebanyak 0 baris karena tabel `DOCK_SHIP` di DB dev masih kosong sebelum pengujian.
- Kedua modul memakai `spring.properties` (`spring.jdbc.getParameterType.ignore=true`) untuk menghindari bug `OracleParameterMetaDataParser` pada `ojdbc11` 23.3 saat mengikat parameter `null` bersama literal `TIMESTAMP`.
- Deviasi harness: seed latihan di `rehearsal.sh` memakai `branch_id=101, harbor_id=348` karena kolom `branch_id` pada DDL Oracle bertipe `NUMBER(3)`; skenario `S6` mengisi `id_pkk` dan `manifest_document_url` terlebih dahulu sebelum mengirim event `NULL` karena `S1` membuat baris uji baru dengan kedua kolom itu `NULL`.
- Mode koneksi EMS langsung dipakai karena factory JNDI di EMS staging mengembalikan alamat internal klaster OpenShift yang tidak terjangkau dari luar klaster.

## Tindak lanjut

1. Cocokkan `docs/ddl/dock_ship-oracle.sql` dengan DDL `dock_ship` produksi dari tim migrasi bila ada perbedaan tipe kolom atau presisi `branch_id`.
2. Minta persetujuan DBA dan pemilik aplikasi tiket sebelum memasang indeks V4 dan trigger V5 (`TRG_DOCK_SHIP_UPDATED_AT`) di Oracle produksi.
3. Konfirmasikan konfigurasi `maxRedelivery` dan dead-letter queue tiap queue pelabuhan ke admin TIBCO EMS.
4. Siapkan queue persistent dan queue error untuk seluruh kombinasi cabang dan pelabuhan produksi sebelum rollout.
