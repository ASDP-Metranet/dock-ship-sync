#!/usr/bin/env python3
"""
gate.py — menjalankan gerbang verifikasi sebuah task dan menulis bukti.

Pemakaian:
  python3 tools/gate.py tasks/TASK-012.md --baseline   # rekam kondisi awal (tidak menggagalkan)
  python3 tools/gate.py tasks/TASK-012.md              # verifikasi akhir (exit 1 bila ada yang gagal)

Yang dibaca dari file task:
  - blok ```gates   : daftar perintah + syarat lulus
  - blok ```scope   : base ref, path yang boleh diubah (allow), path terkunci (protect), pengecualian (waive)

Yang diperiksa:
  1. Setiap gate: perintah dijalankan, output disimpan, syarat dievaluasi.
  2. Scope: file berubah dibanding base harus ada di `allow` (bila diisi) dan tidak boleh di `protect`.
  3. Pelemahan tes/peringatan: skip/only/@Disabled, eslint-disable, @ts-ignore, assertion berkurang, file tes dihapus.

Hanya memakai pustaka standar Python 3.8+. Executor TIDAK boleh mengubah file ini.
"""
import argparse
import datetime as dt
import fnmatch
import hashlib
import json
import os
import re
import subprocess
import sys
from pathlib import Path

DEFAULT_PROTECT = [
    "tools/**", "tasks/**", "AGENTS.md", "CLAUDE.md", "GEMINI.md",
    ".agents/**", ".gemini/**", ".claude/**",
]
# Hasil samping build/tes yang tidak dihitung sebagai "perubahan". Tambah per task lewat `ignore:` di blok scope.
IGNORE_IN_SCOPE = [
    "reports/**", "graphify-out/*", "*__pycache__*", "*.pyc", ".pytest_cache/*", "node_modules/*", "*/node_modules/*",
    "test-results/*", "playwright-report/*", "blob-report/*", "coverage/*", ".nyc_output/*",
    "target/*", "build/*", ".gradle/*", ".dart_tool/*", "vendor/*", ".phpunit.cache/*",
    ".phpunit.result.cache", "storage/logs/*", "storage/framework/*", ".DS_Store",
]

# (label, regex) — baris TAMBAHAN yang cocok dianggap pelemahan, kecuali label-nya ada di `waive`.
WEAKENING_PATTERNS = [
    ("skip-test", r"\b(it|test|describe|context)\.skip\s*\(|\bx(it|describe|test)\s*\(|\btest\.fixme\s*\("),
    ("only-test", r"\b(it|test|describe)\.only\s*\(|\bf(it|describe)\s*\("),
    ("junit-disabled", r"@Disabled\b|@Ignore\b"),
    ("pytest-skip", r"pytest\.mark\.(skip|xfail)|pytest\.skip\s*\(|unittest\.skip"),
    ("php-skip", r"markTestSkipped|markTestIncomplete|->skip\s*\(|@group\s+skip"),
    ("dart-skip", r"\bskip:\s*(true|['\"])"),
    ("lint-suppress", r"eslint-disable|@ts-ignore|@ts-nocheck|#\s*noqa|#\s*type:\s*ignore|@SuppressWarnings|phpstan-ignore|psalm-suppress|// ignore:"),
    ("swallow-failure", r"\|\|\s*true\b|continue-on-error:\s*true|set \+e\b"),
]
TEST_PATH_RE = re.compile(r"(^|/)(tests?|__tests__|spec|e2e|integration_test)(/|$)|[._-](test|spec)\.[a-z]+$|Test\.(java|kt|php)$|_test\.(py|go|dart)$|^test_.*\.py$|/test_[^/]*\.py$", re.I)
ASSERT_RE = re.compile(r"\b(assert\w*|expect\s*\(|assertThat|verify\s*\(|should\b|toBe|toEqual|toHave)\b")
NUM_RE = re.compile(r"-?\d+(?:\.\d+)?")


# ---------------------------------------------------------------- parsing
def fenced_block(text, lang):
    m = re.search(r"^```" + re.escape(lang) + r"[ \t]*\n(.*?)^```", text, re.M | re.S)
    return m.group(1) if m else None


def parse_gates(block):
    gates, cur = [], None
    for raw in block.splitlines():
        line = raw.rstrip()
        if not line.strip() or line.strip().startswith("#"):
            continue
        s = line.strip()
        if not s.startswith("run:"):
            s = re.sub(r"\s+#.*$", "", s)          # komentar boleh di semua baris kecuali run:
        if s.startswith("- name:"):
            cur = {"name": s.split(":", 1)[1].strip(), "run": None, "pass": "exit=0", "timeout": 900}
            gates.append(cur)
        elif cur is not None and ":" in s:
            k, v = s.split(":", 1)
            k = k.strip()
            if k in ("run", "pass", "timeout", "cwd"):
                cur[k] = v.strip()
    for g in gates:
        if not g["run"]:
            sys.exit(f"[gate] gate '{g['name']}' tidak punya 'run:'")
    return gates


