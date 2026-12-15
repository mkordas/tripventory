"""Exercise the actual publisher with fake GitHub and git, never network access."""
import os
import pathlib
import subprocess
import tempfile
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "publish-evidence.sh"
HEAD = "a" * 40


class PublishEvidenceTest(unittest.TestCase):
    def run_publisher(self, spec, *, stale=False, move_on_push=False, push_fails=False, api_fails=False):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            bin_dir = root / "bin"
            bin_dir.mkdir()
            evidence = root / "artifacts" / "fixture" / "evidence"
            evidence.mkdir(parents=True)
            for name in ("flight-detail-wide-dark", "flight-detail-phone-dark", "unrelated"):
                (evidence / (name + ".png")).write_bytes(b"fixture")
            log = root / "calls"
            head_file = root / "head"
            head_file.write_text("b" * 40 if stale else HEAD)
            gh = bin_dir / "gh"
            gh.write_text("""#!/bin/bash
case "$*" in
  *".head.sha"*) [ "$API_FAILS" != 1 ] || exit 3; cat "$HEAD_FILE";;
  *".body"*) printf '%s\\n' "$PR_BODY";;
  *"-X PATCH"*|*"-X POST"*) printf 'comment %s\\n' "$*" >> "$CALLS";;
  *"comments?per_page=100"*) echo 42;;
  *) exit 5;;
esac
""")
            git = bin_dir / "git"
            git.write_text("""#!/bin/bash
case "$*" in
  clone*) mkdir -p "${@: -1}";;
  *"diff --cached --quiet"*) exit 1;;
  *"push -q"*)
    printf 'push\\n' >> "$CALLS"
    if [ "$MOVE_ON_PUSH" = 1 ]; then printf '%040d' 0 > "$HEAD_FILE"; fi
    [ "$PUSH_FAILS" != 1 ];;
  *) exit 0;;
esac
""")
            for command in (gh, git):
                command.chmod(0o755)
            env = dict(os.environ, PATH=str(bin_dir) + os.pathsep + os.environ["PATH"],
                       REPO="test/repo", TITLE="TV-412 test", GH_TOKEN="test",
                       PR_BODY=spec, HEAD_FILE=str(head_file), CALLS=str(log),
                       PUSH_FAILS=str(int(push_fails)), MOVE_ON_PUSH=str(int(move_on_push)),
                       API_FAILS=str(int(api_fails)))
            result = subprocess.run(["bash", str(SCRIPT), str(root / "artifacts"), "238", HEAD],
                                    env=env, capture_output=True, text=True, timeout=10)
            return result, log.read_text() if log.exists() else ""

    def test_exact_selection_and_deduplication(self):
        result, calls = self.run_publisher("Screenshots: flight-detail-wide-dark, flight-detail-phone-dark, flight-detail-wide-dark")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(1, calls.count("![flight-detail-wide-dark]"))
        self.assertEqual(1, calls.count("![flight-detail-phone-dark]"))
        self.assertNotIn("unrelated", calls)

    def test_stale_head_never_pushes_or_comments(self):
        result, calls = self.run_publisher("Screenshots: flight-detail-wide-dark", stale=True)
        self.assertEqual(0, result.returncode)
        self.assertEqual("", calls)

    def test_head_changes_after_push_no_comment(self):
        result, calls = self.run_publisher("Screenshots: flight-detail-wide-dark", move_on_push=True)
        self.assertEqual(0, result.returncode)
        self.assertIn("push", calls)
        self.assertNotIn("comment", calls)

    def test_push_failure_never_comments(self):
        result, calls = self.run_publisher("Screenshots: flight-detail-wide-dark", push_fails=True)
        self.assertNotEqual(0, result.returncode)
        self.assertEqual(3, calls.count("push"))
        self.assertNotIn("comment", calls)

    def test_missing_and_duplicate_fields_fail_closed(self):
        for spec in ("Screenshots: absent", "Screenshots: none\nScreenshots: auto"):
            with self.subTest(spec=spec):
                result, calls = self.run_publisher(spec)
                self.assertNotEqual(0, result.returncode)
                self.assertEqual("", calls)

    def test_api_failure_never_publishes(self):
        result, calls = self.run_publisher("Screenshots: flight-detail-wide-dark", api_fails=True)
        self.assertNotEqual(0, result.returncode)
        self.assertEqual("", calls)

    def test_none_clears_current_comment_without_pushing(self):
        result, calls = self.run_publisher("Screenshots: none")
        self.assertEqual(0, result.returncode)
        self.assertIn("No screenshots requested", calls)
        self.assertNotIn("push", calls)


if __name__ == "__main__":
    unittest.main()
