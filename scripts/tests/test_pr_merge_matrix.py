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
            self.assertEqual(["clean", "clean", "clean", "pending"], [
                row["status"] for row in report["base_checks"]
            ])
            self.assertEqual([4], report["unavailable_path_lists"])
            self.assertEqual(5, report["omitted_pairs"])
            self.assertEqual([{"left": 1, "right": 2, "left_sha": a, "right_sha": b,
                               "status": "conflict", "paths": ["shared"]}], report["overlap_checks"])
            self.assertEqual(before, git("rev-parse", "HEAD"))
            self.assertEqual("", git("status", "--porcelain", "--untracked-files=no"))


if __name__ == "__main__":
    unittest.main()
