#!/bin/bash
# preflight.sh — pemeriksaan lingkungan sebelum e2e Oracle dev + EMS staging. Read-only ke kedua DB.
# Menulis out/preflight.txt, out/id-pattern.txt, dan (bila DOCK_SHIP dev ada) out/ddl-dev-oracle.sql.
# Setiap cek mencetak satu baris "P<n> OK|GAGAL|INFO <keterangan>"; baris terakhir PREFLIGHT_GAGAL=<n>.
set -u
cd "$(dirname "$0")/../.." || exit 2
# shellcheck source=lib.sh
. .e2e/staging/lib.sh

PF_OUT=$OUT_DIR/preflight.txt
: > "$PF_OUT"
FAIL=0
p() { # $1=nomor $2=OK|GAGAL|INFO; sisanya keterangan
  local n=$1 s=$2
  shift 2
  printf '%s %s %s\n' "$n" "$s" "$*" | tee -a "$PF_OUT"
  if [ "$s" = GAGAL ]; then
    FAIL=$((FAIL + 1))
  fi
}
p_lines() { # $1=nomor $2=status; baris dari stdin, satu p per baris
  local line
  while IFS= read -r line; do
    p "$1" "$2" "$line"
  done
}
finish() {
  printf 'PREFLIGHT_GAGAL=%s\n' "$FAIL" | tee -a "$PF_OUT"
  if [ "$FAIL" -eq 0 ]; then
    exit 0
  fi
  exit 1
}

setup_tools

# ---- P1 alat
miss=""
jv=$(java -version 2>&1 | head -1)
case "$jv" in
  *'"17.'*) ;;
  *) miss="$miss java17($jv)" ;;
esac
mv_line=$(mvn -v 2>/dev/null | head -1)
mv_ver=$(printf '%s' "$mv_line" | sed -n 's/^Apache Maven \([0-9][0-9]*\.[0-9][0-9]*\).*/\1/p')
mv_major=${mv_ver%%.*}
mv_minor=${mv_ver#*.}
if [ -z "$mv_ver" ]; then
  miss="$miss mvn(tidak ada)"
elif [ "$mv_major" -lt 3 ] || { [ "$mv_major" -eq 3 ] && [ "$mv_minor" -lt 9 ]; }; then
  miss="$miss mvn>=3.9($mv_ver)"
fi
for t in docker nc unzip; do
  if ! command -v "$t" >/dev/null 2>&1; then
    miss="$miss $t"
  fi
done
if [ -n "$miss" ]; then
  p P1 GAGAL "alat bermasalah:$miss"
else
  p P1 OK "java: $jv; $mv_line; $(docker --version); nc dan unzip ada"
fi

# ---- P2 staging.env
ENV_OK=0
if ! read_env_file; then
  p P2 GAGAL "$ENV_FILE tidak ada"
else
  miss=$(env_missing)
  if [ -n "$miss" ]; then
    p P2 GAGAL "variabel kosong: $miss"
  else
    case "$E2E_BRANCH_ID$E2E_HARBOR_ID" in
      *[!0-9]*) p P2 GAGAL "E2E_BRANCH_ID/E2E_HARBOR_ID bukan angka" ;;
      *)
        if [ -n "${JMS_SERVER_URL:-}" ]; then
          p P2 OK "semua variabel wajib terisi (mode EMS langsung); pelabuhan uji queue=$(test_queue)"
        else
          p P2 OK "semua variabel wajib terisi (mode EMS JNDI); pelabuhan uji queue=$(test_queue)"
        fi
        ENV_OK=1
        ;;
    esac
  fi
fi

if [ "$ENV_OK" -ne 1 ]; then
  for n in P3 P4 P5 P6 P7 P8 P9 P10 P11 P12; do
    p $n GAGAL "dilewati karena P2 gagal"
  done
  finish
fi

_export_compose_defaults
DEV_SCH=$(dev_schema)
DEV_USR_UP=$(printf '%s' "$DEV_DB_USER" | tr 'a-z' 'A-Z')

# ---- P3 JAR EMS
FOUND_CLASS=0
if [ -n "${JMS_CONNECTION_FACTORY_CLASS:-}" ]; then
  TARGET_CLASS=$JMS_CONNECTION_FACTORY_CLASS
