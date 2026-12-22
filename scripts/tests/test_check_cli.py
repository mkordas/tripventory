"""Check developer CLI arguments without running Gradle."""

import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


class CheckCliTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        scripts = self.root / "scripts"
        scripts.mkdir()
        shutil.copyfile(Path(__file__).resolve().parents[1] / "check.sh", scripts / "check.sh")
        gradle = self.root / "gradlew"
        gradle.write_text('#!/usr/bin/env bash\nprintf "%s\\n" "$@" > gradle-args\n', encoding="utf-8")
        gradle.chmod(0o755)
        self.calls = self.root / "gradle-args"

    def run_check(self, *args):
        env = {key: value for key, value in os.environ.items()
               if not key.startswith(("CHECK_", "TRIPVENTORY_")) and key != "TASK"}
        return subprocess.run(
            ["bash", "scripts/check.sh", *args], cwd=self.root, env=env,
            text=True, capture_output=True, check=False,
        )

    def test_module_help_never_starts_gradle(self):
        result = self.run_check("shared", "--help")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("Usage: scripts/check.sh", result.stdout)
        self.assertFalse(self.calls.exists())

    def test_bad_arguments_are_not_treated_as_gradle_work(self):
        for args in (("--unsupported",), ("shared", "--unknown"), ("shared", "*", "extra"),
                     ("--help:extra",), ("shared", "--help", "extra"), ("--unknown", "--help")):
            with self.subTest(args=args):
                result = self.run_check(*args)
                self.assertEqual(2, result.returncode)
                self.assertFalse(self.calls.exists())

    def test_help_suffix_in_filter_is_literal(self):
        result = self.run_check("shared", "package:--help")
        self.assertEqual(2, result.returncode, result.stderr)
        self.assertIn("NOT_RUN :shared:jvmTest", result.stdout)
        self.assertIn("no executed tests", result.stdout)
        self.assertEqual(["--tests", "package:--help"], self.calls.read_text(encoding="utf-8").splitlines()[-2:])

    def test_documented_filter_still_reaches_gradle(self):
        result = self.run_check(":shared", "*Analytics*")
        self.assertEqual(2, result.returncode, result.stderr)
        self.assertIn("NOT_RUN :shared:jvmTest", result.stdout)
        self.assertIn("no executed tests", result.stdout)
        args = self.calls.read_text(encoding="utf-8").splitlines()
        self.assertEqual(":shared:jvmTest", args[0])
        self.assertEqual(["--tests", "*Analytics*"], args[-2:])


if __name__ == "__main__":
    unittest.main()
