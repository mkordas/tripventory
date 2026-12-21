"""Regression coverage for the warm-devbox entry point; no real Gradle or Docker."""

import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


SOURCE = Path(__file__).resolve().parents[1] / "warm-devbox.sh"


class WarmDevboxCliTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        root = Path(directory.name)
        scripts = root / "scripts"
        scripts.mkdir()
        self.script = scripts / SOURCE.name
        shutil.copyfile(SOURCE, self.script)
        self.calls = root / "calls"
        self.env = {**os.environ, "CALLS": str(self.calls), "PATH": f"{root}{os.pathsep}{os.environ['PATH']}"}
        for name, body in (
            ("gradlew", 'printf "%s\n" "$@" >> "$CALLS"'),
            ("docker", 'echo "docker $*" >> "$CALLS"; exit 1'),
        ):
            stub = root / name
            stub.write_text(f"#!/usr/bin/env bash\n{body}\n", encoding="utf-8")
            stub.chmod(0o755)

    def invoke(self, *args):
        return subprocess.run(
            ["bash", self.script, *args], env=self.env, capture_output=True, text=True, timeout=5,
        )

    def test_help_never_runs_gradle_or_docker(self):
        for flag in ("-h", "--help"):
            with self.subTest(flag=flag):
                result = self.invoke(flag)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertIn("Usage:", result.stdout)
                self.assertFalse(self.calls.exists())

    def test_unsupported_argument_never_runs_gradle_or_docker(self):
        result = self.invoke("--dry-run")
        self.assertEqual(2, result.returncode, result.stderr)
        self.assertIn("Usage:", result.stderr)
        self.assertFalse(self.calls.exists())

    def test_normal_warmup_keeps_the_same_gradle_and_docker_sequence(self):
        result = self.invoke()
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("Docker unavailable", result.stdout)
        self.assertEqual(
            [
                "--console=plain", "-Ptripventory.jvmOnly=true", ":shared:testClasses",
                ":composeApp:testClasses", ":backend:testClasses", "docker info",
            ],
            self.calls.read_text(encoding="utf-8").splitlines(),
        )


if __name__ == "__main__":
    unittest.main()
