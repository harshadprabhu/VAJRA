#!/usr/bin/env python3
"""Writes e2e/phrasings.tsv: thousands of everyday ways people say phone requests, each with the steps Vajra should take.

Why: the 1,000 emulator scenarios (gen_scenarios.py) fill templates in the same shapes the rules were written for, so the
rules passed them by construction. These phrasings are written separately, the way people talk: fillers, politeness,
word order, Hinglish, speech-to-text slips, and 2 to 4 requests in one breath. They name no particular phone: generic
contacts, and apps from Samsung, Pixel, Xiaomi, OnePlus and Play Store alike. Requests that need someone to look at
the screen ("like this video", "reply to the last message") must go to the screen agent ("model:") and not be
misread by an instant rule.

Every line:  kind \t context \t what was said \t expected steps
  context:  "home" or the app on screen
  expected: regexes joined by " ;; ", found IN ORDER in Router.plan (same check as e2e/check_rules.py).
            A regex starting with "!" must NOT be found anywhere.
Use: python3 e2e/gen_phrasings.py   (deterministic)  ->  python3 e2e/score_phrasings.py <classpath>
The same file is training data for an on-phone model: sentence -> steps.
"""
import os, random, re

R = random.Random(20122026)
E = re.escape

NAMES = ["Rahul", "Priya", "Amit", "Sneha", "Mom", "Dad", "Anjali", "Arjun", "Neha", "Vikram", "Sarah", "John", "Fatima",
         "Karthik", "Pooja", "Ravi", "Meera", "David", "Aisha", "Suresh"]
WORDS = ["I'll be late", "running 10 minutes late", "call me when you're free", "reached home", "happy birthday",
         "see you at 6", "on my way", "the meeting is moved to 4", "please bring milk", "dinner is ready", "good night",
         "thanks a lot", "can we talk later", "I'm in a meeting", "lunch at 1?"]
APPS = ["WhatsApp", "YouTube", "Instagram", "Chrome", "Gmail", "Spotify", "Calculator", "Settings", "Maps", "Play Store",
        "Telegram", "Facebook", "Netflix", "Gallery", "Photos", "Clock", "Calendar", "Contacts", "Messages", "Camera",
        "Snapchat", "Amazon", "Flipkart", "Swiggy", "Zomato", "Paytm", "PhonePe", "Google Pay", "Uber", "Ola"]
PLACES = ["Dadar", "Bandra", "Pune", "Connaught Place", "MG Road", "the airport", "Lonavala", "Koramangala", "Charminar",
          "Marine Drive", "Andheri station", "Juhu beach"]
QUERIES = ["lofi music", "cricket highlights", "pasta recipe", "yoga for beginners", "news today", "arijit singh songs",
           "funny cat videos", "guitar lessons", "car reviews", "meditation music"]
SONGS = ["believer", "kesariya", "shape of you", "tum hi ho", "perfect", "blinding lights"]
ITEMS = ["milk", "eggs", "bread", "tomatoes", "rice", "soap", "coffee", "bananas"]
WEB = ["gold rate today", "train timings to pune", "capital of australia", "how to make tea", "ipl score",
       "weather in delhi", "diwali date", "best phones under 20000"]

PRE = ["", "", "", "hey vajra ", "vajra ", "please ", "can you ", "could you please ", "uh ", "umm ", "ok vajra ", "can you please "]
POST = ["", "", "", " please", " now", " for me", " right now"]
JOIN = [" and ", " then ", " and then ", " after that ", ", then ", ", ", " and also ", " aur ", " phir "]


def deco(s, words_at_end=False):
    """Fillers and politeness around a sentence. Never after someone's words (they'd become part of the message)."""
    p = R.choice(PRE)
    q = "" if words_at_end else R.choice(POST)
    return (p + s + q).strip()


