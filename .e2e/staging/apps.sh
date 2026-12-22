#!/bin/bash
# apps.sh — build, start/stop, status, dan resync aplikasi untuk e2e staging.
#   apps.sh build
#   apps.sh start publisher|consumer
#   apps.sh stop publisher|consumer|all
#   apps.sh status                              baris terakhir BERJALAN=<n>
#   apps.sh resync --id <id>
#   apps.sh resync --harbor --since <yyyy-MM-ddTHH:mm:ss>
# Aplikasi dijalankan dengan PropertiesLauncher (JAR TIBCO dibaca lewat -Dloader.path), bukan "java -jar",
# dan selalu dengan -Duser.timezone=Asia/Jakarta (aplikasi menolak start bila zona waktu JVM berbeda).
set -u
cd "$(dirname "$0")/../.." || exit 2
# shellcheck source=lib.sh
. .e2e/staging/lib.sh

usage() {
  echo "pemakaian: apps.sh build | start publisher|consumer | stop publisher|consumer|all | status | resync --id <id> | resync --harbor --since <waktu>" >&2
  exit 2
}

jar_of() { # $1=publisher|consumer
  local mod
  case "$1" in
    publisher) mod=cloud-publisher ;;
    consumer) mod=local-consumer ;;
    *) return 1 ;;
  esac
  ls "$mod"/target/"$mod"-*-SNAPSHOT.jar 2>/dev/null | head -1
}

pid_file() { echo "$OUT_DIR/$1.pid"; }
log_file() { echo "$OUT_DIR/$1.log"; }

# Hidup bila pid-file ada, proses ada, dan perintahnya PropertiesLauncher
is_running() { # $1=publisher|consumer
  local pf pid cmd
  pf=$(pid_file "$1")
  [ -f "$pf" ] || return 1
  pid=$(cat "$pf")
  [ -n "$pid" ] || return 1
  cmd=$(ps -p "$pid" -o command= 2>/dev/null)
  case "$cmd" in
    *PropertiesLauncher*) return 0 ;;
  esac
  return 1
}

cmd_status() {
  local n=0 a pid
  for a in publisher consumer; do
    if is_running "$a"; then
      pid=$(cat "$(pid_file "$a")")
      echo "$a: BERJALAN (pid $pid)"
      n=$((n + 1))
    else
      echo "$a: BERHENTI"
    fi
  done
  echo "BERJALAN=$n"
}

cmd_build() {
  setup_tools
  mvn -B -DskipTests package
}

# Variabel lingkungan aplikasi; dipanggil di dalam subshell agar tidak bocor ke shell pemanggil.
export_app_env() { # $1=publisher|consumer
  if [ "$1" = publisher ]; then
    export SPRING_DATASOURCE_URL="jdbc:mysql://$DEV_DB_HOST:$DEV_DB_PORT/$DEV_DB_NAME"
    export SPRING_DATASOURCE_USERNAME="$DEV_DB_USER"
    export SPRING_DATASOURCE_PASSWORD="$DEV_DB_PASSWORD"
    export PUBLISHER_STUCK_CHECK_DELAY_MS=10000
    export PUBLISHER_PROCESSING_TIMEOUT_SECONDS=60
  else
    export SPRING_DATASOURCE_URL="jdbc:mysql://$LOCAL_DB_HOST:$LOCAL_DB_PORT/$LOCAL_DB_NAME"
    export SPRING_DATASOURCE_USERNAME="$LOCAL_DB_USER"
    export SPRING_DATASOURCE_PASSWORD="$LOCAL_DB_PASSWORD"
    export SITE_BRANCH_ID="$E2E_BRANCH_ID"
    export SITE_HARBOR_ID="$E2E_HARBOR_ID"
    export DOCK_SHIP_ERROR_QUEUE
    DOCK_SHIP_ERROR_QUEUE=$(error_queue)
  fi
  export JMS_JNDI_INITIAL_CONTEXT_FACTORY JMS_JNDI_PROVIDER_URL JMS_JNDI_CONNECTION_FACTORY
  export JMS_USERNAME="${JMS_USERNAME:-}" JMS_PASSWORD="${JMS_PASSWORD:-}"
  export JMS_JNDI_EXTRA_PROPERTIES_FILE="${JMS_JNDI_EXTRA_PROPERTIES_FILE:-}"
}

