#!/bin/bash
# scenario.sh S1|S2|...|S11|PROBE-DBLOKAL|all — menjalankan aksi skenario Oracle e2e dan menulis out/state.env.
# Penilaian (LULUS/GAGAL) BUKAN tugas skrip ini; itu tugas check.sh.
# Aturan tulis ke DB dev: hanya INSERT baris uji baru (PLAN-3 K14/§4.6), atau UPDATE dengan WHERE id='<TEST_ID>',
# atau tulisan ke integration_outbox milik aplikasi ini. Baris milik pihak lain tidak pernah disentuh.
set -u
cd "$(dirname "$0")/../.." || exit 2
# shellcheck source=lib.sh
. .e2e/staging/lib.sh

IDS_FILE=$OUT_DIR/test-ids.txt
APPS="bash .e2e/staging/apps.sh"

usage() {
  echo "pemakaian: scenario.sh S1|S2|S3|S4|S5|S6|S7|S8|S9|S10|S11|PROBE-DBLOKAL|all" >&2
  exit 2
}

dq() { sql_dev "$1"; }
lq() { sql_local "$1"; }
dev_now() { dq "SELECT TO_CHAR($NOW_WIB, 'YYYY-MM-DD HH24:MI:SS') FROM dual"; }

log_count() { # $1=file $2=pola tetap
  local c
  refresh_logs
  if [ -f "$1" ]; then
    c=$(grep -c -F "$2" "$1")
    echo "${c:-0}"
  else
    echo 0
  fi
}

# Tunggu kondisi (polling 2 dtk). $1=batas detik $2=deskripsi; sisanya perintah kondisi.
wait_for() {
  local limit=$1 desc=$2 waited=0
  shift 2
  while [ "$waited" -lt "$limit" ]; do
    if "$@"; then
      return 0
    fi
    sleep 2
    waited=$((waited + 2))
  done
  echo "KEDALUWARSA: $desc (lebih dari $limit dtk)" >&2
  return 1
}

require_apps() {
  local st
  st=$($APPS status | tail -1)
  if [ "$st" != "BERJALAN=2" ]; then
    echo "GALAT: publisher dan consumer harus berjalan (apps.sh start publisher; apps.sh start consumer). Status: $st" >&2
    exit 1
  fi
}

# Id uji 23 digit: yyyyMMddHHmmss + 7 digit acak + "00" (PLAN-3 K14), dipastikan belum dipakai.
new_test_id() {
  local cand tries=0
  while [ "$tries" -lt 20 ]; do
    cand="$(date '+%Y%m%d%H%M%S')$(printf '%07d' $(( (RANDOM * 32768 + RANDOM) % 10000000 )))00"
    if [ "$(dq "SELECT COUNT(*) FROM dock_ship WHERE id='$cand'")" = "0" ] && ! grep -qx "$cand" "$IDS_FILE" 2>/dev/null; then
      echo "$cand"
      return 0
    fi
    tries=$((tries + 1))
    sleep 1
  done
  echo "GALAT: gagal membuat id uji unik" >&2
  return 1
}

# Id dicatat di test-ids.txt SEBELUM dipakai
register_id() {
  printf '%s\n' "$1" >> "$IDS_FILE"
}

ob_published() { [ "$(dq "SELECT status FROM integration_outbox WHERE event_id='$1'" 2>/dev/null)" = PUBLISHED ]; }
inbox_exists() { [ "$(lq "SELECT COUNT(*) FROM integration_inbox WHERE event_id='$1'" 2>/dev/null)" -ge 1 ] 2>/dev/null; }
pub_and_inbox() { ob_published "$1" && inbox_exists "$1"; }

events_since() { # $1=waktu dev (YYYY-MM-DD HH24:MI:SS)
  dq "SELECT event_id FROM integration_outbox WHERE aggregate_id='$TEST_ID' AND created_at >= TIMESTAMP '$1' ORDER BY created_at, event_id"
}

# Berhasil bila ada >= $2 event untuk id uji sejak $1, semuanya PUBLISHED, dan (bila $3=1) semuanya sudah ada di inbox lokal.
settled_since() {
  local evs e n notpub
  evs=$(events_since "$1")
  n=$(printf '%s\n' "$evs" | grep -c .)
  [ "$n" -ge "$2" ] || return 1
  notpub=$(dq "SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id='$TEST_ID' AND created_at >= TIMESTAMP '$1' AND status<>'PUBLISHED'")
  [ "$notpub" -eq 0 ] 2>/dev/null || return 1
  if [ "${3:-0}" -eq 1 ]; then
    for e in $evs; do
      inbox_exists "$e" || return 1
    done
  fi
  return 0
}

