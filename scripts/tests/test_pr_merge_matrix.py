import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "pr-merge-matrix.py"


class MergeMatrixTest(unittest.TestCase):
    def test_exact_bases_shared_path_conflict_disjoint_omission_and_missing_head(self):
        with tempfile.TemporaryDirectory() as directory:
            cwd = Path(directory)

            def git(*args):
                return subprocess.check_output(("git", *args), cwd=cwd, text=True).strip()

            def commit(base, file, text):
                if base:
                    git("checkout", "--detach", base)
                (cwd / file).write_text(text)
                git("add", file)
                git("-c", "user.name=Test", "-c", "user.email=test@example.test", "commit", "-m", text)
                return git("rev-parse", "HEAD")

            git("init", "--quiet")
            base = commit(None, "shared", "base")
            a = commit(base, "shared", "first")
            b = commit(base, "shared", "second")
            c = commit(base, "other", "third")
            snapshot = cwd / "snapshot.tsv"
            snapshot.write_text("".join(f"{n}\t{h}\t{base}\n" for n, h in enumerate((a, b, c, "f"*40), 1)))
            before = git("rev-parse", "HEAD")
            report = json.loads(subprocess.check_output([sys.executable, SCRIPT, snapshot], cwd=cwd))
            roster = {"total": 4, "prs": [
                {"number": n, "head": h, "base_sha": base, "base": "main", "draft": n == 4}
                for n, h in enumerate((a, b, c, "f" * 40), 1)
            ]}
            command = [sys.executable, SCRIPT, "-", "--roster-json"]
            actual = subprocess.check_output(command, cwd=cwd, input=json.dumps(roster), text=True)
            self.assertEqual(report, json.loads(actual))
            for invalid in (
                {"total": 1, "prs": []},
                {"total": 1, "prs": [{"number": True, "head": a, "base_sha": base}]},
                {"total": 1, "prs": [{"number": 1, "head": a[:8], "base_sha": base}]},
                {"total": 2, "prs": [roster["prs"][0]] * 2},
            ):
                failed = subprocess.run(command, cwd=cwd, input=json.dumps(invalid), text=True, capture_output=True)
                self.assertEqual(2, failed.returncode)
                self.assertEqual("", failed.stdout)
            self.assertEqual(["clean", "clean", "clean", "pending"], [
                row["status"] for row in report["base_checks"]
            ])
            self.assertEqual([4], report["unavailable_path_lists"])
            self.assertEqual(5, report["omitted_pairs"])
            self.assertEqual([{"left": 1, "right": 2, "left_sha": a, "right_sha": b,
                               "status": "conflict", "paths": ["shared"]}], report["overlap_checks"])
            focused = json.loads(subprocess.check_output(
                [sys.executable, SCRIPT, snapshot, "--focus-pr", "1"], cwd=cwd,
            ))
            self.assertEqual({"base_checks": report["base_checks"][:1],
                              "overlap_checks": report["overlap_checks"],
                              "unavailable_path_lists": [4], "omitted_pairs": 2}, focused)
            # A different-base peer can have the same changed path and even a conflicting
            # tree. It and its missing peer must both be visibly omitted, not inspected.
            with snapshot.open("a") as out:
                out.write(f"5\t{b}\t{c}\n6\t{'e' * 40}\t{c}\n")
            cross_base = json.loads(subprocess.check_output(
                [sys.executable, SCRIPT, snapshot, "--focus-pr", "1"], cwd=cwd,
            ))
            self.assertEqual({"base_checks": report["base_checks"][:1],
                              "overlap_checks": report["overlap_checks"],
                              "unavailable_path_lists": [4], "omitted_pairs": 4}, cross_base)
            pending = json.loads(subprocess.check_output(
                [sys.executable, SCRIPT, snapshot, "--focus-pr", "4"], cwd=cwd,
            ))
            self.assertEqual([report["base_checks"][3]], pending["base_checks"])
            self.assertEqual("pending", pending["base_checks"][0]["status"])
            self.assertEqual([], pending["overlap_checks"])
            self.assertEqual([4], pending["unavailable_path_lists"])
            self.assertEqual(5, pending["omitted_pairs"])
            self.assertEqual(2, subprocess.run(
                [sys.executable, SCRIPT, snapshot, "--focus-pr", "99"], cwd=cwd, capture_output=True,
            ).returncode)
            self.assertEqual(before, git("rev-parse", "HEAD"))
            self.assertEqual("", git("status", "--porcelain", "--untracked-files=no"))

    def test_existing_commits_without_visible_ancestry_stay_pending(self):
        with tempfile.TemporaryDirectory() as directory:
            cwd = Path(directory)

            def git(*args):
                return subprocess.check_output(("git", *args), cwd=cwd, text=True).strip()

            git("init", "--quiet")
            (cwd / "shared").write_text("contents")
            git("add", "shared")
            tree = git("write-tree")
            config = ("-c", "user.name=Test", "-c", "user.email=test@example.test")
            first = git(*config, "commit-tree", tree, "-m", "root one")
            second = git(*config, "commit-tree", tree, "-m", "root two")
            snapshot = cwd / "snapshot.tsv"
            snapshot.write_text(f"1\t{second}\t{first}\n")
            report = json.loads(subprocess.check_output([sys.executable, SCRIPT, snapshot], cwd=cwd))
            self.assertEqual("pending", report["base_checks"][0]["status"])
            self.assertEqual("missing-merge-base", report["base_checks"][0]["reason"])
            self.assertEqual([1], report["unavailable_path_lists"])


if __name__ == "__main__":
    unittest.main()
