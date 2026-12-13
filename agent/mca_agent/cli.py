"""Let a shell-capable agent play in its current conversation, without MCP registration."""

import argparse
import asyncio
import json
import sys
from pathlib import Path

from . import mcp_server as game


async def execute(args):
    if args.command == "docs":
        return await game.docs(" ".join(args.topic))
    if args.command == "skills":
        if args.name:
            return game._skill_path(args.name).read_text(encoding="utf-8")
        items = json.loads(await game.skills())
        return "\n".join(f"{s['name']:22} {s['description'][:90]}" for s in items) or "No saved skills."
    if args.command == "observe":
        if args.view == "blocks" and not args.name:
            raise ValueError("provide a block name, e.g. ./mca observe blocks oak_log")
        return (await game.observe(view=args.view, name=args.name, radius=args.radius))[
            0
        ]

    if args.command == "wait":
        # Each shell invocation starts a new process. Resume at the last start
        # so a script that finished between commands still has a result.
        batch = await game.call("/events?since=0")
        starts = [e["seq"] for e in batch["events"] if e["type"] == "script_started"]
        game._cursor["seq"] = starts[-1] if starts else batch["last"]
        return (await game.wait(args.wait))[0]

    if getattr(args, "skill", None):
        name = args.skill
        source = game._skill_path(name).read_text(encoding="utf-8")
    elif args.file == "-":
        if sys.stdin.isatty():
            raise ValueError("pass a Lua file or pipe a script to ./mca run")
        name, source = "temporary", sys.stdin.read()
    else:
        path = Path(args.file)
        name, source = path.stem, path.read_text(encoding="utf-8")
    if not source.strip():
        raise ValueError("empty Lua script")
    control = await game.call("/control")
    if control.get("script"):
        raise ValueError(
            "a script is already running. Check ./mca observe or use ./mca halt"
        )
    return (await game.run_script(name, source, args.wait))[0]


def main():
    parser = argparse.ArgumentParser(prog="./mca")
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("docs").add_argument("topic", nargs="*")
    commands.add_parser("skills").add_argument("name", nargs="?")
    read = commands.add_parser("observe")
    read.add_argument(
        "view",
        nargs="?",
        default="status",
        choices=["status", "full", "map", "items", "blocks"],
    )
    read.add_argument("name", nargs="?", default="")
    read.add_argument("--radius", type=int, default=6)
    run = commands.add_parser("run")
    source = run.add_mutually_exclusive_group()
    source.add_argument("--skill", help="name from ./mca skills")
    source.add_argument(
        "file", nargs="?", default="-", help="Lua file or - for standard input"
    )
    run.add_argument(
        "--wait", type=int, default=30, help="seconds before check-in (0–60)"
    )
    wait = commands.add_parser("wait")
    wait.add_argument(
        "--wait", type=int, default=30, help="seconds before check-in (0–60)"
    )
    args = parser.parse_args()
    if args.command in ("run", "wait") and not 0 <= args.wait <= 60:
        parser.error("--wait must be between 0 and 60 seconds")
    try:
        text = asyncio.run(execute(args))
    except (game.BridgeError, ValueError, OSError) as exc:
        parser.exit(1, f"{exc}\n")
    print(text)
    if args.command in ("docs", "skills"):
        return
    if args.command == "observe" and args.view == "map" and not text.startswith("{"):
        return
    result = json.loads(text)
    if isinstance(result, dict) and (
        "error" in result
        or (
            result.get("finished")
            and result.get("result")
            and result["result"].get("reason") != "done"
        )
    ):
        sys.exit(1)


if __name__ == "__main__":
    main()
