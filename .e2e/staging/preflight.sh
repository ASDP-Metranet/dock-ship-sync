#!/bin/bash
# preflight.sh — pemeriksaan lingkungan sebelum e2e DB dev + EMS staging. Read-only ke kedua DB.
# Menulis out/preflight.txt, out/source-id.txt, out/id-pattern.txt dan docs/ddl/dock_ship-dev.sql.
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
for t in mysql nc unzip; do
  if ! command -v "$t" >/dev/null 2>&1; then
    miss="$miss $t"
  fi
done
if [ -n "$miss" ]; then
  p P1 GAGAL "alat bermasalah:$miss"
else
  p P1 OK "java: $jv; $mv_line; $(mysql --version | sed 's/ *Distrib.*//'); nc dan unzip ada"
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
      *) p P2 OK "semua variabel wajib terisi; pelabuhan uji queue=$(test_queue)"; ENV_OK=1 ;;
    esac
  fi
fi

if [ "$ENV_OK" -ne 1 ]; then
  for n in P3 P4 P5 P6 P7 P8 P9 P10 P11 P12; do
    p $n GAGAL "dilewati karena P2 gagal"
  done
  finish
fi

write_cnfs
B=$(_num "$E2E_BRANCH_ID")
H=$(_num "$E2E_HARBOR_ID")

# ---- P3 JAR EMS
FOUND_CLASS=0
# Latihan lokal (E2E_REHEARSAL=1) memakai Artemis; lingkungan nyata wajib memuat class TIBCO.
if [ "${E2E_REHEARSAL:-0}" = 1 ]; then
  FACTORY_CLASS="$(printf '%s' "$JMS_JNDI_INITIAL_CONTEXT_FACTORY" | tr . /).class"
else
  FACTORY_CLASS="com/tibco/tibjms/naming/TibjmsInitialContextFactory.class"
fi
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

# ---- P4 koneksi DB
DEV_OK=0
LOCAL_OK=0
if v=$(sql_dev "SELECT VERSION()" 2>&1); then
  p P4 OK "DB dev $DEV_DB_HOST:$DEV_DB_PORT/$DEV_DB_NAME versi server $v"
  DEV_OK=1
else
  p P4 GAGAL "DB dev tidak terhubung: $(printf '%s' "$v" | head -1)"
fi
if v=$(sql_local "SELECT VERSION()" 2>&1); then
  p P4 OK "DB lokal $LOCAL_DB_HOST:$LOCAL_DB_PORT/$LOCAL_DB_NAME versi server $v"
  LOCAL_OK=1
else
  if local_mysql_running; then
    p P4 GAGAL "DB lokal tidak terhubung: $(printf '%s' "$v" | head -1)"
  else
    p P4 GAGAL "DB lokal tidak terhubung (container local-mysql belum berjalan; jalankan: apps.sh up-db): $(printf '%s' "$v" | head -1)"
  fi
fi

