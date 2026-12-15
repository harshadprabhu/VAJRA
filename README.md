# Vajra

A private research project: a voice- and text-driven AI agent that operates a
Windows PC and an Android phone from plain English commands, using an
open-weight model we host ourselves (no per-token fees).

Full plan, architecture, to-do list and risks: [Project Vajra doc](https://claude.ai/artifact/Rc8fZcvPC3dawHa33z5g1K) (private).

## Repository layout

```
server/modal_app.py       GPU model server (vLLM + Qwen3-8B on Modal), scales to zero
windows-client/           Windows client (Python): UI Automation screen reader + actions
android/                  Android client (Kotlin): accessibility service + overlay
.github/workflows/        CI: builds the Android APK on every push to android/
docs/                     Notes and decisions
```

## 1. Model server (needed by both clients)

```
pip install modal
modal setup
modal secret create vajra-api VAJRA_API_KEY=<a-long-random-string>
modal deploy server/modal_app.py
```

Copy the printed URL and add `/v1` to it. That URL and your key go into
each client's settings. No card on Modal = $5/month credit; with a card, $30.

## 2. Android app

Every push that changes `android/` builds a new APK in GitHub Actions.

1. On your phone, open the GitHub app (or github.com) → this repo → **Releases** → **latest**.
2. Download `vajra-<number>.apk` and open it. Allow installs from that source when asked.
3. Open Vajra → **Open accessibility settings** → Installed apps → **Vajra** → turn it on.
4. Back in Vajra, tap **Download on-device model** (about 2.6 GB, on Wi-Fi). Keep Vajra open until it finishes.
5. Choose a mode: **Phone first, server if stuck** (default), **Phone only**, or **Server only**.
6. Optional: fill in the server URL and API key (the fallback), then **Save settings**.
7. Type a command (or tap **Speak**) and tap **Run**.

How phone-first works: the on-device model (Gemma 4 E2B via Google LiteRT-LM)
plans each step. If its answer is unusable, a step fails twice, or it repeats
itself, the rest of the task goes to the server. Every finished task is saved
on the phone as a recipe and reused next time the same command is given;
recipes are marked unsynced until the central server exists (phase 2).

A bar at the bottom of the screen shows each step, a **Stop** button, and
**Allow / Deny** before anything that sends, deletes, pays, posts or calls.

Note: Speak uses the phone's own speech recogniser. Vajra asks for offline
recognition, but some phones still send audio to Google. A local wake word and
speech-to-text replace this later in the plan.

## 3. Windows client

```
cd windows-client
python -m venv .venv
.venv\Scripts\activate
pip install -r requirements.txt
copy config.example.toml config.toml   # then fill in URL and key
python -m vajra
```

Stop with Ctrl+Alt+J. Vajra asks before risky actions.

### Phase 1 test (the gate): 15 of 20 must pass

1. Open Notepad and type "hello world"
2. Save the Notepad file as test.txt on the Desktop
3. Open Calculator
4. Open File Explorer and go to Downloads
5. Create a new folder called Vajra Test on the Desktop
6. Open Excel and start a blank workbook
7. In Excel, type Name, Age in A1 and B1
8. Open Chrome and go to google.com
9. Search Google for "weather Mumbai"
10. Open a new Chrome tab
11. Open Settings and go to Display
12. Turn on dark mode
13. Minimise all windows
14. Open the Snipping Tool
15. Open Paint
16. Open Word and type a heading "Vajra"
17. Close Notepad without saving
18. Open Task Manager
19. Open the Downloads folder and sort by date
20. Open Outlook and start a new email (don't send)

## Known limits

- Apps that draw their own controls (Premiere Pro, games, some banking apps)
  expose little to the screen reader. App plugins and a vision fallback come later.
- No memory yet: each command starts fresh. Recipes come in phase 2.
- The Android signing key in `android/app/` is for personal builds only.
  Replace it before any public release.
