#!/usr/bin/env python3
"""Writes e2e/scenarios-1000.txt: 1,000 different requests, one app or several, each with automatic checks.

Every line:  category ;; command ;; app in front afterwards ;; result regex ;; screen regex ;; state checks ;; setup
  state checks: "adb shell command => regex" joined by " && " (read back from the phone's real settings)
  setup: adb shell commands run before the request (e.g. switch Bluetooth ON before "turn off bluetooth")
Only apps the test emulator has: Settings, Clock, Contacts, Messages, Phone, Chrome, YouTube, Maps, Calendar, Files,
Photos, Camera, Play Store. Deterministic (seeded), so the same file comes out every time.
Run: python3 e2e/gen_scenarios.py
"""
import random, re, os

R = random.Random(19122026)
NOT_FAILED = r"(?!.*(?:couldn't|could not|didn't work|failed|not shown|stuck|isn't installed))"

PLACES = ["Dadar", "Bandra", "Andheri", "Powai", "Colaba", "Thane", "Juhu", "Worli", "Pune", "Lonavala", "Mumbai Central",
          "Gateway of India", "Marine Drive", "Navi Mumbai", "Borivali", "Churchgate", "Vashi", "Kurla", "Ghatkopar", "Malad"]
QUERIES = ["lofi music", "cooking pasta", "cricket highlights", "yoga for beginners", "guitar lessons", "rain sounds",
           "python tutorial", "morning news", "kids songs", "meditation music", "street food mumbai", "car review",
           "photography tips", "chess openings", "home workout", "bollywood songs", "space documentary", "funny cats"]
WEB = ["weather in Mumbai", "today's gold rate", "train timings Mumbai to Pune", "Diwali date", "capital of Japan",
       "how to make tea", "nearest hospital", "cricket score", "sensex today", "Taj Mahal history", "best phones 2026",
       "paneer recipe", "time in London", "Indian festivals in December", "how tall is Mount Everest", "Mumbai local train map"]
WORDS = ["meeting moved to 4 pm", "I am on my way", "call me when free", "running 10 minutes late", "lunch at 1",
         "see you tomorrow", "happy birthday", "reached home", "please bring milk", "the report is ready",
         "good morning", "stuck in traffic", "dinner is ready", "thanks a lot", "on a call right now"]
ITEMS = ["milk", "bread", "eggs", "rice", "tomatoes", "onions", "soap", "tea", "sugar", "apples", "butter", "curd", "batteries"]
NAMES = ["Hemant Test", "Prajwal Test", "Riya Test", "Arjun Test", "Kavya Test", "Rohan Test", "Sneha Test", "Vikram Test"]
NUMS = ["5556", "5554", "9876501234", "9123405678"]
CITIES = ["Tokyo", "London", "New York", "Dubai", "Singapore", "Paris", "Sydney", "Toronto"]


def times():
    h = R.choice([5, 6, 7, 8, 9, 10, 11, 1, 2, 3, 4, 6, 7])
    m = R.choice(["00", "15", "30", "45", "10", "20", "40", "05"])
    ap = R.choice(["am", "pm"])
    return f"{h}:{m} {ap}", f"{h}:{m}"


class B:
    """One step of a request. app = package left in front; state = [(cmd, regex)]; setup = [cmd]."""
    def __init__(self, group, say, app=None, result=None, screen=None, state=(), setup=(), last=False, ai=False, expect=None):
        self.group, self.say, self.app, self.result, self.screen = group, say, app, result, screen
        self.state, self.setup, self.last, self.ai = list(state), list(setup), last, ai
        # What Vajra's instant rules should understand (a regex on Router.plan), checked offline by e2e/check_rules.py.
        self.expect = expect