# INSERT baris uji baru dengan nilai PLAN-3 §4.6 (updated_at NULL saat INSERT).
insert_test_row() { # $1=id
  sql_dev "INSERT INTO dock_ship (
    id, branch_id, harbor_id, route_id, ship_id, dock_id,
    dock_price, ship_grt, bea_call, bea_sandar, bea_kepil,
    gs_shift, gs_regu, gs_rekap, dock_time, created_at,
    pend_hewan, pend_curah, pend_pos, updated_at,
    id_pkk, approved_by_operator, manifest_approved_at, manifest_document_url,
    approve_manifest, tootlip
  ) VALUES (
    '$1', $B, $H, 1, 1, 1,
    1500000.00, 1200.00, 1, 1800000.00, 0,
    '1', 'A', TRUNC($NOW_WIB), $NOW_WIB, $NOW_WIB,
    NULL, NULL, NULL, NULL,
    NULL, NULL, NULL, NULL,
    0, 0
  )"
}

# Ubah baris uji: toggle gs_regu A <-> B; trigger trg_dock_ship_updated_at otomatis mengisi updated_at jam WIB.
touch_test_row() {
  sql_dev "UPDATE dock_ship SET gs_regu = CASE WHEN gs_regu = 'A' THEN 'B' ELSE 'A' END WHERE id='$TEST_ID'"
}

# Salin payload event $1 ke event sintetis $2 untuk queue pelabuhan uji memakai JSON_TRANSFORM.
# $3 = operasi JSON_TRANSFORM tambahan (diawali koma), $4 = ekspresi aggregate_id, $5 = ekspresi harbor_id
synth_event() {
  sql_dev "INSERT INTO integration_outbox(event_id,aggregate_id,branch_id,harbor_id,destination_queue,payload,status,created_at,next_attempt_at)
    SELECT '$2', $4, branch_id, $5, '$(test_queue)',
           JSON_TRANSFORM(payload, SET '\$.event_id' = '$2' $3 RETURNING CLOB),
           'PENDING', $NOW_WIB, $NOW_WIB
    FROM integration_outbox WHERE event_id='$1'"
  if [ "$(dq "SELECT COUNT(*) FROM integration_outbox WHERE event_id='$2'")" -ne 1 ]; then
    echo "GALAT: event sintetis $2 tidak terbentuk (event dasar $1 ada?)" >&2
    return 1
  fi
}

# ---------------------------------------------------------------- skenario
s1() {
  local mark
  if [ -f "$STATE_FILE" ]; then
    echo "GALAT: $STATE_FILE sudah ada. Hapus file itu untuk memulai putaran baru (id lama tetap tercatat di test-ids.txt)." >&2
    return 1
  fi
  require_apps
  TEST_ID=$(new_test_id) || return 1
  register_id "$TEST_ID"
  mark=$(dev_now)
  state_set RUN_STARTED_AT "$(dq "SELECT TO_CHAR($NOW_WIB, 'YYYY-MM-DD\"T\"HH24:MI:SS') FROM dual")"
  state_set TEST_ID "$TEST_ID"
  state_set S1_MARK "$mark"
  state_set LOG_REJECT_BASE "$(log_count "$OUT_DIR/consumer.log" 'Event dock_ship ditolak')"
  state_set INBOX_REJECT_BASE "$(lq "SELECT COUNT(*) FROM integration_inbox WHERE status='REJECTED'")"
  echo "S1: buat baris uji baru $TEST_ID (branch=$B, harbor=$H)"
  insert_test_row "$TEST_ID" || return 1
  if [ "$(dq "SELECT COUNT(*) FROM dock_ship WHERE id='$TEST_ID'")" -ne 1 ]; then
    echo "GALAT: baris uji $TEST_ID tidak terbentuk" >&2
    return 1
  fi
  wait_for 120 "S1: event baris uji PUBLISHED dan masuk inbox lokal" settled_since "$mark" 1 1 || return 1
  state_set S1_EVENT_ID "$(events_since "$mark" | head -1)"
  echo "S1 selesai: event $(events_since "$mark" | head -1)"
}

