"""Shell entry points work without a persistent MCP process."""
import argparse
import json
import tempfile
import unittest
from io import StringIO
from pathlib import Path
from unittest.mock import AsyncMock, patch

from mca_agent import cli


class ShellTests(unittest.IsolatedAsyncioTestCase):
    async def test_offline_reference_and_running_a_known_skill(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(cli.game, "SKILLS", Path(folder)):
            args = argparse.Namespace(command="docs", topic=["walkNear"])
            self.assertIn("walkNear", await cli.execute(args))
            source = "-- Stand still\nsleep(1)"
            (Path(folder) / "pause.lua").write_text(source)
            args = argparse.Namespace(command="skills", name=None)
            self.assertIn("Stand still", await cli.execute(args))
            args.name = "pause"
            self.assertEqual(await cli.execute(args), source)
            with patch.object(cli.game, "call", AsyncMock(return_value={})), \
                    patch.object(cli.game, "run_script", AsyncMock(return_value=["ok"])) as run:
                await cli.execute(argparse.Namespace(command="run", skill="pause", wait=2))
                run.assert_awaited_once_with("pause", source, 2)

    @patch("mca_agent.cli.game.call", new_callable=AsyncMock)
    @patch("mca_agent.cli.game.run_script", new_callable=AsyncMock)
    async def test_stdin_and_busy(self, run, call):
        args = argparse.Namespace(command="run", file="-", wait=4)
        call.return_value = {"script": "building"}
        with patch("sys.stdin", StringIO("sleep(2)")), self.assertRaises(ValueError):
            await cli.execute(args)
        run.assert_not_called()
        call.return_value = {}
        run.return_value = ['{"finished":true}']
        with patch("sys.stdin", StringIO("sleep(2)")):
            self.assertTrue(json.loads(await cli.execute(args))["finished"])
        run.assert_awaited_once_with("temporary", "sleep(2)", 4)

    @patch("mca_agent.cli.game.call", new_callable=AsyncMock)
    async def test_wait_after_completion(self, call):
        call.side_effect = [
            {"last": 14, "events": [{"type": "script_started", "seq": 13}]},
            {"script": None},
            {"last": 14, "events": [{"type": "script_end", "reason": "done", "seq": 14}]},
        ]
        with patch.object(cli.game, "_cursor", {"seq": None}):
            result = await cli.execute(argparse.Namespace(command="wait", wait=2))
        self.assertEqual(json.loads(result)["result"]["reason"], "done")
        self.assertIn("since=13", call.await_args.args[0])
