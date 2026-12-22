#!/bin/bash
# check.sh [--save] [S1 … S11 G1 G2 G3] — menilai kondisi akhir dari DB Oracle dan log. Tidak mengubah DB atau aplikasi.
# Tanpa argumen menilai semua. Satu baris per skenario: "<ID> LULUS <bukti>" atau "<ID> GAGAL <alasan>" (14 baris: S1–S11, G1–G3).
# Bila out/state.env belum ada: semua baris "GAGAL (belum dijalankan)". Baris terakhir: GAGAL=<n>.
# Exit 0 bila n=0, 1 bila tidak. --save menyalin output ke out/check-final.txt.
set -u
cd "$(dirname "$0")/../.." || exit 2
# shellcheck source=lib.sh
. .e2e/staging/lib.sh

SAVE=0
ARGS=""
for a in "$@"; do
  case "$a" in
    --save) SAVE=1 ;;
    S[1-9]|S1[01]|G[1-3]) ARGS="$ARGS $a" ;;
    *) echo "pemakaian: check.sh [--save] [S1..S11 G1..G3]" >&2; exit 2 ;;
  esac
done

NFAIL=0
READY=0
REASON=""
if [ -f "$STATE_FILE" ]; then
  if load_env 2>/dev/null; then
    state_load
    READY=1
  else
    REASON="staging.env tidak dapat dimuat"
  fi
fi

dq() { sql_dev "$1" 2>/dev/null; }
lq() { sql_local "$1" 2>/dev/null; }
ob_status() { dq "SELECT status FROM integration_outbox WHERE event_id='$1' AND aggregate_id='$2'"; }
ib_status() { lq "SELECT status FROM integration_inbox WHERE event_id='$1'"; }
log_count() { # $1=file $2=pola tetap
  local c
  if [ -f "$1" ]; then
    c=$(grep -c -F "$2" "$1")
    echo "${c:-0}"
  else
    echo 0
  fi
}

# Bila checksum sama: cetak 8 karakter pertama dan return 0; bila beda: cetak keduanya dan return 1.
cs_equal() { # $1=id
  local a b
  a=$(dq "$(checksum_sql "$1")")
  b=$(lq "$(checksum_sql "$1")")
  if [ -n "$a" ] && [ "$a" = "$b" ]; then
    echo "${a:0:8}"
    return 0
  fi
  echo "dev=${a:-kosong} lokal=${b:-kosong}"
  return 1
}

NOT_RUN="GAGAL (belum dijalankan)"

c_s1() {
  local o i cs
  [ -n "${S1_EVENT_ID:-}" ] || { echo "$NOT_RUN"; return; }
  o=$(ob_status "$S1_EVENT_ID" "$TEST_ID"); i=$(ib_status "$S1_EVENT_ID")
  [ "$o" = PUBLISHED ] || { echo "GAGAL outbox $S1_EVENT_ID berstatus '${o:-tidak ada}', bukan PUBLISHED"; return; }
  [ "$i" = SUCCESS ] || { echo "GAGAL inbox lokal event $S1_EVENT_ID berstatus '${i:-tidak ada}', bukan SUCCESS"; return; }
  if cs=$(cs_equal "$TEST_ID"); then
    echo "LULUS outbox PUBLISHED, inbox SUCCESS, checksum dev = lokal ($cs)"
  else
    echo "GAGAL checksum beda: $cs"
  fi
}