s2() {
  local mark
  sleep 2
  mark=$(dev_now)
  state_set S2_MARK "$mark"
  echo "S2: ubah baris uji $TEST_ID (gs_regu; trigger mengisi updated_at WIB)"
  touch_test_row || return 1
  wait_for 150 "S2: event update PUBLISHED dan masuk inbox lokal" settled_since "$mark" 1 1 || return 1
  state_set S2_EVENT_ID "$(events_since "$mark" | head -1)"
  echo "S2 selesai: event $(events_since "$mark" | head -1)"
}

s3() {
  local at
  at=$(dev_now)
  state_set S3_RESET_AT "$at"
  echo "S3: kembalikan event S1 ($S1_EVENT_ID) ke PENDING"
  sql_dev "UPDATE integration_outbox SET status='PENDING', retry_count=0, next_attempt_at=$NOW_WIB, published_at=NULL, processing_started_at=NULL WHERE event_id='$S1_EVENT_ID'" || return 1
  wait_for 90 "S3: event S1 PUBLISHED ulang" ob_published "$S1_EVENT_ID" || return 1
  sleep 8
  echo "S3 selesai"
}

s4() {
  local ev
  ev=$(new_uuid)
  state_set S4_EVENT_ID "$ev"
  echo "S4: event terlambat $ev (payload event S1)"
  synth_event "$S1_EVENT_ID" "$ev" "" "aggregate_id" "harbor_id" || return 1
  wait_for 90 "S4: event terlambat PUBLISHED dan masuk inbox" pub_and_inbox "$ev" || return 1
  echo "S4 selesai"
}

s5() {
  local ev id other
  ev=$(new_uuid)
  id=$(new_test_id) || return 1
  register_id "$id"
  other=$((H + 1))
  state_set S5_EVENT_ID "$ev"
  state_set S5_ID "$id"
  state_set S5_OTHER_HARBOR "$other"
  state_set REJECT_LOG_BEFORE "$(log_count "$OUT_DIR/consumer.log" 'Event dock_ship ditolak')"
  echo "S5: event pelabuhan lain $ev (harbor $other, data.id $id)"
  synth_event "$S2_EVENT_ID" "$ev" ", SET '\$.data.harbor_id' = $other, SET '\$.data.id' = '$id'" "'$id'" "$other" || return 1
  wait_for 90 "S5: event pelabuhan lain PUBLISHED dan masuk inbox" pub_and_inbox "$ev" || return 1
  sleep 3
  echo "S5 selesai"
}

s6() {
  local prep_mark base_ev ev occ next_occ
  sleep 2
  prep_mark=$(dev_now)
  echo "S6: isi id_pkk dan manifest_document_url pada baris uji $TEST_ID lalu tunggu sinkron"
  sql_dev "UPDATE dock_ship SET id_pkk='PKK-E2E-001', manifest_document_url='https://files.example/e2e-manifest.pdf' WHERE id='$TEST_ID'" || return 1
  wait_for 150 "S6: event persiapan id_pkk PUBLISHED dan masuk inbox lokal" settled_since "$prep_mark" 1 1 || return 1
  base_ev=$(events_since "$prep_mark" | tail -1)
  occ=$(dq "SELECT JSON_VALUE(payload, '\$.occurred_at') FROM integration_outbox WHERE event_id='$base_ev'")
  next_occ=$(python3 -c "from datetime import datetime, timedelta; dt=datetime.fromisoformat('$occ'); print((dt+timedelta(seconds=1)).isoformat())" 2>/dev/null)
  if [ -z "$next_occ" ]; then
    echo "GALAT: gagal menghitung occurred_at baru dari '$occ'" >&2
    return 1
  fi
  ev=$(new_uuid)
  state_set S6_EVENT_ID "$ev"
  echo "S6: kirim event sintetis $ev dengan id_pkk dan manifest_document_url null"
  synth_event "$base_ev" "$ev" ", SET '\$.occurred_at' = '$next_occ', SET '\$.data.id_pkk' = NULL, SET '\$.data.manifest_document_url' = NULL" "aggregate_id" "harbor_id" || return 1
  wait_for 90 "S6: event PUBLISHED dan masuk inbox" pub_and_inbox "$ev" || return 1
  echo "S6 selesai"
}

