"""Writes one JSON-lines file per task so every step can be reviewed later."""

import json
import time
from pathlib import Path


class TaskLog:
    def __init__(self, log_dir: Path, command: str):
        log_dir.mkdir(parents=True, exist_ok=True)
        stamp = time.strftime("%Y%m%d-%H%M%S")
        self.path = log_dir / f"task-{stamp}.jsonl"
        self.write({"event": "start", "command": command})

    def write(self, record: dict):
        record["ts"] = time.strftime("%Y-%m-%dT%H:%M:%S")
        with open(self.path, "a", encoding="utf-8") as f:
            f.write(json.dumps(record, ensure_ascii=False) + "\n")
