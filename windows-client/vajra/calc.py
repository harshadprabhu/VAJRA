"""Spoken maths: '15% of 2340', '234 times 12', '(5+3)/2'. Safe: no eval()."""

import re


def from_speech(text: str):
    t = text.lower().strip()
    t = re.sub(r"^(?:what(?:'s| is)|calculate|compute|how much is)\s+", "", t)
    t = re.sub(r"[?=]", "", t).strip()
    m = re.fullmatch(r"([\d.,]+)\s*(?:%|percent) of ([\d.,]+)", t)
    if m:
        try:
            return float(m.group(1).replace(",", "")) * float(m.group(2).replace(",", "")) / 100
        except ValueError:
            return None
    t = t.replace(",", "")
    t = re.sub(r"\bplus\b", "+", t)
    t = re.sub(r"\bminus\b", "-", t)
    t = re.sub(r"\b(?:times|into|multiplied by|x)\b", "*", t)
    t = re.sub(r"\b(?:divided by|over)\b", "/", t)
    t = t.replace("×", "*").replace("÷", "/")
    if not re.fullmatch(r"[\d.+\-*/() ]+", t) or not re.search(r"\d\s*[+\-*/]\s*[\d(]", t):
        return None
    try:
        return _Parser(t.replace(" ", "")).parse()
    except (ValueError, IndexError, ZeroDivisionError):
        return None


def fmt(v: float) -> str:
    if v == int(v) and abs(v) < 1e15:
        return f"{int(v):,}"
    return f"{v:,.4f}".rstrip("0").rstrip(".")


class _Parser:
    def __init__(self, s):
        self.s, self.i = s, 0

    def parse(self):
        v = self.expr()
        if self.i != len(self.s):
            raise ValueError("trailing input")
        return v

    def expr(self):
        v = self.term()
        while self.i < len(self.s) and self.s[self.i] in "+-":
            op = self.s[self.i]; self.i += 1
            r = self.term()
            v = v + r if op == "+" else v - r
        return v

    def term(self):
        v = self.unary()
        while self.i < len(self.s) and self.s[self.i] in "*/":
            op = self.s[self.i]; self.i += 1
            r = self.unary()
            v = v * r if op == "*" else v / r
        return v

    def unary(self):
        if self.i < len(self.s) and self.s[self.i] == "-":
            self.i += 1
            return -self.unary()
        return self.primary()

    def primary(self):
        if self.s[self.i] == "(":
            self.i += 1
            v = self.expr()
            if self.s[self.i] != ")":
                raise ValueError("missing )")
            self.i += 1
            return v
        start = self.i
        while self.i < len(self.s) and (self.s[self.i].isdigit() or self.s[self.i] == "."):
            self.i += 1
        return float(self.s[start:self.i])