s7() {
  local mark rn rc1 rc2
  mark=$(dev_now)
  state_set S7_MARK "$mark"
  rn=$(ls "$OUT_DIR"/resync-*.log 2>/dev/null | wc -l | tr -d ' ')
  echo "S7: resync per id"
  $APPS resync --id "$TEST_ID"
  rc1=$?
  echo "S7: resync per pelabuhan sejak $RUN_STARTED_AT"
  $APPS resync --harbor --since "$RUN_STARTED_AT"
  rc2=$?
  state_set S7_RC1 "$rc1"
  state_set S7_RC2 "$rc2"
  state_set S7_LOG1 "$OUT_DIR/resync-$((rn + 1)).log"
  state_set S7_LOG2 "$OUT_DIR/resync-$((rn + 2)).log"
  wait_for 180 "S7: event hasil resync PUBLISHED dan masuk inbox" settled_since "$mark" 2 1 || return 1
  state_set S7_EVENT_IDS "$(events_since "$mark" | tr '\n' ',' | sed 's/,$//')"
  echo "S7 selesai (exit resync: $rc1 dan $rc2)"
}

s8() {
  local mark k
  mark=$(dev_now)
  state_set S8_MARK "$mark"
  echo "S8: hentikan consumer"
  $APPS stop consumer || return 1
  k=1
  while [ "$k" -le 3 ]; do
    sleep 2
    echo "S8: ubah baris uji ke-$k"
    touch_test_row || return 1
    wait_for 150 "S8: event ke-$k PUBLISHED" settled_since "$mark" "$k" 0 || return 1
    k=$((k + 1))
  done
  echo "S8: start consumer"
  $APPS start consumer || return 1
  wait_for 150 "S8: ketiga event masuk inbox lokal" settled_since "$mark" 3 1 || return 1
  state_set S8_EVENT_IDS "$(events_since "$mark" | tr '\n' ',' | sed 's/,$//')"
  echo "S8 selesai"
}

s9() {
  local ev
  ev=$(events_since "$S8_MARK" | tail -1)
  state_set S9_EVENT_ID "$ev"
  state_set S9_LOG_BEFORE "$(log_count "$OUT_DIR/publisher.log" 'tertahan di PROCESSING')"
  echo "S9: tahan event $ev di PROCESSING (processing_started_at 10 menit lalu)"
  sql_dev "UPDATE integration_outbox SET status='PROCESSING', processing_started_at=$NOW_WIB - NUMTODSINTERVAL(600, 'SECOND') WHERE event_id='$ev'" || return 1
  wait_for 150 "S9: event kembali PUBLISHED" ob_published "$ev" || return 1
  sleep 5
  echo "S9 selesai"
}

s10_settled() { # $1=id
  local n ev
  n=$(dq "SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id='$1'" 2>/dev/null)
  [ "${n:-0}" -ge 1 ] 2>/dev/null || return 1
  [ "$(dq "SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id='$1' AND status<>'PUBLISHED'" 2>/dev/null)" = "0" ] || return 1
  for ev in $(dq "SELECT event_id FROM integration_outbox WHERE aggregate_id='$1'" 2>/dev/null); do
    inbox_exists "$ev" || return 1
  done
  return 0
}

# S10: baris baru dengan updated_at NULL dan created_at = sekarang (jalur dock_ship_created).
s10() {
  local id ev
  id=$(new_test_id) || return 1
  register_id "$id"
  state_set S10_ID "$id"
  echo "S10: buat baris uji baru $id dengan updated_at NULL"
  insert_test_row "$id" || return 1
  if [ "$(dq "SELECT COUNT(*) FROM dock_ship WHERE id='$id' AND updated_at IS NULL")" -ne 1 ]; then
    echo "GALAT: baris uji $id tidak terbentuk dengan updated_at NULL" >&2
    return 1
  fi
  wait_for 120 "S10: event baris uji $id PUBLISHED dan masuk inbox lokal" s10_settled "$id" || return 1
  ev=$(dq "SELECT event_id FROM integration_outbox WHERE aggregate_id='$id' ORDER BY created_at, event_id FETCH FIRST 1 ROWS ONLY")
  state_set S10_EVENT_ID "$ev"
  echo "S10 selesai: event $ev"
}

