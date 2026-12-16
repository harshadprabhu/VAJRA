"""
Finds and opens any installed Windows app by a spoken name: Start menu shortcuts
(classic programs) and Store apps, with forgiving matching ("power point",
"ms word", "whats app", small typos). Also closes apps by name.
"""

from __future__ import annotations

import json
import os
import re
import subprocess
import time
from dataclasses import dataclass
from pathlib import Path


@dataclass
class App:
    name: str
    target: str      # .lnk path, or a Store app's AppID
    store: bool = False


ALIASES = {
    "word": "Word", "ms word": "Word", "microsoft word": "Word", "excel": "Excel", "ms excel": "Excel",
    "powerpoint": "PowerPoint", "ppt": "PowerPoint", "outlook": "Outlook", "teams": "Microsoft Teams",
    "browser": "Google Chrome", "chrome": "Google Chrome", "edge": "Microsoft Edge", "notepad": "Notepad",
    "calculator": "Calculator", "paint": "Paint", "camera": "Camera", "photos": "Photos",
    "terminal": "Terminal", "cmd": "Command Prompt", "command prompt": "Command Prompt",
    "vs code": "Visual Studio Code", "vscode": "Visual Studio Code", "code": "Visual Studio Code",
    "whatsapp": "WhatsApp", "spotify": "Spotify", "store": "Microsoft Store", "snipping tool": "Snipping Tool",
    "clock": "Clock", "alarms": "Clock", "mail": "Mail", "calendar": "Calendar", "control panel": "Control Panel",
}

_cache: tuple[float, list[App]] | None = None


def squash(s: str) -> str:
    return re.sub(r"[^\w]", "", s.lower())


def distance(a: str, b: str) -> int:
    dp = list(range(len(b) + 1))
    for i in range(1, len(a) + 1):
        prev, dp[0] = dp[0], i
        for j in range(1, len(b) + 1):
            cur = dp[j]
            dp[j] = min(dp[j] + 1, dp[j - 1] + 1, prev + (a[i - 1] != b[j - 1]))
            prev = cur
    return dp[len(b)]


def score(label: str, spoken: str) -> int:
    l, w = label.lower(), spoken.lower().strip()
    ls, ws = squash(label), squash(spoken)
    if not ws:
        return 0
    if l == w or ls == ws:
        return 100
    if ls.startswith(ws):
        return 85
    if any(squash(part) == ws for part in l.split()):
        return 80
    if ws in ls and len(ws) >= 3:
        return 70
    if ls in ws and len(ls) >= 3:
        return 60
    initials = "".join(p[0] for p in re.split(r"[\s\-_.]+", l) if p)
    if initials == ws and len(ws) >= 2:
        return 55
    d = distance(ls, ws)
    if d <= (1 if len(ws) <= 4 else 2):
        return 50 - d * 10
    return 0


def best_match(apps: list[App], spoken: str) -> App | None:
    want = ALIASES.get(spoken.lower().strip(), spoken)
    scored = [(score(a.name, want), a) for a in apps]
    scored = [x for x in scored if x[0] > 0]
    if not scored:
        return None
    # Prefer the shortest name among equal scores ("Word" over "Word Online").
    scored.sort(key=lambda x: (-x[0], len(x[1].name)))
    return scored[0][1]


def _start_menu_dirs() -> list[Path]:
    dirs = []
    for var in ("PROGRAMDATA", "APPDATA"):
        base = os.environ.get(var)
        if base:
            dirs.append(Path(base) / "Microsoft" / "Windows" / "Start Menu" / "Programs")
    return dirs


def installed() -> list[App]:
    """All launchable apps, cached for 5 minutes."""
    global _cache
    if _cache and time.time() - _cache[0] < 300:
        return _cache[1]
    apps: list[App] = []
    seen = set()
    for d in _start_menu_dirs():
        if d.exists():
            for lnk in d.rglob("*.lnk"):
                name = lnk.stem
                if re.search(r"uninstall|readme|help|website|documentation", name, re.I):
                    continue
                if name.lower() not in seen:
                    seen.add(name.lower())
                    apps.append(App(name, str(lnk)))
    # Store apps (Calculator, Photos, WhatsApp, Spotify from the Store...)
    try:
        out = subprocess.run(
            ["powershell", "-NoProfile", "-Command", "Get-StartApps | ConvertTo-Json -Compress"],
            capture_output=True, text=True, timeout=15,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        ).stdout
        for item in json.loads(out or "[]"):
            name, appid = item.get("Name", ""), item.get("AppID", "")
            if name and appid and name.lower() not in seen:
                seen.add(name.lower())
                apps.append(App(name, appid, store=True))
    except (OSError, ValueError, subprocess.SubprocessError):
        pass
    _cache = (time.time(), apps)
    return apps


def open_app(spoken: str) -> str:
    app = best_match(installed(), spoken)
    if app is None:
        close = sorted({a.name for a in installed()}, key=lambda n: distance(squash(n)[: len(squash(spoken)) + 2], squash(spoken)))[:3]
        raise LookupError(f"no app called '{spoken}' (closest: {', '.join(close)})")
    if app.store:
        subprocess.Popen(["explorer.exe", f"shell:AppsFolder\\{app.target}"])
    else:
        os.startfile(app.target)  # type: ignore[attr-defined]
    return f"Opened {app.name}."


def close_app(spoken: str) -> str:
    from pywinauto import Desktop

    desk = Desktop(backend="uia")
    if not spoken:
        win = desk.window(active_only=True).wrapper_object()
        title = win.window_text()
        win.close()
        return f"Closed {title or 'the window'}."
    want = ALIASES.get(spoken.lower(), spoken)
    best, best_score = None, 0
    for w in desk.windows():
        try:
            title = w.window_text()
            if not title or not w.is_visible():
                continue
            s = max(score(title, want), *(score(part, want) for part in re.split(r" [-–|] ", title)))
            if s > best_score:
                best, best_score = w, s
        except Exception:
            continue
    if best is None or best_score < 50:
        raise LookupError(f"no open window for '{spoken}'")
    title = best.window_text()
    best.close()
    return f"Closed {title}."
