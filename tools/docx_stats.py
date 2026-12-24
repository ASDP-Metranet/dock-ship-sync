#!/usr/bin/env python3
"""
docx_stats.py — angka sederhana dari .docx, untuk dipakai sebagai gate (mencetak SATU angka).

  tracked                    jumlah track changes tersisa (w:ins, w:del, w:moveFrom, w:moveTo)
  long --words N             jumlah paragraf dengan lebih dari N kata
  term "teks"                jumlah kemunculan teks (tidak peka huruf besar/kecil)
  dump-ins                   cetak JSON semua teks insertion (penulis + teks), untuk direkam sebelum task
  keep --from file.json      jumlah teks insertion dari rekaman yang TIDAK lagi ada persis di dokumen

Hanya pustaka standar. Teks yang dihitung = teks yang terlihat (w:t), tidak termasuk teks terhapus (w:delText).
"""
import argparse
import html
import json
import re
import sys
import zipfile

PARTS = ("word/document.xml", "word/footnotes.xml", "word/endnotes.xml")


def load_xml(path):
    with zipfile.ZipFile(path) as z:
        names = set(z.namelist())
        return "\n".join(z.read(p).decode("utf-8", "replace") for p in PARTS if p in names)


def runs_text(fragment):
    return html.unescape("".join(re.findall(r"<w:t(?:\s[^>]*)?>(.*?)</w:t>", fragment, re.S)))


def paragraphs(xml):
    return [runs_text(p) for p in re.findall(r"<w:p[\s>].*?</w:p>", xml, re.S)]


def norm(s):
    return re.sub(r"\s+", " ", s).strip()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("docx")
    ap.add_argument("cmd", choices=["tracked", "long", "term", "dump-ins", "keep"])
    ap.add_argument("arg", nargs="?")
    ap.add_argument("--words", type=int, default=60)
    ap.add_argument("--from", dest="src")
    a = ap.parse_args()
    xml = load_xml(a.docx)

    if a.cmd == "tracked":
        print(len(re.findall(r"<w:(?:ins|del|moveFrom|moveTo)[\s>]", xml)))
    elif a.cmd == "long":
        print(sum(1 for p in paragraphs(xml) if len(p.split()) > a.words))
    elif a.cmd == "term":
        if not a.arg:
            sys.exit("term butuh teks")
        full = "\n".join(paragraphs(xml)).lower()
        print(full.count(a.arg.lower()))
    elif a.cmd == "dump-ins":
        out = []
        for attrs, body in re.findall(r"<w:ins(\s[^>]*)>(.*?)</w:ins>", xml, re.S):
            t = norm(runs_text(body))
            if t:
                m = re.search(r'w:author="([^"]*)"', attrs)
                out.append({"author": html.unescape(m.group(1)) if m else "", "text": t})
        print(json.dumps(out, ensure_ascii=False, indent=1))
    elif a.cmd == "keep":
        if not a.src:
            sys.exit("keep butuh --from file.json")
        saved = json.load(open(a.src, encoding="utf-8"))
        full = norm(" ".join(paragraphs(xml)))
        missing = [s for s in saved if s["text"] not in full]
        for s in missing:
            print(f"HILANG/DIUBAH [{s['author']}]: {s['text'][:100]}", file=sys.stderr)
        print(len(missing))


if __name__ == "__main__":
    main()
