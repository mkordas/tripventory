"""The fast preflight guard uses Git blob bytes and the Gradle policy."""
import importlib.util
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

MODULE = Path(__file__).resolve().parents[1] / "preflight.py"
spec = importlib.util.spec_from_file_location("preflight_size_fixture", MODULE)
preflight = importlib.util.module_from_spec(spec)
spec.loader.exec_module(preflight)


class KotlinPreflightSizeTest(unittest.TestCase):
    def test_limit_is_taken_from_the_integration_tree(self):
        names = "\0".join((
            "composeApp/src/commonMain/kotlin/TooBig.kt",
            "backend/src/main/kotlin/AtLimit.kt",
            "shared/src/commonTest/kotlin/IgnoredTest.kt",
            "shared/src/commonMain/build/Generated.kt",
        ))
        outputs = iter((names, "val maxKotlinBytes = 65_536L", "65537", "65536"))
        with patch.object(preflight, "git", side_effect=lambda *args: next(outputs)) as git:
            self.assertEqual(preflight.oversized_changed_kotlin("common", "head", "combined"),
                             (65536, [("composeApp/src/commonMain/kotlin/TooBig.kt", 65537)]))
            self.assertIn("--diff-filter=AMRT", git.call_args_list[0].args)
            self.assertEqual(git.call_args_list[1].args, ("cat-file", "blob", "combined:build.gradle.kts"))
            self.assertEqual(git.call_args_list[2].args[-1], "combined:composeApp/src/commonMain/kotlin/TooBig.kt")

    def test_non_ascii_file_is_measured_in_bytes_from_git(self):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)

            def git(*args):
                return subprocess.check_output(["git", "-C", work, *args], text=True).strip()

            git("init", "-q")
            git("config", "user.name", "Byte Count Fixture")
            git("config", "user.email", "fixture@example.invalid")
            (root / "build.gradle.kts").write_text("val maxKotlinBytes = 4L", encoding="utf-8")
            git("add", "build.gradle.kts")
            git("commit", "-qm", "base")
            base = git("rev-parse", "HEAD")
            name = "shared/src/commonMain/kotlin/App.kt"
            (root / name).parent.mkdir(parents=True)
            (root / name).write_text("ąąą", encoding="utf-8")
            git("add", name)
            git("commit", "-qm", "fixture")
            head = git("rev-parse", "HEAD")
            with patch.object(preflight, "ROOT", root):
                self.assertEqual(preflight.oversized_changed_kotlin(base, head, head), (4, [(name, 6)]))

    def test_does_not_invent_a_limit_for_a_nonliteral_policy(self):
        names = "shared/src/commonMain/kotlin/App.kt"
        with patch.object(preflight, "git", side_effect=[names, "val maxKotlinBytes = configuredLimit()"]):
            self.assertEqual(preflight.oversized_changed_kotlin("common", "head", "combined"), (None, []))


if __name__ == "__main__":
    unittest.main()