# ---- P5..P8 DB dev
if [ "$DEV_OK" -eq 1 ]; then
  # P5 DDL dev
  if db_has_table dev dock_ship; then
    raw=$(ddl_fetch dev)
    ddl_tmp=$OUT_DIR/ddl-dev.sql.tmp
    printf '%s\n' "$raw" | sed -E 's/ AUTO_INCREMENT=[0-9]+//' | sed '$s/$/;/' > "$ddl_tmp"
    ddl_missing=""
    for c in $(echo "$CONTRACT_COLUMNS" | tr ',' ' '); do
      if ! grep -q "^  \`$c\` " "$ddl_tmp"; then
        ddl_missing="$ddl_missing $c"
      fi
    done
    mkdir -p docs/ddl
    # Tulis ulang hanya bila isinya berubah, supaya tanggal header tidak berubah tanpa alasan.
    if [ -f "$DDL_DEV_FILE" ] && [ "$(tail -n +2 "$DDL_DEV_FILE")" = "$(cat "$ddl_tmp")" ]; then
      :
    else
      {
        printf -- '-- DDL dock_ship dari DB dev ASDP, diambil %s oleh preflight.sh\n' "$(date '+%Y-%m-%d')"
        cat "$ddl_tmp"
      } > "$DDL_DEV_FILE"
    fi
    rm -f "$ddl_tmp"
    if [ -n "$ddl_missing" ]; then
      p P5 GAGAL "kolom kontrak tidak ada di dock_ship dev:$ddl_missing"
    else
      p P5 OK "26 kolom kontrak ada; DDL dev tersimpan di $DDL_DEV_FILE"
    fi
    p P5 INFO "updated_at: $(grep '^  `updated_at` ' "$DDL_DEV_FILE" | sed 's/^ *//')"
    if grep '^  `updated_at` ' "$DDL_DEV_FILE" | grep -qi 'ON UPDATE CURRENT_TIMESTAMP'; then
      p P5 INFO "updated_at memakai ON UPDATE CURRENT_TIMESTAMP: ADA"
    else
      p P5 INFO "updated_at memakai ON UPDATE CURRENT_TIMESTAMP: TIDAK"
    fi
    idx=$(grep -E 'KEY `[^`]*` \(`updated_at`' "$DDL_DEV_FILE" | sed 's/^ *//')
    if [ -n "$idx" ]; then
      printf '%s\n' "$idx" | p_lines P5 "INFO"
    else
      p P5 INFO "tidak ada index yang kolom pertamanya updated_at"
    fi
  else
    p P5 GAGAL "tabel dock_ship tidak ada di DB dev"
  fi

  # P6 pelabuhan uji dan pelabuhan asal baris sumber
  WHERE=$(src_where)
  tcnt=$(sql_dev "SELECT COUNT(*) FROM dock_ship WHERE branch_id=$B AND harbor_id=$H" 2>/dev/null)
  cnt=$(sql_dev "SELECT COUNT(*) FROM dock_ship WHERE $WHERE" 2>/dev/null)
  if src_differs; then
    p P6 INFO "baris sumber disalin dari pelabuhan lain ($WHERE) lalu dipindah ke pelabuhan uji (branch $B, harbor $H; baris di sana: ${tcnt:-0})"
  fi
  if [ "${cnt:-0}" -eq 0 ]; then
    p P6 GAGAL "pelabuhan asal baris sumber ($WHERE) tidak punya baris dock_ship di DB dev"
  else
    p P6 OK "pelabuhan asal baris sumber punya $cnt baris dock_ship di DB dev"
    UUID_RE='^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
    res=$(sql_dev "SELECT MIN(CHAR_LENGTH(id)), MAX(CHAR_LENGTH(id)), SUM(id REGEXP '$UUID_RE' AND BINARY id = LOWER(id)), SUM(id REGEXP '^[0-9]+\$'), COUNT(*) FROM dock_ship WHERE $WHERE")
    IFS=$'\t' read -r mn mx nu nn nt <<EOF
