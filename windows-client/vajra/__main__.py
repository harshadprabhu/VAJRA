"""
Vajra client, phase 1: text commands.

    python -m vajra            # interactive prompt
    python -m vajra "open Notepad and type hello"
"""

import sys

from . import config, safety
from .agent import Agent

BANNER = """
Vajra (phase 1, text mode)
Type a command, e.g. "open Notepad and type hello world".
Stop at any time with {hotkey}. Type 'exit' to quit.
"""


def main():
    cfg = config.load()
    stop = safety.StopFlag()
    safety.install_hotkey(cfg.stop_hotkey, stop)
    agent = Agent(cfg, stop)

    if len(sys.argv) > 1:
        print(agent.run(" ".join(sys.argv[1:])))
        return

    print(BANNER.format(hotkey=cfg.stop_hotkey))
    while True:
        try:
            command = input("You> ").strip()
        except (EOFError, KeyboardInterrupt):
            print()
            break
        if not command:
            continue
        if command.lower() in ("exit", "quit"):
            break
        try:
            print("Vajra>", agent.run(command))
        except KeyboardInterrupt:
            print("\nVajra> Stopped.")


if __name__ == "__main__":
    main()
