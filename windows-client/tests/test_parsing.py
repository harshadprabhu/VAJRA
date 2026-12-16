"""Checks that everyday phrases map to the right instant skill (runs on any OS)."""
import pytest

from vajra import apps, calc, lang, skills


@pytest.mark.parametrize("said,kind", [
    ("what time is it", "time"),
    ("whats the date", "date"),
    ("15% of 2340", "answer"),
    ("volume up", "key"),
    ("mute", "key"),
    ("next song", "key"),
    ("show desktop", "key"),
    ("take a screenshot", "screenshot"),
    ("lock the pc", "lock"),
    ("open task manager", "run"),
    ("open bluetooth settings", "uri"),
    ("turn on wifi", "uri"),
    ("open downloads", "folder"),
    ("search for iphone 16 on amazon", "url"),
    ("play lofi on youtube", "url"),
    ("navigate to bandra station", "url"),
    ("petrol pump near me", "url"),
    ("translate good morning to marathi", "url"),
    ("go to github.com", "url"),
    ("google cheap flights to goa", "url"),
    ("add milk and eggs to my shopping list", "list_add"),
    ("what's on my shopping list", "list_show"),
    ("remember that the meeting moved to 5", "list_add"),
    ("set a timer for 10 minutes", "uri"),
    ("type hello world", "type"),
    ("close notepad", "close"),
    ("close this window", "close"),
    ("open market wolf", "open"),
    ("open excel", "open"),
    ("restart the pc", "power"),
])
def test_parse(said, kind):
    sk = skills.parse(lang.normalise(said))
    assert sk is not None, said
    assert sk.kind == kind, (said, sk)


def test_unknown_goes_to_model():
    assert skills.parse("reply to the last email from riya saying thanks") is None
    assert skills.parse("open the first photo") is None


def test_risky_power():
    assert skills.parse("shut down the computer").risky


def test_lang():
    assert lang.normalise("umm hey vajra chrome kholo please") == "open chrome"
    assert lang.normalise("bro awaaz kam karo") == "volume down"
    assert lang.clauses("open chrome and then search for cats") == ["open chrome", "search for cats"]


def test_calc():
    assert calc.from_speech("what is 234 times 12") == 2808
    assert calc.from_speech("15% of 2340") == pytest.approx(351)
    assert calc.from_speech("(5+3)/2") == 4
    assert calc.from_speech("open chrome") is None


def test_app_matching():
    found = [apps.App("Google Chrome", "x"), apps.App("MarketWolf", "y"), apps.App("Microsoft Word", "z"),
             apps.App("KRT Connect", "k"), apps.App("Notepad", "n")]
    assert apps.best_match(found, "chrome").name == "Google Chrome"
    assert apps.best_match(found, "market wolf").name == "MarketWolf"
    assert apps.best_match(found, "marketwolf").name == "MarketWolf"
    assert apps.best_match(found, "krt").name == "KRT Connect"
    assert apps.best_match(found, "word").name == "Microsoft Word"
    assert apps.best_match(found, "notpad").name == "Notepad"
    assert apps.best_match(found, "spotify") is None
