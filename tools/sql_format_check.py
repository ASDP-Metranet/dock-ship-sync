#!/usr/bin/env python3
"""Cek format file SQL Oracle proyek (PLAN-3 K5, PLAN-6).

Pemakaian: python3 tools/sql_format_check.py <file.sql> [...]
Aturan:
- tiap statement diakhiri baris berisi "/" saja; tidak ada teks setelah "/" terakhir;
- tanpa baris kosong dan tanpa komentar blok;
- tanpa karakter "/" lain di luar string berkutip tunggal (komentar "--" ikut dihitung);
- statement PL/SQL (DECLARE, BEGIN, CREATE OR REPLACE TRIGGER/PROCEDURE/FUNCTION/PACKAGE) diakhiri baris "END;";
- statement SQL biasa tidak memuat ";" di luar string.
Mencetak pelanggaran per file, baris terakhir PELANGGARAN=<n>.
"""
import re
import sys

PLSQL = re.compile(r"^(DECLARE|BEGIN|CREATE\s+OR\s+REPLACE\s+(TRIGGER|PROCEDURE|FUNCTION|PACKAGE))\b", re.I)


def unquote(line):
    return re.sub(r"'[^']*'", "''", line)


def check(path):
    bad = []
    lines = open(path, encoding="utf-8").read().splitlines()
    stmt = []
    for no, line in enumerate(lines, 1):
        if line.strip() == "":
            bad.append(f"{path}:{no}: baris kosong")
            continue
        if line.strip() == "/":
            body = [l for l in stmt if not l[1].lstrip().startswith("--")]
            if not body:
                bad.append(f"{path}:{no}: '/' tanpa statement")
            else:
                first = body[0][1].strip()
                if PLSQL.match(first):
                    if body[-1][1].strip().upper() != "END;":
                        bad.append(f"{path}:{body[-1][0]}: blok PL/SQL harus diakhiri 'END;'")
                else:
                    for n, l in body:
                        if ";" in unquote(l):
                            bad.append(f"{path}:{n}: ';' di statement SQL biasa")
            stmt = []
            continue
        if "/*" in line:
            bad.append(f"{path}:{no}: komentar blok")
        if "/" in unquote(line):
            bad.append(f"{path}:{no}: '/' di luar string")
        stmt.append((no, line))
    if [l for l in stmt if l[1].strip()]:
        bad.append(f"{path}: ada teks setelah '/' terakhir")
    return bad


def main():
    total = 0
    for path in sys.argv[1:]:
        for b in check(path):
            print(b)
            total += 1
    print(f"PELANGGARAN={total}")


if __name__ == "__main__":
    main()