def slip(s):
    """Common speech-to-text slips, sometimes."""
    if R.random() < 0.25:
        s = re.sub(r"\bWhatsApp\b", R.choice(["whats app", "what's app", "watsapp"]), s)
        s = re.sub(r"\bYouTube\b", R.choice(["you tube", "youtube"]), s)
    return s


def hhmm():
    h = R.choice([5, 6, 7, 8, 9, 10, 11, 1, 2, 3, 4])
    m = R.choice([0, 15, 30, 45])
    ap = R.choice(["am", "pm"])
    h24 = (h % 12) + (12 if ap == "pm" else 0)
    said = f"{h}:{m:02d} {ap}" if m else R.choice([f"{h} {ap}", f"{h}:00 {ap}"])
    return said, h24, m


# ---------------------------------------------------------------------------------------------------------------
# Each intent: () -> (said, [expected regexes], instant?)   instant = a rule should do it with no AI.
# ---------------------------------------------------------------------------------------------------------------
def i_open():
    a = R.choice(APPS)
    t = R.choice(["open {a}", "open {a} app", "launch {a}", "start {a}", "go to {a}", "open up {a}", "{a} kholo",
                  "{a} open karo", "show me {a}", "take me to {a}", "open the {a} app"])
    alias = {"Photos": "(?:Photos|Gallery)", "Gallery": "(?:Gallery|Photos)"}.get(a, E(a))
    return t.format(a=a), [r"open\(.*name=(?:the )?" + alias], True


def i_message():
    n, w = R.choice(NAMES), R.choice(WORDS)
    t = R.choice([
        "send a message to {n} saying {w}", "send a whatsapp message to {n} saying {w}", "send a text message to {n} saying {w}",
        "message {n} saying {w}", "text {n} saying {w}", "whatsapp {n} saying {w}", "tell {n} that {w}",
        "send {n} a message saying {w}", "send {n} a whatsapp saying {w}", "message {n} that {w}",
        "send a message on whatsapp to {n} saying {w}", "let {n} know that {w}", "message {n} and tell them {w}",
        "{n} ko message karo ki {w}", "whatsapp karo {n} ko ki {w}", "drop a message to {n} saying {w}",
        "send a whatsapp to {n} saying {w}", "ping {n} on whatsapp saying {w}"])
    s = t.format(n=n, w=w)
    return s, [r"message\(name=" + E(n) + r"\b.*what=" + E(w)], True


def i_message_ch():
    n, w = R.choice(NAMES), R.choice(WORDS)
    t = R.choice(["tell {n} {w} on whatsapp", "send {w} to {n} on whatsapp", "say {w} to {n} on whatsapp"])
    return t.format(n=n, w=w), [r"message\(name=" + E(n) + r", channel=whatsapp, what=" + E(w)], True


def i_sms():
    n, w = R.choice(NAMES), R.choice(WORDS)
    t = R.choice(["send an sms to {n} saying {w}", "sms {n} that {w}", "send sms to {n} saying {w}"])
    return t.format(n=n, w=w), [r"message\(name=" + E(n) + r", channel=sms"], True


def i_call():
    n = R.choice(NAMES)
    t = R.choice(["call {n}", "phone {n}", "ring {n}", "give {n} a call", "dial {n}", "{n} ko call karo", "make a call to {n}"])
    return t.format(n=n), [r"call\(who=" + E(n) + r", video=false"], True


def i_vcall():
    n = R.choice(NAMES)
    t = R.choice(["video call {n}", "make a video call to {n}", "{n} ko video call karo", "start a video call with {n}"])
    return t.format(n=n), [r"call\(who=" + E(n) + r", video=true"], True


SETTINGS = [("wifi", ["wifi", "wi-fi", "the wifi"]), ("bluetooth", ["bluetooth"]), ("dark mode", ["dark mode", "dark theme"]),
            ("hotspot", ["hotspot", "the hotspot"]), ("location", ["location", "gps"]), ("airplane mode", ["airplane mode", "flight mode"]),
            ("battery saver", ["battery saver", "power saving mode"]), ("auto rotate", ["auto rotate", "auto-rotate", "screen rotation"]),
            ("do not disturb", ["do not disturb", "dnd"])]


