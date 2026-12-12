"""Replay recorded tool responses through the current feedback policy, without playing."""
import json
import sys
from collections import Counter
from pathlib import Path

from mca_agent.feedback import compact, needs_frame


def evaluate(lines, measure=len):
    names, calls, errors, endings = {}, Counter(), Counter(), Counter()
    before = after = frames = retained = runs = turns = 0
    cost = None
    for line in lines:
        try:
            record = json.loads(line)
        except json.JSONDecodeError:
            continue  # a live transcript may have a partial final line
        if record.get("type") == "result":
            runs += 1
            turns += record.get("num_turns", 0)
            cost = record.get("total_cost_usd", cost)
        message = record.get("message")
        if not isinstance(message, dict):
            continue
        for part in message.get("content", []):
            if not isinstance(part, dict):
                continue
            if part.get("type") == "tool_use":
                name = part["name"].split("__")[-1]
                names[part["id"]] = name
                calls[name] += 1
            if part.get("type") != "tool_result":
                continue
            name = names.get(part["tool_use_id"], "unknown")
            content = part.get("content", "")
            if isinstance(content, str):
                content = [{"type": "text", "text": content}]
            count = sum(p["type"] == "image" for p in content)
            frames += count
            retained += count
            for p in content:
                if p["type"] != "text":
                    continue
                # Ignore Claude's local file annotations following the JSON.
                try:
                    reply, _ = json.JSONDecoder().raw_decode(p["text"])
                except json.JSONDecodeError:
                    continue
                if not isinstance(reply, dict):
                    continue
                if reply.get("error") or (reply.get("job") or {}).get("ok") is False:
                    errors[name] += 1
                if "finished" not in reply and "ticks_advanced" not in reply:
                    continue
                if reply.get("finished"):
                    endings[(reply.get("result") or {}).get("reason", "no result")] += 1
                if not needs_frame(reply):
                    retained -= count
                before += measure(json.dumps(reply, separators=(",", ":"), ensure_ascii=False))
                after += measure(json.dumps(compact(reply), separators=(",", ":"), ensure_ascii=False))
                break
    return {"runs": runs, "turns": turns, "tools": calls.total(), "calls": dict(calls.most_common()),
            "errors": dict(errors.most_common()), "script_endings": dict(endings),
            "recorded_cost_usd": cost, "frames": [frames, retained], "action_script_text": [before, after]}


if __name__ == "__main__":
    path = Path(sys.argv[1])
    if path.is_dir():
        path = max(path.glob("*/transcript.jsonl"), default=None)
    if not path or not path.is_file():
        sys.exit("No Claude transcript found. Pass a path to transcript.jsonl.")
    unit = "JSON characters"
    measure = len
    if "--tokens" in sys.argv[2:]:
        import tiktoken
        tokenizer = tiktoken.get_encoding("o200k_base")
        unit = "tokens (o200k_base proxy)"
        measure = lambda text: len(tokenizer.encode_ordinary(text))
    with path.open() as f:
        stats = evaluate(f, measure)
    print(f"{path.parent.name}   {stats['runs']} runs   {stats['turns']} turns   {stats['tools']} tool calls")
    if stats["recorded_cost_usd"] is not None:
        print(f"Last recorded cost ${stats['recorded_cost_usd']:.2f}")
    print("Tool                    Calls   Errors")
    for name, count in stats["calls"].items():
        print(f"{name:24}{count:5}   {stats['errors'].get(name, 0):6}")
    print("Script endings", stats["script_endings"])
    print("Recorded → compact replay, same calls")
    for key, label in (("frames", "images"), ("action_script_text", f"action and script {unit}")):
        old, new = stats[key]
        print(f"{old:,} → {new:,} {label}")
