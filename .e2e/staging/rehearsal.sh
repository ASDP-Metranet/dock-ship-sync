#!/bin/bash
# rehearsal.sh — latihan penuh Oracle 23ai di mesin lokal sebelum menyentuh DB dev/EMS staging nyata (PLAN-3 K15).
#   rehearsal.sh up [--reuse]        nyalakan container dss-rh-cloud-oracle (Oracle Free 23ai) dan Artemis, isi 5 baris seed 1011/348.
#                                    DB lokal memakai service local-oracle project compose dss-rh lewat apps.sh up-db.
#   rehearsal.sh run <skrip> [arg…]  jalankan skrip harness (preflight.sh, migrate.sh, …) terhadap lingkungan latihan
#   rehearsal.sh down                hentikan dan hapus semua container latihan (dss-rh*) beserta volumenya
set -u
cd "$(dirname "$0")/../.." || exit 2
# shellcheck source=lib.sh
. .e2e/staging/lib.sh

RH=.e2e/staging/out/rehearsal
RH_USER=RH_CLOUD
RH_PW=Rehearsal123
RH_ADMIN_PW=RehearsalAdmin123
RH_LOC_USER=CORE_TICKETING
RH_LOC_PW=RehearsalLocal123
RH_LOC_ADMIN_PW=RehearsalLocalAdmin123
C_DEV=dss-rh-cloud-oracle
C_EMS=dss-rh-ems
P_DEV=1532
P_LOC=1533
P_EMS=61626
ARTEMIS_JAR=$HOME/.m2/repository/org/apache/activemq/artemis-jakarta-client-all/2.31.2/artemis-jakarta-client-all-2.31.2.jar

usage() {
  echo "pemakaian: rehearsal.sh up [--reuse] | run <skrip> [arg…] | down" >&2
  exit 2
}

wait_oracle() { # $1=container
  local i=0
  while [ "$i" -lt 150 ]; do
    if docker exec "$1" healthcheck.sh >/dev/null 2>&1; then
      return 0
    fi
    sleep 2
    i=$((i + 1))
  done
  echo "GALAT: $1 belum healthy setelah 300 detik" >&2
  docker logs --tail 30 "$1" >&2
  return 1
}

cloud_sql_in() {
  {
    printf '%s\n' "SET DEFINE OFF SQLBLANKLINES ON FEEDBACK OFF HEADING OFF PAGESIZE 0 LINESIZE 32767 TRIMSPOOL ON TRIMOUT ON VERIFY OFF ECHO OFF"
    printf '%s\n' "WHENEVER SQLERROR EXIT FAILURE"
    printf 'CONNECT %s/"%s"@//localhost:1521/FREEPDB1\n' "$RH_USER" "$RH_PW"
    cat
    printf '\nEXIT\n'
  } | docker exec -i "$C_DEV" sqlplus -S -L /nolog
}

