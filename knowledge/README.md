# Vajra's shared memory (the "subconscious")

- `../android/app/src/main/assets/knowledge/paths.json` ships inside the app. Each entry is a *kind* of task
  (from the task card's actions and apps, not anyone's wording) with the steps that did it, written by name with
  blanks for names, numbers and messages (`{target1}`, `{text1}`), plus how often it worked (`ok`) and failed (`fail`).
  A phone uses an entry only if its record is trusted: worked and never failed, or at least 80% success over 2+ uses.
- `runs.jsonl` is every scenario tried in emulator runs: what was asked, whether it worked, how long it took, and how
  (instant rules, plan, memory, agent).
- `e2e/learn.py` merges each emulator run into both files; the "Emulator tests" workflow commits them.
- Next (planned): phones that opt in send their own trusted paths (same blank-filled form) to a small cloud library,
  so one person's success helps everyone; the same judgment decides what is shared back.
