#!/usr/bin/env python3
"""
surefire_count.py — menjumlahkan atribut laporan Surefire (tests/failures/errors/skipped) dari file yang cocok
dengan glob, lalu mencetak SATU angka di baris terakhir (untuk gate.py).

  python3 tools/surefire_count.py '*/target/surefire-reports/TEST-*AcceptanceTest.xml' failures

Tidak ada file yang cocok -> mencetak "file=0" lalu -1, supaya gate eq=0 tidak lulus karena laporan tidak ada.
Dipakai PLAN-2. Eksekutor tidak boleh mengubah file ini.
"""
import glob
import re
import sys


def main():
    if len(sys.argv) != 3 or sys.argv[2] not in ("tests", "failures", "errors", "skipped"):
        sys.exit("pemakaian: surefire_count.py '<glob>' tests|failures|errors|skipped")
    files = sorted(glob.glob(sys.argv[1]))
    if not files:
        print("file=0")
        print(-1)
        return
    total = 0
    for path in files:
        head = re.search(r"<testsuite\b[^>]*>", open(path, encoding="utf-8", errors="replace").read())
        m = re.search(sys.argv[2] + r'="(\d+)"', head.group(0)) if head else None
        total += int(m.group(1)) if m else 0
    print(f"file={len(files)}")
    print(total)


if __name__ == "__main__":
    main()
