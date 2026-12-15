"""Loads config.toml from the client folder."""

import tomllib
from dataclasses import dataclass
from pathlib import Path

CLIENT_DIR = Path(__file__).resolve().parent.parent


@dataclass
class Config:
    base_url: str
    api_key: str
    model: str
    max_steps: int = 25
    max_controls: int = 150
    stop_hotkey: str = "ctrl+alt+j"
    log_dir: Path = CLIENT_DIR / "logs"


def load(path: Path | None = None) -> Config:
    path = path or CLIENT_DIR / "config.toml"
    if not path.exists():
        raise SystemExit(
            f"Missing {path}. Copy config.example.toml to config.toml and fill it in."
        )
    with open(path, "rb") as f:
        raw = tomllib.load(f)
    server = raw.get("server", {})
    agent = raw.get("agent", {})
    return Config(
        base_url=server["base_url"],
        api_key=server["api_key"],
        model=server.get("model", "Qwen/Qwen3-8B"),
        max_steps=agent.get("max_steps", 25),
        max_controls=agent.get("max_controls", 150),
        stop_hotkey=agent.get("stop_hotkey", "ctrl+alt+j"),
    )
