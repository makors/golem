"""Turns a Claude Code stream-json transcript (stdin) into short readable lines: what Claude says and which tools it calls."""
import json
import sys

for raw in sys.stdin:
    try:
        ev = json.loads(raw)
    except ValueError:
        continue
    if ev.get("type") == "assistant":
        for block in ev.get("message", {}).get("content", []):
            if block.get("type") == "text" and block["text"].strip():
                print("claude:", block["text"].strip())
            elif block.get("type") == "tool_use":
                name = block["name"].removeprefix("mcp__minecraft-agent__")
                args = json.dumps(block.get("input", {}), separators=(",", ":"))
                print(f"  > {name} {args[:160]}")
    elif ev.get("type") == "result":
        print(f"--- run ended: {ev.get('subtype')}, {ev.get('num_turns')} turns, ${ev.get('total_cost_usd', 0):.2f}")
