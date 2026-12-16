"""
Instant everyday skills for Windows, no AI needed.

parse(command) turns plain English into a Skill (pure Python, testable anywhere).
run(skill) carries it out on Windows and returns what was done, ready to show or speak.
"""

from __future__ import annotations

import datetime as _dt
import json
import os
import re
import subprocess
import urllib.parse
import webbrowser
from dataclasses import dataclass, field
from pathlib import Path

from . import calc
from .config import app_dir


@dataclass
class Skill:
    kind: str
    args: dict = field(default_factory=dict)
    risky: bool = False


def _m(pattern: str, text: str):
    return re.fullmatch(pattern, text, flags=re.I)


SETTINGS_PAGES = {
    "wifi": "ms-settings:network-wifi", "wi-fi": "ms-settings:network-wifi",
    "bluetooth": "ms-settings:bluetooth", "display": "ms-settings:display",
    "brightness": "ms-settings:display", "sound": "ms-settings:sound",
    "battery": "ms-settings:batterysaver", "battery saver": "ms-settings:batterysaver",
    "power": "ms-settings:powersleep", "storage": "ms-settings:storagesense",
    "apps": "ms-settings:appsfeatures", "notifications": "ms-settings:notifications",
    "focus": "ms-settings:quiethours", "do not disturb": "ms-settings:quiethours",
    "dark mode": "ms-settings:colors", "colors": "ms-settings:colors",
    "personalization": "ms-settings:personalization", "background": "ms-settings:personalization-background",
    "windows update": "ms-settings:windowsupdate", "updates": "ms-settings:windowsupdate",
    "vpn": "ms-settings:network-vpn", "hotspot": "ms-settings:network-mobilehotspot",
    "airplane mode": "ms-settings:network-airplanemode", "flight mode": "ms-settings:network-airplanemode",
    "mouse": "ms-settings:mousetouchpad", "touchpad": "ms-settings:devices-touchpad",
    "printers": "ms-settings:printers", "keyboard": "ms-settings:typing",
    "language": "ms-settings:regionlanguage", "date and time": "ms-settings:dateandtime",
    "accounts": "ms-settings:yourinfo", "privacy": "ms-settings:privacy",
    "accessibility": "ms-settings:easeofaccess", "night light": "ms-settings:nightlight",
}

FOLDERS = {
    "downloads": "Downloads", "documents": "Documents", "desktop": "Desktop", "pictures": "Pictures",
    "photos": "Pictures", "music": "Music", "videos": "Videos",
}

SITES = {
    "youtube": "https://www.youtube.com/results?search_query={}",
    "amazon": "https://www.amazon.in/s?k={}",
    "flipkart": "https://www.flipkart.com/search?q={}",
    "wikipedia": "https://en.wikipedia.org/w/index.php?search={}",
    "google": "https://www.google.com/search?q={}",
    "maps": "https://www.google.com/maps/search/{}",
    "github": "https://github.com/search?q={}",
    "linkedin": "https://www.linkedin.com/search/results/all/?keywords={}",
    "stack overflow": "https://stackoverflow.com/search?q={}",
}


