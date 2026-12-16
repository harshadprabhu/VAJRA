"""
Vajra for Windows.

    python -m vajra                 # the floating Vajra bubble (default)
    python -m vajra --cli           # type commands in this window
    python -m vajra "open notepad"  # run one command and exit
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
    # The packaged app has no console window: send prints to a log file instead.
    if sys.stdout is None or sys.stderr is None:
        log = open(config.app_dir() / "vajra.log", "a", encoding="utf-8", buffering=1)
        sys.stdout = sys.stdout or log
        sys.stderr = sys.stderr or log
    args = sys.argv[1:]
    if not args:
        from .ui import main as ui_main
        ui_main()
        return
    if args[0] == "--cli":
        args = []
    cfg = config.load()
    stop = safety.StopFlag()
    safety.install_hotkey(cfg.stop_hotkey, stop)
    agent = Agent(cfg, stop)

    if args:
        print(agent.run(" ".join(args)))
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