def block(kind):
    if kind == "alarm":
        t, short = times()
        return B("alarm", R.choice([f"set an alarm for {t}", f"wake me up at {t}", f"alarm for {t}", f"set alarm at {t}"]),
                 result="alarm|" + re.escape(short), expect=r"everyday:alarm")
    if kind == "timer":
        n = R.choice([1, 2, 3, 5, 7, 10, 12, 15, 20, 25, 30, 45])
        return B("timer", R.choice([f"set a timer for {n} minutes", f"start a {n} minute timer", f"timer for {n} minutes",
                                    f"{n} minute ka timer lagao"]), result="timer|" + str(n), expect=r"everyday:timer\(.*?(?:minutes|duration|sec)\w*=" + str(n * 60) + r"|everyday:timer\(.*\b" + str(n) + r"\b")
    if kind == "dark_on":
        return B("dark", R.choice(["turn on dark mode", "switch on dark theme", "enable dark mode", "dark mode on karo"]),
                 state=[("cmd uimode night", "yes")], setup=["cmd uimode night no"], expect=r"setting\(thing=dark mode, want=on\)")
    if kind == "dark_off":
        return B("dark", R.choice(["turn off dark mode", "switch off dark theme", "disable dark mode", "light mode please"]),
                 state=[("cmd uimode night", "no")], setup=["cmd uimode night yes"], expect=r"setting\(thing=dark mode, want=off\)")
    if kind == "bt_on":
        return B("bt", R.choice(["turn on bluetooth", "switch on bluetooth", "enable bluetooth", "bluetooth on karo"]),
                 state=[("settings get global bluetooth_on", "^1")], setup=["cmd bluetooth_manager disable"], expect=r"setting\(thing=bluetooth, want=on\)")
    if kind == "bt_off":
        return B("bt", R.choice(["turn off bluetooth", "switch off bluetooth", "disable bluetooth"]),
                 state=[("settings get global bluetooth_on", "^0")], setup=["cmd bluetooth_manager enable"], expect=r"setting\(thing=bluetooth, want=off\)")
    if kind == "wifi_on":
        return B("wifi", R.choice(["turn on wifi", "switch on wi-fi", "enable wifi", "wifi chalu karo"]),
                 state=[("settings get global wifi_on", "^1")], setup=["svc wifi disable"], expect=r"setting\(thing=wi-?fi, want=on\)")
    if kind == "dnd_on":
        return B("dnd", R.choice(["turn on do not disturb", "enable do not disturb", "switch on dnd", "silence notifications with do not disturb"]),
                 state=[("settings get global zen_mode", "^[1-3]")], setup=["cmd notification set_dnd off"], expect=r"setting\(thing=(?:do not disturb|dnd), want=on\)")
    if kind == "dnd_off":
        return B("dnd", R.choice(["turn off do not disturb", "disable do not disturb", "switch off dnd"]),
                 state=[("settings get global zen_mode", "^0")], setup=["cmd notification set_dnd on"], expect=r"setting\(thing=(?:do not disturb|dnd), want=off\)")
    if kind == "torch":
        return B("torch", R.choice(["turn on the torch", "switch on the flashlight", "torch on karo", "turn on flashlight"]),
                 result="torch|flash", expect=r"everyday:torch")
    if kind == "bright":
        p = R.choice([10, 20, 25, 30, 40, 50, 60, 70, 75, 80, 90, 100])
        return B("bright", R.choice([f"set brightness to {p} percent", f"brightness {p}%", f"make the screen {p} percent bright"]),
                 result=f"{p}|bright", expect=r"everyday:brightness")
    if kind == "volume":
        p = R.choice([10, 20, 30, 40, 50, 60, 70, 80, 100])
        return B("volume", R.choice([f"set volume to {p} percent", f"volume {p}%", "volume up", "volume down", "mute the volume"]),
                 result="volume|mute|sound", expect=r"everyday:(?:volume|mute|sound)\w*")
    if kind == "rotate_on":
        return B("rotate", R.choice(["turn on auto rotate", "enable auto-rotate", "switch on screen rotation"]),
                 state=[("settings get system accelerometer_rotation", "^1")], setup=["settings put system accelerometer_rotation 0"], expect=r"setting\(thing=(?:auto.?rotate|rotation), want=on\)")
    if kind == "saver_on":
        return B("saver", R.choice(["turn on battery saver", "enable battery saver", "switch on power saving mode"]),
                 state=[("settings get global low_power", "^1")], setup=["settings put global low_power 0"], expect=r"setting\(thing=(?:battery saver|power saving), want=on\)")
    if kind == "timeout":
        n, ms = R.choice([(1, 60000), (2, 120000), (5, 300000), (10, 600000)])
        return B("timeout", R.choice([f"change the screen timeout to {n} minute" + ("s" if n > 1 else ""),
                                      f"set screen timeout to {n} minute" + ("s" if n > 1 else ""),
                                      f"make the screen stay on for {n} minute" + ("s" if n > 1 else "")]),
                 state=[("settings get system screen_off_timeout", f"^{ms}")], expect=rf"everyday:screen_timeout\(min={n}\)")
    if kind == "font":
        return B("font", R.choice(["make the font size larger", "increase the text size", "set font size to large"]),
                 state=[("settings get system font_scale", r"^(?!1\.0)[0-9.]+")], expect=r"everyday:font_size")
    if kind == "battery":
        return B("battery", R.choice(["what's my battery percentage", "how much battery is left", "battery kitna hai"]), result=r"[0-9]+ ?%", expect=r"everyday:battery")
    if kind == "time":
        return B("time", R.choice(["what time is it", "tell me the time", "time kya hua hai"]), result=r"[0-9]{1,2}:[0-9]{2}", expect=r"everyday:time")
    if kind == "calc":
        a, b = R.randint(12, 99), R.randint(2, 30)
        op, val = R.choice([("times", a * b), ("plus", a + b), ("minus", a - b)])
        return B("calc", f"what is {a} {op} {b}", result=rf"\b{val:,}\b", expect=rf"everyday:calc\(value={val:,}\)")
    if kind == "note":
        it = R.choice(ITEMS)
        return B("note", R.choice([f"add {it} to my shopping list", f"put {it} on the shopping list", f"add a note buy {it}"]), result=it, expect=r"everyday:(?:list_add|note\w*)\(.*" + it)
    if kind == "sms":
        num, w = R.choice(NUMS), R.choice(WORDS)
        return B("sms", R.choice([f"send sms to {num} saying {w}", f"text {num} saying {w}", f"send a message to {num} that says {w}"]),
                 state=[(f"content query --uri content://sms --projection body --where \"body='{w}'\"", re.escape(w))], expect=r"skill:message\(name=" + num + r", channel=sms, what=" + re.escape(w) + r"\)")
    if kind == "open":
        name, pkg = R.choice([("settings", "settings"), ("chrome", "chrome"), ("youtube", "youtube"), ("contacts", "contacts"),
                              ("the clock", "deskclock"), ("messages", "messaging"), ("the phone app", "dialer"), ("maps", "maps"),
                              ("calendar", "calendar"), ("files", "documentsui"), ("photos", "photos"), ("the play store", "vending"),
                              ("the camera", "camera")])
        return B("open", R.choice([f"open {name}", f"launch {name}", f"{name} kholo" if " " not in name else f"open {name}"]),
                 app=pkg, last=True, expect=r"(?:intent:open|everyday:(?:camera|settings_home|setting))")
    if kind == "settings_page":
        page, word = R.choice([("display", "display|brightness"), ("battery", "battery"), ("sound", "sound|volume"),
                               ("wifi", "wi-fi|internet"), ("bluetooth", "bluetooth"), ("storage", "storage"),
                               ("accessibility", "accessibility"), ("about phone", "about|android version|model"),
                               ("apps", "apps"), ("notification", "notification"), ("location", "location"), ("privacy", "privacy")])
        return B("open", R.choice([f"open {page} settings", f"go to {page} settings", f"show me the {page} settings"]),
                 app="settings", screen=word, last=True, expect=r"(?:everyday:setting\(thing=[a-z ]+, want=\)|intent:open)")
    if kind == "yt":
        q = R.choice(QUERIES)
        return B("open", R.choice([f"search youtube for {q}", f"play {q} on youtube", f"find {q} videos on youtube"]),
                 app="youtube", screen=re.escape(q.split()[0]), last=True, expect=r"(?:site_search\(site=youtube, q=|play_media\(what=|open_and_search\(app=youtube, q=)" + re.escape(q))
    if kind == "web":
        q = R.choice(WEB)
        return B("open", R.choice([f"search google for {q}", f"google {q}", f"search the web for {q}"]),
                 app="chrome|googlequicksearchbox", screen=re.escape(q.split()[0]), last=True, expect=r"(?:web_search\(q=|site_search\(site=google, q=)" + re.escape(q))
    if kind == "site":
        site = R.choice(["wikipedia.org", "bbc.com", "imdb.com", "github.com", "irctc.co.in", "amazon.in", "weather.com"])
        return B("open", R.choice([f"go to {site}", f"open {site} in chrome", f"visit {site}"]), app="chrome", last=True, expect=r"intent:url\(url=" + re.escape(site))
    if kind == "maps":
        p = R.choice(PLACES)
        return B("open", R.choice([f"show {p} on the map", f"find {p} on google maps", f"open maps and search for {p}"]),
                 app="maps", screen=re.escape(p.split()[0]), last=True, expect=r"(?:site_search\(site=maps, q=|app_search\(q=|open_and_search\(app=maps, q=)" + re.escape(p))
    if kind == "route":
        a, b = R.sample(PLACES, 2)
        return B("open", R.choice([f"directions from {a} to {b}", f"find the best route from {a} to {b}", f"navigate from {a} to {b}"]),
                 app="maps", last=True, expect=r"everyday:route\(from=" + re.escape(a.lower()) + r", place=" + re.escape(b.lower()) + r"\)")
    if kind == "contact":
        n, num = R.choice(NAMES), "98" + str(R.randint(10000000, 99999999))
        return B("contact", f"create a contact named {n} with number {num}",
                 state=[(f"content query --uri content://com.android.contacts/data --projection data1 --where \"data1='{n}'\"", n.split()[0])], expect=r"everyday:contact_add\(name=" + n + r", number=" + num + r"\)")
    if kind == "world":
        c = R.choice(CITIES)
        return B("world", R.choice([f"add {c} to the world clock", f"open the clock and add {c} to world clock"]),
                 app="deskclock", screen=c, last=True, ai=True, expect=r"model:")
    if kind == "event":
        what = R.choice(["dentist", "team meeting", "gym", "call with mom", "project review", "lunch with Rahul"])
        day = R.choice(["tomorrow", "on monday", "on friday", "next tuesday"])
        t, _ = times()
        return B("event", f"add {what} to my calendar {day} at {t}", result=r"(?i)" + re.escape(what.split()[0]) + "|calendar|event", expect=r"everyday:calendar_add")
    raise KeyError(kind)