c_s2() {
  local o i cs ss du
  [ -n "${S2_EVENT_ID:-}" ] || { echo "$NOT_RUN"; return; }
  [ "$S2_EVENT_ID" != "${S1_EVENT_ID:-}" ] || { echo "GAGAL event S2 sama dengan event S1"; return; }
  o=$(ob_status "$S2_EVENT_ID" "$TEST_ID"); i=$(ib_status "$S2_EVENT_ID")
  [ "$o" = PUBLISHED ] || { echo "GAGAL outbox $S2_EVENT_ID berstatus '${o:-tidak ada}'"; return; }
  [ "$i" = SUCCESS ] || { echo "GAGAL inbox event $S2_EVENT_ID berstatus '${i:-tidak ada}', bukan SUCCESS"; return; }
  ss=$(lq "SELECT TO_CHAR(source_updated_at,'YYYY-MM-DD HH24:MI:SS') FROM integration_sync_state WHERE aggregate_id='$TEST_ID'")
  du=$(dq "SELECT TO_CHAR(updated_at,'YYYY-MM-DD HH24:MI:SS') FROM dock_ship WHERE id='$TEST_ID'")
  [ -n "$ss" ] && [ "$ss" = "$du" ] || { echo "GAGAL sync_state.source_updated_at='${ss:-kosong}' beda dari updated_at dev='${du:-kosong}'"; return; }
  if cs=$(cs_equal "$TEST_ID"); then
    echo "LULUS event $S2_EVENT_ID SUCCESS, checksum sama ($cs), source_updated_at=$ss"
  else
    echo "GAGAL checksum beda: $cs"
  fi
}

c_s3() {
  local rep n i cs
  [ -n "${S3_RESET_AT:-}" ] || { echo "$NOT_RUN"; return; }
  rep=$(dq "SELECT CASE WHEN published_at >= TIMESTAMP '$S3_RESET_AT' AND status='PUBLISHED' THEN 1 ELSE 0 END FROM integration_outbox WHERE event_id='$S1_EVENT_ID'")
  [ "$rep" = 1 ] || { echo "GAGAL event S1 tidak terbukti dikirim ulang setelah $S3_RESET_AT"; return; }
  n=$(lq "SELECT COUNT(*) FROM integration_inbox WHERE event_id='$S1_EVENT_ID'")
  [ "$n" = 1 ] || { echo "GAGAL baris inbox untuk event S1 = '${n:-?}', seharusnya 1"; return; }
  i=$(ib_status "$S1_EVENT_ID")
  [ "$i" = SUCCESS ] || { echo "GAGAL status inbox event S1 berubah menjadi '$i'"; return; }
  if cs=$(cs_equal "$TEST_ID"); then
    echo "LULUS event S1 dikirim ulang, inbox tetap 1 baris, checksum sama ($cs)"
  else
    echo "GAGAL checksum beda: $cs"
  fi
}

c_s4() {
  local o i cs
  [ -n "${S4_EVENT_ID:-}" ] || { echo "$NOT_RUN"; return; }
  o=$(ob_status "$S4_EVENT_ID" "$TEST_ID"); i=$(ib_status "$S4_EVENT_ID")
  [ "$o" = PUBLISHED ] || { echo "GAGAL outbox event S4 berstatus '${o:-tidak ada}'"; return; }
  [ "$i" = IGNORED_OLD_EVENT ] || { echo "GAGAL inbox event S4 berstatus '${i:-tidak ada}', seharusnya IGNORED_OLD_EVENT"; return; }
  if cs=$(cs_equal "$TEST_ID"); then
    echo "LULUS inbox IGNORED_OLD_EVENT, checksum tetap sama ($cs)"
  else
    echo "GAGAL checksum beda: $cs"
  fi
}

c_s5() {
  local i msg ada now
  [ -n "${S5_EVENT_ID:-}" ] || { echo "$NOT_RUN"; return; }
  i=$(ib_status "$S5_EVENT_ID")
  [ "$i" = REJECTED ] || { echo "GAGAL inbox event S5 berstatus '${i:-tidak ada}', seharusnya REJECTED"; return; }
  msg=$(lq "SELECT COUNT(*) FROM integration_inbox WHERE event_id='$S5_EVENT_ID' AND error_message LIKE '%pelabuhan lain%'")
  [ "$msg" = 1 ] || { echo "GAGAL error_message tidak memuat 'pelabuhan lain'"; return; }
  ada=$(lq "SELECT COUNT(*) FROM dock_ship WHERE id='$S5_ID'")
  [ "$ada" = 0 ] || { echo "GAGAL id $S5_ID ada di dock_ship lokal"; return; }
  now=$(log_count "$OUT_DIR/consumer.log" 'Event dock_ship ditolak')
  if [ $((now - REJECT_LOG_BEFORE)) -eq 1 ]; then
    echo "LULUS REJECTED dengan 'pelabuhan lain', id tidak ada di lokal, log ditolak bertambah 1"
  else
    echo "GAGAL baris log 'Event dock_ship ditolak' bertambah $((now - REJECT_LOG_BEFORE)), seharusnya 1"
  fi
}

