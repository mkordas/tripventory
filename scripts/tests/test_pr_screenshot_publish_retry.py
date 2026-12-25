import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]


class ScreenshotPublishRetryTest(unittest.TestCase):
    def run_guard(self, first_error, *, repeat=False):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            counter = root / "checks"
            commands = root / "commands"
            def executable(name, script):
                path = root / name
                path.write_text("#!/usr/bin/env bash\nset -eu\n" + script)
                path.chmod(0o755)
            # Exercise BSD-style padded counts on Linux too.
            executable("wc", r"""
printf '%8d\n' "$(command -p wc "$@")"
""")
            executable("python3", r"""
printf 'check\n' >> "$CHECK_COUNTER"
if [[ $(wc -l < "$CHECK_COUNTER") -eq 1 || "$REPEAT" == true ]]; then
  if [[ "$FIRST_ERROR" == stale ]]; then exit 3; fi
  echo "gh: HTTP $FIRST_ERROR" >&2
  exit 1
fi
""")
            executable("gh", r"""
printf '%s\n' "$*" >> "$GH_COMMANDS"
[[ "$1" == api && "$2" == --paginate ]] || exit 99
echo '[]'
""")
            executable("sleep", ":\n")
            env = dict(os.environ, PATH=f"{root}:{os.environ['PATH']}", REPO="example/repo",
                       GITHUB_RUN_ID="12", SCREENSHOT_RENDER_SUCCEEDED="true",
                       CHECK_COUNTER=str(counter), GH_COMMANDS=str(commands),
                       FIRST_ERROR=str(first_error), REPEAT=str(repeat).lower())
            result = subprocess.run(
                ["bash", "scripts/publish-evidence.sh", str(root), "1", "a" * 40, "b" * 64],
                cwd=ROOT, env=env, text=True, capture_output=True, timeout=5,
            )
            return (result, counter.read_text().splitlines(),
                    commands.read_text().splitlines() if commands.exists() else [])

    def test_temporary_read_failure_retries_once_then_revalidates_reservation(self):
        for status in (502, 503, 504):
            with self.subTest(status=status):
                result, checks, commands = self.run_guard(status)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertEqual(2, len(checks))
                self.assertEqual(1, len(commands))
                self.assertIn("Obsolete screenshot request", result.stdout)

    def test_exhausted_transient_and_forbidden_never_publish(self):
        for status, expected in ((503, 2), (403, 1)):
            with self.subTest(status=status):
                result, checks, commands = self.run_guard(status, repeat=True)
                self.assertEqual(1, result.returncode)
                self.assertEqual(expected, len(checks))
                self.assertEqual([], commands)

    def test_obsolete_plan_is_not_retried(self):
        result, checks, commands = self.run_guard("stale")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(1, len(checks))
        self.assertEqual([], commands)