started_count() { # $1=publisher|consumer ; jumlah baris "Started ..." di log
  local f c
  f=$(log_file "$1")
  if [ ! -f "$f" ]; then
    echo 0
    return
  fi
  case "$1" in
    publisher) c=$(grep -c 'Started CloudPublisherApplication' "$f") ;;
    *) c=$(grep -c 'Started LocalConsumerApplication' "$f") ;;
  esac
  echo "${c:-0}"
}

cmd_start() { # $1=publisher|consumer
  local app=$1 jar log pid before i
  load_env || exit 1
  jar=$(jar_of "$app")
  if [ -z "$jar" ]; then
    echo "GALAT: JAR $app belum ada; jalankan: apps.sh build" >&2
    exit 1
  fi
  if is_running "$app"; then
    echo "GALAT: $app sudah berjalan (pid $(cat "$(pid_file "$app")"))" >&2
    exit 1
  fi
  log=$(log_file "$app")
  before=$(started_count "$app")
  printf '=== apps.sh start %s %s ===\n' "$app" "$(date '+%Y-%m-%dT%H:%M:%S')" >> "$log"
  (
    export_app_env "$app"
    nohup java -Duser.timezone=Asia/Jakarta -Dloader.path="$EMS_LIB_DIR" -cp "$jar" org.springframework.boot.loader.launch.PropertiesLauncher \
      < /dev/null >> "$log" 2>&1 &
    echo $! > "$(pid_file "$app")"
  )
  pid=$(cat "$(pid_file "$app")")
  i=0
  while [ "$i" -lt 60 ]; do
    if [ "$(started_count "$app")" -gt "$before" ]; then
      echo "OK: $app berjalan (pid $pid), log $log"
      return 0
    fi
    if ! kill -0 "$pid" 2>/dev/null; then
      break
    fi
    sleep 2
    i=$((i + 1))
  done
  echo "GALAT: $app gagal start dalam 120 detik. 30 baris terakhir log:" >&2
  tail -30 "$log" >&2
  return 1
}

stop_one() { # $1=publisher|consumer
  local pid i
  if ! is_running "$1"; then
    echo "$1: sudah berhenti"
    rm -f "$(pid_file "$1")"
    return 0
  fi
  pid=$(cat "$(pid_file "$1")")
  kill "$pid"
  i=0
  while [ "$i" -lt 30 ]; do
    if ! kill -0 "$pid" 2>/dev/null; then
      break
    fi
    sleep 1
    i=$((i + 1))
  done
  if kill -0 "$pid" 2>/dev/null; then
    echo "GALAT: $1 (pid $pid) belum berhenti setelah 30 detik" >&2
    return 1
  fi
  rm -f "$(pid_file "$1")"
  echo "$1: dihentikan"
}

cmd_resync() {
  local jar n log rc
  load_env || exit 1
  jar=$(jar_of publisher)
  if [ -z "$jar" ]; then
    echo "GALAT: JAR publisher belum ada; jalankan: apps.sh build" >&2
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
  (
    export_app_env publisher
    java -Duser.timezone=Asia/Jakarta -Dloader.path="$EMS_LIB_DIR" -cp "$jar" org.springframework.boot.loader.launch.PropertiesLauncher "$@" > "$log" 2>&1
  )
  rc=$?
  grep 'Resync selesai' "$log"
  echo "resync: exit code $rc"
  return "$rc"
}

[ $# -ge 1 ] || usage
case "$1" in
  build) cmd_build ;;
  status) cmd_status ;;
  start)
    case "${2:-}" in publisher|consumer) cmd_start "$2" ;; *) usage ;; esac
    ;;
  stop)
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
  *) usage ;;
esac
