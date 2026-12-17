"""Preflight orchestration tests with real Git history and fake expensive checks."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


SOURCE = Path(__file__).resolve().parents[1]


class PreflightTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        root = Path(self.temp.name)
        self.repo = root / "repo"
        self.repo.mkdir()
        self.remote = root / "origin.git"
        self.git("init", "--bare", str(self.remote))
        self.git("init", "-b", "main")
        self.git("config", "user.name", "Preflight test")
        self.git("config", "user.email", "test@example.invalid")
        self.git("config", "commit.gpgsign", "false")
        self.git("remote", "add", "origin", str(self.remote))
        scripts = self.repo / "scripts"
        scripts.mkdir()
        for name in ("preflight.sh", "preflight.py"):
            shutil.copyfile(SOURCE / name, scripts / name)
        self.write("scripts/ci-changes.sh", "printf 'jvm=true\\nweb=false\\nandroid=false\\nios=false\\nui=false\\n'\n")
        self.write("scripts/check-digest.sh", "echo digest-executed\n")
        self.write("scripts/check-changed.sh", 'if [ "$1" = --dry-run ]; then echo "would run: scripts/check.sh shared"; else echo local-checks-executed; fi\n'.replace('"$1"', '"'+chr(36)+'{1:-}"'))
        self.write("file.txt", "original\n")
        self.commit("base")
        self.git("push", "-u", "origin", "main")
        self.git("checkout", "-b", "feature")
        self.write("file.txt", "feature\n")
        self.commit("feature")

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.repo, text=True,
                                       stderr=subprocess.STDOUT).strip()

    def write(self, name, contents):
        path = self.repo / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(contents, encoding="utf-8")

    def commit(self, message):
        self.git("add", "-A")
        self.git("commit", "-m", message)

    def preflight(self, expected, *args):
        before = self.git("rev-parse", "HEAD")
        status = self.git("status", "--porcelain")
        result = subprocess.run(["bash", "scripts/preflight.sh", *args], cwd=self.repo,
                                text=True, stdout=subprocess.PIPE,
                                stderr=subprocess.STDOUT, timeout=30)
        self.assertEqual(expected, result.returncode, result.stdout)
        self.assertEqual(before, self.git("rev-parse", "HEAD"))
        self.assertEqual(status, self.git("status", "--porcelain"))
        return result.stdout

    def advance_main(self, name, contents):
        self.git("checkout", "main")
        self.write(name, contents)
        self.commit("advance main")
        self.git("push", "origin", "main")
        self.git("checkout", "feature")

    def test_clean_pass(self):
        output = self.preflight(0)
        self.assertIn("PASS local preflight", output)
        self.assertIn("local-checks-executed", output)
        self.assertIn("digest-executed", output)

    def test_summary_retains_full_log_and_disables_reruns(self):
        self.write("scripts/check-changed.sh", """if [ "${1:-}" = --dry-run ]; then exit 0; fi
echo noisy-local-check
test "${CHECK_NO_RETRY:-}" = 1 || exit 1
echo 'WARNING: 1 test(s) were skipped'
""")
        self.commit("session-specific test launcher")
        output = self.preflight(2, "--summary-only")
        self.assertIn("NOT_RUN some selected tests", output)
        self.assertNotIn("noisy-local-check", output)
        log = Path(next(line[4:] for line in output.splitlines() if line.startswith("LOG ")))
        self.addCleanup(log.unlink, missing_ok=True)
        self.assertEqual(log.stat().st_mode & 0o777, 0o600)
        self.assertIn("noisy-local-check", log.read_text())

    def test_summary_keeps_first_actionable_failure(self):
        self.write("scripts/check-changed.sh", """if [ "${1:-}" = --dry-run ]; then exit 0; fi
for i in 1 2 3 4 5 6 7 8 9; do echo noise; done
echo 'e: broken-contract.kt:42'
exit 1
""")
        self.commit("failing test")
        output = self.preflight(1, "--summary-only")
        self.assertIn("DETAIL selected local checks: e: broken-contract.kt:42", output)
        self.assertNotIn("noise", output)
        log = Path(next(line[4:] for line in output.splitlines() if line.startswith("LOG ")))
        self.addCleanup(log.unlink, missing_ok=True)

    def test_conflict_blocks_expensive_checks(self):
        self.advance_main("file.txt", "conflict\n")
        output = self.preflight(1)
        self.assertIn("FAIL merge conflict", output)
        self.assertNotIn("local-checks-executed", output)

    def test_behind_without_conflict(self):
        self.advance_main("unrelated.txt", "main\n")
        self.assertIn("branch is behind main", self.preflight(0))

    def test_dirty_checkout(self):
        self.write("new.txt", "uncommitted")
        self.assertIn("NOT_RUN preflight requires", self.preflight(2))

    def test_fetch_failure(self):
        self.git("remote", "set-url", "origin", str(self.remote / "missing"))
        self.assertIn("NOT_RUN cannot refresh", self.preflight(2))

    def test_whitespace_error(self):
        self.write("file.txt", "bad whitespace \n")
        self.commit("bad")
        self.assertIn("FAIL diff whitespace", self.preflight(1))

    def test_failed_checks(self):
        self.write("scripts/check-changed.sh", 'if [ "$1" = --dry-run ]; then exit 0; fi\nexit 1\n'.replace('"$1"', '"'+chr(36)+'{1:-}"'))
        self.commit("failed check")
        self.assertIn("FAIL selected local checks", self.preflight(1))

    def test_skipped_tests_not_passed(self):
        self.write("scripts/check-changed.sh", "echo 'WARNING: 1 test(s) were skipped'\n")
        self.commit("skipped checks")
        output = self.preflight(2)
        self.assertIn("NOT_RUN some selected tests", output)
        self.assertNotIn("PASS local preflight", output)

    def test_ui_smoke_and_native_deferred(self):
        self.write("scripts/ci-changes.sh", "printf 'jvm=true\\nweb=true\\nandroid=true\\nios=true\\nui=true\\n'\n")
        self.write("scripts/run-web-e2e.sh", "echo smoke-executed\n")
        self.commit("UI checks")
        output = self.preflight(0)
        self.assertIn("PASS local Chromium smoke", output)
        self.assertIn("NOT_RUN android native", output)
        self.assertIn("NOT_RUN ios native", output)

    def test_data_validator_failure(self):
        self.write("backend/src/main/resources/catalogue/test.tsv", "data\n")
        self.write("scripts/data-doctor.py", "raise SystemExit(1)\n")
        self.commit("data")
        output = self.preflight(1)
        self.assertIn("FAIL scripts/data-doctor.py", output)
        self.assertNotIn("local-checks-executed", output)


if __name__ == "__main__":
    unittest.main()
