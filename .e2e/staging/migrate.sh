#!/bin/bash
# migrate.sh — verifikasi dan penerapan migrasi (idempoten: hanya objek yang BELUM ada).
#   migrate.sh --verify dev|local     cetak tiap objek ADA/BELUM, baris terakhir BELUM=<n> (read-only)
#   migrate.sh dev [--with-v4]        terapkan V1–V3 dan V5 cloud (V4 hanya dengan --with-v4) ke DB dev
#   migrate.sh local                  buat dock_ship dari DDL dev bila belum ada, lalu V1–V2 lokal
# Di TASK-1-a hanya --verify yang boleh dijalankan.
set -u
cd "$(dirname "$0")/../.." || exit 2
# shellcheck source=lib.sh
. .e2e/staging/lib.sh

usage() {
  echo "pemakaian: migrate.sh --verify dev|local | migrate.sh dev [--with-v4] | migrate.sh local" >&2
  exit 2
}

# Cetak SQL lalu jalankan. $1=dev|local $2=file SQL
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

target=$1
with_v4=0
if [ "${2:-}" = "--with-v4" ]; then
  with_v4=1
fi
case "$target" in dev|local) ;; *) usage ;; esac
load_env || exit 1

if [ "$target" = dev ]; then
  if ! db_has_table dev dock_ship; then
    echo "GALAT: dock_ship tidak ada di DB dev; migrasi dibatalkan" >&2
    exit 1
  fi
  if ! db_has_table dev integration_outbox; then
    apply_file dev "$MIG_CLOUD/V1__create_integration_outbox.sql"
  else
    echo "LEWATI V1: integration_outbox sudah ada"
  fi
  if ! db_has_column dev integration_outbox processing_started_at; then
    apply_file dev "$MIG_CLOUD/V2__add_outbox_processing_started_at.sql"
  else
    echo "LEWATI V2: kolom processing_started_at sudah ada"
  fi
  if ! db_has_table dev integration_poll_checkpoint; then
    apply_file dev "$MIG_CLOUD/V3__create_integration_poll_checkpoint.sql"
  else
    echo "LEWATI V3: integration_poll_checkpoint sudah ada"
  fi
  if ! db_has_table dev integration_poll_error; then
    apply_file dev "$MIG_CLOUD/V5__create_integration_poll_error.sql"
  else
    echo "LEWATI V5: integration_poll_error sudah ada"
  fi
  if [ "$with_v4" -eq 1 ]; then
    if db_has_updated_index dev; then
      echo "LEWATI V4: sudah ada index dengan kolom pertama updated_at"
    else
      apply_file dev "$MIG_CLOUD/V4__add_dock_ship_updated_at_index.sql"
    fi
  else
    echo "V4 tidak diterapkan (tanpa --with-v4)"
  fi
  verify_objects dev
  exit 0
fi

# ---- local
st=$(local_ddl_status)
case "$st" in
  TIDAK_ADA)
    if [ ! -s "$DDL_DEV_FILE" ]; then
      echo "GALAT: $DDL_DEV_FILE tidak ada; jalankan preflight.sh dulu" >&2
      exit 1
    fi
    apply_file local "$DDL_DEV_FILE"
    ;;
  SAMA) echo "LEWATI dock_ship: sudah ada dan DDL-nya sama dengan dev" ;;
  BEDA)
    echo "GALAT: dock_ship lokal ada tapi DDL beda dari dev (K8); BERHENTI dan tanya Akbar. Diff di $OUT_DIR/ddl.diff" >&2
    exit 1
    ;;
  *)
    echo "GALAT: gagal membaca DDL dock_ship" >&2
    exit 1
    ;;
esac
if ! db_has_table local integration_inbox; then
  apply_file local "$MIG_LOCAL/V1__create_integration_inbox.sql"
else
  echo "LEWATI V1 lokal: integration_inbox sudah ada"
fi
has_sync=1
has_err=1
db_has_table local integration_sync_state || has_sync=0
db_has_column local integration_inbox error_message || has_err=0
if [ "$has_sync" -eq 0 ] && [ "$has_err" -eq 0 ]; then
  apply_file local "$MIG_LOCAL/V2__add_sync_state_and_inbox_error.sql"
elif [ "$has_sync" -eq 1 ] && [ "$has_err" -eq 1 ]; then
  echo "LEWATI V2 lokal: sudah lengkap"
else
  echo "GALAT: V2 lokal terpasang sebagian (sync_state=$has_sync, error_message=$has_err); butuh penanganan manual" >&2
  exit 1
fi
verify_objects local
