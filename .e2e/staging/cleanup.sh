#!/bin/bash
# cleanup.sh [--verify] [--yes] — hapus baris uji (id di out/test-ids.txt) dari DB dev dan DB lokal.
#   --verify : hitung sisa baris uji; baris terakhir SISA=<n>. File tidak ada atau kosong → SISA=0.
#   (tanpa)  : cetak daftar id dan jumlah per tabel, minta konfirmasi "ya" (atau --yes), hapus hanya id uji,
#              lalu hapus out/*.cnf. Baris milik pihak lain tidak pernah disentuh.
set -u
cd "$(dirname "$0")/../.." || exit 2
# shellcheck source=lib.sh
. .e2e/staging/lib.sh

MODE=hapus
YES=0
for a in "$@"; do
  case "$a" in
    --verify) MODE=verify ;;
    --yes) YES=1 ;;
    *) echo "pemakaian: cleanup.sh [--verify] [--yes]" >&2; exit 2 ;;
  esac
done

IDS_FILE=$OUT_DIR/test-ids.txt
if [ ! -s "$IDS_FILE" ]; then
  echo "tidak ada $IDS_FILE (atau kosong); tidak ada baris uji"
  echo "SISA=0"
  exit 0
fi

load_env || exit 1

# Daftar id unik, hanya yang aman, dan tidak pernah menyertakan baris sumber.
SRC=$(cat "$OUT_DIR/source-id.txt" 2>/dev/null)
IDS=""
IN_LIST=""
for id in $(sort -u "$IDS_FILE"); do
  if ! safe_id "$id"; then
    echo "GALAT: id tidak aman di test-ids.txt, dilewati: $id" >&2
    continue
  fi
  if [ -n "$SRC" ] && [ "$id" = "$SRC" ]; then
    echo "GALAT: id uji sama dengan baris sumber ($id); dilewati demi keamanan data tim" >&2
    continue
  fi
  IDS="$IDS $id"
  IN_LIST="$IN_LIST,'$id'"
done
IN_LIST=${IN_LIST#,}
if [ -z "$IN_LIST" ]; then
  echo "SISA=0"
  exit 0
fi

count_all() {
  C_DEV=$(sql_dev "SELECT COUNT(*) FROM dock_ship WHERE id IN ($IN_LIST)")
  echo "dock_ship (DB dev): ${C_DEV:-?}"
  if [ "$MODE" = verify ] && ! local_mysql_running; then
    C_LOC=0
    C_INB=0
    C_SYN=0
    echo "INFO DB lokal (container) sudah tidak ada, dihitung 0"
  else
    C_LOC=$(sql_local "SELECT COUNT(*) FROM dock_ship WHERE id IN ($IN_LIST)")
    C_INB=$(sql_local "SELECT COUNT(*) FROM integration_inbox WHERE aggregate_id IN ($IN_LIST)")
    C_SYN=$(sql_local "SELECT COUNT(*) FROM integration_sync_state WHERE aggregate_id IN ($IN_LIST)")
    echo "dock_ship (DB lokal): ${C_LOC:-?}"
    echo "integration_inbox (DB lokal): ${C_INB:-?}"
    echo "integration_sync_state (DB lokal): ${C_SYN:-?}"
  fi
  SISA=$(( ${C_DEV:-0} + ${C_LOC:-0} + ${C_INB:-0} + ${C_SYN:-0} ))
}

if [ "$MODE" = verify ]; then
  count_all
  echo "SISA=$SISA"
  [ "$SISA" -eq 0 ]
  exit $?
fi

echo "Id uji yang akan dihapus:"
for id in $IDS; do
  echo "  $id"
done
count_all
if [ "$YES" -ne 1 ]; then
  printf 'Ketik "ya" untuk menghapus baris di atas: '
  read -r jawab
  if [ "$jawab" != "ya" ]; then
    echo "Dibatalkan."
    exit 1
  fi
fi

sql_dev "DELETE FROM dock_ship WHERE id IN ($IN_LIST)" || exit 1
sql_local "DELETE FROM dock_ship WHERE id IN ($IN_LIST)" || exit 1
sql_local "DELETE FROM integration_inbox WHERE aggregate_id IN ($IN_LIST)" || exit 1
sql_local "DELETE FROM integration_sync_state WHERE aggregate_id IN ($IN_LIST)" || exit 1
echo "Setelah penghapusan:"
count_all
echo "SISA=$SISA"
rm -f "$OUT_DIR"/*.cnf
echo "out/*.cnf dihapus"
[ "$SISA" -eq 0 ]
