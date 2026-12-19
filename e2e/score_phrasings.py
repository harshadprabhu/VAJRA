#!/usr/bin/env python3
"""Scores Vajra's instant rules against e2e/phrasings.tsv (written by gen_phrasings.py): how many everyday sentences are
understood as intended, per kind, with the most common failures. No phone needed.
Usage: python3 e2e/score_phrasings.py <classpath with ExploreKt>   (SHOW=n prints n failures; KIND=regex filters)
"""
import collections, os, re, subprocess, sys

here = os.path.dirname(os.path.abspath(__file__))
rows = []
for line in open(os.path.join(here, "phrasings.tsv")):
    if line.startswith("#") or not line.strip(): continue
    kind, ctx, said, exp = line.rstrip("\n").split("\t")
    rows.append((kind, ctx, said, [e for e in exp.split(" ;; ") if e]))
inp = "\n".join(f"{ctx}\t{said}" for _, ctx, said, _ in rows) + "\n"
out = subprocess.run(["java", "-cp", sys.argv[1], "ExploreKt"], input=inp, capture_output=True, text=True).stdout
plans = {}
for l in out.splitlines():
    if " -> " in l:
        k, p = l.split(" -> ", 1); plans[k] = p

def ok(plan, exp):
    pos = 0
    for e in exp:
        if e.startswith("!"):
            if re.search(e[1:], plan, re.I): return False
            continue
        m = re.compile(e, re.I).search(plan, pos)
        if not m: return False
        pos = m.end()
    return True

by = collections.defaultdict(lambda: [0, 0]); fails = []
kf = os.environ.get("KIND")
for kind, ctx, said, exp in rows:
    if kf and not re.search(kf, kind): continue
    p = plans.get(f"{ctx}\t{said}", "?")
    good = ok(p, exp)
    by[kind][0 if good else 1] += 1
    if not good: fails.append((kind, ctx, said, exp, p))
tot_ok = sum(v[0] for v in by.values()); tot = sum(sum(v) for v in by.values())
for k, (g, b) in sorted(by.items(), key=lambda kv: kv[1][1] / max(1, sum(kv[1])), reverse=True):
    print(f"{100 * g / (g + b):5.1f}%  {g:4d}/{g + b:<4d} {k}")
for kind, ctx, said, exp, p in fails[: int(os.environ.get("SHOW", "40"))]:
    print(f"- [{kind}] {said}\n    want {exp}\n    got  {p}")
print(f"\nVajra understands {tot_ok} of {tot} everyday phrasings as intended ({100 * tot_ok / max(1, tot):.1f}%)")
