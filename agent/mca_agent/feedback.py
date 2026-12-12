"""Response policy shared by live MCP tools and offline transcript evaluation."""


def needs_frame(reply):
    if "stopped_at" in reply:
        return True
    if "finished" in reply:
        return not reply["finished"] or (reply.get("result") or {}).get("reason") != "done"
    job = reply.get("job", {})
    state = reply.get("state", {})
    return (reply.get("action") in ("look", "look_at") or job.get("ok") is False
            or bool(job.get("running")) or state.get("health", 20) <= 6
            or bool(state.get("on_fire")) or "air" in state
            or any(e["type"] in ("died", "hurt", "low_health", "drowning") for e in reply.get("events", [])))


def compact(reply):
    """Input is already brief. Keep full script inventories, manual deltas and safety signals."""
    r = reply.copy()
    if "state" in r:
        state = r["state"].copy()
        state.pop("nearby_blocks", None)
        if "inventory_change" in r:
            state.pop("inventory", None)
        if not state.get("mobs"):
            state.pop("mobs", None)
        r["state"] = state
    if r.get("result") and "finished" in r:
        r["result"] = compact(r["result"])
    if r.get("events"):
        r["events"] = [e for e in r["events"] if not (
            (e["type"] == "job_done" and r.get("job"))
            or (e["type"] == "script_started" and e.get("script") == r.get("started")))]
    return {k: v for k, v in r.items() if v != [] and v != {}}
