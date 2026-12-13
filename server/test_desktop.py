"""Portable launcher checks. No Minecraft login, game installation or EULA needed."""

import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import desktop


class DesktopTests(unittest.TestCase):
    def setUp(self):
        root = Path(self.enterContext(tempfile.TemporaryDirectory(prefix="Golem test ")))
        self.directory = root / "game files"
        self.enterContext(
            patch.multiple(
                desktop,
                RUN=self.directory,
                SERVER=self.directory / "server",
                CLIENT=self.directory / "client",
            )
        )

    def cli(self, *args, **env):
        command = [desktop.ROOT / ("mca.cmd" if desktop.WIN else "mca"), *args]
        return subprocess.run(
            command,
            capture_output=True,
            encoding="utf-8",
            check=False,
            timeout=90,
            env=dict(
                os.environ, MCA_RUN=str(self.directory), MCA_DESKTOP="1", MCA_BODY="", PYTHONUTF8="1", **env
            ),
        )

    def test_preflight_and_consent(self):
        for command in ("doctor", "status", "help", "stop"):
            result = self.cli(command)
            self.assertEqual(result.returncode, 0, result.stderr)
        for command in ("setup", "up"):
            result = self.cli(command)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("MinecraftEULA", result.stderr)
        self.assertFalse(self.directory.exists())

    def test_viewer_local_only(self):
        for value in ("0.0.0.0:8101", "example.org:8080", "localhost:65536", "127.0.0.1:0"):
            with self.assertRaises(ValueError):
                desktop.view_address(value)
        self.assertEqual(desktop.view_address("localhost:8080"), "127.0.0.1:8080")
        self.assertIn("local only", self.cli("up", MCA_VIEW_ADDR="0.0.0.0:8080").stderr)
        self.assertFalse(self.directory.exists())

    def test_docs_and_skills_without_server(self):
        for args, name in [(("skills",), "chop_4_logs"), (("docs", "walkNear"), "walkNear")]:
            result = self.cli(*args)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn(name, result.stdout)

    def test_configuration_retains_world_and_binds_locally(self):
        self.assertEqual(len(desktop.MODS), 3)
        server = desktop.SERVER
        web = server / "config/bluemap/webserver.conf"
        web.parent.mkdir(parents=True)
        web.write_text("ip: 0.0.0.0\n")
        (server / "server.properties").write_text("level-name=keep\nserver-ip=0.0.0.0\n")
        desktop.configure_server()
        password = desktop.read(self.directory / "rcon-password")
        desktop.configure_server()
        props = desktop.read(server / "server.properties")
        self.assertIn("level-name=keep", props)
        self.assertIn("server-ip=127.0.0.1", props)
        self.assertIn("rcon.password=" + password, props)
        self.assertNotIn("0.0.0.0", props + desktop.read(web))
        self.assertFalse(desktop.accepted())

    def test_stale_pid_does_not_authorize_shutdown(self):
        self.directory.mkdir()
        (self.directory / "client.pid").write_text(json.dumps([os.getpid(), 0]))
        self.assertIsNone(desktop.process(self.directory, "client"))

    def test_detached_process_lifecycle(self):
        self.directory.mkdir()
        worker = desktop.launch(
            self.directory,
            "client",
            [sys.executable, "-c", "import time; time.sleep(150)"],
            self.directory,
            os.environ.copy(),
        )
        p = desktop.process(self.directory, "client")
        self.assertIsNotNone(p)
        try:
            self.assertIn("running", self.cli("status").stdout)
            desktop.stop_one(self.directory, "client")
            self.assertIsNone(desktop.process(self.directory, "client"))
        finally:
            if p.is_running():
                p.kill()
            worker.wait(timeout=10)


if __name__ == "__main__":
    unittest.main()