def parse(c: str) -> Skill | None:
    c = c.strip()
    low = c.lower()

    # time, date, battery, maths
    if _m(r"(?:what(?:'?s| is) the )?time(?: is it)?(?: now)?|what time is it\??", c):
        return Skill("time")
    if _m(r"(?:what(?:'?s| is) )?(?:today'?s? )?(?:the )?(?:date|day)(?: today)?\??|what day is (?:it|today)\??", c):
        return Skill("date")
    if re.search(r"\bbattery\b", low) and re.match(r"(?:how much|what|check|show|battery)", low):
        return Skill("battery")
    v = calc.from_speech(c)
    if v is not None:
        return Skill("answer", {"text": f"That's {calc.fmt(v)}."})

    # volume and media (Windows media keys)
    if _m(r"(?:turn |make it )?(?:the )?(?:volume|sound) (?:up|louder)|louder|volume up|increase (?:the )?volume", c):
        return Skill("key", {"keys": "{VK_VOLUME_UP}" * 5, "say": "Volume up."})
    if _m(r"(?:turn |make it )?(?:the )?(?:volume|sound) (?:down|lower)|quieter|softer|volume down|(?:decrease|lower) (?:the )?volume", c):
        return Skill("key", {"keys": "{VK_VOLUME_DOWN}" * 5, "say": "Volume down."})
    if _m(r"(?:un)?mute(?: the)?(?: volume| sound| audio)?", c):
        return Skill("key", {"keys": "{VK_VOLUME_MUTE}", "say": "Toggled mute."})
    if _m(r"(?:pause|stop|play|resume)(?: the)?(?: music| song| video| playback)?", c):
        return Skill("key", {"keys": "{VK_MEDIA_PLAY_PAUSE}", "say": "Play/pause."})
    if _m(r"(?:next|skip)(?: song| track| video)?|play (?:the )?next (?:song|track)", c):
        return Skill("key", {"keys": "{VK_MEDIA_NEXT_TRACK}", "say": "Next."})
    if _m(r"previous(?: song| track| video)?|play (?:the )?previous (?:song|track)|last song", c):
        return Skill("key", {"keys": "{VK_MEDIA_PREV_TRACK}", "say": "Previous."})

    # window and desktop actions
    if _m(r"(?:show (?:the )?desktop|minimi[sz]e (?:all|everything)(?: windows)?|go (?:to )?(?:the )?desktop)", c):
        return Skill("key", {"keys": "{VK_LWIN down}d{VK_LWIN up}", "say": "Showing the desktop."})
    if _m(r"(?:take|capture|grab)(?: a)? screen ?shot", c):
        return Skill("screenshot")
    if _m(r"(?:snip|snipping tool|take a snip|screen ?shot (?:a )?(?:part|region|area))", c):
        return Skill("key", {"keys": "{VK_LWIN down}{VK_SHIFT down}s{VK_SHIFT up}{VK_LWIN up}", "say": "Select an area to snip."})
    if _m(r"lock(?: the| my)?(?: pc| computer| laptop| screen)?", c):
        return Skill("lock")
    if _m(r"(?:open )?task manager", c):
        return Skill("run", {"cmd": "taskmgr", "say": "Opened Task Manager."})
    if _m(r"(?:switch|change) (?:the )?window|alt tab|next window", c):
        return Skill("key", {"keys": "%{TAB}", "say": "Switched window."})
    if _m(r"(?:maximi[sz]e|full ?screen)(?: (?:this|the) window)?", c):
        return Skill("key", {"keys": "{VK_LWIN down}{UP}{VK_LWIN up}", "say": "Maximised."})
    if _m(r"minimi[sz]e(?: (?:this|the) window)?", c):
        return Skill("key", {"keys": "{VK_LWIN down}{DOWN}{VK_LWIN up}", "say": "Minimised."})
    if _m(r"(?:shut ?down|turn off|power off|restart|reboot)(?: the| my)?(?: pc| computer| laptop)?", c):
        return Skill("power", {"what": "restart" if "re" in low[:4] else "shutdown"}, risky=True)
    if _m(r"(?:put (?:the |my )?(?:pc|computer|laptop) to )?sleep(?: mode)?", c):
        return Skill("power", {"what": "sleep"}, risky=True)

    # settings pages
    m = _m(r"(?:open|show|go to)? ?(?:the )?(.+?) settings|(?:open|show) settings for (.+)", c)
    if m:
        key = (m.group(1) or m.group(2)).lower().strip()
        if key in SETTINGS_PAGES:
            return Skill("uri", {"uri": SETTINGS_PAGES[key], "say": f"Opened {key} settings."})
    m = _m(r"(?:turn |switch )?(?:on|off) (?:the )?(wi-?fi|bluetooth|night light|airplane mode|flight mode|hotspot|dark mode)|"
           r"(?:turn |switch )?(?:the )?(wi-?fi|bluetooth|night light|airplane mode|flight mode|hotspot|dark mode) (?:on|off)", c)
    if m:
        key = (m.group(1) or m.group(2)).lower().replace("wi-fi", "wifi")
        return Skill("uri", {"uri": SETTINGS_PAGES.get(key, "ms-settings:"),
                             "say": f"Opened {key} settings; flip the switch there."})
    if _m(r"(?:open )?(?:windows |pc )?settings", c):
        return Skill("uri", {"uri": "ms-settings:", "say": "Opened Settings."})

    # folders
    m = _m(r"(?:open|show|go to)(?: the| my)? (downloads|documents|desktop|pictures|photos|music|videos)(?: folder)?", c)
    if m:
        return Skill("folder", {"name": FOLDERS[m.group(1).lower()]})
    if _m(r"(?:open )?(?:file explorer|explorer|this pc|my computer|files)", c):
        return Skill("run", {"cmd": "explorer", "say": "Opened File Explorer."})

    # searches and sites
    m = _m(r"(?:search|look up|find|check)(?: for)? (.+?) (?:on|in) (youtube|amazon|flipkart|wikipedia|google|maps|github|linkedin|stack overflow)", c)
    if m:
        return Skill("url", {"url": SITES[m.group(2).lower()].format(urllib.parse.quote_plus(m.group(1))),
                             "say": f"Searching {m.group(2)} for {m.group(1)}."})
    m = _m(r"play (.+?) on youtube", c)
    if m:
        return Skill("url", {"url": SITES["youtube"].format(urllib.parse.quote_plus(m.group(1))), "say": f"Finding {m.group(1)} on YouTube."})
    m = _m(r"(?:navigate|directions|take me|route|how do i get) (?:to )?(.+)", c)
    if m:
        return Skill("url", {"url": "https://www.google.com/maps/dir/?api=1&destination=" + urllib.parse.quote_plus(m.group(1)),
                             "say": f"Directions to {m.group(1)}."})
    m = _m(r"(?:find |show )?(?:the )?(?:nearest |nearby )?(.+?) near me", c)
    if m:
        return Skill("url", {"url": SITES["maps"].format(urllib.parse.quote_plus(m.group(1) + " near me")), "say": f"Showing {m.group(1)} near you."})
    m = _m(r"translate (.+?) (?:to|into) (\w+)", c)
    if m:
        return Skill("url", {"url": "https://translate.google.com/?sl=auto&tl=" + _lang(m.group(2)) + "&text=" + urllib.parse.quote(m.group(1)),
                             "say": f"Translating into {m.group(2)}."})
    if _m(r"(?:what(?:'s| is) the )?(?:weather|temperature|forecast)(?: .*)?\??|(?:is it|will it) (?:going to )?rain.*", c):
        return Skill("url", {"url": SITES["google"].format(urllib.parse.quote_plus(c)), "say": "Here's the weather."})
    m = _m(r"(?:go to|open) ((?:[\w-]+\.)+(?:com|in|org|net|io|co|ai|dev|app)(?:/\S*)?)", c)
    if m:
        return Skill("url", {"url": "https://" + m.group(1), "say": f"Opened {m.group(1)}."})
    m = _m(r"(?:google|search(?: google)?(?: for)?|look up|search the web for) (.+)", c)
    if m:
        return Skill("url", {"url": SITES["google"].format(urllib.parse.quote_plus(m.group(1))), "say": f"Searching for {m.group(1)}."})

    # email
    m = _m(r"(?:send |write |compose )?(?:an? )?(?:e-?mail|mail) (?:to )?(\S+@\S+)(?: (?:about|regarding|saying) (.+))?", c)
    if m:
        return Skill("mailto", {"to": m.group(1), "subject": (m.group(2) or "").capitalize()})

    # notes and lists
    m = _m(r"(?:add|put) (.+?) (?:to|on|in) (?:my |the )?(.+?) list", c)
    if m:
        items = [x.strip() for x in re.split(r",\s*|\s+and\s+", m.group(1)) if x.strip()]
        return Skill("list_add", {"list": m.group(2).lower(), "items": items})
    m = _m(r"(?:what(?:'s| is) (?:on|in) |show |read )?(?:my |the )?(\w+(?: \w+)?) list\??", c)
    if m:
        return Skill("list_show", {"list": m.group(1).lower()})
    m = _m(r"(?:note|note down|take a note|make a note|remember|write down)(?: that)?[:,]? (.+)", c)
    if m:
        return Skill("list_add", {"list": "notes", "items": [m.group(1)]})
    if _m(r"(?:read|show|what are) (?:my )?notes|my notes", c):
        return Skill("list_show", {"list": "notes"})

    # timers and alarms (Windows Clock app)
    if _m(r"(?:set (?:a |an )?)?(?:timer|alarm)(?: .*)?|wake me up.*|remind me .*", c):
        return Skill("uri", {"uri": "ms-clock:", "say": "Opened the Clock app; set it there."})

    # typing into whatever has focus
    m = _m(r"type (.+)", c)
    if m:
        return Skill("type", {"text": m.group(1)})

    # apps: "open X", "close X" (X can be any installed app)
    m = _m(r"(?:close|exit|quit|kill)(?: the| this| that)?(?: (.+?))?(?: app| window)?", c)
    if m:
        return Skill("close", {"name": (m.group(1) or "").strip()})
    m = _m(r"(?:open|launch|start|run)(?: the| my)? (.+?)(?: app| application)?", c)
    if m:
        name = m.group(1).strip()
        if len(name.split()) <= 4 and not re.search(r"\b(?:first|second|last|latest|this|that|it)\b", name, re.I):
            return Skill("open", {"name": name})
    return None