c_s6() {
  local i sig a b idpkk
  [ -n "${S6_EVENT_ID:-}" ] || { echo "$NOT_RUN"; return; }
  i=$(ib_status "$S6_EVENT_ID")
  [ "$i" = SUCCESS ] || { echo "GAGAL inbox event S6 berstatus '${i:-tidak ada}', seharusnya SUCCESS"; return; }
  sig="SELECT NVL(id_pkk,'<NULL>') || '|' || NVL(manifest_document_url,'<NULL>') FROM dock_ship WHERE id='$TEST_ID'"
  a=$(dq "$sig"); b=$(lq "$sig")
  idpkk=$(dq "SELECT CASE WHEN id_pkk IS NOT NULL THEN 1 ELSE 0 END FROM dock_ship WHERE id='$TEST_ID'")
  [ "$idpkk" = 1 ] || { echo "GAGAL id_pkk dev NULL; skenario tidak membuktikan perlindungan kolom"; return; }
  if [ -n "$a" ] && [ "$a" = "$b" ]; then
    echo "LULUS event SUCCESS; id_pkk dan manifest_document_url lokal sama dengan dev"
  else
    echo "GAGAL id_pkk/manifest_document_url lokal beda dari dev (kolom terlindungi tertimpa null)"
  fi
}

c_s7() {
  local e i n2 cs ids cnt
  [ -n "${S7_EVENT_IDS:-}" ] || { echo "$NOT_RUN"; return; }
  [ "${S7_RC1:-x}" = 0 ] && [ "${S7_RC2:-x}" = 0 ] || { echo "GAGAL exit code resync: ${S7_RC1:-?} dan ${S7_RC2:-?}, seharusnya 0 dan 0"; return; }
  grep -q 'Resync selesai: 1 event dibuat' "$S7_LOG1" 2>/dev/null || { echo "GAGAL log resync per id tidak memuat 'Resync selesai: 1 event dibuat'"; return; }
  n2=$(sed -n 's/.*Resync selesai: \([0-9][0-9]*\) event dibuat.*/\1/p' "$S7_LOG2" 2>/dev/null | tail -1)
  [ -n "$n2" ] && [ "$n2" -ge 1 ] || { echo "GAGAL log resync per pelabuhan tidak memuat 'Resync selesai: N event dibuat' dengan N>=1"; return; }
  cnt=0
  ids=$(printf '%s' "$S7_EVENT_IDS" | tr ',' ' ')
  for e in $ids; do
    cnt=$((cnt + 1))
    [ "$(ob_status "$e" "$TEST_ID")" = PUBLISHED ] || { echo "GAGAL outbox event resync $e tidak PUBLISHED"; return; }
    i=$(ib_status "$e")
    [ "$i" = SUCCESS ] || { echo "GAGAL inbox event resync $e berstatus '${i:-tidak ada}', seharusnya SUCCESS"; return; }
  done
  if [ "$cnt" -lt 2 ]; then
    echo "GAGAL hanya $cnt event resync untuk id uji, seharusnya minimal 2"
    return
  fi
  if cs=$(cs_equal "$TEST_ID"); then
    echo "LULUS dua resync exit 0 (per id: 1 event, per pelabuhan: $n2 event), $cnt event SUCCESS, checksum sama ($cs)"
  else
    echo "GAGAL checksum beda: $cs"
  fi
}

