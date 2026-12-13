"""Exercise launcher failure paths without touching a real game or user units."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]


class LauncherTests(unittest.TestCase):
    def setUp(self):
        self.home = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self.run_dir = self.home / "run"

    def invoke(self, *args, viewer="127.0.0.1:8101"):
        env = dict(os.environ, HOME=str(self.home), MCA_RUN=str(self.run_dir),
                   MCA_CLIENT_PORT="0", MCA_BODY="", MCA_VIEW_ADDR=viewer)
        return subprocess.run([ROOT / "mca", *args], env=env, capture_output=True,
                              text=True, timeout=5)

    def test_first_setup_checks_consent_before_writes(self):
        result = self.invoke("up")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("MinecraftEULA", result.stderr)
        self.assertFalse(self.run_dir.exists())

    def test_only_local_viewer_addresses(self):
        for addr in ("0.0.0.0:8101", "192.168.1.10:8101", "localhost.example:8101",
                     "127.0.0.1:0", "127.0.0.1:65536"):
            for command in ("watch", "up"):
                result = self.invoke(command, viewer=addr)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("local only", result.stderr)
                self.assertNotIn(addr, result.stdout)
        self.assertFalse(self.run_dir.exists())

    def test_help_is_read_only(self):
        for args in [("--help",), ("setup", "--help"), ("start", "-h"), ("reset", "--help")]:
            self.assertEqual(self.invoke(*args).returncode, 0)
        self.assertFalse(self.run_dir.exists())

    def test_failed_screenshot_preserves_old_file(self):
        old = self.home / "frame.png"
        old.write_bytes(b"previous")
        self.assertNotEqual(self.invoke("frame", old).returncode, 0)
        self.assertEqual(old.read_bytes(), b"previous")
        self.assertEqual(list(self.home.iterdir()), [old])

    def test_bad_duration_never_launches(self):
        for duration in ("0", "-1", "4 days", "2+3", "1mfoo", ""):
            result = self.invoke("play", "build", duration)
            self.assertIn("positive duration", result.stderr)
        self.assertFalse(self.run_dir.exists())
