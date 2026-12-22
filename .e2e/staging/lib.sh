#!/bin/bash
# lib.sh — fungsi bersama harness e2e staging (DB dev ASDP + EMS staging). Di-source oleh skrip lain.
# Semua path relatif ke root repo. Nilai rahasia tidak pernah dicetak.
set -u
cd "$(dirname "${BASH_SOURCE[0]}")/../.." || exit 2

STAGING_DIR=.e2e/staging
# Tiga variabel di bawah hanya diubah oleh rehearsal.sh (latihan lokal); default = lingkungan nyata.
OUT_DIR=${E2E_OUT_DIR:-$STAGING_DIR/out}
ENV_FILE=${E2E_ENV_FILE:-$STAGING_DIR/staging.env}
DDL_DEV_FILE=${E2E_DDL_FILE:-docs/ddl/dock_ship-dev.sql}
MIG_CLOUD=cloud-publisher/src/main/resources/db/migration
MIG_LOCAL=local-consumer/src/main/resources/db/migration

# 26 kolom kontrak: persis urutan kolom INSERT di DockShipSynchronizer.java
CONTRACT_COLUMNS="id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,gs_shift,gs_regu,gs_rekap,dock_time,created_at,pend_hewan,pend_curah,pend_pos,updated_at,id_pkk,approved_by_operator,manifest_approved_at,manifest_document_url,approve_manifest,tootlip"

# Semua variabel di staging.env.example kecuali JMS_JNDI_EXTRA_PROPERTIES_FILE, JMS_USERNAME, JMS_PASSWORD
REQUIRED_VARS="DEV_DB_HOST DEV_DB_PORT DEV_DB_NAME DEV_DB_USER DEV_DB_PASSWORD LOCAL_DB_HOST LOCAL_DB_PORT LOCAL_DB_NAME LOCAL_DB_USER LOCAL_DB_PASSWORD E2E_BRANCH_ID E2E_HARBOR_ID JMS_JNDI_INITIAL_CONTEXT_FACTORY JMS_JNDI_PROVIDER_URL JMS_JNDI_CONNECTION_FACTORY EMS_LIB_DIR"

mkdir -p "$OUT_DIR"
chmod 700 "$OUT_DIR"

# ---- alat: mysql-client (keg-only di Homebrew) dan Java 17 (AGENTS.md §4)
setup_tools() {
  local p jh
  if ! command -v mysql >/dev/null 2>&1; then
    if command -v brew >/dev/null 2>&1; then
      p=$(brew --prefix mysql-client 2>/dev/null)
      if [ -n "$p" ] && [ -d "$p/bin" ]; then
        PATH="$p/bin:$PATH"
        export PATH
      fi
    fi
  fi
  if command -v brew >/dev/null 2>&1; then
    jh=$(brew --prefix openjdk@17 2>/dev/null)
    if [ -n "$jh" ] && [ -d "$jh" ]; then
      JAVA_HOME=$jh
      PATH="$JAVA_HOME/bin:$PATH"
      export JAVA_HOME PATH
    fi
  fi
}

# ---- staging.env
# Membaca KEY=nilai (bukan source, jadi $ dan spasi aman). Return 1 bila file tidak ada.
read_env_file() {
  local line key val
  [ -f "$ENV_FILE" ] || return 1
  while IFS= read -r line || [ -n "$line" ]; do
    line=${line%$'\r'}
    case "$line" in
      ''|'#'*) continue ;;
      *=*) ;;
      *) continue ;;
    esac
    key=${line%%=*}
    val=${line#*=}
    case "$val" in
      \'*\') val=${val#\'}; val=${val%\'} ;;
      \"*\") val=${val#\"}; val=${val%\"} ;;
    esac
    case "$key" in
      ''|*[!A-Za-z0-9_]*) continue ;;
    esac
    export "$key=$val"
  done < "$ENV_FILE"
  return 0
}