def i_setting():
    thing, says = R.choice(SETTINGS)
    say = R.choice(says)
    on = R.random() < 0.5
    w = "on" if on else "off"
    t = R.choice(["turn {w} {s}", "switch {w} {s}", "{s} {w}", "turn {s} {w}", ("enable {s}" if on else "disable {s}"),
                  "can you turn {w} {s}", "{s} " + ("chalu karo" if on else "band karo")])
    return t.format(w=w, s=say), [r"setting\(thing=.*want=" + w + r"\)"], True


def i_torch():
    on = R.random() < 0.5
    w = "on" if on else "off"
    t = R.choice(["turn {w} the torch", "turn {w} the flashlight", "flashlight {w}", "torch {w}", "switch {w} the flash light",
                  "torch " + ("on karo" if on else "band karo")])
    return t.format(w=w), [r"torch\(on=" + ("true" if on else "false")], True


def i_alarm():
    said, h, m = hhmm()
    t = R.choice(["set an alarm for {t}", "wake me up at {t}", "alarm for {t}", "set alarm at {t}", "put an alarm for {t}",
                  "create an alarm for {t}", "set an alarm at {t} tomorrow"])
    return t.format(t=said), [rf"alarm\(hour={h}, minute={m}\b"], True


def i_timer():
    n = R.choice([1, 2, 5, 10, 15, 20, 30, 45])
    unit = R.choice(["minutes", "minute", "min", "mins"])
    t = R.choice(["set a timer for {n} {u}", "timer for {n} {u}", "start a {n} minute timer", "{n} minute timer",
                  "remind me in {n} minutes", "{n} minute ka timer lagao", "set timer {n} {u}"])
    return t.format(n=n, u=unit), [rf"timer\(seconds={n * 60}\b"], True


def i_volume():
    k = R.choice(["up", "down", "set", "mute"])
    if k == "set":
        p = R.choice([20, 30, 50, 70, 80])
        return R.choice([f"set volume to {p} percent", f"volume {p}%", f"volume to {p} percent", f"make the volume {p}%"]), [rf"volume_set\(pct={p}"], True
    if k == "mute":
        return R.choice(["mute", "mute the phone", "mute the volume"]), [r"mute"], True
    return R.choice([f"volume {k}", f"turn the volume {k}", f"turn {k} the volume", ("increase the volume" if k == "up" else "decrease the volume"),
                     ("awaaz badhao" if k == "up" else "awaaz kam karo")]), [rf"volume_{k}|volume\(.*{k}"], True


def i_bright():
    p = R.choice([10, 30, 40, 60, 80, 100])
    t = R.choice(["set brightness to {p} percent", "brightness {p}%", "make the screen {p} percent bright", "brightness to {p}"])
    return t.format(p=p), [rf"brightness\(pct={p}"], True


def i_time():
    return R.choice(["what time is it", "what's the time", "tell me the time", "time kya hua hai", "what is the time now",
                     "kitne baje hain"]), [r"\btime\b"], True


def i_date():
    return R.choice(["what's the date today", "what is today's date", "aaj ki date kya hai", "which day is it today"]), [r"\bdate\b"], True


def i_battery():
    return R.choice(["how much battery is left", "battery kitna hai", "what's my battery percentage", "how much charge is left",
                     "check the battery"]), [r"battery"], True


def i_calc():
    a, b = R.randint(2, 99), R.randint(2, 30)
    op, word, val = R.choice([("+", "plus", a + b), ("-", "minus", a - b), ("*", "times", a * b)])
    t = R.choice([f"what is {a} {word} {b}", f"calculate {a} {word} {b}", f"{a} {word} {b}", f"what's {a} {word} {b}"])
    return t, [rf"calc\(value={val:,}\)".replace(",", ",?")], True