else
  TARGET_CLASS=$JMS_JNDI_INITIAL_CONTEXT_FACTORY
fi
FACTORY_CLASS="$(printf '%s' "$TARGET_CLASS" | tr . /).class"
jars=""
has_jakarta=TIDAK
has_javax=TIDAK
if [ -d "$EMS_LIB_DIR" ]; then
  for j in "$EMS_LIB_DIR"/*.jar; do
    [ -f "$j" ] || continue
    jars="$jars $(basename "$j")"
    listing=$(unzip -l "$j" 2>/dev/null)
    if printf '%s\n' "$listing" | grep -q -F "$FACTORY_CLASS"; then
      FOUND_CLASS=1
    fi
    if printf '%s\n' "$listing" | grep -q ' jakarta/jms/'; then
      has_jakarta=ADA
    fi
    if printf '%s\n' "$listing" | grep -q ' javax/jms/'; then
      has_javax=ADA
    fi
  done
fi
if [ "$FOUND_CLASS" -eq 1 ]; then
  p P3 OK "$FACTORY_CLASS ditemukan di $EMS_LIB_DIR"
else
  p P3 GAGAL "tidak ada JAR di $EMS_LIB_DIR yang memuat $FACTORY_CLASS"
fi
p P3 INFO "JAR:${jars:- (tidak ada)}; jakarta/jms: $has_jakarta; javax/jms: $has_javax"

# ---- P4 koneksi DB (Oracle dev & local-oracle)
DEV_OK=0
LOCAL_OK=0
if ! local_oracle_running; then
  p P4 GAGAL "container local-oracle belum berjalan; jalankan: apps.sh up-db"
else
  if v=$(sql_local "SELECT version_full FROM product_component_version FETCH FIRST 1 ROWS ONLY" 2>&1); then
    v=$(printf '%s' "$v" | head -1)
    p P4 OK "DB lokal (local-oracle) terhubung; versi $v"
    LOCAL_OK=1
  else
    p P4 GAGAL "DB lokal tidak terhubung: $(printf '%s' "$v" | head -1)"
  fi
  if v=$(sql_dev "SELECT version_full FROM product_component_version FETCH FIRST 1 ROWS ONLY" 2>&1); then
    v=$(printf '%s' "$v" | head -1)
    major=${v%%.*}
    if [ "$major" = "23" ]; then
      p P4 OK "DB dev Oracle terhubung; versi $v (mayor 23)"
      DEV_OK=1
    else
      p P4 GAGAL "DB dev Oracle versi $v, diharapkan mayor 23"
    fi
  else
    p P4 GAGAL "DB dev Oracle tidak terhubung: $(printf '%s' "$v" | head -1)"
  fi
fi

# ---- P5..P8 DB dev
if [ "$DEV_OK" -eq 1 ]; then
  # P5 DDL dock_ship dev
  if db_has_table dev DOCK_SHIP; then
    cols=$(sql_dev "SELECT LOWER(column_name) FROM all_tab_columns WHERE owner='$DEV_SCH' AND table_name='DOCK_SHIP'" 2>/dev/null)
    ddl_missing=""
    for c in $(echo "$CONTRACT_COLUMNS" | tr ',' ' '); do
      if ! printf '%s\n' "$cols" | grep -qx "$c"; then
        ddl_missing="$ddl_missing $c"
      fi
    done
    if sql_raw dev "SELECT DBMS_METADATA.GET_DDL('TABLE', 'DOCK_SHIP', '$DEV_SCH') FROM dual" > "$OUT_DIR/ddl-dev-oracle.sql" 2>/dev/null; then
      p P5 INFO "DDL DOCK_SHIP dev disimpan di $OUT_DIR/ddl-dev-oracle.sql"
    else
      p P5 INFO "DBMS_METADATA.GET_DDL tidak tersedia untuk akun ini (dilewati)"
    fi
    if [ -n "$ddl_missing" ]; then
      p P5 GAGAL "kolom kontrak tidak ada di DOCK_SHIP dev:$ddl_missing"
    else
      p P5 OK "26 kolom kontrak ada di DOCK_SHIP dev (schema $DEV_SCH)"
    fi
  else
    p P5 INFO "tabel DOCK_SHIP belum ada di DB dev (akan dibuat migrate.sh dev)"
  fi

  # P6 hak akun dev & pola id
  verify_objects dev > "$OUT_DIR/p6-verify.tmp"
  belum=$(sed -n 's/^BELUM=//p' "$OUT_DIR/p6-verify.tmp" | tail -1)
  rm -f "$OUT_DIR/p6-verify.tmp"
  if [ "${belum:-1}" -eq 0 ]; then
    p P6 OK "seluruh objek PLAN-3 di DB dev sudah ada (BELUM=0)"
  else
    privs=$(sql_dev "SELECT privilege FROM session_privs" 2>/dev/null)
    miss_priv=""
    if [ "$DEV_SCH" = "$DEV_USR_UP" ]; then
      for req in "CREATE TABLE" "CREATE TRIGGER" "CREATE SEQUENCE"; do
        if ! printf '%s\n' "$privs" | grep -qx "$req"; then
          miss_priv="$miss_priv [$req]"
        fi
      done
    else
      for req in "CREATE ANY TABLE" "CREATE ANY TRIGGER" "CREATE ANY SEQUENCE"; do
        if ! printf '%s\n' "$privs" | grep -qx "$req"; then
          miss_priv="$miss_priv [$req]"
        fi
      done
    fi
    if [ -z "$miss_priv" ]; then
      p P6 OK "akun DB dev memiliki hak pembuatan objek di schema $DEV_SCH"
    else
      p P6 GAGAL "hak akun DB dev kurang untuk schema $DEV_SCH:$miss_priv"
    fi
  fi

  if db_has_table dev DOCK_SHIP; then
    cnt=$(sql_dev "SELECT COUNT(*) FROM dock_ship" 2>/dev/null | tr -d '[:space:]')
    if [ "${cnt:-0}" -eq 0 ]; then
      pola=ANGKA
      p P6 INFO "tabel DOCK_SHIP dev kosong (0 baris); pola id uji: $pola (23 digit)"
    else
      nn=$(sql_dev "SELECT COUNT(*) FROM dock_ship WHERE REGEXP_LIKE(id, '^[0-9]{23}\$')" 2>/dev/null | tr -d '[:space:]')
      if [ $(( ${nn:-0} * 100 / cnt )) -ge 90 ]; then
        pola=ANGKA
      else
        pola=LAINNYA
      fi
      p P6 INFO "pola id DOCK_SHIP dev: $pola ($nn/$cnt cocok 23 digit)"
    fi
  else
    pola=ANGKA
    p P6 INFO "tabel DOCK_SHIP belum ada; pola id uji default: $pola (23 digit)"
  fi
  printf '%s\n' "$pola" > "$OUT_DIR/id-pattern.txt"

  # P7 aktivitas 1 jam / 24 jam (INFO)
  if db_has_table dev DOCK_SHIP; then
    a1=$(sql_dev "SELECT COUNT(*) || ' / ' || COUNT(DISTINCT branch_id || '-' || harbor_id) FROM dock_ship WHERE updated_at >= $NOW_WIB - NUMTODSINTERVAL(3600, 'SECOND')" 2>/dev/null)
    a24=$(sql_dev "SELECT COUNT(*) || ' / ' || COUNT(DISTINCT branch_id || '-' || harbor_id) FROM dock_ship WHERE updated_at >= $NOW_WIB - NUMTODSINTERVAL(86400, 'SECOND')" 2>/dev/null)
    p P7 INFO "baris DOCK_SHIP berubah 1 jam terakhir / pasangan (branch,harbor): ${a1:-0 / 0}"
    p P7 INFO "baris DOCK_SHIP berubah 24 jam terakhir / pasangan (branch,harbor): ${a24:-0 / 0}"
  else
    p P7 INFO "tabel DOCK_SHIP belum ada di DB dev (aktivitas 0)"
  fi

  # P8 objek migrasi di DB dev
  verify_objects dev | p_lines P8 INFO
else
  for n in P5 P6 P7 P8; do
    p $n GAGAL "dilewati karena DB dev tidak terhubung"
  done
fi

# ---- P9 objek DB lokal
if [ "$LOCAL_OK" -eq 1 ]; then
  verify_objects local | p_lines P9 INFO
else
  p P9 GAGAL "dilewati karena koneksi DB lokal gagal"
fi

# ---- P10 port EMS
ems_ok=0
ems_list=""
if [ -n "${JMS_SERVER_URL:-}" ]; then
  ems_raw_urls=$JMS_SERVER_URL
else
  ems_raw_urls=$JMS_JNDI_PROVIDER_URL
fi
urls=$(printf '%s' "$ems_raw_urls" | tr ',' ' ')
for u in $urls; do
  hp=${u#*://}
  hp=${hp%%/*}
  host=${hp%%:*}
  port=${hp##*:}
  if nc -z -w 5 "$host" "$port" >/dev/null 2>&1; then
    ems_ok=1
    ems_list="$ems_list $host:$port(terjangkau)"
  else
    ems_list="$ems_list $host:$port(TIDAK terjangkau)"
  fi
done
if [ "$ems_ok" -eq 1 ]; then
  p P10 OK "EMS:$ems_list"
else
  p P10 GAGAL "EMS tidak terjangkau:$ems_list"
fi

# ---- P11 Docker Compose v2 & memori Docker >= 4 GiB
DOCKER_OK=0
if dcv=$(docker compose version 2>&1) && mem_bytes=$(docker info --format '{{.MemTotal}}' 2>/dev/null); then
  mem_gib=$(( ${mem_bytes:-0} / 1073741824 ))
  if [ "${mem_bytes:-0}" -ge 4000000000 ]; then
    p P11 OK "$dcv; memori Docker ~${mem_gib} GiB (>= 4 GiB)"
    DOCKER_OK=1
  else
    p P11 GAGAL "$dcv; memori Docker ~${mem_gib} GiB (< 4 GiB)"
  fi
else
  p P11 GAGAL "Docker Desktop / docker compose v2 tidak siap"
fi

# ---- P12 konektivitas DB dev & EMS dari container local-oracle
if [ "$DOCKER_OK" -eq 1 ] && local_oracle_running; then
  p12_probe() { # $1=host $2=port
    docker compose -p "$(compose_project)" -f "$COMPOSE_FILE" exec -T local-oracle \
      bash -c 'timeout 5 bash -c "exec 3<>/dev/tcp/$1/$2"' _ "$1" "$2" >/dev/null 2>&1
  }
  p12_fail=""
  p12_dev_h=$(docker_host "$DEV_DB_HOST")
  p12_dev_p=$DEV_DB_PORT
  if p12_probe "$p12_dev_h" "$p12_dev_p"; then
    p12_dev_desc="DB dev $p12_dev_h:$p12_dev_p(terjangkau)"
  else
    p12_fail="$p12_fail DB-dev($p12_dev_h:$p12_dev_p)"
    p12_dev_desc=""
  fi
  p12_ems_ok=0
  p12_ems_list=""
  p12_ems_urls=$(docker_jms_url "$ems_raw_urls" | tr ',' ' ')
  for u in $p12_ems_urls; do
    hp=${u#*://}
    hp=${hp%%/*}
    host=${hp%%:*}
    port=${hp##*:}
    if p12_probe "$host" "$port"; then
      p12_ems_ok=1
      p12_ems_list="$p12_ems_list $host:$port(terjangkau)"
    else
      p12_ems_list="$p12_ems_list $host:$port(TIDAK terjangkau)"
    fi
  done
  if [ "$p12_ems_ok" -ne 1 ]; then
    p12_fail="$p12_fail EMS(${p12_ems_list# })"
  fi
  if [ -z "$p12_fail" ]; then
    p P12 OK "dari local-oracle: $p12_dev_desc; EMS:$p12_ems_list"
  else
    p P12 GAGAL "dari local-oracle tidak terjangkau:$p12_fail"
  fi
else
  p P12 GAGAL "dilewati karena Docker atau local-oracle belum siap"
fi

finish
