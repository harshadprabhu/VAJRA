"""
Cleans up how people really talk: fillers ("umm", "bro", "quickly"),
Hinglish ("chrome kholo"), and speech-to-text slips. Pure Python, no Windows calls.
"""

import re

_FILLERS = re.compile(
    r"\b(?:umm+|uhh*|hmm+|erm|basically|actually|just|quickly|real quick|right now|for me|"
    r"bro|bhai|yaar|dude|please|pls|plz|kindly|jaldi|zara|thoda)\b",
    re.I,
)
_WAKE = re.compile(r"^(?:hey |hi |ok |okay )?(?:vajra|vajr|bajra|wajra|vadra)[,.!]?\s*", re.I)

_HINGLISH = [
    (r"(.+?) (?:kholo|khol do|open karo|chalu karo)", r"open \1"),
    (r"(.+?) (?:band karo|band kar do|close karo)", r"close \1"),
    (r"(.+?) (?:dhundo|dhoondo|search karo)", r"search for \1"),
    (r"(.+?) (?:bajao|chalao|play karo)", r"play \1"),
    (r"awaaz (?:badhao|tez karo)", "volume up"),
    (r"awaaz (?:kam karo|dheere karo)", "volume down"),
    (r"screenshot (?:lo|le lo|lelo)", "take a screenshot"),
    (r"(?:kitne baje hai|time kya hua|time kya hai)", "what time is it"),
]
_HINGLISH = [(re.compile(f"^{p}$", re.I), r) for p, r in _HINGLISH]


def normalise(raw: str) -> str:
    c = _FILLERS.sub(" ", raw.strip())
    c = re.sub(r"\s+", " ", c).strip().strip(",.!")
    c = _WAKE.sub("", c).strip()
    for pat, rep in _HINGLISH:
        if pat.match(c):
            c = pat.sub(rep, c)
            break
    c = re.sub(r"\bwhat'?s app\b|\bwatsapp\b", "WhatsApp", c, flags=re.I)
    c = re.sub(r"\byou tube\b", "YouTube", c, flags=re.I)
    c = re.sub(r"\bpower ?point\b", "PowerPoint", c, flags=re.I)
    return c.strip()


def clauses(command: str) -> list[str]:
    """'open chrome and then search for cats' -> ['open chrome', 'search for cats']."""
    parts = re.split(r"\s*(?:,\s*)?\b(?:and then|then|and|after that)\b\s*", command, flags=re.I)
    return [p.strip().strip(".!?,") for p in parts if p.strip().strip(".!?,")]
