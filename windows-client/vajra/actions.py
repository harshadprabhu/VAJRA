"""Carries out one action chosen by the model."""

import time

from pywinauto.keyboard import send_keys

from .screen import Screen


def _escape(text: str) -> str:
    """Escape characters that pywinauto's send_keys treats as special."""
    special = "{}()+^%~"
    out = []
    for ch in text:
        if ch in special:
            out.append("{" + ch + "}")
        elif ch == "\n":
            out.append("{ENTER}")
        elif ch == "\t":
            out.append("{TAB}")
        else:
            out.append(ch)
    return "".join(out).replace(" ", "{SPACE}")


HOTKEY_NAMES = {
    "ctrl": "^", "control": "^", "shift": "+", "alt": "%",
}
KEY_NAMES = {
    "enter": "{ENTER}", "tab": "{TAB}", "esc": "{ESC}", "escape": "{ESC}",
    "backspace": "{BACKSPACE}", "delete": "{DELETE}", "up": "{UP}",
    "down": "{DOWN}", "left": "{LEFT}", "right": "{RIGHT}", "home": "{HOME}",
    "end": "{END}", "space": "{SPACE}", "win": "{VK_LWIN}",
    "pageup": "{PGUP}", "pagedown": "{PGDN}",
    **{f"f{i}": f"{{F{i}}}" for i in range(1, 13)},
}


def _hotkey(combo: str) -> str:
    """'ctrl+shift+s' -> '^+s'"""
    parts = [p.strip().lower() for p in combo.split("+") if p.strip()]
    mods = "".join(HOTKEY_NAMES[p] for p in parts[:-1] if p in HOTKEY_NAMES)
    key = parts[-1]
    key = KEY_NAMES.get(key, key)
    return mods + key


def execute(action: dict, screen: Screen) -> str:
    """Run the action and return a short result line for the log and the model."""
    kind = action.get("type")

    if kind == "launch":
        app = action["app"]
        # Same as pressing Start and typing the app name: works for most apps.
        send_keys("{VK_LWIN}")
        time.sleep(0.8)
        send_keys(_escape(app), pause=0.02)
        time.sleep(1.0)
        send_keys("{ENTER}")
        time.sleep(2.5)
        return f"launched '{app}'"

    if kind == "click":
        ctrl = screen.get(int(action["id"]))
        ctrl.wrapper.click_input(double=bool(action.get("double")))
        time.sleep(0.6)
        return f"clicked {ctrl.describe()}"

    if kind == "type":
        text = action["text"]
        if "id" in action and action["id"] is not None:
            ctrl = screen.get(int(action["id"]))
            ctrl.wrapper.click_input()
            time.sleep(0.2)
        send_keys(_escape(text), pause=0.01)
        if action.get("enter"):
            send_keys("{ENTER}")
        time.sleep(0.4)
        return f"typed {len(text)} characters"

    if kind == "hotkey":
        send_keys(_hotkey(action["keys"]))
        time.sleep(0.6)
        return f"pressed {action['keys']}"

    if kind == "wait":
        seconds = min(float(action.get("seconds", 1)), 10)
        time.sleep(seconds)
        return f"waited {seconds}s"

    raise ValueError(f"Unknown action type: {kind}")