cmd_up() {
  local reuse=0 mem_bytes mem_gib k id
  if [ "${1:-}" = "--reuse" ]; then
    reuse=1
    shift
  fi
  setup_tools

  # Tolak jalan bila memori Docker < 6 GiB (dua container Oracle Free).
  mem_bytes=$(docker info --format '{{.MemTotal}}' 2>/dev/null)
  mem_gib=$(( ${mem_bytes:-0} / 1073741824 ))
  if [ "${mem_bytes:-0}" -lt 6000000000 ]; then
    echo "GALAT: memori Docker ~${mem_gib} GiB (< 6 GiB); naikkan alokasi memori Docker Desktop minimal 6 GiB untuk latihan dua Oracle" >&2
    exit 1
  fi

  mkdir -p "$RH/lib"
  chmod 700 "$RH"
  if [ "$reuse" -eq 1 ] && [ -s "$RH/lib/$(basename "$ARTEMIS_JAR")" ]; then
    echo "== --reuse: memakai JAR Artemis yang sudah disiapkan di $RH/lib"
  else
    if [ ! -f "$ARTEMIS_JAR" ]; then
      echo "GALAT: $ARTEMIS_JAR tidak ada (jalankan mvn test-compile dulu agar ada di ~/.m2)" >&2
      exit 1
    fi
    cp "$ARTEMIS_JAR" "$RH/lib/"
    # JAR "all" membawa slf4j sendiri dan bentrok dengan Logback aplikasi; buang dari salinannya.
    if ! zip -q -d "$RH/lib/$(basename "$ARTEMIS_JAR")" 'org/slf4j/*' 'META-INF/services/org.slf4j.spi.SLF4JServiceProvider' 'ch/qos/*'; then
      echo "GALAT: gagal membuang slf4j dari salinan JAR Artemis" >&2
      exit 1
    fi
  fi

  # Bersihkan project latihan sebelumnya bila ada.
  if [ -f "$RH/rehearsal.env" ]; then
    cmd_run apps.sh down >/dev/null 2>&1
  fi
  rm -rf "$RH/out"

  echo "== nyalakan container latihan ($C_DEV Oracle Free 23ai + $C_EMS Artemis; DB lokal lewat apps.sh up-db)"
  docker rm -f "$C_DEV" "$C_EMS" >/dev/null 2>&1
  docker run -d --name "$C_DEV" \
    -e TZ=Asia/Jakarta \
    -e ORACLE_PASSWORD="$RH_ADMIN_PW" \
    -e APP_USER="$RH_USER" \
    -e APP_USER_PASSWORD="$RH_PW" \
    -p "127.0.0.1:$P_DEV:1521" \
    gvenzl/oracle-free:23-slim-faststart >/dev/null || exit 1
  docker run -d --name "$C_EMS" \
    -e ANONYMOUS_LOGIN=true \
    -p "127.0.0.1:$P_EMS:61616" \
    apache/activemq-artemis:2.31.2 >/dev/null || exit 1
  wait_oracle "$C_DEV" || exit 1

  echo "== muat DDL Oracle dan 5 baris seed pelabuhan 1011/348 ke $C_DEV"
  cloud_sql_in < "$DDL_ORACLE_FILE" || exit 1
  {
    k=1
    while [ "$k" -le 5 ]; do
      id="$(date '+%Y%m%d%H%M%S')$(printf '%07d' "$k")00"
      cat <<EOF
INSERT INTO dock_ship (
  id, branch_id, harbor_id, route_id, ship_id, dock_id,
  dock_price, ship_grt, bea_call, bea_sandar, bea_kepil,
  gs_shift, gs_regu, gs_rekap, dock_time, created_at,
  pend_hewan, pend_curah, pend_pos, updated_at,
  id_pkk, approved_by_operator, manifest_approved_at, manifest_document_url,
  approve_manifest, tootlip
) VALUES (
  '$id', 1011, 348, 1, 1, 1,
  1500000.00, 1200.00, 1, 1800000.00, 0,
  '1', 'A', TRUNC($NOW_WIB), $NOW_WIB, $NOW_WIB,
  NULL, NULL, NULL, NULL,
  NULL, NULL, NULL, NULL,
  0, 0
)
/
EOF
      k=$((k + 1))
    done
  } | cloud_sql_in || exit 1

  cat > "$RH/rehearsal.env" <<EOF
# Lingkungan LATIHAN lokal Oracle 23ai (bukan rahasia asli)
E2E_COMPOSE_PROJECT=dss-rh
DEV_DB_HOST=127.0.0.1
DEV_DB_PORT=$P_DEV
DEV_DB_SERVICE=FREEPDB1
DEV_DB_USER=$RH_USER
DEV_DB_PASSWORD=$RH_PW
DEV_DB_SCHEMA=$RH_USER
LOCAL_DB_HOST=127.0.0.1
LOCAL_DB_PORT=$P_LOC
LOCAL_DB_SERVICE=FREEPDB1
LOCAL_DB_USER=$RH_LOC_USER
LOCAL_DB_PASSWORD=$RH_LOC_PW
LOCAL_DB_ADMIN_PASSWORD=$RH_LOC_ADMIN_PW
E2E_BRANCH_ID=1
E2E_HARBOR_ID=123
JMS_CONNECTION_FACTORY_CLASS=org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory
JMS_SERVER_URL=tcp://127.0.0.1:$P_EMS
JMS_USERNAME=
JMS_PASSWORD=
JMS_JNDI_INITIAL_CONTEXT_FACTORY=
JMS_JNDI_PROVIDER_URL=
JMS_JNDI_CONNECTION_FACTORY=
JMS_JNDI_EXTRA_PROPERTIES_FILE=
EMS_LIB_DIR=$RH/lib
EOF
  echo "OK. Lanjut: rehearsal.sh run apps.sh up-db && rehearsal.sh run preflight.sh"
}

cmd_run() {
  [ $# -ge 1 ] || usage
  local s=$1
  shift
  if [ ! -f "$RH/rehearsal.env" ]; then
    echo "GALAT: jalankan 'rehearsal.sh up' dulu" >&2
    exit 1
  fi
  mkdir -p "$RH/out"
  export E2E_REHEARSAL=1
  export E2E_ENV_FILE="$RH/rehearsal.env"
  export E2E_OUT_DIR="$RH/out"
  bash ".e2e/staging/$s" "$@"
}

cmd_down() {
  if [ -f "$RH/rehearsal.env" ]; then
    cmd_run apps.sh down >/dev/null 2>&1
  fi
  docker rm -f "$C_DEV" "$C_EMS" >/dev/null 2>&1
  # Pastikan tidak ada sisa container bernama dss-rh*
  local rem
  rem=$(docker ps -a -q --filter name=dss-rh 2>/dev/null)
  if [ -n "$rem" ]; then
    docker rm -f $rem >/dev/null 2>&1
  fi
  echo "Container latihan (dss-rh*) dan volumenya dihapus."
}

[ $# -ge 1 ] || usage
case "$1" in
  up) shift; cmd_up "$@" ;;
  run) shift; cmd_run "$@" ;;
  down) cmd_down ;;
  *) usage ;;
esac