# Cetak nama variabel wajib yang kosong (hanya nama, tidak pernah nilai), dipisah spasi.
env_missing() {
  local v val out=""
  for v in $REQUIRED_VARS; do
    eval "val=\${$v:-}"
    if [ -z "$val" ]; then
      out="$out $v"
    fi
  done
  echo "${out# }"
}

write_cnf() { # $1=nama $2=host $3=port $4=user $5=password $6=database
  local f="$OUT_DIR/$1.cnf" pw
  pw=$(printf '%s' "$5" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g')
  (
    umask 077
    {
      printf '[client]\n'
      printf 'host=%s\n' "$2"
      printf 'port=%s\n' "$3"
      printf 'user=%s\n' "$4"
      printf 'password="%s"\n' "$pw"
      printf 'database=%s\n' "$6"
    } > "$f"
  )
  chmod 600 "$f"
}

write_cnfs() {
  write_cnf dev "$DEV_DB_HOST" "$DEV_DB_PORT" "$DEV_DB_USER" "$DEV_DB_PASSWORD" "$DEV_DB_NAME"
  write_cnf local "$LOCAL_DB_HOST" "$LOCAL_DB_PORT" "$LOCAL_DB_USER" "$LOCAL_DB_PASSWORD" "$LOCAL_DB_NAME"
}

# Gagal jelas bila staging.env tidak ada atau ada variabel wajib kosong.
load_env() {
  local miss
  setup_tools
  if ! read_env_file; then
    echo "GALAT: $ENV_FILE tidak ada. Salin dari staging.env.example lalu isi." >&2
    return 1
  fi
  miss=$(env_missing)
  if [ -n "$miss" ]; then
    echo "GALAT: variabel wajib di staging.env masih kosong: $miss" >&2
    return 1
  fi
  case "$E2E_BRANCH_ID$E2E_HARBOR_ID" in
    *[!0-9]*) echo "GALAT: E2E_BRANCH_ID dan E2E_HARBOR_ID harus angka" >&2; return 1 ;;
  esac
  write_cnfs
  return 0
}

# ---- akses DB (password hanya lewat --defaults-extra-file, tidak pernah di argumen)
_mysql() { # $1=dev|local; sisanya argumen mysql
  local n=$1
  shift
  mysql --defaults-extra-file="$OUT_DIR/$n.cnf" --protocol=TCP "$@"
}
sql_db() { _mysql "$1" -N -B -e "$2"; }          # $1=dev|local $2=sql
sql_raw() { _mysql "$1" -N -B -r -e "$2"; }      # tanpa escape newline (untuk SHOW CREATE TABLE)
sql_in() { _mysql "$1" -N -B; }                  # SQL dari stdin
sql_dev() { sql_db dev "$1"; }
sql_local() { sql_db local "$1"; }