def parse_scope(block):
    scope = {"base": None, "allow": [], "protect": [], "waive": [], "ignore": []}
    key = None
    for raw in (block or "").splitlines():
        raw = re.sub(r"\s+#.*$", "", raw)          # buang komentar di akhir baris
        if not raw.strip() or raw.strip().startswith("#"):
            continue
        s = raw.strip()
        if s.startswith("- ") and key in ("allow", "protect", "waive", "ignore"):
            scope[key].append(s[2:].strip().strip("'\""))
        elif ":" in s:
            k, v = s.split(":", 1)
            key = k.strip()
            v = v.strip()
            if key == "base":
                scope["base"] = v or None
            elif v and key in ("allow", "protect", "waive", "ignore"):
                scope[key].extend(x.strip() for x in v.split(",") if x.strip())
    return scope


# ---------------------------------------------------------------- helpers
def sh(cmd, cwd=None, timeout=None):
    return subprocess.run(cmd, shell=True, cwd=cwd, capture_output=True, text=True,
                          timeout=timeout, errors="replace")


def git(args):
    r = subprocess.run(["git"] + args, capture_output=True, text=True, errors="replace")
    if r.returncode != 0:
        raise RuntimeError(r.stderr.strip())
    return r.stdout


def sha256(path):
    try:
        return hashlib.sha256(Path(path).read_bytes()).hexdigest()[:16]
    except OSError:
        return "-"


def match_any(path, patterns):
    # fnmatch: '*' juga cocok dengan '/', jadi 'src/**' mencakup seluruh subfolder src/.
    return any(fnmatch.fnmatchcase(path, p) for p in patterns)


def last_number(text):
    nums = NUM_RE.findall(text or "")
    return float(nums[-1]) if nums else None


def resolve_limit(expr, baseline_val):
    expr = expr.strip()
    m = re.fullmatch(r"baseline(?:\s*([+-])\s*(\d+(?:\.\d+)?)(%?))?", expr)
    if m:
        if baseline_val is None:
            return None
        if not m.group(1):
            return baseline_val
        delta = float(m.group(2))
        if m.group(3) == "%":
            delta = baseline_val * delta / 100.0
        return baseline_val + delta if m.group(1) == "+" else baseline_val - delta
    return float(expr)


def evaluate(cond, rc, out, baseline_val):
    """Return (ok: bool|None, detail: str). None = tidak bisa dinilai."""
    cond = cond.strip()
    k, _, v = cond.partition("=")
    k = k.strip().lower()
    if k == "exit":
        return rc == int(v), f"exit {rc} (syarat {v})"
    if k == "contains":
        return v in out, f"memuat '{v}'" if v in out else f"TIDAK memuat '{v}'"
    if k == "absent":
        return v not in out, f"tidak memuat '{v}'" if v not in out else f"MEMUAT '{v}'"
    if k in ("max", "min", "eq"):
        val = last_number(out)
        if val is None:
            return False, "tidak ada angka di output"
        lim = resolve_limit(v, baseline_val)
        if lim is None:
            return None, f"nilai {val:g}; baseline belum direkam"
        ok = {"max": val <= lim, "min": val >= lim, "eq": val == lim}[k]
        return ok, f"nilai {val:g} (syarat {k} {lim:g})"
    return False, f"syarat tidak dikenal: {cond}"


# ---------------------------------------------------------------- checks
def changed_files(base, extra_ignore=()):
    files = set(git(["diff", "--name-only", base]).split())
    files |= set(git(["ls-files", "--others", "--exclude-standard"]).split())
    ignore = IGNORE_IN_SCOPE + list(extra_ignore)
    return sorted(f for f in files if not match_any(f, ignore))


def scope_check(scope, files):
    problems = []
    protect = DEFAULT_PROTECT + scope["protect"]
    for f in files:
        if match_any(f, protect):
            problems.append(f"TERKUNCI diubah: {f}")
        elif scope["allow"] and not match_any(f, scope["allow"]):
            problems.append(f"di luar scope: {f}")
    return problems


def weakening_check(base, files, waive):
    problems = []
    untracked = set(git(["ls-files", "--others", "--exclude-standard"]).split())
    added_assert = removed_assert = 0
    for f in files:
        if f in untracked:
            try:
                added = Path(f).read_text(errors="replace").splitlines()
            except OSError:
                added = []
            removed = []
        else:
            diff = git(["diff", "-U0", base, "--", f])
            added = [l[1:] for l in diff.splitlines() if l.startswith("+") and not l.startswith("+++")]
            removed = [l[1:] for l in diff.splitlines() if l.startswith("-") and not l.startswith("---")]
            if not Path(f).exists() and TEST_PATH_RE.search(f) and "delete-test" not in waive:
                problems.append(f"[delete-test] file tes dihapus: {f}")
        for label, rx in WEAKENING_PATTERNS:
            if label in waive:
                continue
            for line in added:
                if re.search(rx, line):
                    problems.append(f"[{label}] {f}: {line.strip()[:120]}")
        if TEST_PATH_RE.search(f):
            added_assert += sum(1 for l in added if ASSERT_RE.search(l))
            removed_assert += sum(1 for l in removed if ASSERT_RE.search(l))
    if removed_assert > added_assert and "assertions" not in waive:
        problems.append(f"[assertions] assertion di file tes berkurang: -{removed_assert} +{added_assert}")
    return problems