$res
EOF
    if [ "$nu" -eq "$nt" ]; then
      pola=UUID
    elif [ "$nn" -eq "$nt" ]; then
      pola=ANGKA
    else
      pola=LAINNYA
    fi
    printf '%s\n' "$pola" > "$OUT_DIR/id-pattern.txt"
    contoh=$(sql_dev "SELECT id FROM dock_ship WHERE $WHERE ORDER BY updated_at DESC LIMIT 3" | tr '\n' ' ')
    p P6 INFO "pola id: $pola (panjang min=$mn maks=$mx; cocok UUID=$nu, semua angka=$nn, dari $nt baris); contoh: $contoh"
    src=$(sql_dev "SELECT id, DATE_FORMAT(updated_at,'%Y-%m-%d %H:%i:%s') FROM dock_ship WHERE $WHERE AND id_pkk IS NOT NULL AND updated_at IS NOT NULL ORDER BY updated_at DESC, id DESC LIMIT 1")
    if [ -z "$src" ]; then
      src=$(sql_dev "SELECT id, DATE_FORMAT(updated_at,'%Y-%m-%d %H:%i:%s') FROM dock_ship WHERE $WHERE AND updated_at IS NOT NULL ORDER BY updated_at DESC, id DESC LIMIT 1")
      p P6 INFO "tidak ada baris pelabuhan uji dengan id_pkk tidak NULL; baris sumber diambil dari updated_at terbaru (skenario S6 tidak akan membuktikan perlindungan id_pkk)"
    fi
    if [ -z "$src" ]; then
      p P6 GAGAL "tidak ada baris sumber (updated_at semua NULL)"
    else
      src_id=${src%%$'\t'*}
      src_at=${src#*$'\t'}
      printf '%s\n' "$src_id" > "$OUT_DIR/source-id.txt"
      p P6 INFO "baris sumber: id=$src_id updated_at=$src_at (disimpan di out/source-id.txt)"
    fi
    regu=$(sql_dev "SELECT DISTINCT IFNULL(gs_regu,'<NULL>') FROM dock_ship WHERE $WHERE ORDER BY 1 LIMIT 20" | tr '\n' ',' | sed 's/,$//')
    nregu=$(sql_dev "SELECT COUNT(DISTINCT gs_regu) FROM dock_ship WHERE $WHERE")
    p P6 INFO "gs_regu berbeda di pelabuhan uji: $nregu nilai (maks. 20 ditampilkan): $regu"
  fi

  # P7 aktivitas DB dev (bahan K3)
  a1=$(sql_dev "SELECT COUNT(*), COUNT(DISTINCT branch_id, harbor_id) FROM dock_ship WHERE updated_at >= NOW() - INTERVAL 1 HOUR" | tr '\t' ' ')
  a24=$(sql_dev "SELECT COUNT(*), COUNT(DISTINCT branch_id, harbor_id) FROM dock_ship WHERE updated_at >= NOW() - INTERVAL 24 HOUR" | tr '\t' ' ')
  p P7 INFO "baris dock_ship berubah 1 jam terakhir / pasangan (branch,harbor): $a1"
  p P7 INFO "baris dock_ship berubah 24 jam terakhir / pasangan (branch,harbor): $a24"

  # P8 objek migrasi di DB dev (fungsi yang sama dengan migrate.sh --verify dev)
  verify_objects dev | p_lines P8 INFO
else
  for n in P5 P6 P7 P8; do
    p $n GAGAL "dilewati karena DB dev tidak terhubung"
  done
fi

# ---- P9 DB lokal
if [ "$LOCAL_OK" -eq 1 ] && [ "$DEV_OK" -eq 1 ]; then
  st=$(local_ddl_status)
  case "$st" in
    TIDAK_ADA) p P9 INFO "dock_ship TIDAK ADA di DB lokal (akan dibuat dari $DDL_DEV_FILE oleh migrate.sh local)" ;;
    SAMA) p P9 OK "DDL dock_ship lokal sama dengan dev (setelah normalisasi)" ;;
    BEDA)
      p P9 GAGAL "DDL dock_ship lokal BEDA dari dev (diff: < dev, > lokal)"
      p_lines P9 INFO < "$OUT_DIR/ddl.diff"
      ;;
    *) p P9 GAGAL "gagal membaca DDL dock_ship" ;;
  esac
  il=$(sql_local "SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name LIKE 'integration\\_%' ORDER BY 1" | tr '\n' ' ')
  p P9 INFO "tabel integration_* di DB lokal: ${il:-(tidak ada)}"
else
  p P9 GAGAL "dilewati karena koneksi DB dev/lokal gagal"
fi

# ---- P10 port EMS
ems_ok=0
ems_list=""
urls=$(printf '%s' "$JMS_JNDI_PROVIDER_URL" | tr ',' ' ')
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

# ---- P11 Docker Desktop & docker compose v2
DOCKER_OK=0
if dcv=$(docker compose version 2>&1) && docker info >/dev/null 2>&1; then
  p P11 OK "$dcv; Docker daemon aktif"
  DOCKER_OK=1
else
  p P11 GAGAL "Docker Desktop / docker compose v2 tidak siap"
fi

# ---- P12 konektivitas DB dev & EMS dari container sementara
if [ "$DOCKER_OK" -eq 1 ]; then
  p12_net=""
  proj=$(compose_project)
  if docker network inspect "${proj}_default" >/dev/null 2>&1; then
    p12_net="--network ${proj}_default"
  fi
  p12_probe() { # $1=host $2=port
    if [ -n "$p12_net" ]; then
      docker run --rm --network "${proj}_default" --add-host=host.docker.internal:host-gateway \
        -e T_HOST="$1" -e T_PORT="$2" eclipse-temurin:17-jre \
        bash -c 'timeout 5 bash -c "exec 3<>/dev/tcp/$T_HOST/$T_PORT"' >/dev/null 2>&1
    else
      docker run --rm --add-host=host.docker.internal:host-gateway \
        -e T_HOST="$1" -e T_PORT="$2" eclipse-temurin:17-jre \
        bash -c 'timeout 5 bash -c "exec 3<>/dev/tcp/$T_HOST/$T_PORT"' >/dev/null 2>&1
    fi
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
  p12_ems_urls=$(docker_jms_url "$JMS_JNDI_PROVIDER_URL" | tr ',' ' ')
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
    p P12 OK "dari container: $p12_dev_desc; EMS:$p12_ems_list"
  else
    p P12 GAGAL "dari container tidak terjangkau:$p12_fail"
  fi
else
  p P12 GAGAL "dilewati karena P11 gagal"
fi

finish