c_s8() {
  local e i cnt cs ids
  [ -n "${S8_EVENT_IDS:-}" ] || { echo "$NOT_RUN"; return; }
  cnt=0
  ids=$(printf '%s' "$S8_EVENT_IDS" | tr ',' ' ')
  for e in $ids; do
    cnt=$((cnt + 1))
    [ "$(ob_status "$e" "$TEST_ID")" = PUBLISHED ] || { echo "GAGAL outbox event S8 $e tidak PUBLISHED"; return; }
    i=$(ib_status "$e")
    case "$i" in
      SUCCESS|IGNORED_OLD_EVENT) ;;
      *) echo "GAGAL inbox event S8 $e berstatus '${i:-tidak ada}'"; return ;;
    esac
  done
  [ "$cnt" -eq 3 ] || { echo "GAGAL jumlah event S8 = $cnt, seharusnya 3"; return; }
  if cs=$(cs_equal "$TEST_ID"); then
    echo "LULUS 3 event diterima setelah consumer hidup lagi, tanpa REJECTED, checksum akhir sama ($cs)"
  else
    echo "GAGAL checksum akhir beda: $cs"
  fi
}

c_s9() {
  local now n
  [ -n "${S9_EVENT_ID:-}" ] || { echo "$NOT_RUN"; return; }
  [ "$(ob_status "$S9_EVENT_ID" "$TEST_ID")" = PUBLISHED ] || { echo "GAGAL event $S9_EVENT_ID tidak kembali PUBLISHED"; return; }
  now=$(log_count "$OUT_DIR/publisher.log" 'tertahan di PROCESSING')
  [ "$now" -gt "$S9_LOG_BEFORE" ] || { echo "GAGAL log publisher tidak memuat 'tertahan di PROCESSING' yang baru"; return; }
  n=$(lq "SELECT COUNT(*) FROM integration_inbox WHERE event_id='$S9_EVENT_ID'")
  if [ "$n" = 1 ]; then
    echo "LULUS event kembali PUBLISHED, log 'tertahan di PROCESSING' muncul, inbox tetap 1 baris"
  else
    echo "GAGAL baris inbox event S9 = '${n:-?}', seharusnya 1"
  fi
}

c_s10() {
  local nul n o ev i cs
  [ -n "${S10_ID:-}" ] && [ -n "${S10_EVENT_ID:-}" ] || { echo "$NOT_RUN"; return; }
  nul=$(dq "SELECT CASE WHEN updated_at IS NULL THEN 1 ELSE 0 END FROM dock_ship WHERE id='$S10_ID'")
  [ "$nul" = 1 ] || { echo "GAGAL baris dev $S10_ID tidak lagi updated_at NULL (nilai '${nul:-baris tidak ada}'); skenario tidak menguji jalur dock_ship_created"; return; }
  n=$(dq "SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id='$S10_ID'")
  [ "$n" = 1 ] || { echo "GAGAL event outbox untuk $S10_ID = '${n:-?}', seharusnya tepat 1"; return; }
  ev=$(dq "SELECT event_id FROM integration_outbox WHERE aggregate_id='$S10_ID' FETCH FIRST 1 ROWS ONLY")
  o=$(ob_status "$ev" "$S10_ID")
  [ "$o" = PUBLISHED ] || { echo "GAGAL outbox event S10 $ev berstatus '${o:-tidak ada}', bukan PUBLISHED"; return; }
  i=$(ib_status "$ev")
  [ "$i" = SUCCESS ] || { echo "GAGAL inbox lokal event S10 $ev berstatus '${i:-tidak ada}', bukan SUCCESS"; return; }
  if cs=$(cs_equal "$S10_ID"); then
    echo "LULUS updated_at tetap NULL di dev, 1 event PUBLISHED, inbox SUCCESS, checksum dev = lokal ($cs)"
  else
    echo "GAGAL checksum beda: $cs"
  fi
}