# ---- pelabuhan uji
_num() { echo $((10#$1)); }
test_queue() { printf 'FERIZY.DOCK_SHIP.BRANCH.%03d.HARBOR.%03d' "$(_num "$E2E_BRANCH_ID")" "$(_num "$E2E_HARBOR_ID")"; }
# Pelabuhan asal baris sumber. Default = pelabuhan uji; E2E_SOURCE_BRANCH_ID/E2E_SOURCE_HARBOR_ID (opsional,
# deviasi K6 atas permintaan Akbar) memungkinkan baris disalin dari pelabuhan lain lalu dipindah ke pelabuhan uji.
src_where() {
  echo "branch_id=$(_num "${E2E_SOURCE_BRANCH_ID:-$E2E_BRANCH_ID}") AND harbor_id=$(_num "${E2E_SOURCE_HARBOR_ID:-$E2E_HARBOR_ID}")"
}
src_differs() {
  [ -n "${E2E_SOURCE_BRANCH_ID:-}" ] && [ -n "${E2E_SOURCE_HARBOR_ID:-}" ] || return 1
  [ "$(_num "$E2E_SOURCE_BRANCH_ID")" != "$(_num "$E2E_BRANCH_ID")" ] || [ "$(_num "$E2E_SOURCE_HARBOR_ID")" != "$(_num "$E2E_HARBOR_ID")" ]
}
error_queue() { printf 'FERIZY.DOCK_SHIP.ERROR.BRANCH.%03d.HARBOR.%03d' "$(_num "$E2E_BRANCH_ID")" "$(_num "$E2E_HARBOR_ID")"; }

# id yang aman diselipkan ke SQL (huruf, angka, titik, garis bawah, strip)
safe_id() {
  case "$1" in
    ''|*[!A-Za-z0-9._-]*) return 1 ;;
  esac
  return 0
}

checksum_sql() { # $1=id
  if ! safe_id "$1"; then
    echo "GALAT: id tidak aman: $1" >&2
    return 1
  fi
  echo "SELECT MD5(CONCAT_WS('|', $CONTRACT_COLUMNS)) FROM dock_ship WHERE id='$1'"
}

# ---- pemeriksaan objek skema (dipakai preflight P8/P9 dan migrate.sh --verify)
# Return 0 = ada, 1 = tidak ada, 2 = query gagal
_count_gt0() { # $1=dev|local $2=sql COUNT
  local n
  if ! n=$(sql_db "$1" "$2" 2>/dev/null); then
    return 2
  fi
  if [ "${n:-0}" -gt 0 ]; then
    return 0
  fi
  return 1
}
db_has_table() { # $1=dev|local $2=tabel
  _count_gt0 "$1" "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='$2'"
}
db_has_column() { # $1=dev|local $2=tabel $3=kolom
  _count_gt0 "$1" "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='$2' AND column_name='$3'"
}
db_has_updated_index() { # indeks pada dock_ship yang kolom pertamanya updated_at
  _count_gt0 "$1" "SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='dock_ship' AND column_name='updated_at' AND seq_in_index=1"
}

VO_BELUM=0
_vo() { # $1=label $2=kode status dari db_has_*
  case "$2" in
    0) echo "ADA   $1" ;;
    1) echo "BELUM $1"; VO_BELUM=$((VO_BELUM + 1)) ;;
    *) echo "GALAT $1 (query gagal)"; VO_BELUM=$((VO_BELUM + 1)) ;;
  esac
}

# Cetak tiap objek ADA/BELUM lalu baris terakhir BELUM=<n>. $1=dev|local
verify_objects() {
  VO_BELUM=0
  if [ "$1" = dev ]; then
    db_has_table dev integration_outbox;                       _vo "tabel integration_outbox" $?
    db_has_column dev integration_outbox processing_started_at; _vo "kolom integration_outbox.processing_started_at" $?
    db_has_table dev integration_poll_checkpoint;               _vo "tabel integration_poll_checkpoint" $?
    db_has_table dev integration_poll_error;                    _vo "tabel integration_poll_error" $?
    db_has_updated_index dev;                                   _vo "index dock_ship dengan kolom pertama updated_at" $?
  else
    db_has_table local dock_ship;                               _vo "tabel dock_ship" $?
    db_has_table local integration_inbox;                       _vo "tabel integration_inbox" $?
    db_has_column local integration_inbox error_message;        _vo "kolom integration_inbox.error_message" $?
    db_has_table local integration_sync_state;                  _vo "tabel integration_sync_state" $?
  fi
  echo "BELUM=$VO_BELUM"
}

# ---- DDL dock_ship
ddl_fetch() { # $1=dev|local ; cetak DDL mentah
  local raw tab
  tab=$(printf '\t')
  if ! raw=$(sql_raw "$1" "SHOW CREATE TABLE dock_ship" 2>/dev/null); then
    return 1
  fi
  printf '%s\n' "$raw" | sed "1s/^dock_ship${tab}//"
}

