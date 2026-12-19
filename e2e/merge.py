#!/usr/bin/env python3
"""Merges the shards of a big emulator run (results-*/results.csv) into one report: overall and per category,
how it was done, speed, AI-limit failures counted apart, and every failure listed.
Usage: python3 e2e/merge.py <dir with results-* folders> > report.md"""
import csv, glob, os, re, statistics, sys

LIMIT = re.compile(r"used (up|today)|allowance|quota|rate.?limit|429|every connected AI is busy|No AI", re.I)
root = sys.argv[1]
rows = []
for f in sorted(glob.glob(os.path.join(root, "*", "results.csv"))):
    with open(f, newline="") as fh:
        for r in csv.DictReader(fh):
            r["shard"] = os.path.basename(os.path.dirname(f))
            rows.append(r)
if not rows:
    print("No results."); sys.exit(0)

ok = [r for r in rows if r["ok"] == "1"]
lim = [r for r in rows if r["ok"] != "1" and LIMIT.search(r["result"] or "")]
real = len(rows) - len(lim)
print(f"# Big emulator run: {len(rows)} scenarios\n")
print(f"**Passed {len(ok)} of {len(rows)} = {100 * len(ok) / len(rows):.1f}%**")
print(f"\nNot counting {len(lim)} that failed only because the free AI allowance ran out: "
      f"{len(ok)} of {real} = {100 * len(ok) / max(real, 1):.1f}%\n")

def ms(r):
    try: return int(r["ms"])
    except: return None

print("| Category | Passed | Of | % | AI limit | Median s |\n|---|---|---|---|---|---|")
for cat in ["one", "two", "three", "four", "agent"] + sorted({r["category"] for r in rows} - {"one", "two", "three", "four", "agent"}):
    rs = [r for r in rows if r["category"] == cat]
    if not rs: continue
    p = sum(r["ok"] == "1" for r in rs); l = sum(r in lim for r in rs)
    t = [ms(r) for r in rs if ms(r)]
    print(f"| {cat} | {p} | {len(rs)} | {100 * p / len(rs):.0f}% | {l} | {statistics.median(t) / 1000 if t else 0:.1f} |")

print("\n| How it was done | Commands | Passed | Median s |\n|---|---|---|---|")
paths = {}
for r in rows:
    k = re.sub(r" \(\d+ turns\)", "", r["path"] or "?"); paths.setdefault(k, []).append(r)
for k, rs in sorted(paths.items(), key=lambda x: -len(x[1])):
    t = [ms(r) for r in rs if ms(r)]
    print(f"| {k} | {len(rs)} | {sum(r['ok'] == '1' for r in rs)} | {statistics.median(t) / 1000 if t else 0:.1f} |")

# The most common reasons, roughly grouped, so the next fixes are obvious.
print("\n## Why scenarios failed (grouped)\n")
groups = {}
for r in rows:
    if r["ok"] == "1": continue
    res = r["result"] or ""
    key = ("AI allowance ran out" if LIMIT.search(res) else
           "setting not changed (checked on the phone)" if "[state:" in res else
           "no result in time" if res.startswith("(no result") else
           "Vajra asked a question" if res.startswith("Question:") else
           "Vajra said it couldn't" if re.search(r"couldn't|could not|didn't work|stuck|failed", res, re.I) else
           "wrong app or screen afterwards")
    groups.setdefault(key, []).append(r)
for k, rs in sorted(groups.items(), key=lambda x: -len(x[1])):
    print(f"- **{k}**: {len(rs)}")

print("\n## Every failure\n\n| Category | Command | Result | App after |\n|---|---|---|---|")
for r in rows:
    if r["ok"] != "1":
        print(f"| {r['category']} | {r['command']} | {(r['result'] or '').replace('|', '/')[:220]} | {r['screen']} |")