s11_settled() { # $1=waktu dev sebelum net-off
  local ev
  ev=$(dq "SELECT event_id FROM integration_outbox WHERE aggregate_id='$TEST_ID' AND created_at >= TIMESTAMP '$1' ORDER BY created_at DESC, event_id DESC FETCH FIRST 1 ROWS ONLY" 2>/dev/null)
  [ -n "$ev" ] || return 1
  pub_and_inbox "$ev"
}

# S11: publisher putus jaringan lalu pulih.
s11() {
  local r_before ob_before off_at ob_during on_at ev
  sleep 2
  r_before=$(container_restart_count cloud-publisher)
  ob_before=$(dq "SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id='$TEST_ID'")
  state_set S11_RESTART_BEFORE "$r_before"
  state_set S11_OB_BEFORE "$ob_before"
  echo "S11: putus jaringan publisher (RestartCount=$r_before, outbox=$ob_before)"
  $APPS net-off publisher || return 1
  off_at=$(dev_now)
  state_set S11_OFF_AT "$off_at"
  sleep 20
  echo "S11: ubah baris uji $TEST_ID saat jaringan publisher putus"
  if ! touch_test_row; then
    $APPS net-on publisher >/dev/null 2>&1
    return 1
  fi
  sleep 40
  ob_during=$(dq "SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id='$TEST_ID'")
  state_set S11_OB_DURING "$ob_during"
  echo "S11: sambung ulang jaringan publisher (outbox selama putus=$ob_during)"
  $APPS net-on publisher || return 1
  on_at=$(dev_now)
  state_set S11_ON_AT "$on_at"
  wait_for 180 "S11: event baru PUBLISHED dan masuk inbox lokal" s11_settled "$off_at" || return 1
  ev=$(dq "SELECT event_id FROM integration_outbox WHERE aggregate_id='$TEST_ID' AND created_at >= TIMESTAMP '$off_at' ORDER BY created_at DESC, event_id DESC FETCH FIRST 1 ROWS ONLY")
  state_set S11_EVENT_ID "$ev"
  echo "S11 selesai: event $ev"
}

probe_db_log_errors() {
  local c
  refresh_logs
  if [ -f "$OUT_DIR/consumer.log" ]; then
    c=$(grep -cE 'CannotGetJdbcConnectionException|IO Error|ORA-17002|ORA-12541' "$OUT_DIR/consumer.log")
    echo "${c:-0}"
  else
    echo 0
  fi
}

probe_recovery_settled() { # $1=waktu dev sebelum resync
  local ev
  ev=$(dq "SELECT event_id FROM integration_outbox WHERE aggregate_id='$TEST_ID' AND created_at >= TIMESTAMP '$1' ORDER BY created_at DESC, event_id DESC FETCH FIRST 1 ROWS ONLY" 2>/dev/null)
  [ -n "$ev" ] || return 1
  [ "$(dq "SELECT status FROM integration_outbox WHERE event_id='$ev'" 2>/dev/null)" = PUBLISHED ] || return 1
  [ "$(lq "SELECT status FROM integration_inbox WHERE event_id='$ev'" 2>/dev/null)" = SUCCESS ]
}