c_s11() {
  local o i cs r_now
  [ -n "${S11_EVENT_ID:-}" ] && [ -n "${S11_OB_BEFORE:-}" ] && [ -n "${S11_OB_DURING:-}" ] && [ -n "${S11_RESTART_BEFORE:-}" ] || { echo "$NOT_RUN"; return; }
  [ "$S11_OB_DURING" = "$S11_OB_BEFORE" ] || { echo "GAGAL outbox bertambah saat jaringan putus (sebelum=$S11_OB_BEFORE, selama=$S11_OB_DURING)"; return; }
  o=$(ob_status "$S11_EVENT_ID" "$TEST_ID")
  [ "$o" = PUBLISHED ] || { echo "GAGAL outbox event S11 $S11_EVENT_ID berstatus '${o:-tidak ada}', bukan PUBLISHED"; return; }
  i=$(ib_status "$S11_EVENT_ID")
  case "$i" in
    SUCCESS|IGNORED_OLD_EVENT) ;;
    *) echo "GAGAL inbox event S11 $S11_EVENT_ID berstatus '${i:-tidak ada}'"; return ;;
  esac
  r_now=$(container_restart_count cloud-publisher)
  [ "$r_now" = "$S11_RESTART_BEFORE" ] || { echo "GAGAL RestartCount publisher berubah (sebelum=$S11_RESTART_BEFORE, sekarang=$r_now)"; return; }
  if cs=$(cs_equal "$TEST_ID"); then
    echo "LULUS outbox tetap saat putus ($S11_OB_DURING), event $S11_EVENT_ID $i setelah pulih, RestartCount publisher tetap $r_now, checksum sama ($cs)"
  else
    echo "GAGAL checksum beda: $cs"
  fi
}

c_g1() {
  local out
  [ -f "$OUT_DIR/publisher.log" ] && [ -f "$OUT_DIR/consumer.log" ] || { echo "GAGAL log aplikasi belum ada"; return; }
  out=$(bash .e2e/staging/no-secrets.sh 2>&1 | tail -1)
  if [ "$out" = "TEMUAN=0" ]; then
    echo "LULUS no-secrets.sh TEMUAN=0, log aplikasi ada"
  else
    echo "GAGAL no-secrets.sh: $out"
  fi
}

c_g2() {
  local tq tertinggal logd inboxd failed id inlist perr
  [ -n "${LOG_REJECT_BASE:-}" ] || { echo "$NOT_RUN"; return; }
  tq=$(test_queue)
  tertinggal=$(dq "SELECT COUNT(*) FROM integration_outbox WHERE destination_queue='$tq' AND status IN ('PENDING','RETRY','PROCESSING')")
  [ "$tertinggal" = 0 ] || { echo "GAGAL ada ${tertinggal:-?} outbox ke queue pelabuhan uji berstatus PENDING/RETRY/PROCESSING"; return; }
  failed=$(dq "SELECT COUNT(*) FROM integration_outbox WHERE destination_queue='$tq' AND status='FAILED'")
  [ "$failed" = 0 ] || { echo "GAGAL ada ${failed:-?} outbox ke queue pelabuhan uji berstatus FAILED"; return; }
  db_has_table dev INTEGRATION_POLL_ERROR
  case $? in
    0) ;;
    1) echo "GAGAL tabel INTEGRATION_POLL_ERROR tidak ada: migrasi V3 belum diterapkan"; return ;;
    *) echo "GAGAL tidak dapat memeriksa tabel INTEGRATION_POLL_ERROR di DB dev"; return ;;
  esac
  inlist=""
  if [ -f "$OUT_DIR/test-ids.txt" ]; then
    for id in $(sort -u "$OUT_DIR/test-ids.txt"); do
      safe_id "$id" && inlist="$inlist,'$id'"
    done
  fi
  inlist=${inlist#,}
  if [ -n "$inlist" ]; then
    perr=$(dq "SELECT COUNT(*) FROM integration_poll_error WHERE dock_ship_id IN ($inlist)")
    [ "$perr" = 0 ] || { echo "GAGAL ada ${perr:-?} baris integration_poll_error untuk id uji"; return; }
  fi
  logd=$(( $(log_count "$OUT_DIR/consumer.log" 'Event dock_ship ditolak') - LOG_REJECT_BASE ))
  inboxd=$(( $(lq "SELECT COUNT(*) FROM integration_inbox WHERE status='REJECTED'") - INBOX_REJECT_BASE ))
  if [ "$logd" -eq "$inboxd" ]; then
    echo "LULUS tidak ada outbox tertinggal atau FAILED, tidak ada integration_poll_error untuk id uji; baris log ditolak ($logd) = inbox REJECTED ($inboxd)"
  else
    echo "GAGAL baris log ditolak ($logd) beda dari inbox REJECTED ($inboxd)"
  fi
}

