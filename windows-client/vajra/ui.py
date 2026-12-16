"""
The Vajra desktop assistant: a round Vajra bubble that floats over every window,
and a compact panel that opens when you click it (or press Ctrl+Alt+V).

- Click the bubble: open/close the command box. Drag it anywhere.
- Right-click the bubble: Settings, Stop, Quit.
- 🎤 in the box: Windows voice typing (Win+H) types what you say.
- Ring colours: blue = ready, amber = working, green = done.
"""

from __future__ import annotations

import queue
import sys
import threading
import tkinter as tk
from pathlib import Path
from tkinter import messagebox

from . import config, safety
from .agent import Agent

BG = "#1b2026"
FG = "#ffffff"
MUTED = "#9aa4ae"
ACCENT = "#4fb3e8"
AMBER = "#ffb74d"
GREEN = "#4caf50"
KEY = "#010203"  # transparent colour for the round bubble


def asset(name: str) -> str:
    base = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent))
    p = base / "assets" / name
    if not p.exists():
        p = base / "vajra" / "assets" / name
    return str(p)


class Speaker:
    """Speaks results with Windows' own voices (offline)."""

    def __init__(self):
        self.q: queue.Queue[str] = queue.Queue()
        threading.Thread(target=self._loop, daemon=True).start()

    def _loop(self):
        try:
            import pyttsx3
            engine = pyttsx3.init()
            engine.setProperty("rate", 185)
        except Exception:
            return
        while True:
            text = self.q.get()
            try:
                engine.say(text)
                engine.runAndWait()
            except Exception:
                pass

    def say(self, text: str):
        text = text.removeprefix("Question: ").strip()
        if text:
            self.q.put(text[:400])