SINGLE = ["alarm", "timer", "dark_on", "dark_off", "bt_on", "bt_off", "wifi_on", "dnd_on", "dnd_off", "torch", "bright", "volume",
          "battery", "time", "calc", "note", "open", "settings_page", "yt", "web", "site", "maps", "route", "sms", "timeout",
          "rotate_on", "saver_on", "font", "event", "world", "contact"]
# Steps that change things and leave no app in front go first; the one that leaves an app in front goes last.
MIDDLE = ["alarm", "timer", "dark_on", "dark_off", "bt_on", "bt_off", "dnd_on", "dnd_off", "torch", "bright", "volume", "note",
          "sms", "calc", "battery", "time", "timeout", "rotate_on", "saver_on", "event", "contact", "wifi_on"]
LAST = ["open", "settings_page", "yt", "web", "site", "maps", "route", "world"]
JOIN = [" and ", " then ", " and then ", ", then ", " and also ", ", after that "]
AGENT = [  # no ready-made rule: the screen agent works it out
    ("open settings and change the screen timeout to 2 minutes", "settings", None, [("settings get system screen_off_timeout", "^120000")]),
    ("open the clock and add a 7:15 am alarm labelled gym", "deskclock", "7:15", []),
    ("open chrome and open a new incognito tab", "chrome", "incognito", []),
    ("open contacts and search for Hemant", "contacts", "Hemant", []),
    ("open the clock app and start the stopwatch", "deskclock", None, []),
    ("open settings and turn on battery saver", "settings", None, [("settings get global low_power", "^1")]),
    ("open settings and open the about phone page", "settings", "android version|model|about", []),
    ("open chrome and go to wikipedia.org and search for mumbai", "chrome", "mumbai", []),
    ("open youtube and open the subscriptions tab", "youtube", "subscriptions", []),
    ("open maps and search for restaurants near me", "maps", "restaurant", []),
    ("open settings and turn on auto rotate", "settings", None, [("settings get system accelerometer_rotation", "^1")]),
    ("open the calendar app and go to next month", "calendar", None, []),
    ("open files and show my downloads", "documentsui", "download", []),
    ("open settings and search for keyboard", "settings", "keyboard", []),
    ("open the clock and set a timer for 90 seconds", "deskclock", None, []),
    ("open chrome and open the bookmarks", "chrome", "bookmark", []),
    ("open the play store and search for whatsapp", "vending", "whatsapp", []),
    ("open settings and show the wifi networks", "settings", "wi-fi|internet|network", []),
    ("open the phone app and open the keypad", "dialer", None, []),
    ("open photos and open the library tab", "photos", "library", []),
    ("open settings and make the font size larger", "settings", None, [("settings get system font_scale", r"^(?!1\.0)")]),
    ("open chrome and open the history", "chrome", "history", []),
    ("open youtube and search for rain sounds and play the first video", "youtube", None, []),
    ("open the clock and add Tokyo to the world clock", "deskclock", "Tokyo", []),
    ("open settings and open notification history", "settings", "notification", []),
]