def _lang(name: str) -> str:
    return {
        "hindi": "hi", "marathi": "mr", "english": "en", "kannada": "kn", "konkani": "gom", "tamil": "ta",
        "telugu": "te", "gujarati": "gu", "bengali": "bn", "french": "fr", "german": "de", "spanish": "es",
    }.get(name.lower(), "en")


# ---------------- notes storage ----------------

def _notes_file() -> Path:
    return app_dir() / "notes.json"


def _notes() -> dict:
    try:
        return json.loads(_notes_file().read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}


def _save_notes(d: dict) -> None:
    _notes_file().write_text(json.dumps(d, ensure_ascii=False, indent=1), encoding="utf-8")


# ---------------- running a skill (Windows) ----------------

def run(skill: Skill, confirm=None) -> str:
    """Carry out a skill. confirm(question) -> bool is asked before risky ones."""
    k, a = skill.kind, skill.args
    if skill.risky and confirm is not None and not confirm(_describe(skill)):
        return "Okay, cancelled."

    if k == "time":
        return "It's " + _dt.datetime.now().strftime("%I:%M %p").lstrip("0") + "."
    if k == "date":
        return "Today is " + _dt.datetime.now().strftime("%A, %d %B %Y") + "."
    if k == "answer":
        return a["text"]
    if k == "battery":
        import psutil
        b = psutil.sensors_battery()
        if b is None:
            return "This PC doesn't report a battery."
        return f"Battery is at {int(b.percent)}%" + (" and charging." if b.power_plugged else ".")
    if k == "key":
        from pywinauto.keyboard import send_keys
        send_keys(a["keys"])
        return a.get("say", "Done.")
    if k == "screenshot":
        from PIL import ImageGrab
        folder = Path.home() / "Pictures" / "Screenshots"
        folder.mkdir(parents=True, exist_ok=True)
        f = folder / ("Vajra " + _dt.datetime.now().strftime("%Y-%m-%d %H%M%S") + ".png")
        ImageGrab.grab(all_screens=True).save(f)
        return f"Screenshot saved to Pictures\\Screenshots."
    if k == "lock":
        import ctypes
        ctypes.windll.user32.LockWorkStation()
        return "Locked."
    if k == "power":
        what = a["what"]
        if what == "sleep":
            subprocess.Popen(["rundll32.exe", "powrprof.dll,SetSuspendState", "0,1,0"])
            return "Going to sleep."
        subprocess.Popen(["shutdown", "/r" if what == "restart" else "/s", "/t", "5"])
        return ("Restarting" if what == "restart" else "Shutting down") + " in 5 seconds."
    if k in ("uri", "url"):
        target = a.get("uri") or a.get("url")
        if k == "uri":
            os.startfile(target)  # type: ignore[attr-defined]
        else:
            webbrowser.open(target)
        return a.get("say", "Opened.")
    if k == "run":
        subprocess.Popen(a["cmd"], shell=True)
        return a.get("say", "Done.")
    if k == "folder":
        p = Path.home() / a["name"]
        os.startfile(str(p))  # type: ignore[attr-defined]
        return f"Opened {a['name']}."
    if k == "mailto":
        url = "mailto:" + a["to"] + ("?subject=" + urllib.parse.quote(a["subject"]) if a.get("subject") else "")
        os.startfile(url)  # type: ignore[attr-defined]
        return f"Started an email to {a['to']}; write it and press Send."
    if k == "list_add":
        d = _notes()
        d.setdefault(a["list"], []).extend(a["items"])
        _save_notes(d)
        return f"Added {', '.join(a['items'])} to your {a['list']} list." if a["list"] != "notes" else f"Noted: {a['items'][0]}"
    if k == "list_show":
        items = _notes().get(a["list"], [])
        if not items:
            return f"Your {a['list']} list is empty." if a["list"] != "notes" else "You have no notes yet."
        return f"Your {a['list']}: " + "; ".join(items[-15:]) + "."
    if k == "type":
        from pywinauto.keyboard import send_keys
        from .actions import _escape
        send_keys(_escape(a["text"]), pause=0.005)
        return "Typed it."
    if k == "open":
        from . import apps
        return apps.open_app(a["name"])
    if k == "close":
        from . import apps
        return apps.close_app(a["name"])
    return "I don't know how to do that yet."


def _describe(skill: Skill) -> str:
    if skill.kind == "power":
        return {"restart": "Restart the PC?", "shutdown": "Shut down the PC?", "sleep": "Put the PC to sleep?"}[skill.args["what"]]
    return f"Do this: {skill.kind}?"
