"""
Settings for the Windows app, stored in %APPDATA%\\Vajra\\config.toml.

Everything works without any model: the built-in skills run instantly.
For tasks that need thinking, Vajra uses an OpenAI-compatible model server:
your own Modal server, or Ollama running on this PC (http://localhost:11434/v1).
"""

import os
import tomllib
from dataclasses import dataclass, field
from pathlib import Path


def app_dir() -> Path:
    base = os.environ.get("APPDATA") or str(Path.home() / ".config")
    d = Path(base) / "Vajra"
    d.mkdir(parents=True, exist_ok=True)
    return d


CONFIG_PATH = app_dir() / "config.toml"


@dataclass
class Config:
    base_url: str = ""
    api_key: str = ""
    model: str = "Qwen/Qwen3-8B"
    max_steps: int = 25
    max_controls: int = 150
    stop_hotkey: str = "ctrl+alt+j"
    open_hotkey: str = "ctrl+alt+v"
    speak: bool = True
    log_dir: Path = field(default_factory=lambda: app_dir() / "logs")

    @property
    def has_model(self) -> bool:
        return bool(self.base_url)


def load(path: Path | None = None) -> Config:
    path = path or CONFIG_PATH
    if not path.exists():
        return Config()
    try:
        with open(path, "rb") as f:
            raw = tomllib.load(f)
    except (OSError, tomllib.TOMLDecodeError):
        return Config()
    server = raw.get("server", {})
    agent = raw.get("agent", {})
    return Config(
        base_url=str(server.get("base_url", "")).strip().rstrip("/"),
        api_key=str(server.get("api_key", "")).strip(),
        model=str(server.get("model", "Qwen/Qwen3-8B")).strip(),
        max_steps=int(agent.get("max_steps", 25)),
        max_controls=int(agent.get("max_controls", 150)),
        stop_hotkey=str(agent.get("stop_hotkey", "ctrl+alt+j")),
        open_hotkey=str(agent.get("open_hotkey", "ctrl+alt+v")),
        speak=bool(agent.get("speak", True)),
    )


def _q(s: str) -> str:
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"') + '"'


def save(cfg: Config, path: Path | None = None) -> None:
    path = path or CONFIG_PATH
    text = (
        "# Vajra settings. Leave base_url empty to use only the built-in skills.\n"
        "[server]\n"
        f"base_url = {_q(cfg.base_url)}\n"
        f"api_key = {_q(cfg.api_key)}\n"
        f"model = {_q(cfg.model)}\n\n"
        "[agent]\n"
        f"max_steps = {cfg.max_steps}\n"
        f"max_controls = {cfg.max_controls}\n"
        f"stop_hotkey = {_q(cfg.stop_hotkey)}\n"
        f"open_hotkey = {_q(cfg.open_hotkey)}\n"
        f"speak = {'true' if cfg.speak else 'false'}\n"
    )
    path.write_text(text, encoding="utf-8")
