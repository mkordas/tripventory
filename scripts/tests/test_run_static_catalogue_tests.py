"""Static test selection and failure propagation for the JVM lane."""

from concurrent.futures import Future
import contextlib
import importlib.util
import io
from pathlib import Path
from subprocess import CompletedProcess
import tempfile
import unittest
from unittest.mock import patch


SCRIPT = Path(__file__).resolve().parents[1] / "run-static-catalogue-tests.py"
SPEC = importlib.util.spec_from_file_location("static_catalogue_tests", SCRIPT)
RUNNER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(RUNNER)


class StaticCatalogueRunnerTest(unittest.TestCase):
    def test_existing_suite_exclusions_are_preserved(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            duplicated = {"test_ci_wasm_cache_key.py", "test_run_web_e2e.py"}
            ordinary = {"test_catalogue.py"}
            always_excluded = {"test_pr_screenshots.py", "test_pr_head_age.py", "test_e2e_run_metrics.py", "test_e2e_shards.py"}
            for name in duplicated | ordinary | always_excluded:
                (root / name).touch()

            self.assertEqual({p.name for p in RUNNER.select_files(root, True)}, ordinary)
            self.assertEqual({p.name for p in RUNNER.select_files(root, False)}, ordinary | duplicated)

    def test_long_suites_start_first_but_log_order_stays_alphabetical(self):
        names = ["test_airline_brand_rasters.py", "test_catalogue.py", "test_generate_art_registry.py",
                 "test_preflight.py", "test_preview_controls.py"]
        files = [Path(name) for name in names]
        output = io.StringIO()

        def completed_result(_function, path):
            result = Future()
            result.set_result(CompletedProcess([], 0, stdout=f"completed {path.name}\n"))
            return result

        with (
            patch.object(RUNNER, "select_files", return_value=files),
            patch.object(RUNNER, "ThreadPoolExecutor") as executor,
            contextlib.redirect_stdout(output),
        ):
            submit = executor.return_value.__enter__.return_value.submit
            submit.side_effect = completed_result
            self.assertEqual(RUNNER.run(Path("unused"), True), 0)

        self.assertEqual([call.args[1].name for call in submit.call_args_list], [
            "test_preview_controls.py", "test_generate_art_registry.py", "test_airline_brand_rasters.py",
            "test_preflight.py", "test_catalogue.py",
        ])
        self.assertEqual([line for line in output.getvalue().splitlines() if line.startswith("---")],
                         [f"--- {name} ---" for name in names])
        executor.assert_called_once_with(max_workers=2)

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
