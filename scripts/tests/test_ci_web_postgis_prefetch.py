import os
from pathlib import Path
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[2] / "e2eTest" / "ci" / "postgis-prefetch.sh"


class TestWebPostgisPrefetch(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.directory = Path(tmp.name)
        self.calls = self.directory / "calls"
        commands = {
            "sudo": '[[ "$1" == "-n" ]]; shift; exec "$@"',
            "systemd-run": 'printf "start %s\\n" "$*" >> "$CALLS"',
            "systemctl": '''printf "ctl %s\\n" "$*" >> "$CALLS"
case "$*" in
  *ActiveState*) printf '%s\\n' "$ACTIVE_STATE" ;;
  *Result*) printf '%s\\n' "$UNIT_RESULT" ;;
  *ExecMainStatus*) printf '%s\\n' "$EXEC_STATUS" ;;
  *LoadState*) printf '%s\\n' "$LOAD_STATE" ;;
esac''',
            "journalctl": 'printf "journal %s\\n" "$*" >> "$CALLS"',
            "docker": "exit 99",
        }
        for name, body in commands.items():
            path = self.directory / name
            path.write_text("#!/usr/bin/env bash\nset -eu\n" + body + "\n", encoding="utf-8")
            path.chmod(0o755)

    def invoke(self, action, *, active="active", loaded="loaded", unit_result="success", exec_status="0"):
        return subprocess.run(
            ["bash", SCRIPT, action],
            env={**os.environ, "PATH": f"{self.directory}:{os.environ['PATH']}",
                 "CALLS": str(self.calls), "ACTIVE_STATE": active, "LOAD_STATE": loaded,\n                 "UNIT_RESULT": unit_result, "EXEC_STATUS": exec_status},
            stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, timeout=5,
            cwd=self.directory,
        )

    def test_prefetch_starts_once_with_same_compose_target_and_unit_timeout(self):
        result = self.invoke("start")
        self.assertEqual(result.returncode, 0, result.stderr)
        calls = self.calls.read_text(encoding="utf-8").splitlines()
        self.assertEqual(len(calls), 1)
        self.assertIn("--no-block --remain-after-exit", calls[0])
        self.assertIn("--property=TimeoutStartSec=180s", calls[0])
        self.assertIn(f"--working-directory={self.directory}", calls[0])
        self.assertIn("--uid=", calls[0])
        self.assertTrue(calls[0].endswith(f"{self.directory}/docker compose pull postgres"))

    def test_join_reports_success_and_keeps_logs(self):
        result = self.invoke("wait")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("journal ", self.calls.read_text(encoding="utf-8"))

    def test_failed_pull_stops_the_gate_without_retry(self):
        result = self.invoke("wait", active="failed")
        self.assertEqual(result.returncode, 1)
        self.assertIn("prefetch failed", result.stderr)
        calls = self.calls.read_text(encoding="utf-8")
        self.assertIn("journal ", calls)
        self.assertNotIn("start ", calls)

    def test_active_unit_requires_successful_result_and_exit_status(self):
        for result, status in [("exit-code", "0"), ("success", "1")]:
            with self.subTest(result=result, status=status):
                self.assertEqual(self.invoke("wait", unit_result=result, exec_status=status).returncode, 1)

    def test_missing_unit_fails_without_waiting(self):
        self.assertEqual(self.invoke("wait", loaded="not-found").returncode, 1)

    def test_cleanup_stops_only_existing_units(self):
        self.assertEqual(self.invoke("stop", loaded="not-found").returncode, 0)
        self.assertNotIn("ctl stop", self.calls.read_text(encoding="utf-8"))
        self.assertEqual(self.invoke("stop").returncode, 0)
        self.assertIn("ctl stop", self.calls.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
