#!/usr/bin/env python3
"""Offline check of the 1,000 scenarios against Vajra's instant rules (no emulator, seconds).

For every command, Router.plan (the same understanding the phone uses) must contain each step's expected meaning, in
order (e2e/scenarios-1000.expect.json, written by gen_scenarios.py). Commands whose steps all have an instant rule must
not fall back to the AI ("model:").
Usage: python3 e2e/check_rules.py <classpath of the compiled rules incl. ExploreKt>   (prints mismatches + a score)
"""
import json, os, re, subprocess, sys

here = os.path.dirname(__file__)
expect = json.load(open(os.path.join(here, "scenarios-1000.expect.json")))
cmds = list(expect)
out = subprocess.run(["java", "-cp", sys.argv[1], "ExploreKt"], input="\n".join(cmds) + "\n", capture_output=True, text=True).stdout
plans = {}
for line in out.splitlines():
    if " -> " not in line: continue
    c, p = line.split(" -> ", 1)
    plans[c.strip()] = p
ok = bad = 0
fails = []
for c in cmds:
    p = plans.get(c, "?")
    pos, good = 0, True
    for e in expect[c]:
        m = re.compile(e, re.I).search(p, pos)
        if not m: good = False; break
        pos = m.end()
    # (agent scenarios have no expectation: the screen agent does them)
    if good and expect[c] and "model:" in p and not any(e == "model:" for e in expect[c]): good = False
    if good: ok += 1
    else: bad += 1; fails.append((c, expect[c], p))
for c, e, p in fails[: int(os.environ.get("SHOW", "60"))]:
    print(f"- {c}\n    want {e}\n    got  {p}")
print(f"\nrules understand {ok} of {len(cmds)} as intended ({bad} not)")
