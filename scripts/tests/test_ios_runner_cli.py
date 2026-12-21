"""Argument smoke for the real iOS launcher; never requires Xcode or a simulator."""

import os
from pathlib import Path
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "run-ios-xcode-tests.sh"


class IosRunnerArgumentsTest(unittest.TestCase):
    def invoke(self, *args):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            calls = root / "calls"
            for name in ("xcodebuild", "xcrun"):
                stub = root / name
                stub.write_text(
                    '#!/usr/bin/env bash\n'
                    'echo "$0 $*" >> "$CALLS"\n'
                    'echo Xcode 0.1\n',
                    encoding="utf-8",
                )
                stub.chmod(0o755)
            res = subprocess.run(
                ["bash", SCRIPT, *args], capture_output=True, text=True, timeout=5,
                env={**os.environ, "PATH": f"{root}{os.pathsep}{os.environ['PATH']}", "CALLS": str(calls)},
            )
            return res, calls.read_text(encoding="utf-8") if calls.exists() else ""

    def test_help_before_toolchain_and_with_supported_override(self):
        for flag in ("-h", "--help"):
            with self.subTest(flag=flag):
                result, calls = self.invoke(flag)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertIn("TRIPVENTORY_IOS_SIMULATOR_ID", result.stdout)
                self.assertEqual("", calls)

    def test_typo_or_extra_argument_is_rejected_without_toolchain(self):
        for args in (("--dry-run",), ("--help", "extra")):
            with self.subTest(args=args):
                result, calls = self.invoke(*args)
                self.assertEqual(2, result.returncode, result.stderr)
                self.assertIn("Usage:", result.stderr)
                self.assertEqual("", calls)

    def test_default_still_checks_the_exact_xcode_version(self):
        result, calls = self.invoke()
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertIn("found 0.1", result.stderr)
        self.assertEqual(1, len(calls.splitlines()))
        self.assertIn("xcodebuild -version", calls)


if __name__ == "__main__":
    unittest.main()