class VajraApp:
    def __init__(self):
        self.cfg = config.load()
        self.stop = safety.StopFlag()
        self.root = tk.Tk()
        self.root.withdraw()
        try:
            self.root.iconbitmap(asset("vajra.ico"))
        except tk.TclError:
            pass
        self.ui_q: queue.Queue = queue.Queue()
        self.speaker = Speaker()
        self.running = False
        self.agent = self._new_agent()
        self._build_bubble()
        self._build_panel()
        self._hotkeys()
        self.root.after(50, self._pump)

    # ---------------- agent ----------------

    def _new_agent(self) -> Agent:
        return Agent(self.cfg, self.stop, confirm=self._confirm_from_worker, status=self._status_from_worker)

    def run_command(self, text: str):
        text = text.strip()
        if not text or self.running:
            return
        self.running = True
        self._ring(AMBER)
        self.status.config(text="Working...")
        self.entry.delete(0, tk.END)

        def work():
            try:
                result = self.agent.run(text)
            except Exception as exc:
                result = f"Error: {exc}"
            self.ui_q.put(("done", result))

        threading.Thread(target=work, daemon=True).start()

    def _status_from_worker(self, text: str):
        self.ui_q.put(("status", text))

    def _confirm_from_worker(self, question: str) -> bool:
        ev = threading.Event()
        box = {"ok": False}
        self.ui_q.put(("confirm", (question, ev, box)))
        ev.wait(120)
        return box["ok"]

    def _pump(self):
        try:
            while True:
                kind, data = self.ui_q.get_nowait()
                if kind == "status":
                    self.status.config(text=data)
                elif kind == "done":
                    self.running = False
                    self.status.config(text=data)
                    self._ring(GREEN)
                    self.root.after(1200, lambda: self._ring(ACCENT))
                    if self.cfg.speak and not data.startswith("Stopped"):
                        self.speaker.say(data)
                elif kind == "confirm":
                    question, ev, box = data
                    self.show_panel()
                    box["ok"] = messagebox.askyesno("Vajra: allow this?", question, parent=self.panel)
                    ev.set()
                elif kind == "toggle":
                    self.toggle_panel()
                elif kind == "stop":
                    self.stop.trigger()
        except queue.Empty:
            pass
        self.root.after(50, self._pump)

    # ---------------- bubble ----------------

    def _build_bubble(self):
        b = tk.Toplevel(self.root)
        b.overrideredirect(True)
        b.attributes("-topmost", True)
        b.configure(bg=KEY)
        try:
            b.attributes("-transparentcolor", KEY)
        except tk.TclError:
            pass
        size = 72
        sw = b.winfo_screenwidth()
        sh = b.winfo_screenheight()
        b.geometry(f"{size}x{size}+{sw - size - 16}+{sh // 3}")
        c = tk.Canvas(b, width=size, height=size, bg=KEY, highlightthickness=0)
        c.pack()
        self.ring_id = c.create_oval(2, 2, size - 2, size - 2, outline=ACCENT, width=4, fill=BG)
        try:
            self.bubble_img = tk.PhotoImage(file=asset("bubble.png"))
            c.create_image(size // 2, size // 2, image=self.bubble_img)
        except tk.TclError:
            c.create_text(size // 2, size // 2, text="V", fill=FG, font=("Segoe UI", 20, "bold"))
        self.bubble, self.canvas = b, c

        drag = {"x": 0, "y": 0, "moved": False}

        def press(e):
            drag.update(x=e.x_root, y=e.y_root, moved=False)

        def move(e):
            dx, dy = e.x_root - drag["x"], e.y_root - drag["y"]
            if abs(dx) + abs(dy) > 4:
                drag["moved"] = True
                b.geometry(f"+{b.winfo_x() + dx}+{b.winfo_y() + dy}")
                drag.update(x=e.x_root, y=e.y_root)

        def release(_e):
            if not drag["moved"]:
                self.toggle_panel()

        c.bind("<ButtonPress-1>", press)
        c.bind("<B1-Motion>", move)
        c.bind("<ButtonRelease-1>", release)

        menu = tk.Menu(b, tearoff=0)
        menu.add_command(label="Settings", command=self.open_settings)
        menu.add_command(label="Stop", command=self.stop.trigger)
        menu.add_separator()
        menu.add_command(label="Quit Vajra", command=self.root.destroy)
        c.bind("<Button-3>", lambda e: menu.tk_popup(e.x_root, e.y_root))

    def _ring(self, colour: str):
        self.canvas.itemconfig(self.ring_id, outline=colour)

    # ---------------- panel ----------------

    def _build_panel(self):
        p = tk.Toplevel(self.root)
        p.withdraw()
        p.overrideredirect(True)
        p.attributes("-topmost", True)
        p.configure(bg=BG, padx=14, pady=12)

        top = tk.Frame(p, bg=BG)
        top.pack(fill="x")
        try:
            self.small_img = tk.PhotoImage(file=asset("bubble_small.png"))
            tk.Label(top, image=self.small_img, bg=BG).pack(side="left")
        except tk.TclError:
            pass
        self.status = tk.Label(top, text="What should I do?", bg=BG, fg=FG, font=("Segoe UI", 11),
                               anchor="w", justify="left", wraplength=360)
        self.status.pack(side="left", fill="x", expand=True, padx=8)
        tk.Button(top, text="⚙", command=self.open_settings, bg=BG, fg=MUTED, bd=0,
                  activebackground=BG, font=("Segoe UI", 11)).pack(side="right")
        tk.Button(top, text="✕", command=self.hide_panel, bg=BG, fg=MUTED, bd=0,
                  activebackground=BG, font=("Segoe UI", 11)).pack(side="right")

        row = tk.Frame(p, bg=BG)
        row.pack(fill="x", pady=(10, 0))
        self.entry = tk.Entry(row, bg="#2a3038", fg=FG, insertbackground=FG, relief="flat",
                              font=("Segoe UI", 12), width=34)
        self.entry.pack(side="left", fill="x", expand=True, ipady=6)
        self.entry.bind("<Return>", lambda _e: self.run_command(self.entry.get()))
        self.entry.bind("<Escape>", lambda _e: self.hide_panel())
        tk.Button(row, text="🎤", command=self.dictate, bg="#2a3038", fg=FG, bd=0,
                  font=("Segoe UI Emoji", 11), width=3).pack(side="left", padx=(6, 0))
        tk.Button(row, text="Go", command=lambda: self.run_command(self.entry.get()), bg=ACCENT, fg="#000",
                  bd=0, font=("Segoe UI", 11, "bold"), width=4).pack(side="left", padx=(6, 0))
        tk.Button(p, text="Stop", command=self.stop.trigger, bg="#3a2a2a", fg=FG, bd=0,
                  font=("Segoe UI", 10)).pack(fill="x", pady=(8, 0))
        self.panel = p

    def show_panel(self):
        self.panel.update_idletasks()
        w, h = 460, self.panel.winfo_reqheight()
        bx, by = self.bubble.winfo_x(), self.bubble.winfo_y()
        sw = self.panel.winfo_screenwidth()
        x = max(8, min(bx - w + 72, sw - w - 8))
        y = by + 80 if by < self.panel.winfo_screenheight() // 2 else by - h - 8
        self.panel.geometry(f"{w}x{h}+{x}+{y}")
        self.panel.deiconify()
        self.panel.lift()
        self.panel.focus_force()
        self.entry.focus_set()

    def hide_panel(self):
        self.panel.withdraw()

    def toggle_panel(self):
        if self.panel.state() == "withdrawn":
            self.show_panel()
        else:
            self.hide_panel()

    def dictate(self):
        """Windows voice typing (Win+H) types into the command box."""
        self.entry.focus_set()
        try:
            from pywinauto.keyboard import send_keys
            self.root.after(150, lambda: send_keys("{VK_LWIN down}h{VK_LWIN up}"))
            self.status.config(text="Speak now, then press Enter.")
        except Exception:
            self.status.config(text="Voice typing isn't available here.")

    # ---------------- settings ----------------

    def open_settings(self):
        w = tk.Toplevel(self.root)
        w.title("Vajra settings")
        w.configure(padx=16, pady=14)
        w.attributes("-topmost", True)
        try:
            w.iconbitmap(asset("vajra.ico"))
        except tk.TclError:
            pass
        tk.Label(w, text="Model server (optional)", font=("Segoe UI", 11, "bold")).grid(row=0, column=0, columnspan=2, sticky="w")
        tk.Label(w, text="Built-in commands work without it. For other tasks use your Modal server URL\n"
                         "(ending in /v1) or Ollama on this PC: http://localhost:11434/v1",
                 justify="left", fg="#555").grid(row=1, column=0, columnspan=2, sticky="w", pady=(0, 8))
        fields = {}
        for i, (key, label, secret) in enumerate([
            ("base_url", "Server URL", False), ("api_key", "API key", True), ("model", "Model", False)
        ]):
            tk.Label(w, text=label).grid(row=2 + i, column=0, sticky="w", pady=3)
            e = tk.Entry(w, width=48, show="•" if secret else "")
            e.insert(0, getattr(self.cfg, key))
            e.grid(row=2 + i, column=1, pady=3)
            fields[key] = e
        speak = tk.BooleanVar(value=self.cfg.speak)
        tk.Checkbutton(w, text="Speak answers out loud", variable=speak).grid(row=5, column=0, columnspan=2, sticky="w", pady=(8, 0))
        tk.Label(w, text=f"Shortcuts: {self.cfg.open_hotkey} opens Vajra · {self.cfg.stop_hotkey} stops it",
                 fg="#555").grid(row=6, column=0, columnspan=2, sticky="w", pady=(6, 0))

        def save():
            self.cfg.base_url = fields["base_url"].get().strip().rstrip("/")
            self.cfg.api_key = fields["api_key"].get().strip()
            self.cfg.model = fields["model"].get().strip() or "Qwen/Qwen3-8B"
            self.cfg.speak = speak.get()
            config.save(self.cfg)
            self.agent = self._new_agent()
            w.destroy()

        tk.Button(w, text="Save", command=save, width=12).grid(row=7, column=1, sticky="e", pady=(12, 0))

    # ---------------- hotkeys ----------------

    def _hotkeys(self):
        try:
            import keyboard
            keyboard.add_hotkey(self.cfg.open_hotkey, lambda: self.ui_q.put(("toggle", None)))
            keyboard.add_hotkey(self.cfg.stop_hotkey, lambda: self.ui_q.put(("stop", None)))
        except Exception:
            pass

    def mainloop(self):
        self.root.mainloop()


def main():
    VajraApp().mainloop()