def i_screenshot():
    return R.choice(["take a screenshot", "screenshot", "capture the screen", "screenshot lo", "take a screen shot"]), [r"screenshot"], True


def i_camera():
    k = R.choice(["selfie", "photo"])
    if k == "selfie":
        return R.choice(["take a selfie", "click a selfie", "selfie lo", "open the front camera and take a selfie"]), [r"camera\(mode=selfie"], True
    return R.choice(["take a photo", "click a picture", "take a picture", "photo khicho"]), [r"camera\(mode=photo"], True


def i_navigate():
    p = R.choice(PLACES)
    t = R.choice(["navigate to {p}", "take me to {p}", "start navigation to {p}", "directions to {p}", "how do i get to {p}",
                  "show me the way to {p}"])
    return t.format(p=p), [r"(?:navigate|route)\(.*place=" + E(p)], True


def i_route():
    a, b = R.sample(PLACES, 2)
    t = R.choice(["directions from {a} to {b}", "route from {a} to {b}", "best route from {a} to {b}", "how far is {b} from {a}"])
    return t.format(a=a, b=b), [r"route\("], True


def i_nearby():
    w = R.choice(["restaurants", "petrol pumps", "atms", "pharmacies", "hospitals", "coffee shops"])
    t = R.choice(["show {w} near me", "find {w} near me", "{w} near me", "where are the nearest {w}", "any {w} nearby"])
    return t.format(w=w), [r"nearby\(what=" + E(w)], True


def i_where():
    return R.choice(["where am i", "show my location", "what's my current location"]), [r"where_am_i|my location"], True


def i_web():
    q = R.choice(WEB)
    t = R.choice(["search google for {q}", "google {q}", "search for {q}", "look up {q}", "search the web for {q}",
                  "google pe {q} search karo"])
    return t.format(q=q), [r"(?:web_search|site_search\(site=google)\(?.*q=" + E(q)], True


def i_yt():
    q = R.choice(QUERIES)
    t = R.choice(["play {q} on youtube", "search youtube for {q}", "search {q} on youtube", "find {q} on youtube",
                  "youtube pe {q} chalao", "put on {q} on youtube", "open youtube and search for {q}"])
    return t.format(q=q), [r"(?:play_media|site_search|app_search|open_and_search|open_and_play).*" + E(q)], True


def i_spotify():
    s = R.choice(SONGS)
    t = R.choice(["play {s} on spotify", "play the song {s} on spotify", "spotify pe {s} bajao"])
    return t.format(s=s), [r"play_media\(what=(?:the song )?" + E(s) + r", where=spotify"], True


def i_media():
    k, says = R.choice([("pause", ["pause", "pause the music", "stop the song", "gaana band karo", "pause the video"]),
                        ("next", ["next song", "skip this song", "play the next song", "next track"])])
    return R.choice(says), [rf"media_key\(key={k}"], True


def i_list():
    it = R.choice(ITEMS)
    t = R.choice(["add {i} to my shopping list", "put {i} on the shopping list", "add {i} to the grocery list",
                  "{i} shopping list mein daal do"])
    return t.format(i=it), [r"list_add\(.*items=" + E(it)], True


def i_note():
    w = R.choice(["buy flowers", "call the bank tomorrow", "pay the electricity bill", "pick up the parcel"])
    t = R.choice(["take a note {w}", "make a note to {w}", "note down {w}", "add a note {w}"])
    return t.format(w=w), [r"note_add\(text=(?:to )?" + E(w)], True


def i_notif():
    return R.choice(["read my notifications", "what are my notifications", "any new notifications", "check my notifications"]), [r"notifications"], True


def i_settings_page():
    p, w = R.choice([("wifi", "wifi"), ("bluetooth", "bluetooth"), ("display", "display"), ("sound", "sound"), ("storage", "storage"),
                     ("battery", "battery")])
    t = R.choice(["open {p} settings", "go to {p} settings", "show me the {p} settings", "{p} settings"])
    return t.format(p=p), [r"setting|settings"], True


