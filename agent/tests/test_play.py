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

    async def test_sequence_validates_before_acting(self):
        with patch.object(m, "_manual", AsyncMock()) as act:
            r = await m.act_sequence([{"action": "wait_ticks", "ticks": 2}, {"action": "mine_block"}])
            self.assertIn("step 2", r[0])
            act.assert_not_awaited()

    async def test_sequence_stops(self):
        for item in ({"job": {"ok": False}}, {"events": [{"type": "chat"}]}, {"events": [{"type": "hurt"}]}):
            with patch.object(m, "_manual", AsyncMock(return_value={"state": {"health": 18}, **item})) as act:
                r = await m.act_sequence([{"action": "wait_ticks", "ticks": 2}] * 3)
                self.assertEqual(json.loads(r[0])["stopped_at"], 1)
                act.assert_awaited_once()

    async def test_cabin_tool(self):
        with patch.object(m, "run_script", AsyncMock()) as run:
            await m.build((-1, 70, 5), preview=True, materials={"walls": "oak_planks"})
            source = run.await_args.args[1]
            self.assertIn("origin={-1,70,5}", source)
            self.assertIn("preview=true", source)
            self.assertIn('walls="oak_planks"', source)
            await m.build((0, 0, 0), materials={"walls": 'oak"}); stop()'})
            await m.build((0, 0, 0), width=6)
            run.assert_awaited_once()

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
