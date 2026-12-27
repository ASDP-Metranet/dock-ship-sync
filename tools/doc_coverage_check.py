#!/usr/bin/env python3
"""Cek kelengkapan dokumen panduan terhadap repo (PLAN-7).

Pemakaian: python3 tools/doc_coverage_check.py <dokumen.md> env|migrasi
- env     : setiap variabel di tabel docs/SETUP.md bagian 4.1 dan 4.2 harus disebut di dokumen
- migrasi : setiap file migrasi cloud/lokal dan docs/ddl/dock_ship-oracle.sql harus disebut di dokumen
Mencetak yang hilang, baris terakhir HILANG=<n>.
"""
import pathlib
import re
import sys


def env_names():
    s = pathlib.Path("docs/SETUP.md").read_text(encoding="utf-8")
    sec = s[s.index("### 4.1"):s.index("### 4.3")]
    return sorted(set(re.findall(r"^\| `([A-Z][A-Z0-9_]+)`", sec, re.M)))


def migration_names():
    names = ["dock_ship-oracle.sql"]
    for d in ("cloud-publisher/src/main/resources/db/migration", "local-consumer/src/main/resources/db/migration"):
        names += sorted(p.name for p in pathlib.Path(d).glob("V*__*.sql"))
    return names


def main():
    doc = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")
    names = env_names() if sys.argv[2] == "env" else migration_names()
    missing = [n for n in names if n not in doc]
    for n in missing:
        print(f"HILANG {n}")
    print(f"HILANG={len(missing)}")


if __name__ == "__main__":
    main()
