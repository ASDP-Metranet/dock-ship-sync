#!/bin/bash
# migrate.sh — verifikasi dan penerapan migrasi Oracle (idempoten).
#   migrate.sh --verify dev|local     cetak tiap objek ADA/BELUM, baris terakhir BELUM=<n> (read-only)
#   migrate.sh dev                    terapkan docs/ddl/dock_ship-oracle.sql dan cloud V1–V8 ke DB dev
#   migrate.sh local                  terapkan docs/ddl/dock_ship-oracle.sql dan lokal V1–V3 ke DB lokal
set -u
cd "$(dirname "$0")/../.." || exit 2
# shellcheck source=lib.sh
. .e2e/staging/lib.sh

usage() {
  echo "pemakaian: migrate.sh --verify dev|local | migrate.sh dev | migrate.sh local" >&2
  exit 2
}

# Cetak SQL lalu jalankan lewat stdin sqlplus (tanpa '@'). $1=dev|local $2=file SQL
apply_file() {
  echo "---- SQL yang akan dijalankan di DB $1 ($2):"
  cat "$2"
  echo "----"
  if sql_in "$1" < "$2"; then
    echo "OK: $2 diterapkan di DB $1"
  else
    echo "GALAT: $2 gagal diterapkan di DB $1" >&2
    exit 1
  fi
}

[ $# -ge 1 ] || usage

if [ "$1" = "--verify" ]; then
  [ $# -eq 2 ] || usage
  case "$2" in dev|local) ;; *) usage ;; esac
  load_env || exit 1
  verify_objects "$2"
  exit 0
fi

[ $# -eq 1 ] || usage
target=$1
case "$target" in dev|local) ;; *) usage ;; esac
load_env || exit 1

if [ "$target" = dev ]; then
  apply_file dev "$DDL_ORACLE_FILE"
  apply_file dev "$MIG_CLOUD/V1__create_integration_outbox.sql"
  apply_file dev "$MIG_CLOUD/V2__create_integration_poll_checkpoint.sql"
  apply_file dev "$MIG_CLOUD/V3__create_integration_poll_error.sql"
  apply_file dev "$MIG_CLOUD/V4__add_dock_ship_updated_at_index.sql"
  apply_file dev "$MIG_CLOUD/V5__create_dock_ship_updated_at_trigger.sql"
  apply_file dev "$MIG_CLOUD/V6__widen_dock_ship_branch_harbor.sql"
  apply_file dev "$MIG_CLOUD/V7__add_outbox_source_changed_at.sql"
  apply_file dev "$MIG_CLOUD/V8__default_dock_ship_created_at.sql"
  verify_objects dev
  exit 0
fi

# ---- local
apply_file local "$DDL_ORACLE_FILE"
apply_file local "$MIG_LOCAL/V1__create_integration_inbox.sql"
apply_file local "$MIG_LOCAL/V2__create_integration_sync_state.sql"
apply_file local "$MIG_LOCAL/V3__widen_dock_ship_branch_harbor.sql"
verify_objects local
