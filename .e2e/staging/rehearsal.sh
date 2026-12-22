#!/bin/bash
# rehearsal.sh — latihan penuh di mesin lokal sebelum menyentuh DB dev/EMS staging nyata.
#   rehearsal.sh up [--reuse] [srcBranch srcHarbor [testBranch testHarbor]]  ambil DDL + baris pelabuhan dari DB staging (HANYA BACA), lalu nyalakan
#                                    "cloud" MariaDB 10.4 dan broker Artemis di Docker; DB lokal memakai service local-mysql project compose dss-rh.
#                                    --reuse: tanpa menyentuh DB staging; memakai ddl-real.sql dan seed-data.sql hasil "up" sebelumnya.
#   rehearsal.sh run <skrip> [arg…]  jalankan skrip harness (preflight.sh, migrate.sh, …) terhadap lingkungan latihan
#   rehearsal.sh down                hentikan dan hapus container latihan beserta project compose dss-rh (data salinan ikut hilang)
# Semua hasil di .e2e/staging/out/rehearsal/ (di-ignore git). Salinan data staging tidak pernah di-commit.
set -u
cd "$(dirname "$0")/../.." || exit 2
# shellcheck source=lib.sh
. .e2e/staging/lib.sh

RH=.e2e/staging/out/rehearsal
PW=rehearsal
C_DEV=dss-rh-dev
C_EMS=dss-rh-ems
P_DEV=3317
P_LOC=3318
P_EMS=61626
ARTEMIS_JAR=$HOME/.m2/repository/org/apache/activemq/artemis-jakarta-client-all/2.31.2/artemis-jakarta-client-all-2.31.2.jar

usage() {
  echo "pemakaian: rehearsal.sh up [--reuse] [branch harbor [testBranch testHarbor]] | run <skrip> [arg…] | down" >&2
  exit 2
}

wait_db() { # $1=container
  local i=0
  while [ "$i" -lt 60 ]; do
    if docker exec "$1" mysql -uroot -p"$PW" -N -B -e "SELECT 1" >/dev/null 2>&1; then
      return 0
    fi
    sleep 3
    i=$((i + 1))
  done
  echo "GALAT: $1 tidak siap" >&2
  return 1
}

