#!/bin/bash
# ============================================================================
# dock-ship-sync — uji end-to-end satu perintah (lokal, tanpa TIBCO EMS).
#
#   sh .e2e/up.sh      # siapkan infra + migrasi + jalankan app + uji
#   sh .e2e/down.sh    # hentikan dan hapus semua container uji
#
# Berjalan di Git Bash (Windows), macOS, dan Linux.
# Prasyarat: Docker Desktop hidup, dan folder ~/.m2/repository sudah berisi
# dependensi proyek (sekali saja, dari root repo):
#   docker run --rm -v "$PWD":/workspace -v "$HOME/.m2":/root/.m2 \
#     -w /workspace maven:3.9.9-eclipse-temurin-17 mvn -B -DskipTests install
# ============================================================================
set -uo pipefail
export MSYS_NO_PATHCONV=1
export MSYS2_ARG_CONV_EXCL='*'
cd "$(dirname "$0")/.." || exit 1

# Git Bash butuh path Windows untuk volume Docker; macOS/Linux memakai path apa adanya.
host_path() { if command -v cygpath >/dev/null 2>&1; then cygpath -w "$1"; else printf '%s' "$1"; fi; }
REPO_WIN=$(host_path "$PWD")
M2_WIN=$(host_path "$HOME/.m2/repository")

CLOUD=3307
LOCAL=3308
EMS=61616
MYSQL_IMG="mysql:8.0"
EMS_IMG="apache/activemq-artemis:2.31.2"
MVN_IMG="maven:3.9.9-eclipse-temurin-17"
EV="11111111-2222-3333-4444-555555555555"

say() { printf '\n=== %s ===\n' "$*"; }

wait_mysql() { # auth benar-benar siap, bukan hanya socket
  local name=$1
  for _ in $(seq 1 80); do
    if docker exec "$name" mysql -uroot -ppw -N -B -e "SELECT 1" >/dev/null 2>&1; then
      echo "$name siap"; return 0
    fi
    sleep 3
  done
  echo "GAGAL: $name tidak siap"; return 1
}

apply() { # apply <container> <file...>
  local c=$1; shift
  for f in "$@"; do
    docker exec -i "$c" mysql -uroot -ppw Core_ticketing < "$f" 2>&1 \
      | grep -v '^mysql: \[Warning\]' || true
  done
}

say "1/6 bersihkan container uji lama"
docker rm -f dss-apps dss-mysql-cloud dss-mysql-local dss-artemis >/dev/null 2>&1

say "2/6 nyalakan infrastruktur"
docker run -d --name dss-mysql-cloud -e MYSQL_ROOT_PASSWORD=pw -e MYSQL_DATABASE=Core_ticketing -e TZ=Asia/Jakarta -p $CLOUD:3306 $MYSQL_IMG >/dev/null
docker run -d --name dss-mysql-local -e MYSQL_ROOT_PASSWORD=pw -e MYSQL_DATABASE=Core_ticketing -e TZ=Asia/Jakarta -p $LOCAL:3306 $MYSQL_IMG >/dev/null
docker run -d --name dss-artemis -e ANONYMOUS_LOGIN=true -p $EMS:61616 $EMS_IMG >/dev/null
wait_mysql dss-mysql-cloud || exit 1
wait_mysql dss-mysql-local || exit 1
echo "mysql cloud :$CLOUD, mysql lokal :$LOCAL, artemis :$EMS"

say "3/6 migrasi database"
apply dss-mysql-cloud \
  cloud-publisher/src/test/resources/test-dock-ship-schema.sql \
  cloud-publisher/src/main/resources/db/migration/V1__create_integration_outbox.sql \
  cloud-publisher/src/main/resources/db/migration/V2__add_outbox_processing_started_at.sql \
  cloud-publisher/src/main/resources/db/migration/V3__create_integration_poll_checkpoint.sql \
  cloud-publisher/src/main/resources/db/migration/V4__add_dock_ship_updated_at_index.sql \
  cloud-publisher/src/main/resources/db/migration/V5__create_integration_poll_error.sql
apply dss-mysql-local \
  local-consumer/src/test/resources/test-dock-ship-schema.sql \
  local-consumer/src/main/resources/db/migration/V1__create_integration_inbox.sql \
  local-consumer/src/main/resources/db/migration/V2__add_sync_state_and_inbox_error.sql
echo "tabel dock_ship + integration_outbox + integration_poll_checkpoint + integration_inbox + integration_sync_state"

say "4/6 jalankan local-consumer + cloud-publisher"
mkdir -p .e2e/log && rm -f .e2e/log/*.log
docker run -d --name dss-apps \
  -v //var/run/docker.sock:/var/run/docker.sock \
  -v "$REPO_WIN:/workspace" -v "$M2_WIN:/root/.m2/repository" \
  -w /workspace $MVN_IMG \
  bash -c "bash .e2e/run-app.sh consumer > /workspace/.e2e/log/consumer.log 2>&1 & \
           bash .e2e/run-app.sh publisher > /workspace/.e2e/log/publisher.log 2>&1 & wait" >/dev/null \
  || { echo "GAGAL menjalankan container aplikasi"; exit 1; }

for i in $(seq 1 90); do
  c=$(grep -c 'Started LocalConsumerApplication' .e2e/log/consumer.log 2>/dev/null || true)
  p=$(grep -c 'Started CloudPublisherApplication' .e2e/log/publisher.log 2>/dev/null || true)
  if [ "${c:-0}" -ge 1 ] && [ "${p:-0}" -ge 1 ]; then
    echo "kedua aplikasi running setelah $((i*2))s"; break
  fi
  if [ "$i" -eq 90 ]; then
    echo "GAGAL start:"; tail -25 .e2e/log/consumer.log .e2e/log/publisher.log; exit 1
  fi
  sleep 2
done

say "5/6 seed satu event outbox"
apply dss-mysql-cloud .e2e/cloud-seed.sql

st_out() { docker exec dss-mysql-cloud mysql -uroot -ppw -N -B Core_ticketing \
  -e "SELECT status FROM integration_outbox WHERE event_id='$EV'" 2>/dev/null | tr -d '\r'; }
st_in()  { docker exec dss-mysql-local mysql -uroot -ppw -N -B Core_ticketing \
  -e "SELECT status FROM integration_inbox WHERE event_id='$EV'" 2>/dev/null | tr -d '\r'; }

for _ in $(seq 1 30); do [ "$(st_out)" = "PUBLISHED" ] && break; sleep 2; done
for _ in $(seq 1 30); do [ "$(st_in)"  = "SUCCESS" ]   && break; sleep 2; done
echo "outbox cloud = $(st_out) | inbox lokal = $(st_in)"

say "6/6 skenario tambahan (duplikat, stale, pelabuhan salah, data baru)"
apply dss-mysql-cloud .e2e/scenarios.sql
sleep 25

docker exec dss-mysql-local mysql -uroot -ppw -t Core_ticketing -e \
 "SELECT event_id,aggregate_id,status,error_message FROM integration_inbox ORDER BY processed_at;
  SELECT id,gs_regu,updated_at,id_pkk FROM dock_ship;" 2>/dev/null
docker exec dss-mysql-cloud mysql -uroot -ppw -t Core_ticketing -e \
 "SELECT event_id,status,retry_count FROM integration_outbox ORDER BY created_at;" 2>/dev/null

say "selesai"
echo "Log : .e2e/log/consumer.log, .e2e/log/publisher.log"
echo "Stop: sh .e2e/down.sh"