# PROBE-DBLOKAL: amati perilaku consumer ketika container local-oracle mati lalu menyala kembali (INFO saja).
# Catatan: karena sqlplus berjalan di container local-oracle, touch_test_row dilakukan lewat container sementara atau sebelum stop.
# Urutan: (1) hentikan local-oracle, (2) ubah baris uji lewat cloud-publisher? Tidak — kita tidak punya klien di Mac,
# jadi kita jalankan UPDATE tepat sebelum stop? Tidak, publisher bisa poll sebelum stop.
# Solusi bersih: hentikan local-oracle 30 detik SETELAH mengirim event dengan consumer hidup? Tidak, consumer perlu gagal menulis ke DB lokal.
# Solusi: jalankan container sementara untuk sqlplus ke DB dev saat local-oracle mati, ATAU gunakan dss-rh/sqlplus sementara.
probe_dblokal() {
  local cid log_before probe_mark probe_ev ib hasil log_after log_gagal rec_mark rec_ev
  sleep 2
  cid=$(compose_service_cid local-oracle)
  if [ -z "$cid" ]; then
    echo "GALAT: container local-oracle tidak ditemukan (project $(compose_project))" >&2
    return 1
  fi
  log_before=$(probe_db_log_errors)
  probe_mark=$(dev_now)
  state_set PROBE_STARTED_AT "$(date '+%Y-%m-%dT%H:%M:%S')"
  echo "PROBE-DBLOKAL: ubah baris uji $TEST_ID lalu segera hentikan local-oracle ($cid) sebelum poller mengambilnya"
  touch_test_row || return 1
  docker stop "$cid" >/dev/null || return 1
  echo "PROBE-DBLOKAL: local-oracle dihentikan; tunggu 30 dtk sebelum menyalakan kembali"
  sleep 30
  $APPS up-db || return 1
  wait_for 120 "PROBE-DBLOKAL: event baru PUBLISHED" settled_since "$probe_mark" 1 0 || return 1
  probe_ev=$(events_since "$probe_mark" | tail -1)
  state_set PROBE_EVENT_ID "$probe_ev"
  if wait_for 180 "PROBE-DBLOKAL: event $probe_ev masuk inbox lokal" inbox_exists "$probe_ev"; then
    echo "PROBE-DBLOKAL: event $probe_ev muncul di inbox lokal"
  else
    echo "PROBE-DBLOKAL: event $probe_ev belum masuk inbox lokal setelah 180 dtk"
  fi
  ib=$(lq "SELECT status FROM integration_inbox WHERE event_id='$probe_ev'" 2>/dev/null)
  if [ "$ib" = SUCCESS ]; then
    hasil=TERKIRIM
  else
    hasil=HILANG
  fi
  log_after=$(probe_db_log_errors)
  log_gagal=$((log_after - log_before))
  if [ "$log_gagal" -lt 0 ]; then
    log_gagal=0
  fi
  state_set PROBE_DBLOKAL_HASIL "$hasil"
  state_set PROBE_DBLOKAL_LOG_GAGAL "$log_gagal"
  echo "PROBE-DBLOKAL: hasil=$hasil log_gagal_db=$log_gagal event=$probe_ev; jalankan pemulihan resync"
  sleep 2
  rec_mark=$(dev_now)
  $APPS resync --id "$TEST_ID" || return 1
  wait_for 120 "PROBE-DBLOKAL: event pemulihan resync SUCCESS di inbox lokal" probe_recovery_settled "$rec_mark" || return 1
  rec_ev=$(dq "SELECT event_id FROM integration_outbox WHERE aggregate_id='$TEST_ID' AND created_at >= TIMESTAMP '$rec_mark' ORDER BY created_at DESC, event_id DESC FETCH FIRST 1 ROWS ONLY")
  state_set PROBE_RECOVERY_EVENT_ID "$rec_ev"
  echo "PROBE-DBLOKAL selesai (pemulihan event $rec_ev)"
}

# ---------------------------------------------------------------- utama
[ $# -eq 1 ] || usage
which_sc=$1
case "$which_sc" in
  S[1-9]|S1[01]|PROBE-DBLOKAL|all) ;;
  *) usage ;;
esac

load_env || exit 1
B=$(_num "$E2E_BRANCH_ID")
H=$(_num "$E2E_HARBOR_ID")

run_one() {
  local n=$1 f
  case "$n" in
    S1) f=s1 ;; S2) f=s2 ;; S3) f=s3 ;; S4) f=s4 ;; S5) f=s5 ;;
    S6) f=s6 ;; S7) f=s7 ;; S8) f=s8 ;; S9) f=s9 ;; S10) f=s10 ;;
    S11) f=s11 ;; PROBE-DBLOKAL) f=probe_dblokal ;;
  esac
  if [ "$n" != S1 ]; then
    if [ ! -f "$STATE_FILE" ]; then
      echo "GALAT: $STATE_FILE belum ada; jalankan S1 dulu" >&2
      return 1
    fi
    state_load
    require_apps
  fi
  "$f"
}

if [ "$which_sc" = all ]; then
  for sc in S1 S2 S3 S4 S5 S6 S7 S8 S9 S10 S11 PROBE-DBLOKAL; do
    echo "===== $sc ====="
    if ! run_one "$sc"; then
      echo "BERHENTI di $sc; skenario berikutnya tidak dijalankan. Nilai dengan check.sh." >&2
      exit 1
    fi
  done
  exit 0
fi
run_one "$which_sc"
