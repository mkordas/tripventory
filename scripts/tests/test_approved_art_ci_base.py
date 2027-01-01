"""Execute the actual trusted-art step against synthetic Git merge graphs."""
import os
from pathlib import Path
import subprocess
import tempfile
import textwrap
import unittest

ROOT = Path(__file__).resolve().parents[2]
VERIFIER = "scripts/check-approved-place-art.py"


def workflow_step():
    text = (ROOT / ".github/workflows/ci.yml").read_text()
    step = text.split("      - name: Protect owner-approved signature artwork\n", 1)[1]
    step = step.split("\n      - name:", 1)[0].split("        run: |\n", 1)[1]
    return textwrap.dedent(step)


class ApprovedArtBaseTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.repo = Path(self.temp.name)
        self.git("init", "-q")
        self.git("config", "user.email", "test@example.invalid")
        self.git("config", "user.name", "Synthetic")
        (self.repo / "scripts").mkdir()
        (self.repo / VERIFIER).write_text("raise SystemExit('STALE VERIFIER')\n")
        (self.repo / "pack").write_text("old")
        self.old = self.commit("old")
        (self.repo / VERIFIER).write_text(
            "import os, sys\nfrom pathlib import Path\n"
            "assert sys.argv[1:] == ['--base-ref', os.environ['TESTED_BASE']]\n"
            "assert Path('pack').read_text() == 'approved'\nprint('TRUSTED VERIFIER')\n"
        )
        (self.repo / "pack").write_text("approved")
        self.base = self.commit("approved base")
        self.git("checkout", "--detach", self.old)
        (self.repo / "feature").write_text("feature")
        self.head = self.commit("feature")
        self.git("checkout", "--detach", self.base)
        # Simulate the merge tree with a PR-altered verifier, which must not run.
        (self.repo / VERIFIER).write_text("print('UNTRUSTED VERIFIER')\n")
        self.git("add", ".")
        tree = self.git("write-tree")
        self.merge = self.git("commit-tree", tree, "-p", self.base, "-p", self.head, "-m", "synthetic merge")
        self.git("checkout", "--detach", self.merge)

    def git(self, *args):
        return subprocess.check_output(["git", "-C", str(self.repo), *args],
                                       text=True, stderr=subprocess.DEVNULL).strip()

    def commit(self, msg):
        self.git("add", ".")
        self.git("commit", "-qm", msg)
        return self.git("rev-parse", "HEAD")

    def execute(self, **overrides):
        env = dict(os.environ, EVENT="pull_request", PR_HEAD=self.head,
                   GITHUB_SHA=self.merge, TESTED_BASE=self.base,
                   BASE_SHA=self.old, RUNNER_TEMP=self.temp.name)
        env.update(overrides)
        return subprocess.run(["bash", "-c", workflow_step()], cwd=self.repo,
                              env=env, text=True, capture_output=True)

    def test_stale_webhook_base_and_pr_verifier_are_not_trusted(self):
        result = self.execute()
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("TRUSTED VERIFIER", result.stdout)
        self.assertNotIn("UNTRUSTED VERIFIER", result.stdout)
        self.assertNotIn("STALE VERIFIER", result.stderr)

    def test_parent_mismatch_is_rejected(self):
        for overrides in ({"PR_HEAD": self.old}, {"TESTED_BASE": self.old}, {"GITHUB_SHA": self.base}):
            with self.subTest(overrides=overrides):
                result = self.execute(**overrides)
                self.assertNotEqual(0, result.returncode)
                self.assertIn("Cannot establish the trusted tested PR merge parent", result.stdout)
                self.assertNotIn("UNTRUSTED VERIFIER", result.stdout)

    def test_protected_content_still_rejected(self):
        (self.repo / "pack").write_text("tampered")
        result = self.execute()
        self.assertNotEqual(0, result.returncode)
        self.assertNotIn("UNTRUSTED VERIFIER", result.stdout)

    def test_push_still_uses_current_trusted_checkout(self):
        self.git("checkout", "--detach", self.base)
        (self.repo / VERIFIER).write_text("import sys\nassert sys.argv[1:] == []\nprint('PUSH VERIFIER')\n")
        result = self.execute(EVENT="push")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("PUSH VERIFIER", result.stdout)


if __name__ == "__main__":
    unittest.main()
