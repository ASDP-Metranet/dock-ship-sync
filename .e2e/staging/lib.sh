#!/bin/bash
# lib.sh — fungsi bersama harness e2e staging (Oracle dev ASDP + EMS staging). Di-source oleh skrip lain.
# Semua path relatif ke root repo. Nilai rahasia tidak pernah dicetak atau ditulis ke file/argumen perintah.
set -u
cd "$(dirname "${BASH_SOURCE[0]}")/../.." || exit 2

STAGING_DIR=.e2e/staging
COMPOSE_FILE=$STAGING_DIR/docker-compose.e2e.yml
# Variabel di bawah bisa diubah oleh rehearsal.sh (latihan lokal); default = lingkungan nyata.
OUT_DIR=${E2E_OUT_DIR:-$STAGING_DIR/out}
ENV_FILE=${E2E_ENV_FILE:-$STAGING_DIR/staging.env}
DDL_ORACLE_FILE=docs/ddl/dock_ship-oracle.sql
MIG_CLOUD=cloud-publisher/src/main/resources/db/migration
MIG_LOCAL=local-consumer/src/main/resources/db/migration

NOW_WIB="CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0))"

# 26 kolom kontrak: persis urutan kolom di DockShipSynchronizer.java dan docs/ddl/dock_ship-oracle.sql
CONTRACT_COLUMNS="id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,gs_shift,gs_regu,gs_rekap,dock_time,created_at,pend_hewan,pend_curah,pend_pos,updated_at,id_pkk,approved_by_operator,manifest_approved_at,manifest_document_url,approve_manifest,tootlip"

# Variabel wajib di luar mode JMS (mode JMS dicek terpisah: mode langsung ATAU mode JNDI lengkap)
REQUIRED_VARS="DEV_DB_HOST DEV_DB_PORT DEV_DB_SERVICE DEV_DB_USER DEV_DB_PASSWORD LOCAL_DB_HOST LOCAL_DB_PORT LOCAL_DB_SERVICE LOCAL_DB_USER LOCAL_DB_PASSWORD LOCAL_DB_ADMIN_PASSWORD E2E_BRANCH_ID E2E_HARBOR_ID EMS_LIB_DIR"

mkdir -p "$OUT_DIR"
chmod 700 "$OUT_DIR"

# ---- alat: Java 17 (AGENTS.md §4)
setup_tools() {
  local jh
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
  local v val out="" has_cls=0 has_url=0
  for v in $REQUIRED_VARS; do
    eval "val=\${$v:-}"
    if [ -z "$val" ]; then
      out="$out $v"
    fi
  done
  [ -n "${JMS_CONNECTION_FACTORY_CLASS:-}" ] && has_cls=1
  [ -n "${JMS_SERVER_URL:-}" ] && has_url=1
  if [ "$has_cls" -ne "$has_url" ]; then
    [ "$has_cls" -eq 0 ] && out="$out JMS_CONNECTION_FACTORY_CLASS"
    [ "$has_url" -eq 0 ] && out="$out JMS_SERVER_URL"
  elif [ "$has_cls" -eq 0 ]; then
    for v in JMS_JNDI_INITIAL_CONTEXT_FACTORY JMS_JNDI_PROVIDER_URL JMS_JNDI_CONNECTION_FACTORY; do
      eval "val=\${$v:-}"
      if [ -z "$val" ]; then
        out="$out $v"
      fi
    done
  fi
  echo "${out# }"
}

# Set nilai default kosong untuk variabel compose agar `docker compose exec` tidak mencetak peringatan.
_export_compose_defaults() {
  export JMS_CONNECTION_FACTORY_CLASS="${JMS_CONNECTION_FACTORY_CLASS:-}"
  export JMS_SERVER_URL="${JMS_SERVER_URL:-}"
  export JMS_JNDI_INITIAL_CONTEXT_FACTORY="${JMS_JNDI_INITIAL_CONTEXT_FACTORY:-}"
  export JMS_JNDI_PROVIDER_URL="${JMS_JNDI_PROVIDER_URL:-}"
  export JMS_JNDI_CONNECTION_FACTORY="${JMS_JNDI_CONNECTION_FACTORY:-}"
  export JMS_USERNAME="${JMS_USERNAME:-}"
  export JMS_PASSWORD="${JMS_PASSWORD:-}"
  export DSS_DEV_DB_URL="${DSS_DEV_DB_URL:-}"
  export DSS_DEV_DB_SCHEMA="${DSS_DEV_DB_SCHEMA:-}"
  export DSS_JMS_SERVER_URL="${DSS_JMS_SERVER_URL:-}"
  export DSS_JMS_PROVIDER_URL="${DSS_JMS_PROVIDER_URL:-}"
  export DSS_JNDI_EXTRA_IN_CONTAINER="${DSS_JNDI_EXTRA_IN_CONTAINER:-}"
  export DSS_PUB_JAR="${DSS_PUB_JAR:-/dev/null}"
  export DSS_CON_JAR="${DSS_CON_JAR:-/dev/null}"
  export DSS_EMS_LIB="${DSS_EMS_LIB:-/dev/null}"
  export DSS_JNDI_EXTRA_FILE="${DSS_JNDI_EXTRA_FILE:-/dev/null}"
  export DSS_ERROR_QUEUE="${DSS_ERROR_QUEUE:-}"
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
  _export_compose_defaults
  return 0
}

