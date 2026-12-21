"""Exercise the Codespaces lifecycle launcher without running a preview."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "start-codespaces-preview.sh"


class CodespacesPreviewArgumentsTest(unittest.TestCase):
    def run_launcher(self, root, *args, codespaces=True):
        scripts = root / "scripts"
        scripts.mkdir(exist_ok=True)
        launcher = scripts / SCRIPT.name
        shutil.copyfile(SCRIPT, launcher)
        bin_dir = root / "bin"
        bin_dir.mkdir(exist_ok=True)
        # A regression can reach the launch command, but never nohup, flock,
        # Gradle or the preview process from the host.
        nohup = bin_dir / "nohup"
        nohup.write_text("#!/bin/sh\nexit 0\n")
        nohup.chmod(0o755)
        env = {
            **os.environ,
            "CODESPACES": "true" if codespaces else "false",
            "PATH": str(bin_dir) + os.pathsep + os.environ.get("PATH", ""),
        }
        return subprocess.run(
            ["bash", str(launcher), *args], env=env, cwd=root,
            text=True, capture_output=True, timeout=3,
        )

    def test_usage_does_not_prepare_a_preview(self):
        for args, code in ((("-h",), 0), (("--help",), 0), (("--typo",), 2), (("--help", "--typo"), 2)):
            with self.subTest(args=args), tempfile.TemporaryDirectory() as work:
                root = Path(work)
                result = self.run_launcher(root, *args)
                self.assertFalse((root / ".local").exists(), result.stdout)
                self.assertEqual(code, result.returncode)
                self.assertIn("Usage:", result.stdout if code == 0 else result.stderr)

    def test_zero_arguments_preserve_context_dependent_behavior(self):
        for enabled in (False, True):
            with self.subTest(codespaces=enabled), tempfile.TemporaryDirectory() as work:
                root = Path(work)
                result = self.run_launcher(root, codespaces=enabled)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertEqual(enabled, (root / ".local/codespaces").is_dir())
                self.assertIn(
                    "preview starting" if enabled else "Not in GitHub Codespaces",
                    result.stdout,
                )


if __name__ == "__main__":
    unittest.main()
