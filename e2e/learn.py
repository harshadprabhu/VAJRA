"""
The "subconscious": after an emulator run, merge what Vajra learned into the shared library that ships in the app,
and keep a record of every scenario tried.

  python3 e2e/learn.py results/
    -> android/app/src/main/assets/knowledge/paths.json   {kind of task: {steps, ok, fail, updated}}
    -> knowledge/runs.jsonl                                one line per scenario: what was asked, worked or not, time, path

Paths are stored with blanks ({target1}, {text1}) instead of names and messages, so nothing personal is kept.
A path is used by phones only when its record is trusted (Paths.trusted: worked and never failed, or >= 80% over 2+).
"""
import csv, datetime, json, os, re, sys

res = sys.argv[1]
lib_path = "android/app/src/main/assets/knowledge/paths.json"
runs_path = "knowledge/runs.jsonl"
os.makedirs("knowledge", exist_ok=True)

lib = {}
if os.path.exists(lib_path):
    try:
        lib = json.load(open(lib_path))
    except Exception:
        lib = {}

def load(name):
    p = os.path.join(res, "learned", name)
    try:
        return json.load(open(p)) if os.path.getsize(p) > 2 else {}
    except Exception:
        return {}

paths, stats = load("paths.json"), load("path_stats.json")
today = datetime.date.today().isoformat()
PERSONAL = re.compile(r"\+?\d[\d\s-]{6,}\d|@[\w.]+\.\w+")  # phone numbers, emails: never kept
added = 0
for key, steps in paths.items():
    if not isinstance(steps, list) or any(PERSONAL.search(s) for s in steps):
        continue
    st = stats.get(key, {"ok": 1, "fail": 0})
    e = lib.get(key, {"steps": steps, "ok": 0, "fail": 0})
    if st.get("ok", 0) > 0:
        e["steps"] = steps  # the newest path that worked
    e["ok"] = e.get("ok", 0) + st.get("ok", 0)
    e["fail"] = e.get("fail", 0) + st.get("fail", 0)
    e["updated"] = today
    lib[key] = e
    added += 1
json.dump(lib, open(lib_path, "w"), indent=1, sort_keys=True)

n = 0
csv_path = os.path.join(res, "results.csv")
if os.path.exists(csv_path):
    with open(runs_path, "a") as out:
        for r in csv.DictReader(open(csv_path)):
            out.write(json.dumps({"date": today, "category": r["category"], "asked": r["command"], "worked": r["ok"] == "1",
                                  "ms": int(r["ms"]) if r.get("ms", "").isdigit() else None, "path": r.get("path"),
                                  "result": (r.get("result") or "")[:200]}) + "\n")
            n += 1
print(f"library: {len(lib)} kinds of task ({added} updated); runs.jsonl +{n} scenarios")

# The app map (screens + roads), learned by the agent and the exploration robot. The phone's file holds the shared map
# it started from plus what it learned, so only the difference is added (several emulators, no double counting).
map_path = "android/app/src/main/assets/knowledge/appmap.tsv"
def read_map(p):
    nodes, edges = {}, {}
    try:
        for line in open(p, encoding="utf-8"):
            f = line.rstrip("\n").split("\t")
            if f[0] == "N" and len(f) >= 5:
                nodes[f[1]] = (f[2], f[3], set(x for x in f[4].split("|") if x))
            elif f[0] == "E" and len(f) >= 6:
                edges[(f[1], f[2], f[3])] = [int(f[4] or 0), int(f[5] or 0)]
    except Exception:
        pass
    return nodes, edges
base_n, base_e = read_map(map_path)
# The map the APK was built with (set MAP_BASE when merging several emulators one after another).
start_e = read_map(os.environ.get("MAP_BASE", map_path))[1]
mine = os.path.join(res, "learned", "appmap.tsv")
if os.path.exists(mine) and os.path.getsize(mine) > 0:
    n_new, e_new = read_map(mine)
    for k, (app, title, labels) in n_new.items():
        if PERSONAL.search(title): continue
        old = base_n.get(k)
        base_n[k] = (app, title, set(list((old[2] if old else set()) | {l for l in labels if not PERSONAL.search(l)})[:80]))
    for k, (ok, fail) in e_new.items():
        if PERSONAL.search(k[2]): continue
        b = base_e.get(k, [0, 0]); was = start_e.get(k, [0, 0])
        base_e[k] = [b[0] + max(0, ok - was[0]), b[1] + max(0, fail - was[1])]
    with open(map_path, "w", encoding="utf-8") as out:
        for k, (app, title, labels) in sorted(base_n.items()):
            out.write(f"N\t{k}\t{app}\t{title}\t{'|'.join(sorted(labels))}\n")
        for (a, b, tap), (ok, fail) in sorted(base_e.items()):
            out.write(f"E\t{a}\t{b}\t{tap}\t{ok}\t{fail}\n")
    print(f"app map: {len(base_n)} screens, {len(base_e)} roads")