EXPECT = {}


def line(cat, b_list, joiner=None):
    cmd = b_list[0].say if len(b_list) == 1 else ""
    if len(b_list) > 1:
        parts = [b_list[0].say] + [R.choice(JOIN) + b.say for b in b_list[1:]]
        cmd = "".join(parts)
    last = b_list[-1]
    app = last.app or "-"
    if len(b_list) == 1:
        result = last.result or "-"
    else:
        result = "^Done" + NOT_FAILED
    screen = last.screen or "-"
    state = " && ".join(f"{c} => {r}" for b in b_list for c, r in b.state) or "-"
    setup = " ; ".join(s for b in b_list for s in b.setup) or "-"
    EXPECT[cmd] = [b.expect for b in b_list if b.expect]
    return f"{cat} ;; {cmd} ;; {app} ;; {result} ;; {screen} ;; {state} ;; {setup}"


def combo(n):
    while True:
        last = R.random() < 0.75
        mids = R.sample(MIDDLE, n - (1 if last else 0))
        bs = [block(k) for k in mids]
        if last: bs.append(block(R.choice(LAST)))
        groups = [b.group for b in bs]
        if len(set(groups)) != len(groups): continue
        # wifi changes go last among the middle steps (the AI needs the network)
        bs.sort(key=lambda b: (b.last, b.group == "wifi"))
        return bs