# ---------------------------------------------------------------- main
def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("task")
    ap.add_argument("--baseline", action="store_true", help="rekam kondisi awal, tidak menggagalkan")
    ap.add_argument("--only", help="jalankan gate tertentu saja (dipisah koma), untuk checkpoint")
    args = ap.parse_args()

    root = git(["rev-parse", "--show-toplevel"]).strip()
    os.chdir(root)
    task_path = Path(args.task)
    text = task_path.read_text(encoding="utf-8")
    task_id = task_path.stem

    gblock = fenced_block(text, "gates")
    if not gblock:
        sys.exit("[gate] blok ```gates tidak ditemukan di task")
    gates = parse_gates(gblock)
    if args.only:
        wanted = {x.strip() for x in args.only.split(",")}
        gates = [g for g in gates if g["name"] in wanted]
    scope = parse_scope(fenced_block(text, "scope"))

    rep_dir = Path("reports") / task_id
    rep_dir.mkdir(parents=True, exist_ok=True)
    stamp = dt.datetime.now().strftime("%Y%m%d-%H%M%S")
    run_dir = rep_dir / ("baseline-" + stamp if args.baseline else stamp)
    run_dir.mkdir()
    baseline_file = rep_dir / "baseline.json"
    baseline = json.loads(baseline_file.read_text()) if baseline_file.exists() else {}

    head = git(["rev-parse", "--short", "HEAD"]).strip()
    dirty = bool(git(["status", "--porcelain"]).strip())
    results, failed = [], False

    for g in gates:
        try:
            r = sh(g["run"], cwd=g.get("cwd"), timeout=int(g["timeout"]))
            rc, out, err = r.returncode, r.stdout, r.stderr
        except subprocess.TimeoutExpired:
            rc, out, err = 124, "", f"TIMEOUT setelah {g['timeout']} detik"
        safe = re.sub(r"[^\w.-]", "_", g["name"])
        (run_dir / f"{safe}.out.txt").write_text(out)
        (run_dir / f"{safe}.err.txt").write_text(err)
        bval = baseline.get(g["name"], {}).get("value")
        if args.baseline:
            ok, detail = None, f"exit {rc}; nilai {last_number(out)}"
        else:
            ok, detail = evaluate(g["pass"], rc, out, bval)
        if ok is False or (ok is None and not args.baseline):
            failed = True
        results.append({"name": g["name"], "run": g["run"], "pass": g["pass"], "exit": rc,
                        "value": last_number(out), "ok": ok, "detail": detail,
                        "tail": (out + err).strip().splitlines()[-5:]})

    problems = []
    if scope["base"]:
        try:
            files = changed_files(scope["base"], scope["ignore"])
            if not args.baseline:
                problems += scope_check(scope, files)
                problems += weakening_check(scope["base"], files, set(scope["waive"]))
        except RuntimeError as e:
            problems.append(f"git gagal (base '{scope['base']}'): {e}")
            files = []
    else:
        files = []
        if not args.baseline:
            problems.append("blok ```scope tanpa 'base:' — cek scope & pelemahan tes dilewati")
    if problems and not args.baseline:
        failed = True

    if args.baseline:
        baseline = {r["name"]: {"value": r["value"], "exit": r["exit"]} for r in results}
        baseline["_meta"] = {"head": head, "at": stamp}
        baseline_file.write_text(json.dumps(baseline, indent=2))

    verdict = "BASELINE DIREKAM" if args.baseline else ("GAGAL" if failed else "LULUS")
    lines = [
        f"# Gate {task_id} — {verdict}",
        "",
        f"- waktu: {stamp} · HEAD: {head}{' (+perubahan belum di-commit)' if dirty else ''}",
        f"- sha256 task: {sha256(task_path)} · sha256 gate.py: {sha256(__file__)}",
        f"- file berubah vs base ({scope['base'] or '-'}): {len(files)}",
        "",
        "| gate | syarat | hasil | keterangan |",
        "|---|---|---|---|",
    ]
    for r in results:
        mark = "—" if r["ok"] is None else ("✅" if r["ok"] else "❌")
        lines.append(f"| {r['name']} | `{r['pass']}` | {mark} | {r['detail']} |")
    if not args.baseline:
        lines += ["", "## Scope & pelemahan tes", ""]
        lines += [f"- ❌ {p}" for p in problems] or ["- ✅ tidak ada temuan"]
    lines += ["", f"Log lengkap: {run_dir}/"]
    summary = "\n".join(lines)
    (run_dir / "summary.md").write_text(summary + "\n")
    (run_dir / "summary.json").write_text(json.dumps(
        {"task": task_id, "verdict": verdict, "head": head, "dirty": dirty, "results": results,
         "problems": problems, "files": files}, indent=2))
    print(summary)
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
