"""
Safety rules: confirmation before risky actions, and an emergency stop.
"""

import threading

RISKY_WORDS = (
    "send", "delete", "remove", "pay", "purchase", "buy", "checkout", "order",
    "submit", "post", "publish", "install", "uninstall", "format", "transfer",
    "confirm", "sign out", "log out", "empty", "permanently", "share",
)


class StopFlag:
    """Set by the stop hotkey; checked before every action."""

    def __init__(self):
        self._event = threading.Event()

    def trigger(self):
        self._event.set()
        print("\n[STOP] Stop requested. Vajra will halt before the next action.")

    def clear(self):
        self._event.clear()

    @property
    def is_set(self) -> bool:
        return self._event.is_set()


def install_hotkey(combo: str, flag: StopFlag) -> bool:
    """Register the global stop hotkey. Returns False if it couldn't be set."""
    try:
        import keyboard
        keyboard.add_hotkey(combo, flag.trigger)
        return True
    except Exception as exc:  # keyboard may need admin rights on some setups
        print(f"[warn] Could not register stop hotkey {combo}: {exc}")
        print("       Press Ctrl+C in this window to stop instead.")
        return False


def is_risky(action: dict, control_label: str = "") -> bool:
    if action.get("risky"):
        return True
    text = " ".join(
        str(action.get(k, "")) for k in ("type", "text", "keys", "app", "reason")
    ).lower()
    text += " " + control_label.lower()
    if action.get("type") == "hotkey" and action.get("keys", "").lower() in (
        "alt+f4", "shift+delete", "ctrl+enter",
    ):
        return True
    return any(word in text for word in RISKY_WORDS)


def confirm(action: dict, control_label: str = "") -> bool:
    desc = action.get("reason") or action
    print("\n[CONFIRM] Vajra wants to do something that may be hard to undo:")
    print(f"          {desc}")
    if control_label:
        print(f"          Target: {control_label}")
    answer = input("          Go ahead? (y/n): ").strip().lower()
    return answer in ("y", "yes")
