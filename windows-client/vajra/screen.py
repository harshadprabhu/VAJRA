"""
Reads the screen through Windows UI Automation, without screenshots.

Produces a short text list of the controls in the foreground window
(buttons, menus, text boxes...) with a numeric id the model can refer to.
"""

from dataclasses import dataclass

from pywinauto import Desktop

USEFUL_TYPES = {
    "Button", "MenuItem", "Edit", "Document", "ComboBox", "ListItem",
    "TabItem", "Hyperlink", "CheckBox", "RadioButton", "TreeItem",
    "DataItem", "SplitButton", "MenuBar", "Menu", "Text",
}


@dataclass
class Control:
    id: int
    control_type: str
    name: str
    automation_id: str
    wrapper: object  # pywinauto wrapper, used to act on it

    def describe(self) -> str:
        label = self.name or self.automation_id or "(no name)"
        return f"[{self.id}] {self.control_type}: {label[:80]}"


class Screen:
    def __init__(self, max_controls: int = 150):
        self.max_controls = max_controls
        self.desktop = Desktop(backend="uia")
        self.controls: dict[int, Control] = {}
        self.window_title = ""

    def foreground(self):
        return self.desktop.window(active_only=True).wrapper_object()

    def snapshot(self) -> str:
        """Refresh the control list and return it as text for the model."""
        self.controls.clear()
        try:
            win = self.foreground()
        except Exception:
            self.window_title = "(no active window)"
            return "Active window: (none)"

        self.window_title = win.window_text()
        next_id = 1
        for el in win.descendants():
            if next_id > self.max_controls:
                break
            try:
                info = el.element_info
                ctype = info.control_type or ""
                if ctype not in USEFUL_TYPES:
                    continue
                if not el.is_visible() or not el.is_enabled():
                    continue
                name = (info.name or "").strip()
                auto_id = (info.automation_id or "").strip()
                if ctype == "Text" and not name:
                    continue
                self.controls[next_id] = Control(next_id, ctype, name, auto_id, el)
                next_id += 1
            except Exception:
                continue

        lines = [f"Active window: {self.window_title}"]
        lines += [c.describe() for c in self.controls.values()]
        if not self.controls:
            lines.append("(this window exposes no readable controls)")
        return "\n".join(lines)

    def get(self, control_id: int) -> Control:
        if control_id not in self.controls:
            raise KeyError(f"No control with id {control_id} on the current screen")
        return self.controls[control_id]