def main():
    out, seen = [], set()
    def add(cat, l):
        cmd = l.split(" ;; ")[1]
        if cmd in seen: return False
        seen.add(cmd); out.append(l); return True
    target = {"one": 200, "two": 380, "three": 270, "four": 100}
    for _ in range(4000):
        if sum(1 for l in out if l.startswith("one ")) >= target["one"]: break
        add("one", line("one", [block(R.choice(SINGLE))]))
    for cat, n in (("two", 2), ("three", 3), ("four", 4)):
        got = 0
        for _ in range(20000):
            if got >= target[cat]: break
            if add(cat, line(cat, combo(n))): got += 1
    for cmd, app, screen, state in AGENT:
        st = " && ".join(f"{c} => {r}" for c, r in state) or "-"
        add("agent", f"agent ;; {cmd} ;; {app} ;; ^(?!I stopped|I couldn't|I'm stuck|Stopped) ;; {screen or '-'} ;; {st} ;; -")
    # Top up to exactly 1,000 with more two- and three-step requests.
    while len(out) < 1000:
        n = R.choice([2, 3])
        add(["", "", "two", "three"][n], line(["", "", "two", "three"][n], combo(n)))
    out = out[:1000]
    head = [
        "# 1,000 scenarios (written by e2e/gen_scenarios.py; edit that file, not this one).",
        "# category ;; command ;; app in front afterwards ;; result regex ;; screen regex ;; state checks (cmd => regex && ...) ;; setup (cmd ; cmd)",
        "# one = a single request, two/three/four = that many steps across apps, agent = no ready-made rule (the screen agent).",
    ]
    path = os.path.join(os.path.dirname(__file__), "scenarios-1000.txt")
    with open(path, "w") as f:
        f.write("\n".join(head + out) + "\n")
    import json
    with open(os.path.join(os.path.dirname(__file__), "scenarios-1000.expect.json"), "w") as f:
        json.dump({l.split(" ;; ")[1]: EXPECT.get(l.split(" ;; ")[1], []) for l in out}, f, indent=0)
    cats = {}
    for l in out: cats[l.split(" ;; ")[0]] = cats.get(l.split(" ;; ")[0], 0) + 1
    print(path, len(out), cats)


if __name__ == "__main__":
    main()