# ---- schema Oracle
dev_schema() {
  printf '%s' "${DEV_DB_SCHEMA:-$DEV_DB_USER}" | tr 'a-z' 'A-Z'
}
local_schema() {
  printf '%s' "$LOCAL_DB_USER" | tr 'a-z' 'A-Z'
}

# ---- akses DB lewat sqlplus di dalam container local-oracle (PLAN-3 K13)
# Password hanya dikirim lewat stdin CONNECT, tidak pernah lewat argumen perintah atau file.
_sqlplus_header() { # $1=dev|local $2=csv|raw|ddl
  local target=$1 mode=$2 u pw h p svc sch
  if [ "$target" = dev ]; then
    u=$DEV_DB_USER
    pw=$DEV_DB_PASSWORD
    h=$(docker_host "$DEV_DB_HOST")
    p=$DEV_DB_PORT
    svc=$DEV_DB_SERVICE
    sch=$(dev_schema)
  else
    u=$LOCAL_DB_USER
    pw=$LOCAL_DB_PASSWORD
    h=localhost
    p=1521
    svc=$LOCAL_DB_SERVICE
    sch=$(local_schema)
  fi
  printf '%s\n' "SET DEFINE OFF SQLBLANKLINES ON FEEDBACK OFF HEADING OFF PAGESIZE 0 LINESIZE 32767 TRIMSPOOL ON TRIMOUT ON VERIFY OFF ECHO OFF"
  if [ "$mode" = csv ]; then
    printf '%s\n' "SET MARKUP CSV ON DELIMITER '|' QUOTE OFF"
  elif [ "$mode" = raw ]; then
    printf '%s\n' "SET LONG 100000 LONGCHUNKSIZE 100000"
  fi
  printf '%s\n' "WHENEVER SQLERROR EXIT FAILURE"
  printf '%s\n' "WHENEVER OSERROR EXIT FAILURE"
  printf 'CONNECT %s/"%s"@//%s:%s/%s\n' "$u" "$pw" "$h" "$p" "$svc"
  printf 'ALTER SESSION SET NLS_SORT=BINARY NLS_COMP=BINARY CURRENT_SCHEMA=%s;\n' "$sch"
}

_sqlplus_run() { # $1=dev|local $2=csv|raw|ddl; SQL dari stdin
  local target=$1 mode=$2
  _export_compose_defaults
  if local_oracle_running; then
    {
      _sqlplus_header "$target" "$mode"
      cat
      printf '\nEXIT\n'
    } | docker compose -p "$(compose_project)" -f .e2e/staging/docker-compose.e2e.yml exec -T local-oracle sqlplus -S -L /nolog
  elif [ "$target" = dev ]; then
    {
      _sqlplus_header "$target" "$mode"
      cat
      printf '\nEXIT\n'
    } | docker run --rm -i --entrypoint sqlplus --add-host=host.docker.internal:host-gateway gvenzl/oracle-free:23-slim-faststart -S -L /nolog
  else
    echo "GALAT: container local-oracle tidak berjalan" >&2
    return 1
  fi
}

sql_db() { # $1=dev|local $2=sql
  local sql=$2 out rc
  case "$sql" in
    *';'|*'/') ;;
    *) sql="$sql;" ;;
  esac
  out=$(printf '%s\n' "$sql" | _sqlplus_run "$1" csv)
  rc=$?
  if [ "$rc" -ne 0 ]; then
    printf '%s\n' "$out" >&2
    return "$rc"
  fi
  printf '%s\n' "$out" | sed '/^[[:space:]]*$/d'
}

sql_raw() { # $1=dev|local $2=sql (untuk CLOB / DBMS_METADATA tanpa CSV)
  local sql=$2
  case "$sql" in
    *';'|*'/') ;;
    *) sql="$sql;" ;;
  esac
  printf '%s\n' "$sql" | _sqlplus_run "$1" raw
}