def i_nav():
    k, says, want = R.choice([("back", ["go back", "back", "go to the previous screen", "peeche jao"], r"intent:back"),
                              ("home", ["go home", "go to the home screen", "home screen"], r"intent:home"),
                              ("scroll", ["scroll down", "scroll up", "swipe down a bit"], r"scroll")])
    return R.choice(says), [want], True


def i_calendar():
    w = R.choice(["dentist", "team meeting", "gym", "lunch with Rahul"])
    said, h, m = hhmm()
    d = R.choice(["tomorrow", "on monday", "on friday", "next tuesday"])
    t = R.choice(["add {w} to my calendar {d} at {t}", "schedule {w} {d} at {t}", "put {w} in my calendar {d} at {t}"])
    return t.format(w=w, d=d, t=said), [r"calendar_add\("], True


def i_translate():
    w = R.choice(["good morning", "where is the station", "thank you very much"])
    l = R.choice(["hindi", "marathi", "tamil", "french"])
    t = R.choice(["translate {w} to {l}", "translate {w} into {l}", "how do you say {w} in {l}"])
    return t.format(w=w, l=l), [r"translate_text\(text=" + E(w)], True


def i_weather():
    return R.choice(["what's the weather today", "how's the weather", "will it rain today", "check the weather",
                     "what's the weather tomorrow", "is it going to rain", "tell me the weather today"]), [r"weather\("], True


def i_install():
    a = R.choice(["telegram", "spotify", "instagram", "zoom"])
    return R.choice([f"install {a}", f"download {a} from the play store", f"install {a} from play store"]), [r"install\(q=" + E(a)], True


# Things only someone looking at the screen can do: the screen agent (model:) must get them, no instant rule.
SCREEN = ["like this video", "subscribe to this channel", "reply to the last message", "open the latest email",
          "delete this photo", "share this post with Rahul", "add this to my cart", "archive this chat",
          "turn on captions on this video", "save this image", "follow this account", "book an uber to the airport",
          "order my usual from swiggy", "check my bank balance", "find the cheapest flight to goa next friday",
          "change my whatsapp profile photo", "clear my chrome history", "mark all emails as read"]


def i_screen():
    s = R.choice(SCREEN)
    return s, [r"model:"], False


INTENTS = [(i_open, 8), (i_message, 10), (i_message_ch, 3), (i_sms, 3), (i_call, 5), (i_vcall, 2), (i_setting, 8), (i_torch, 3),
           (i_alarm, 5), (i_timer, 5), (i_volume, 4), (i_bright, 3), (i_time, 2), (i_date, 1), (i_battery, 2), (i_calc, 2),
           (i_screenshot, 2), (i_camera, 2), (i_navigate, 3), (i_route, 2), (i_nearby, 2), (i_where, 1), (i_web, 3), (i_yt, 4),
           (i_spotify, 2), (i_media, 2), (i_list, 2), (i_note, 2), (i_notif, 1), (i_settings_page, 2), (i_nav, 3), (i_calendar, 2),
           (i_translate, 1), (i_weather, 2), (i_install, 1), (i_screen, 4)]
POOL = [f for f, w in INTENTS for _ in range(w)]
# Parts that can be joined to others without swallowing what follows (no one's words at the end of a part).
JOINABLE = [i_open, i_call, i_setting, i_torch, i_alarm, i_timer, i_volume, i_bright, i_time, i_battery, i_screenshot, i_navigate,
            i_nearby, i_yt, i_spotify, i_media, i_list, i_weather, i_calc]
WORDS_LAST = {i_message, i_message_ch, i_sms, i_note, i_translate}


def one():
    f = R.choice(POOL)
    s, exp, _ = f()
    s = slip(deco(s, words_at_end=f in WORDS_LAST))
    return ("one-" + f.__name__[2:], "home", s, exp)


