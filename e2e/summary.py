"""Scorecard for the Vajra benchmark: accuracy per category, speed per path, how much runs without AI."""
import csv, statistics, sys

rows = list(csv.DictReader(open(sys.argv[1])))
def pct(a, b): return f"{100 * a / b:.0f}%" if b else "-"
def q(xs, p):
    xs = sorted(xs)
    return xs[min(len(xs) - 1, int(round(p * (len(xs) - 1))))] if xs else None

print("\n## Scorecard\n")
ok = sum(int(r["ok"]) for r in rows)
print(f"**Accuracy: {ok}/{len(rows)} = {pct(ok, len(rows))}** (target 90%+)\n")
print("| Category | Correct | Median ms | Slowest ms |")
print("|---|---|---|---|")
cats = {}
for r in rows: cats.setdefault(r["category"], []).append(r)
for c, rs in cats.items():
    ms = [int(r["ms"]) for r in rs if r["ms"]]
    print(f"| {c} | {sum(int(r['ok']) for r in rs)}/{len(rs)} | {statistics.median(ms) if ms else '-'} | {max(ms) if ms else '-'} |")
print("\n| How it was done | Commands | Median ms | 90th pct ms | Target |")
print("|---|---|---|---|---|")
targets = {"agent": "-", "instant": "< 1000", "ai-plan": "first step < 2500", "ai-steps": "-", "ai-answer": "< 3000", "stop": "< 5000"}
paths = {}
for r in rows: paths.setdefault(r["path"].split(" (")[0], []).append(r)
for p, rs in paths.items():
    ms = [int(r["ms"]) for r in rs if r["ms"]]
    print(f"| {p} | {len(rs)} | {statistics.median(ms) if ms else '-'} | {q(ms, 0.9) or '-'} | {targets.get(p, '-')} |")
firsts = [int(r["first_step_ms"]) for r in rows if r["first_step_ms"]]
for cat, label in (("voice", "Voice (spoken by TTS, heard by Vajra)"), ("guess", "Picking among recogniser guesses")):
    vs = [r for r in rows if r["category"] == cat]
    if vs:
        vms = [int(r["ms"]) for r in vs if r["ms"]]
        print(f"\n**{label}: {sum(int(r['ok']) for r in vs)}/{len(vs)} right**, median {statistics.median(vms) if vms else '-'} ms after the words were understood.")
new = [r for r in rows if r["category"] == "new"]
if new:
    nms = [int(r["ms"]) for r in new if r["ms"]]
    print(f"\n**New tasks (no ready-made rule): {sum(int(r['ok']) for r in new)}/{len(new)} done right**, median {statistics.median(nms) if nms else '-'} ms.")
if firsts:
    print(f"\nAI planner, time to the first action: median {statistics.median(firsts)} ms, slowest {max(firsts)} ms.")
inst = len(paths.get("instant", []))
print(f"\nHandled instantly with no AI: {pct(inst, len(rows))} of commands.")