sql_in() { # $1=dev|local; SQL dari stdin (format '/' per PLAN-3 K5)
  _sqlplus_run "$1" ddl
}

sql_dev() { sql_db dev "$1"; }
sql_local() { sql_db local "$1"; }

# ---- pelabuhan uji
_num() { echo $((10#$1)); }
test_queue() { printf 'FERIZY.DOCK_SHIP.BRANCH.%03d.HARBOR.%03d' "$(_num "$E2E_BRANCH_ID")" "$(_num "$E2E_HARBOR_ID")"; }
error_queue() { printf 'FERIZY.DOCK_SHIP.ERROR.BRANCH.%03d.HARBOR.%03d' "$(_num "$E2E_BRANCH_ID")" "$(_num "$E2E_HARBOR_ID")"; }

# id yang aman diselipkan ke SQL (huruf, angka, titik, garis bawah, strip)
safe_id() {
  case "$1" in
    ''|*[!A-Za-z0-9._-]*) return 1 ;;
  esac
  return 0
}

# Checksum 26 kolom kontrak sesuai PLAN-3 §4.6
checksum_sql() { # $1=id
  if ! safe_id "$1"; then
    echo "GALAT: id tidak aman: $1" >&2
    return 1
  fi
  cat <<EOF
SELECT RAWTOHEX(STANDARD_HASH(
  NVL(id,'~')||'|'||NVL(TO_CHAR(branch_id),'~')||'|'||NVL(TO_CHAR(harbor_id),'~')||'|'||
  NVL(TO_CHAR(route_id),'~')||'|'||NVL(TO_CHAR(ship_id),'~')||'|'||NVL(TO_CHAR(dock_id),'~')||'|'||
  NVL(TO_CHAR(dock_price),'~')||'|'||NVL(TO_CHAR(ship_grt),'~')||'|'||NVL(TO_CHAR(bea_call),'~')||'|'||
  NVL(TO_CHAR(bea_sandar),'~')||'|'||NVL(TO_CHAR(bea_kepil),'~')||'|'||NVL(gs_shift,'~')||'|'||
  NVL(gs_regu,'~')||'|'||NVL(TO_CHAR(gs_rekap,'YYYY-MM-DD HH24:MI:SS'),'~')||'|'||
  NVL(TO_CHAR(dock_time,'YYYY-MM-DD HH24:MI:SS'),'~')||'|'||
  NVL(TO_CHAR(created_at,'YYYY-MM-DD HH24:MI:SS'),'~')||'|'||
  NVL(TO_CHAR(pend_hewan),'~')||'|'||NVL(TO_CHAR(pend_curah),'~')||'|'||NVL(TO_CHAR(pend_pos),'~')||'|'||
  NVL(TO_CHAR(updated_at,'YYYY-MM-DD HH24:MI:SS'),'~')||'|'||NVL(id_pkk,'~')||'|'||
  NVL(approved_by_operator,'~')||'|'||
  NVL(TO_CHAR(manifest_approved_at,'YYYY-MM-DD HH24:MI:SS'),'~')||'|'||
  NVL(manifest_document_url,'~')||'|'||NVL(TO_CHAR(approve_manifest),'~')||'|'||
  NVL(TO_CHAR(tootlip),'~'), 'MD5'))
FROM dock_ship WHERE id='$1'
EOF
}

# ---- pemeriksaan objek skema Oracle (dipakai preflight P8/P9 dan migrate.sh --verify)
# Return 0 = ada, 1 = tidak ada, 2 = query gagal
_count_gt0() { # $1=dev|local $2=sql COUNT
  local n
  if ! n=$(sql_db "$1" "$2" 2>/dev/null); then
    return 2
  fi
  n=$(printf '%s' "$n" | tr -d '[:space:]')
  if [ -n "$n" ] && [ "$n" -gt 0 ] 2>/dev/null; then
    return 0
  fi
  return 1
}

_owner_of() { # $1=dev|local
  if [ "$1" = dev ]; then dev_schema; else local_schema; fi
}

db_has_table() { # $1=dev|local $2=tabel
  local own tbl
  own=$(_owner_of "$1")
  tbl=$(printf '%s' "$2" | tr 'a-z' 'A-Z')
  _count_gt0 "$1" "SELECT COUNT(*) FROM all_tables WHERE owner='$own' AND table_name='$tbl'"
}

db_has_updated_index() { # $1=dev|local
  local own
  own=$(_owner_of "$1")
  _count_gt0 "$1" "SELECT COUNT(*) FROM all_indexes WHERE owner='$own' AND index_name='IDX_DOCK_SHIP_UPDATED_AT_ID'"
}

db_has_updated_trigger() { # $1=dev|local
  local own
  own=$(_owner_of "$1")
  _count_gt0 "$1" "SELECT COUNT(*) FROM all_triggers t JOIN all_objects o ON o.owner=t.owner AND o.object_name=t.trigger_name AND o.object_type='TRIGGER' WHERE t.owner='$own' AND t.trigger_name='TRG_DOCK_SHIP_UPDATED_AT' AND t.status='ENABLED' AND o.status='VALID'"
}

db_has_wide_branch() { # $1=dev|local
  local own n
  own=$(_owner_of "$1")
  if ! n=$(sql_db "$1" "SELECT COUNT(*) FROM all_tab_columns WHERE owner='$own' AND table_name='DOCK_SHIP' AND column_name IN ('BRANCH_ID','HARBOR_ID') AND data_precision=10" 2>/dev/null); then
    return 2
  fi
  n=$(printf '%s' "$n" | tr -d '[:space:]')
  if [ -n "$n" ] && [ "$n" -eq 2 ] 2>/dev/null; then
    return 0
  fi
  return 1
}

db_has_outbox_source_changed() { # $1=dev|local
  local own
  own=$(_owner_of "$1")
  _count_gt0 "$1" "SELECT COUNT(*) FROM all_tab_columns WHERE owner='$own' AND table_name='INTEGRATION_OUTBOX' AND column_name='SOURCE_CHANGED_AT'"
}

db_has_outbox_source_changed_index() { # $1=dev|local
  local own
  own=$(_owner_of "$1")
  _count_gt0 "$1" "SELECT COUNT(*) FROM all_indexes WHERE owner='$own' AND index_name='IDX_OUTBOX_SOURCE_CHANGED'"
}

db_has_created_at_default() { # $1=dev|local
  local own
  own=$(_owner_of "$1")
  _count_gt0 "$1" "SELECT COUNT(*) FROM all_tab_columns WHERE owner='$own' AND table_name='DOCK_SHIP' AND column_name='CREATED_AT' AND default_length > 0"
}

VO_BELUM=0
_vo() { # $1=label $2=kode status dari db_has_*
  case "$2" in
    0) echo "ADA $1" ;;
    1) echo "BELUM $1"; VO_BELUM=$((VO_BELUM + 1)) ;;
    *) echo "GALAT $1 (query gagal)"; VO_BELUM=$((VO_BELUM + 1)) ;;
  esac
}

