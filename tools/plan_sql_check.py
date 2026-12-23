#!/usr/bin/env python3
"""Bandingkan blok SQL terkunci di PLAN dengan file di repo.

Pemakaian: python3 tools/plan_sql_check.py tasks/PLAN-3.md [--expect N]   (N = jumlah blok terkunci, default 8)
- Blok ```sql pertama di bagian "### 4.1" dibandingkan dengan docs/ddl/dock_ship-oracle.sql.
- Di bagian "### 4.2" (cloud) dan "### 4.3" (lokal), baris `V<n>__<nama>.sql` diikuti blok ```sql
  dibandingkan dengan file migrasi bernama sama.
Mencetak BEDA/HILANG per file, lalu baris terakhir BEDA=<n>.
"""
import pathlib
import re
import sys

DIRS = {
    "4.2": pathlib.Path("cloud-publisher/src/main/resources/db/migration"),
    "4.3": pathlib.Path("local-consumer/src/main/resources/db/migration"),
}
DDL = pathlib.Path("docs/ddl/dock_ship-oracle.sql")


def blocks(text):
    section, pending, lines, inside, buf = None, None, text.splitlines(), False, []
    for line in lines:
        if inside:
            if line.strip() == "```":
                yield section, pending, "\n".join(buf) + "\n"
                inside, buf, pending = False, [], None
            else:
                buf.append(line)
            continue
        m = re.match(r"^### (4\.\d)\b", line)
        if m:
            section = m.group(1)
            pending = "DDL" if section == "4.1" else None
            continue
        m = re.match(r"^`(V\d+__[A-Za-z0-9_]+\.sql)`\s*$", line)
        if m:
            pending = m.group(1)
            continue
        if line.strip() == "```sql" and pending:
            inside = True


def main():
    expect = int(sys.argv[sys.argv.index("--expect") + 1]) if "--expect" in sys.argv else 8
    text = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")
    bad, seen = 0, set()
    for section, name, body in blocks(text):
        if name == "DDL":
            path = DDL
        elif section in DIRS:
            path = DIRS[section] / name
        else:
            continue
        if path in seen:
            continue
        seen.add(path)
        if not path.exists():
            print(f"HILANG {path}")
            bad += 1
        elif path.read_text(encoding="utf-8").rstrip("\n") + "\n" != body:
            print(f"BEDA {path}")
            bad += 1
        else:
            print(f"SAMA {path}")
    if len(seen) != expect:
        print(f"GALAT: blok terkunci yang ditemukan {len(seen)}, seharusnya {expect}")
        bad += 1
    print(f"BEDA={bad}")


if __name__ == "__main__":
    main()