c_g3() {
  local tot
  tot=$(bash .e2e/staging/apps.sh restarts 2>/dev/null | tail -1)
  if [ "$tot" = 0 ]; then
    echo "LULUS total RestartCount publisher + consumer = 0"
  else
    echo "GAGAL total RestartCount publisher + consumer = ${tot:-?}, seharusnya 0"
  fi
}

want() {
  [ -n "$ARGS" ] || return 0
  case " $ARGS " in
    *" $1 "*) return 0 ;;
  esac
  return 1
}

emit() { # $1=ID $2=fungsi
  local r
  want "$1" || return 0
  if [ "$READY" -eq 1 ]; then
    r=$($2)
  elif [ -n "$REASON" ]; then
    r="GAGAL ($REASON)"
  else
    r=$NOT_RUN
  fi
  echo "$1 $r"
  case "$r" in
    GAGAL*) NFAIL=$((NFAIL + 1)) ;;
  esac
}

main() {
  local rows rp rc
  if [ "$READY" -eq 1 ]; then
    refresh_logs
  fi
  emit S1 c_s1
  emit S2 c_s2
  emit S3 c_s3
  emit S4 c_s4
  emit S5 c_s5
  emit S6 c_s6
  emit S7 c_s7
  emit S8 c_s8
  emit S9 c_s9
  emit S10 c_s10
  emit S11 c_s11
  emit G1 c_g1
  emit G2 c_g2
  emit G3 c_g3
  if [ "$READY" -eq 1 ]; then
    rp=$(container_restart_count cloud-publisher)
    rc=$(container_restart_count local-consumer)
    echo "MODE docker project=$(compose_project) restart_publisher=$rp restart_consumer=$rc"
    echo "PROBE-DBLOKAL HASIL=${PROBE_DBLOKAL_HASIL:-BELUM} log_gagal_db=${PROBE_DBLOKAL_LOG_GAGAL:-0} event=${PROBE_EVENT_ID:-belum}"
    echo "INFO outbox per destination_queue dan status untuk queue selain pelabuhan uji (tidak dihitung):"
    rows=$(dq "SELECT destination_queue || ' ' || status || ' ' || COUNT(*) FROM integration_outbox WHERE destination_queue<>'$(test_queue)' GROUP BY destination_queue, status ORDER BY 1")
    if [ -n "$rows" ]; then
      printf '%s\n' "$rows" | sed 's/^/INFO   /'
    else
      echo "INFO   (tidak ada)"
    fi
    echo "INFO outbox FAILED per destination_queue (tidak dihitung di sini; G2 memeriksa queue pelabuhan uji):"
    rows=$(dq "SELECT destination_queue || ' ' || COUNT(*) FROM integration_outbox WHERE status='FAILED' GROUP BY destination_queue ORDER BY 1")
    if [ -n "$rows" ]; then
      printf '%s\n' "$rows" | sed 's/^/INFO   /'
    else
      echo "INFO   (tidak ada)"
    fi
    if db_has_table dev INTEGRATION_POLL_ERROR; then
      echo "INFO integration_poll_error (semua id): $(dq "SELECT COUNT(*) FROM integration_poll_error") baris"
    else
      echo "INFO integration_poll_error: tabel belum ada"
    fi
  fi
  echo "GAGAL=$NFAIL"
}

TMP=$(mktemp)
trap 'rm -f "$TMP"' EXIT
main > "$TMP"
cat "$TMP"
if [ "$SAVE" -eq 1 ]; then
  cp "$TMP" "$OUT_DIR/check-final.txt"
fi
if [ "$NFAIL" -eq 0 ]; then
  exit 0
fi
exit 1
