#!/bin/bash
# apps.sh — kendali container e2e lewat docker compose (.e2e/staging/docker-compose.e2e.yml).
#   apps.sh build
#   apps.sh up-db
#   apps.sh start publisher|consumer
#   apps.sh stop publisher|consumer|all
#   apps.sh status                              baris terakhir BERJALAN=<n>
#   apps.sh logs
#   apps.sh resync --id <id>
#   apps.sh resync --harbor --since <yyyy-MM-ddTHH:mm:ss>
#   apps.sh net-off publisher
#   apps.sh net-on publisher
#   apps.sh restarts                            baris terakhir = jumlah RestartCount keduanya
#   apps.sh down
#   apps.sh config
set -u
cd "$(dirname "$0")/../.." || exit 2
# shellcheck source=lib.sh
. .e2e/staging/lib.sh

usage() {
  echo "pemakaian: apps.sh build | up-db | start publisher|consumer | stop publisher|consumer|all | status | logs | resync --id <id> | resync --harbor --since <waktu> | net-off publisher | net-on publisher | restarts | down | config" >&2
  exit 2
}

abs_path() {
  case "$1" in
    /*) printf '%s' "$1" ;;
    *) printf '%s/%s' "$(pwd)" "${1#./}" ;;
  esac
}

svc_of() { # $1=publisher|consumer
  case "$1" in
    publisher) echo "cloud-publisher" ;;
    consumer) echo "local-consumer" ;;
    *) return 1 ;;
  esac
}

jar_of() { # $1=publisher|consumer
  local mod found
  case "$1" in
    publisher) mod=cloud-publisher ;;
    consumer) mod=local-consumer ;;
    *) return 1 ;;
  esac
  found=$(ls "$mod"/target/"$mod"-*-SNAPSHOT.jar 2>/dev/null | head -1)
  if [ -n "$found" ]; then
    abs_path "$found"
  else
    abs_path "$mod/target/$mod-0.1.0-SNAPSHOT.jar"
  fi
}

compose_env() {
  local empty_jndi
  load_env || return 1
  DSS_PROJECT=$(compose_project)
  DSS_PUB_JAR=$(jar_of publisher)
  DSS_CON_JAR=$(jar_of consumer)
  DSS_EMS_LIB=$(abs_path "$EMS_LIB_DIR")
  if [ -n "${JMS_JNDI_EXTRA_PROPERTIES_FILE:-}" ]; then
    DSS_JNDI_EXTRA_FILE=$(abs_path "$JMS_JNDI_EXTRA_PROPERTIES_FILE")
    DSS_JNDI_EXTRA_IN_CONTAINER=/app/jndi-extra.properties
  else
    empty_jndi=$(abs_path "$OUT_DIR/jndi-extra-kosong.properties")
    if [ ! -f "$empty_jndi" ]; then
      : > "$empty_jndi"
    fi
    DSS_JNDI_EXTRA_FILE=$empty_jndi
    DSS_JNDI_EXTRA_IN_CONTAINER=""
  fi
  DSS_DEV_DB_URL="jdbc:oracle:thin:@//$(docker_host "$DEV_DB_HOST"):$DEV_DB_PORT/$DEV_DB_SERVICE"
  DSS_DEV_DB_SCHEMA=$(dev_schema)
  DSS_JMS_SERVER_URL=$(docker_jms_url "${JMS_SERVER_URL:-}")
  DSS_JMS_PROVIDER_URL=$(docker_jms_url "${JMS_JNDI_PROVIDER_URL:-}")
  DSS_ERROR_QUEUE=$(error_queue)
  JMS_CONNECTION_FACTORY_CLASS=${JMS_CONNECTION_FACTORY_CLASS:-}
  JMS_JNDI_INITIAL_CONTEXT_FACTORY=${JMS_JNDI_INITIAL_CONTEXT_FACTORY:-}
  JMS_JNDI_CONNECTION_FACTORY=${JMS_JNDI_CONNECTION_FACTORY:-}
  JMS_USERNAME=${JMS_USERNAME:-}
  JMS_PASSWORD=${JMS_PASSWORD:-}
  export DSS_PROJECT DSS_PUB_JAR DSS_CON_JAR DSS_EMS_LIB DSS_JNDI_EXTRA_FILE DSS_JNDI_EXTRA_IN_CONTAINER \
    DSS_DEV_DB_URL DSS_DEV_DB_SCHEMA DSS_JMS_SERVER_URL DSS_JMS_PROVIDER_URL DSS_ERROR_QUEUE \
    DEV_DB_USER DEV_DB_PASSWORD LOCAL_DB_SERVICE LOCAL_DB_USER LOCAL_DB_PASSWORD LOCAL_DB_ADMIN_PASSWORD LOCAL_DB_PORT \
    E2E_BRANCH_ID E2E_HARBOR_ID JMS_CONNECTION_FACTORY_CLASS \
    JMS_JNDI_INITIAL_CONTEXT_FACTORY JMS_JNDI_CONNECTION_FACTORY \
    JMS_USERNAME JMS_PASSWORD
}

dc() {
  docker compose -p "$DSS_PROJECT" -f "$COMPOSE_FILE" "$@"
}

is_running_svc() { # $1=service
  dc ps --status running --services 2>/dev/null | grep -qx "$1"
}

started_marker() { # $1=publisher|consumer
  case "$1" in
    publisher) echo "Started CloudPublisherApplication" ;;
    *) echo "Started LocalConsumerApplication" ;;
  esac
}

started_count() { # $1=publisher|consumer
  local svc marker cid c
  svc=$(svc_of "$1")
  marker=$(started_marker "$1")
  cid=$(dc ps -a -q "$svc" 2>/dev/null | head -1)
  if [ -z "$cid" ]; then
    echo 0
    return
  fi
  c=$(dc logs --no-color --no-log-prefix "$svc" 2>/dev/null | grep -c -F "$marker")
  echo "${c:-0}"
}

save_service_log() { # $1=publisher|consumer
  local svc cid
  svc=$(svc_of "$1")
  cid=$(dc ps -a -q "$svc" 2>/dev/null | head -1)
  if [ -n "$cid" ]; then
    dc logs --no-color --no-log-prefix "$svc" > "$OUT_DIR/$1.log" 2>&1
  fi
}

cmd_build() {
  setup_tools
  mvn -B -DskipTests package
}

cmd_up_db() {
  local i cid st
  compose_env || exit 1
  dc up -d local-oracle || exit 1
  i=0
  while [ "$i" -lt 150 ]; do
    cid=$(dc ps -a -q local-oracle 2>/dev/null | head -1)
    if [ -n "$cid" ]; then
      st=$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$cid" 2>/dev/null)
      if [ "$st" = healthy ]; then
        echo "OK: local-oracle healthy (project $DSS_PROJECT)"
        return 0
      fi
    fi
    sleep 2
    i=$((i + 1))
  done
  echo "GALAT: local-oracle belum healthy setelah 300 detik. 30 baris terakhir log:" >&2
  dc logs --no-color --no-log-prefix --tail 30 local-oracle >&2
  return 1
}

cmd_start() { # $1=publisher|consumer
  local app=$1 svc jar before i cid st
  compose_env || exit 1
  svc=$(svc_of "$app")
  if [ "$app" = publisher ]; then
    jar=$DSS_PUB_JAR
  else
    jar=$DSS_CON_JAR
  fi
  if [ ! -f "$jar" ]; then
    echo "GALAT: JAR $app belum ada ($jar); jalankan: apps.sh build" >&2
    exit 1
  fi
  if is_running_svc "$svc"; then
    echo "GALAT: $app sudah berjalan (container $svc, project $DSS_PROJECT)" >&2
    exit 1
  fi
  before=$(started_count "$app")
  if [ "$app" = publisher ]; then
    dc up -d --no-deps "$svc" || exit 1
  else
    dc up -d "$svc" || exit 1
  fi
  i=0
  while [ "$i" -lt 60 ]; do
    if [ "$(started_count "$app")" -gt "$before" ]; then
      save_service_log "$app"
      echo "OK: $app berjalan (container $svc, project $DSS_PROJECT)"
      return 0
    fi
    cid=$(dc ps -a -q "$svc" 2>/dev/null | head -1)
    if [ -n "$cid" ]; then
      st=$(docker inspect -f '{{.State.Status}}' "$cid" 2>/dev/null)
      if [ "$st" = exited ] || [ "$st" = dead ]; then
        break
      fi
    fi
    sleep 2
    i=$((i + 1))
  done
  echo "GALAT: $app gagal start dalam 120 detik. 30 baris terakhir log:" >&2
  dc logs --no-color --no-log-prefix --tail 30 "$svc" >&2
  return 1
}

stop_one() { # $1=publisher|consumer
  local svc
  svc=$(svc_of "$1")
  if ! is_running_svc "$svc"; then
    echo "$1: sudah berhenti"
    return 0
  fi
  dc stop "$svc" || return 1
  save_service_log "$1"
  echo "$1: dihentikan"
}

cmd_status() {
  local n=0 a svc running
  compose_env || exit 1
  running=$(dc ps --status running --services 2>/dev/null)
  for a in publisher consumer; do
    svc=$(svc_of "$a")
    if printf '%s\n' "$running" | grep -qx "$svc"; then
      echo "$a: BERJALAN"
      n=$((n + 1))
    else
      echo "$a: BERHENTI"
    fi
  done
  echo "BERJALAN=$n"
}

cmd_logs() {
  compose_env || exit 1
  save_service_log publisher
  save_service_log consumer
}

cmd_resync() {
  local n log rc
  compose_env || exit 1
  if [ ! -f "$DSS_PUB_JAR" ]; then
    echo "GALAT: JAR publisher belum ada ($DSS_PUB_JAR); jalankan: apps.sh build" >&2
    exit 1
  fi
  n=$(ls "$OUT_DIR"/resync-*.log 2>/dev/null | wc -l | tr -d ' ')
  n=$((n + 1))
  log="$OUT_DIR/resync-$n.log"
  case "${1:-}" in
    --id)
      [ -n "${2:-}" ] || usage
      safe_id "$2" || { echo "GALAT: id tidak aman" >&2; exit 2; }
      set -- "--sync.resync.enabled=true" "--sync.resync.dock-ship-id=$2"
      ;;
    --harbor)
      [ "${2:-}" = "--since" ] && [ -n "${3:-}" ] || usage
      set -- "--sync.resync.enabled=true" "--sync.resync.branch-id=$(_num "$E2E_BRANCH_ID")" \
        "--sync.resync.harbor-id=$(_num "$E2E_HARBOR_ID")" "--sync.resync.updated-since=$3"
      ;;
    *) usage ;;
  esac
  echo "resync: log $log"
  dc run --rm --no-deps -T cloud-publisher "$@" > "$log" 2>&1
  rc=$?
  grep 'Resync selesai' "$log"
  echo "resync: exit code $rc"
  return "$rc"
}

cmd_net() { # $1=disconnect|connect $2=publisher
  local action=$1 app=${2:-} svc cid net
  [ "$app" = publisher ] || usage
  compose_env || exit 1
  svc=$(svc_of "$app")
  cid=$(dc ps -q "$svc" 2>/dev/null | head -1)
  if [ -z "$cid" ]; then
    echo "GALAT: container $svc tidak sedang berjalan (project $DSS_PROJECT)" >&2
    exit 1
  fi
  net="${DSS_PROJECT}_default"
  docker network "$action" "$net" "$cid" || exit 1
  echo "OK: $app network $action ($net)"
}

cmd_restarts() {
  local rp rc
  compose_env || exit 1
  rp=$(container_restart_count cloud-publisher)
  rc=$(container_restart_count local-consumer)
  echo "publisher: $rp"
  echo "consumer: $rc"
  echo "$((rp + rc))"
}

cmd_down() {
  compose_env || exit 1
  dc down -v
}

cmd_config() {
  compose_env || exit 1
  dc config -q
}

[ $# -ge 1 ] || usage
case "$1" in
  build) cmd_build ;;
  up-db) cmd_up_db ;;
  status) cmd_status ;;
  logs) cmd_logs ;;
  start)
    case "${2:-}" in publisher|consumer) cmd_start "$2" ;; *) usage ;; esac
    ;;
  stop)
    compose_env || exit 1
    case "${2:-}" in
      publisher|consumer) stop_one "$2" ;;
      all)
        rc=0
        stop_one consumer || rc=1
        stop_one publisher || rc=1
        exit "$rc"
        ;;
      *) usage ;;
    esac
    ;;
  resync) shift; cmd_resync "$@" ;;
  net-off) cmd_net disconnect "${2:-}" ;;
  net-on) cmd_net connect "${2:-}" ;;
  restarts) cmd_restarts ;;
  down) cmd_down ;;
  config) cmd_config ;;
  *) usage ;;
esac