def several(n):
    fs = R.sample(JOINABLE, n)
    parts, exp = [], []
    for f in fs:
        s, e, _ = f()
        parts.append(s); exp += e
    # a message may come last (its words end the sentence)
    if R.random() < 0.3:
        s, e, _ = i_message(); parts.append(s); exp += e
    out = parts[0]
    for p in parts[1:]:
        out += R.choice(JOIN) + p
    return (f"{len(parts)}-parts", "home", slip(deco(out, words_at_end=True)), exp)


GESTURES = [  # (app on screen, said): what someone says that needs a gesture the screen agent picks, never typing
    ("Chrome", "erase it"), ("Chrome", "erase the drawing"), ("Chrome", "clear the canvas"), ("Excalidraw", "erase the circle"),
    ("Excalidraw", "move the box to the right"), ("Excalidraw", "drag the arrow to the second box"), ("Excalidraw", "make it bigger"),
    ("Excalidraw", "undo that"), ("Excalidraw", "colour the petals red"), ("Excalidraw", "rub out the eyes"),
    ("Gallery", "next photo"), ("Gallery", "go to the previous photo"), ("Gallery", "zoom into the photo"),
    ("Gallery", "long press this photo"), ("Gallery", "select this photo"), ("Gallery", "swipe to the next one"),
    ("WhatsApp", "long press the last message"), ("WhatsApp", "select this message"), ("WhatsApp", "copy this message"),
    ("WhatsApp", "swipe right on the last message to reply"), ("Files", "move this file to downloads"),
    ("Files", "drag this file into the documents folder"), ("Maps", "zoom in on the map"), ("Maps", "move the pin a little up"),
    ("Settings", "drag the brightness slider to the end"), ("YouTube", "drag the video to 2 minutes"),
    ("Excalidraw", "isko mita do"), ("Excalidraw", "isko right side le jao"), ("Gallery", "agla photo dikhao"),
    ("WhatsApp", "is message ko lamba dabao"), ("Gallery", "is photo ko select karo"), ("Excalidraw", "ise bada karo"),
]


def gesture():
    app, said = R.choice(GESTURES)
    first = r"intent:scroll\(direction=(?:next|previous)|model:|maybe:" if re.search(r"\b(?:next|previous) (?:photo|one)\b|agla photo", said) else r"model:|maybe:"
    return ("gesture", app, deco(said), [first, r"!inapp:type\(", r"!type_send"])


def in_app():
    """Inside an app: things said about the screen."""
    app, s, e = R.choice([
        ("YouTube", R.choice(["play the second video", "open the first video", "play the third one", "click on the second video"]), r"play_nth|play_first"),
        ("WhatsApp", R.choice(["type hello how are you", "write see you tomorrow"]), r"type\("),
        ("Chrome", R.choice(["open a new tab", "new tab"]), r"new_tab|tab"),
        ("Settings", R.choice(["scroll down", "go back"]), r"scroll|back"),
    ])
    return ("in-app", app, s, [e])


def main():
    rows, seen = [], set()
    def add(r):
        if r[2].lower() in seen: return
        seen.add(r[2].lower()); rows.append(r)
    def fill(target, make, tries=40000):
        for _ in range(tries):
            if len(rows) >= target: return
            add(make())
    fill(3000, one)
    fill(3900, lambda: several(2))
    fill(4300, lambda: several(3))
    fill(4500, lambda: several(4))
    fill(4560, in_app, tries=2000)
    fill(4700, gesture, tries=4000)
    here = os.path.dirname(os.path.abspath(__file__))
    with open(os.path.join(here, "phrasings.tsv"), "w") as f:
        f.write("# kind\tcontext\tsaid\texpected (regexes in order, ' ;; ' between; '!' = must not appear)\n")
        for k, ctx, s, e in rows:
            f.write(f"{k}\t{ctx}\t{s}\t{' ;; '.join(e)}\n")
    print(f"wrote {len(rows)} phrasings")


if __name__ == "__main__":
    main()
