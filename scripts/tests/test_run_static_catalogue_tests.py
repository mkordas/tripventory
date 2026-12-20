"""Static test selection and failure propagation for the JVM lane."""

import contextlib
import importlib.util
import io
from pathlib import Path
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "run-static-catalogue-tests.py"
SPEC = importlib.util.spec_from_file_location("static_catalogue_tests", SCRIPT)
RUNNER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(RUNNER)


class StaticCatalogueRunnerTest(unittest.TestCase):
    def test_existing_suite_exclusions_are_preserved(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            duplicated = {"test_ci_wasm_cache_key.py", "test_run_web_e2e.py", "test_e2e_shards.py"}
            ordinary = {"test_catalogue.py"}
            always_excluded = {"test_pr_screenshots.py", "test_pr_head_age.py", "test_e2e_run_metrics.py"}
            for name in duplicated | ordinary | always_excluded:
                (root / name).touch()

            self.assertEqual({p.name for p in RUNNER.select_files(root, True)}, ordinary)
            self.assertEqual({p.name for p in RUNNER.select_files(root, False)}, ordinary | duplicated)

    def test_either_child_failure_fails_the_whole_suite_and_reports_both(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            for name, succeeds in (("test_a.py", True), ("test_b.py", False)):
                (root / name).write_text(
                    "import unittest\nclass Case(unittest.TestCase):\n"
                    f"    def test_outcome(self): self.assertTrue({succeeds})\n",
                    encoding="utf-8",
                )
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                self.assertEqual(RUNNER.run(root, True), 1)
            self.assertIn("--- test_a.py ---", output.getvalue())
            self.assertIn("--- test_b.py ---", output.getvalue())
            self.assertIn("FAILED", output.getvalue())
