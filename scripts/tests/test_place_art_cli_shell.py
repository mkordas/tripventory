import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


class PlaceArtShellTest(unittest.TestCase):
    def test_command_names_are_checked_before_gradle(self):
        launcher = Path(__file__).resolve().parents[1] / "place-art.sh"
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            (root / "scripts").mkdir()
            shutil.copyfile(launcher, root / "scripts/place-art.sh")
            gradle = root / "gradlew"
            gradle.write_text("#!/usr/bin/env bash\ntouch gradle-started\nexit 97\n")
            gradle.chmod(0o755)
            env = dict(os.environ, TRIPVENTORY_VERIFY_MODE="")

            def invoke(*args):
                return subprocess.run(
                    ["bash", "scripts/place-art.sh", *args],
                    cwd=root, env=env, capture_output=True, text=True, check=False,
                )

            for args in [("pak",), ("recognize",), ("recognize", "preapre")]:
                with self.subTest(args=args):
                    result = invoke(*args)
                    self.assertEqual(2, result.returncode, result.stderr)
                    self.assertIn("place-art.sh", result.stderr)
                    self.assertFalse((root / "gradle-started").exists())

            for args in [("--help",), ("recognize", "prepare", "--help")]:
                with self.subTest(args=args):
                    result = invoke(*args)
                    self.assertEqual(0, result.returncode, result.stderr)
                    self.assertIn("Usage:", result.stdout)
                    self.assertFalse((root / "gradle-started").exists())

            self.assertEqual(97, invoke("recognize", "prepare").returncode)
            self.assertTrue((root / "gradle-started").exists())