cmd_up() {
  local reuse=0 B H TB TH dump
  if [ "${1:-}" = "--reuse" ]; then
    reuse=1
    shift
  fi
  B=${1:-1011} H=${2:-348} TB=${3:-} TH=${4:-}
  setup_tools
  dump="$RH/seed-data.sql"
  mkdir -p "$RH/lib"
  chmod 700 "$RH"
  if [ "$reuse" -eq 1 ]; then
    # Tanpa koneksi ke DB staging: pakai salinan hasil "up" sebelumnya.
    if [ ! -s "$RH/ddl-real.sql" ] || [ ! -s "$dump" ] || [ ! -s "$RH/lib/$(basename "$ARTEMIS_JAR")" ]; then
      echo "GALAT: --reuse butuh $RH/ddl-real.sql, $dump, dan $RH/lib/ hasil 'up' sebelumnya" >&2
      exit 1
    fi
    echo "== --reuse: DDL dan baris salinan dari $RH (DB staging tidak disentuh)"
  else
    # Hanya DB staging yang dibaca (akun hanya punya SELECT). Lokal dan EMS asli tidak disentuh.
    E2E_ENV_FILE=.e2e/staging/staging.env
    ENV_FILE=$E2E_ENV_FILE
    if ! read_env_file; then
      echo "GALAT: staging.env asli diperlukan untuk menarik DDL dan data" >&2
      exit 1
    fi
    mkdir -p "$RH/lib"
    chmod 700 "$RH"
    write_cnf dev "$DEV_DB_HOST" "$DEV_DB_PORT" "$DEV_DB_USER" "$DEV_DB_PASSWORD" "$DEV_DB_NAME"
    if [ ! -f "$ARTEMIS_JAR" ]; then
      echo "GALAT: $ARTEMIS_JAR tidak ada" >&2
      exit 1
    fi
    # JAR "all" membawa slf4j sendiri dan bentrok dengan Logback aplikasi; buang dari salinannya.
    cp "$ARTEMIS_JAR" "$RH/lib/"
    if ! zip -q -d "$RH/lib/$(basename "$ARTEMIS_JAR")" 'org/slf4j/*' 'META-INF/services/org.slf4j.spi.SLF4JServiceProvider' 'ch/qos/*'; then
      echo "GALAT: gagal membuang slf4j dari salinan JAR Artemis" >&2
      exit 1
    fi

    echo "== ambil DDL dan baris branch=$B harbor=$H dari DB staging (baca saja)"
    ddl_fetch dev | sed -E 's/ AUTO_INCREMENT=[0-9]+//' > "$RH/ddl-real.sql"
    if [ ! -s "$RH/ddl-real.sql" ]; then
      echo "GALAT: DDL dock_ship tidak terbaca dari DB staging" >&2
      exit 1
    fi
    dump="$RH/seed-data.sql"
    # mysqldump tidak mengenal opsi "database" di [client]; pakai cnf terpisah (mode 600) tanpa baris itu.
    grep -v '^database=' "$OUT_DIR/dev.cnf" > "$RH/dump.cnf"
    chmod 600 "$RH/dump.cnf"
    if ! mysqldump --defaults-extra-file="$RH/dump.cnf" --protocol=TCP --no-create-info --skip-lock-tables \
        --skip-triggers --complete-insert --skip-add-locks --no-tablespaces \
        --where="branch_id=$B AND harbor_id=$H" "$DEV_DB_NAME" dock_ship > "$dump" 2> "$RH/dump.err"; then
      echo "GALAT: mysqldump gagal:" >&2
      head -3 "$RH/dump.err" >&2
      exit 1
    fi
    echo "baris tersalin: $(grep -c '^INSERT INTO' "$dump") pernyataan INSERT (file: $dump)"
  fi
  # Hapus container project compose latihan sebelumnya bila masih ada.
  if [ -f "$RH/rehearsal.env" ]; then
    cmd_run apps.sh down >/dev/null 2>&1
  fi
  # Kondisi latihan sebelumnya (state.env, id uji, log) tidak berlaku untuk container baru.
  rm -rf "$RH/out"

  echo "== nyalakan container latihan (MariaDB cloud + Artemis EMS; DB lokal lewat apps.sh up-db)"
  docker rm -f "$C_DEV" "$C_EMS" >/dev/null 2>&1
  docker run -d --name "$C_DEV" --platform linux/amd64 -e TZ=Asia/Jakarta -e MYSQL_ROOT_PASSWORD="$PW" -e MYSQL_DATABASE=Core_ticketing \
    -p "$P_DEV":3306 mariadb:10.4 >/dev/null || exit 1
  docker run -d --name "$C_EMS" -e ANONYMOUS_LOGIN=true -p "$P_EMS":61616 apache/activemq-artemis:2.31.2 >/dev/null || exit 1
  wait_db "$C_DEV" || exit 1

  echo "== muat DDL asli dan baris salinan ke 'cloud' (MariaDB)"
  docker exec -i "$C_DEV" mysql -uroot -p"$PW" Core_ticketing < "$RH/ddl-real.sql" 2>&1 | grep -v '^mysql: \[Warning\]'
  docker exec -i "$C_DEV" mysql -uroot -p"$PW" Core_ticketing < "$dump" 2>&1 | grep -v '^mysql: \[Warning\]'
  echo "baris di 'cloud': $(docker exec "$C_DEV" mysql -uroot -p"$PW" -N -B Core_ticketing -e 'SELECT COUNT(*) FROM dock_ship' 2>/dev/null)"

  cat > "$RH/rehearsal.env" <<EOF
# Lingkungan LATIHAN lokal (bukan rahasia asli)
E2E_COMPOSE_PROJECT=dss-rh
DEV_DB_HOST=127.0.0.1
DEV_DB_PORT=$P_DEV
DEV_DB_NAME=Core_ticketing
DEV_DB_USER=root
DEV_DB_PASSWORD=$PW
LOCAL_DB_HOST=127.0.0.1
LOCAL_DB_PORT=$P_LOC
LOCAL_DB_NAME=Core_ticketing
LOCAL_DB_USER=root
LOCAL_DB_PASSWORD=$PW
E2E_BRANCH_ID=${TB:-$B}
E2E_HARBOR_ID=${TH:-$H}
E2E_SOURCE_BRANCH_ID=$B
E2E_SOURCE_HARBOR_ID=$H
JMS_JNDI_INITIAL_CONTEXT_FACTORY=org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory
JMS_JNDI_PROVIDER_URL=tcp://127.0.0.1:$P_EMS
JMS_JNDI_CONNECTION_FACTORY=ConnectionFactory
JMS_USERNAME=
JMS_PASSWORD=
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
  export E2E_DDL_FILE="$RH/dock_ship-dev.sql"
  bash ".e2e/staging/$s" "$@"
}

cmd_down() {
  if [ -f "$RH/rehearsal.env" ]; then
    cmd_run apps.sh down >/dev/null 2>&1
  fi
  docker rm -f "$C_DEV" "$C_EMS" >/dev/null 2>&1
  echo "container latihan (termasuk project compose dss-rh) dihapus. Folder $RH (salinan data) dibiarkan; hapus manual: rm -rf $RH"
}

[ $# -ge 1 ] || usage
case "$1" in
  up) shift; cmd_up "$@" ;;
  run) shift; cmd_run "$@" ;;
  down) cmd_down ;;
  *) usage ;;
esac
