"""Keep the screenshot planner's retries limited to safe, transient metadata reads."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[2] / "scripts" / "request-pr-screenshots.sh"

FAKE_GH = r'''#!/usr/bin/env python3
import json
import os
from pathlib import Path
import sys
if sys.argv[1:] != ["api", "--method", "GET", "repos/owner/repo/pulls/42"]:
    raise SystemExit("unexpected github call")
counter = Path(os.environ["CALLS"])
wanted = json.loads(os.environ["STATUSES"])
index = int(counter.read_text()) if counter.exists() else 0
counter.write_text(str(index + 1))
status = wanted[index]
if status != 200:
    print("gh: HTTP " + str(status), file=sys.stderr)
    raise SystemExit(1)
print(json.dumps({
    "state": "open",
    "head": {"repo": {"full_name": "owner/repo"}, "sha": os.environ["TEST_SHA"]},
    "base": {"ref": "main"}, "body": "",
}))
'''


class ScreenshotMetadataRetryTest(unittest.TestCase):
    def run_case(self, statuses, sha="a" * 40):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            gh = root / "gh"
            gh.write_text(FAKE_GH, encoding="utf-8")
            gh.chmod(0o755)
            sleep = root / "sleep"
            sleep.write_text("#!/bin/sh\nexit 0\n", encoding="utf-8")
            sleep.chmod(0o755)
            event = root / "event.json"
            event.write_text('{"action":"opened"}', encoding="utf-8")
            calls = root / "calls"
            output = root / "outputs"
            env = dict(os.environ, PATH=str(root) + os.pathsep + os.environ["PATH"],
                       GITHUB_REPOSITORY="owner/repo", PR="42", DEFAULT_BRANCH="main",
                       GITHUB_EVENT_NAME="pull_request_target", GITHUB_EVENT_PATH=str(event),
                       GITHUB_OUTPUT=str(output), CALLS=str(calls),
                       STATUSES=json.dumps(statuses), TEST_SHA=sha)
            result = subprocess.run(["bash", str(SCRIPT), "inspect"], env=env,
                                    capture_output=True, text=True, check=False)
            return result, int(calls.read_text()), output.read_text() if output.exists() else ""

    def test_temporary_metadata_failure_recovers(self):
        for status in (502, 503, 504):
            with self.subTest(status=status):
                result, calls, output = self.run_case([status, 200])
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertEqual(2, calls)
                self.assertIn("needed=true", output)

    def test_forbidden_and_exhausted_requests_fail_closed(self):
        for statuses in ([403], [503, 503, 503]):
            with self.subTest(statuses=statuses):
                result, calls, output = self.run_case(statuses)
                self.assertNotEqual(0, result.returncode)
                self.assertEqual(len(statuses), calls)
                self.assertIn(f"HTTP {statuses[-1]}", result.stderr)
                self.assertEqual("", output)

    def test_successful_metadata_must_still_pass_head_validation(self):
        result, calls, output = self.run_case([503, 200], sha="not-a-sha")
        self.assertNotEqual(0, result.returncode)
        self.assertEqual(2, calls)
        self.assertEqual("", output)


if __name__ == "__main__":
    unittest.main()