# Buang bagian yang wajar berbeda antar versi/instalasi server.
normalize_ddl() {
  sed -E \
    -e 's/ AUTO_INCREMENT=[0-9]+//' \
    -e 's/ ROW_FORMAT=[A-Za-z]+//' \
    -e 's/ USING BTREE//' \
    -e 's#/\*![0-9]+ [^*]*\*/##g' \
    -e 's/ DEFAULT CHARSET=[A-Za-z0-9_]+//' \
    -e 's/ CHARSET=[A-Za-z0-9_]+//' \
    -e 's/ COLLATE=[A-Za-z0-9_]+//' \
    -e 's/ CHARACTER SET [A-Za-z0-9_]+//g' \
    -e 's/ COLLATE [A-Za-z0-9_]+//g' \
    -e 's/CONSTRAINT `[^`]*`/CONSTRAINT/' \
    -e 's/(tinyint|smallint|mediumint|bigint|int)\([0-9]+\)/\1/g' \
    -e '/^  KEY /d' \
    -e 's/,[[:space:]]*$//' \
    -e 's/[[:space:]]+$//' \
    | tr 'A-Z' 'a-z' \
    | sed -E -e 's/current_timestamp\(\)/current_timestamp/g' -e "s/default '([0-9.]+)'/default \\1/g"
}

# Cetak TIDAK_ADA | SAMA | BEDA (diff ke out/ddl.diff). Return 2 bila gagal membaca.
local_ddl_status() {
  local rc a b
  db_has_table local dock_ship
  rc=$?
  if [ "$rc" -eq 1 ]; then
    echo TIDAK_ADA
    return 0
  fi
  if [ "$rc" -ne 0 ]; then
    return 2
  fi
  a=$OUT_DIR/ddl-dev.norm
  b=$OUT_DIR/ddl-local.norm
  if ! ddl_fetch dev | normalize_ddl > "$a"; then
    return 2
  fi
  if ! ddl_fetch local | normalize_ddl > "$b"; then
    return 2
  fi
  if diff "$a" "$b" > "$OUT_DIR/ddl.diff"; then
    echo SAMA
  else
    echo BEDA
  fi
  return 0
}

# ---- state skenario
STATE_FILE=$OUT_DIR/state.env
state_set() { # $1=KEY $2=nilai
  local tmp="$STATE_FILE.tmp"
  if [ -f "$STATE_FILE" ]; then
    grep -v "^$1=" "$STATE_FILE" > "$tmp"
  else
    : > "$tmp"
  fi
  printf "%s='%s'\n" "$1" "$2" >> "$tmp"
  mv "$tmp" "$STATE_FILE"
}
state_load() {
  if [ -f "$STATE_FILE" ]; then
    # shellcheck disable=SC1090
    . "$STATE_FILE"
  fi
}

new_uuid() { uuidgen | tr 'A-Z' 'a-z'; }

# ---- pembantu mode Docker (project compose)
compose_project() { echo "${E2E_COMPOSE_PROJECT:-dss-e2e}"; }

docker_host() {
  case "$1" in
    127.0.0.1|localhost) echo "host.docker.internal" ;;
    *) echo "$1" ;;
  esac
}

docker_jms_url() {
  printf '%s' "$1" | sed -E 's#(://)(127\.0\.0\.1|localhost)(:|/|,|$)#\1host.docker.internal\3#g'
}

refresh_logs() {
  bash .e2e/staging/apps.sh logs >/dev/null 2>&1
}

compose_service_cid() { # $1=nama service compose
  docker ps -a --filter "label=com.docker.compose.project=$(compose_project)" --filter "label=com.docker.compose.service=$1" -q 2>/dev/null | head -1
}

local_mysql_running() {
  local cid st
  cid=$(compose_service_cid local-mysql)
  [ -n "$cid" ] || return 1
  st=$(docker inspect -f '{{.State.Status}}' "$cid" 2>/dev/null)
  [ "$st" = running ]
}

container_restart_count() { # $1=nama service compose
  local cid rc
  cid=$(compose_service_cid "$1")
  if [ -z "$cid" ]; then
    echo 0
    return 0
  fi
  rc=$(docker inspect -f '{{.RestartCount}}' "$cid" 2>/dev/null)
  echo "${rc:-0}"
}
