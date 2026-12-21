#!/usr/bin/env python3
"""
slop_check.py — menghitung pola tulisan "khas AI" di dokumen untuk manusia. Mencetak SATU angka (untuk gate).

  python3 tools/slop_check.py docs/panduan.md                 # jumlah temuan
  python3 tools/slop_check.py laporan.docx --per-1000         # temuan per 1000 kata
  python3 tools/slop_check.py README.md --lang id --extra tools/slop_extra.txt

Mendukung .md, .txt, .html, .docx. Blok kode (``` ... ``` dan `inline`) di markdown tidak dihitung.
Detail temuan dicetak ke stderr. Ini pelengkap skill humanizer, bukan penggantinya:
skrip hanya menangkap pola yang bisa dicari dengan regex (kosakata, frasa pengisi, em dash),
bukan masalah gaya yang lebih halus.
"""
import argparse
import html
import re
import sys
import zipfile
from pathlib import Path

ID = [
    ("era-x", r"\bdi era (digital|modern|globalisasi|serba)\b"),
    ("lanskap", r"\blanskap\b"),
    ("peran-penting", r"\bmemainkan peran (yang )?(penting|krusial|vital|kunci)\b"),
    ("tidak-hanya-tetapi", r"\btidak hanya\b.{1,80}?\btetapi juga\b"),
    ("bukan-sekadar", r"\b(bukan|lebih dari) sekadar\b"),
    ("perlu-dicatat", r"\b(perlu|penting untuk) (dicatat|diingat|digarisbawahi)\b"),
    ("secara-keseluruhan", r"\bsecara keseluruhan\b"),
    ("kesimpulannya", r"\b(kesimpulannya|sebagai kesimpulan|pada akhirnya)\b"),
    ("mari-kita", r"\bmari kita\b"),
    ("tentu-saja", r"\btentu saja\b"),
    ("menavigasi", r"\bmenavigasi\b"),
    ("membuka-potensi", r"\bmembuka (jalan|potensi|peluang) (baru|besar)?\b|\bmemanfaatkan potensi\b"),
    ("kata-gembung", r"\b(krusial|holistik|sinergi|sinergis|esensial|transformatif|revolusioner|inovatif)\b"),
    ("terus-berkembang", r"\b(dunia|lingkungan) yang (terus|semakin) berkembang\b|\bterus berkembang pesat\b"),
    ("garda-terdepan", r"\bgarda terdepan\b|\btak terpisahkan\b|\bmenjadi kunci\b|\blandasan yang kuat\b"),
    ("pembuka-basa-basi", r"\b(dalam dunia yang|di tengah pesatnya|seiring dengan perkembangan)\b"),
]
EN = [
    ("ai-vocab", r"\b(delve|delves|delving|tapestry|testament|pivotal|realm|vibrant|embark|showcase|showcasing|underscore|underscores|foster|fostering|intricate|meticulous|seamless|seamlessly|robust|leverage|leveraging)\b"),
    ("landscape", r"\b(landscape|navigate|navigating|ever-evolving|fast-paced)\b"),
    ("filler", r"\b(furthermore|moreover|additionally|in conclusion|in summary|overall,|it'?s worth noting|it is important to note|needless to say)\b"),
    ("not-only-but", r"\bnot only\b.{1,80}?\bbut also\b|\bnot just\b.{1,60}?\bbut\b"),
    ("plays-role", r"\bplays? an? (crucial|vital|pivotal|key|important) role\b"),
    ("in-todays", r"\bin today'?s\b"),
    ("unlock", r"\bunlock(s|ing)? (the )?(potential|power|full)\b"),
]
DASH = [("em-dash", r"[—–]")]


def read_text(path):
    p = Path(path)
    if p.suffix.lower() == ".docx":
        with zipfile.ZipFile(p) as z:
            xml = z.read("word/document.xml").decode("utf-8", "replace")
        paras = re.findall(r"<w:p[\s>].*?</w:p>", xml, re.S)
        return "\n".join(html.unescape("".join(re.findall(r"<w:t(?:\s[^>]*)?>(.*?)</w:t>", x, re.S))) for x in paras)
    text = p.read_text(encoding="utf-8", errors="replace")
    if p.suffix.lower() in (".html", ".htm"):
        text = html.unescape(re.sub(r"<[^>]+>", " ", re.sub(r"<(script|style).*?</\1>", " ", text, flags=re.S)))
    if p.suffix.lower() in (".md", ".markdown"):
        text = re.sub(r"```.*?```", " ", text, flags=re.S)
        text = re.sub(r"`[^`\n]*`", " ", text)
    return text


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("file")
    ap.add_argument("--lang", default="id,en", help="id, en, atau id,en (default)")
    ap.add_argument("--extra", help="file berisi frasa terlarang tambahan, satu per baris (regex diperbolehkan)")
    ap.add_argument("--no-dash", action="store_true", help="jangan hitung em/en dash")
    ap.add_argument("--per-1000", action="store_true", help="cetak temuan per 1000 kata")
    a = ap.parse_args()

    text = read_text(a.file)
    langs = {x.strip() for x in a.lang.split(",")}
    rules = (ID if "id" in langs else []) + (EN if "en" in langs else []) + ([] if a.no_dash else DASH)
    if a.extra:
        for line in Path(a.extra).read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#"):
                rules.append(("proyek", line))

    total = 0
    for label, rx in rules:
        for m in re.finditer(rx, text, re.I | re.S):
            total += 1
            start = max(0, m.start() - 30)
            ctx = text[start:m.end() + 30].replace("\n", " ")
            print(f"[{label}] …{ctx}…", file=sys.stderr)

    if a.per_1000:
        words = max(1, len(text.split()))
        print(round(total * 1000 / words, 2))
    else:
        print(total)


if __name__ == "__main__":
    main()
