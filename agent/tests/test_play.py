import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import AsyncMock, patch

from mca_agent import mcp_server as m
from mca_agent.evaluate import evaluate
from mca_agent.feedback import compact, needs_frame


class PlayTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        self.enterContext(patch.object(m, "_cursor", {"seq": None}))
        self.enterContext(patch.object(m, "FRAMES", "auto"))
        self.frame = self.enterContext(patch.object(m, "frame", AsyncMock(return_value=None)))

    def test_compact(self):
        state = {"inventory": {"dirt": 5}, "health": 5, "nearby_blocks": {"stone": 2}}
        r = {"state": state, "inventory_change": {"dirt": 1}, "events": [{"type": "chat"}]}
        self.assertTrue(needs_frame(r))
        self.assertEqual(compact(r), {**r, "state": {"health": 5}})
        self.assertIn("inventory", compact({"finished": True, "result": {"state": state}})["result"]["state"])
        self.assertTrue(needs_frame({"action": "look_at"}))
        self.assertFalse(needs_frame({"action": "mine", "job": {"ok": True}}))

    async def test_alert_and_immediate_end_after_replacement(self):
        start = {"started": "same", "events": [{"type": "script_end", "reason": "replaced", "seq": 5},
                                                {"type": "script_started", "script": "same", "seq": 6}]}
        events = {"events": [{"type": "chat"}, {"type": "script_end", "reason": "done"}], "last": 8}
        with patch.object(m, "call", AsyncMock(side_effect=[start, events])) as call:
            r = json.loads((await m.run_script("same", "done()", 0))[0])
            self.assertIn("since=6&", call.await_args.args[0])
            self.assertEqual(r["result"]["reason"], "done")
            self.assertEqual(r["events"], [{"type": "chat"}])
            self.frame.assert_not_awaited()

    async def test_run_requires_a_single_script(self):
        with patch.object(m, "run_script", AsyncMock()) as run:
            self.assertIn("error", (await m.run())[0])
            self.assertIn("error", (await m.run(source="sleep(1)", skill="a"))[0])
            self.assertIn("error", (await m.run(skill="../escape"))[0])
            run.assert_not_awaited()
            await m.run(source="sleep(1)")
            run.assert_awaited_once_with("temporary", "sleep(1)", 30)

    async def test_saved_source_uses_same_driver(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(m, "SKILLS", Path(tmp)), patch.object(m, "call"):
            await m.skills("save", "pause", "sleep(3)", "Wait briefly")
            src = await m.skills("read", "pause")
            with patch.object(m, "run_script", AsyncMock()) as run:
                await m.run(skill="pause", wait_seconds=1)
                run.assert_awaited_once_with("pause", src, 1)

    async def test_docs(self):
        self.assertIn("build({", await m.docs("cabin"))
        self.assertIn("walkNear", await m.docs("walkNear"))

    async def test_plan(self):
        blocks = [{"block": "oak_door", "open": "false"}, {"block": "air"}, {"unknown": True}]
        with patch.object(m, "call", AsyncMock(return_value=blocks)):
            r = json.loads(await m.check_blocks([(1, 2, 3, "oak_door open=false"),
                                                 (1, 3, 3, "glass"), (2, 3, 4, "stone")]))
            self.assertEqual(r["matched"], 1)
            self.assertEqual(r["unknown"], [[2, 3, 4]])
            self.assertEqual(r["mismatches"][0]["actual"]["block"], "air")

    async def test_completion_is_explicit(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(m, "REPORTS", Path(tmp)), patch.object(m, "call"):
            await m.write_report("progress")
            marker = Path(tmp) / ".goal-complete"
            self.assertFalse(marker.exists())
            await m.write_report("verified", goal_complete=True)
            self.assertTrue(marker.exists())

    def test_replay(self):
        parts = [{"type": "tool_use", "id": "a", "name": "mcp__minecraft-agent__walk_to"},
                 {"type": "tool_result", "tool_use_id": "a", "content": [
                     {"type": "text", "text": '{"ticks_advanced":5,"job":{"ok":false}} [local file]'},
                     {"type": "image"}]}]
        r = evaluate([json.dumps({"message": {"content": parts}})])
        self.assertEqual(r["errors"], {"walk_to": 1})
        self.assertEqual(r["frames"], [1, 1])