# Cetak tiap objek ADA/BELUM lalu baris terakhir BELUM=<n>. $1=dev|local
verify_objects() {
  VO_BELUM=0
  if [ "$1" = dev ]; then
    db_has_table dev DOCK_SHIP;                    _vo "tabel DOCK_SHIP" $?
    db_has_table dev INTEGRATION_OUTBOX;           _vo "tabel INTEGRATION_OUTBOX" $?
    db_has_table dev INTEGRATION_POLL_CHECKPOINT;  _vo "tabel INTEGRATION_POLL_CHECKPOINT" $?
    db_has_table dev INTEGRATION_POLL_ERROR;       _vo "tabel INTEGRATION_POLL_ERROR" $?
    db_has_updated_index dev;                      _vo "indeks IDX_DOCK_SHIP_UPDATED_AT_ID" $?
    db_has_updated_trigger dev;                    _vo "trigger TRG_DOCK_SHIP_UPDATED_AT" $?
    db_has_wide_branch dev;                        _vo "presisi BRANCH_ID/HARBOR_ID = 10" $?
    db_has_outbox_source_changed dev;              _vo "kolom INTEGRATION_OUTBOX.SOURCE_CHANGED_AT" $?
    db_has_outbox_source_changed_index dev;        _vo "indeks IDX_OUTBOX_SOURCE_CHANGED" $?
    db_has_created_at_default dev;                 _vo "default DOCK_SHIP.CREATED_AT" $?
  else
    db_has_table local DOCK_SHIP;                  _vo "tabel DOCK_SHIP" $?
    db_has_table local INTEGRATION_INBOX;          _vo "tabel INTEGRATION_INBOX" $?
    db_has_table local INTEGRATION_SYNC_STATE;     _vo "tabel INTEGRATION_SYNC_STATE" $?
    db_has_wide_branch local;                      _vo "presisi BRANCH_ID/HARBOR_ID = 10" $?
  fi
  echo "BELUM=$VO_BELUM"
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

local_oracle_running() {
  local cid st
  cid=$(compose_service_cid local-oracle)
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
