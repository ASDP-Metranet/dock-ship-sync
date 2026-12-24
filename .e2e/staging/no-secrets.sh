#!/bin/bash
# Memeriksa apakah nilai rahasia dari .e2e/staging/staging.env bocor ke file repo (yang tidak di-ignore git),
# ke log/hasil di .e2e/staging/out/, atau ke reports/ (output gate.py).
# Nilai rahasia tidak pernah dicetak; yang dicetak hanya nama variabel dan nama file.
# Baris terakhir: TEMUAN=<jumlah>. Exit 0 bila 0, exit 1 bila ada temuan.
# Bagian dari spesifikasi terkunci PLAN-1: jangan diubah oleh eksekutor.
set -u
cd "$(dirname "$0")/../.." || exit 2

ENV_FILE=.e2e/staging/staging.env
if [ ! -f "$ENV_FILE" ]; then
  echo "staging.env belum ada; tidak ada rahasia untuk diperiksa"
  echo "TEMUAN=0"
  exit 0
fi

LIST=$(mktemp)
trap 'rm -f "$LIST"' EXIT
{
  git ls-files -co --exclude-standard
  find .e2e/staging/out reports -type f 2>/dev/null
} | grep -v -e '^\.e2e/staging/staging\.env$' -e '\.cnf$' | sort -u > "$LIST"

found=0
while IFS= read -r line; do
  case "$line" in
    ''|'#'*) continue ;;
  esac
  key=${line%%=*}
  case "$key" in
    *PASSWORD*) ;;
    *) continue ;;
  esac
  val=${line#*=}
  val=${val%\"}; val=${val#\"}; val=${val%\'}; val=${val#\'}
  if [ ${#val} -lt 4 ]; then
    continue
  fi
  while IFS= read -r f; do
    [ -f "$f" ] || continue
    if grep -F -q -e "$val" -- "$f"; then
      echo "BOCOR: nilai $key ditemukan di $f"
      found=$((found + 1))
    fi
  done < "$LIST"
done < "$ENV_FILE"

echo "TEMUAN=$found"
[ "$found" -eq 0 ]
