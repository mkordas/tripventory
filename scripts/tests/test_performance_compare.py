from contextlib import redirect_stdout
import importlib.util
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location(
    "performance_compare", Path(__file__).resolve().parents[1] / "performance_compare.py")
perf = importlib.util.module_from_spec(spec)
spec.loader.exec_module(perf)


class VerdictTest(unittest.TestCase):
    def test_confirmed_regression(self):
        self.assertEqual("REGRESSION", perf.verdict([10, 11, 9], [15, 16, 14])[0])

    def test_single_noisy_run_does_not_block(self):
        self.assertEqual("INCONCLUSIVE", perf.verdict([10] * 3, [20, 10, 10])[0])

    def test_tiny_absolute_delta_does_not_block(self):
        self.assertEqual("INCONCLUSIVE", perf.verdict([0.1] * 3, [0.2] * 3)[0])

    def test_warning_and_improvement(self):
        self.assertEqual("WARNING", perf.verdict([10] * 3, [12] * 3)[0])
        self.assertEqual("OK", perf.verdict([10] * 3, [8] * 3)[0])

    def test_exact_threshold_not_blocking(self):
        self.assertEqual("WARNING", perf.verdict([10] * 3, [13] * 3)[0])

    def test_incomplete_pairs(self):
        with self.assertRaises(ValueError):
            perf.verdict([10], [20])


class BudgetTest(unittest.TestCase):
    def test_confirmed_new_breach(self):
        self.assertEqual("NEW BUDGET BREACH", perf.budget_verdict([49] * 3, [50] * 3))

    def test_existing_breach_remains_visible_without_new_failure(self):
        self.assertEqual("50 ms misses: base 3/3, PR 1/3",
                         perf.budget_verdict([52, 50.5, 51], [48, 47, 51]))

    def test_noisy_and_clear_budget(self):
        self.assertEqual("50 ms misses: base 0/3, PR 1/3",
                         perf.budget_verdict([49] * 3, [51, 49, 48]))
        self.assertEqual("within budget", perf.budget_verdict([49] * 3, [49] * 3))


class ComparisonTest(unittest.TestCase):
    def test_incomplete_baseline_never_reports_a_passing_comparison(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            base, pr, output = (root / side for side in ("base", "pr", "output"))
            paths = [source for source, *_ in perf.BENCHMARKS.values()]
            for root_dir in (base, pr):
                for source in paths:
                    path = root_dir / source
                    path.parent.mkdir(parents=True, exist_ok=True)
                    path.write_text("test harness")
            metrics = {name: 10.0 for _, _, _, names in perf.BENCHMARKS.values() for name in names}
            for missing, changed, expected in ((None, False, 0), (base, False, 1),
                                                (base, True, 2), (pr, True, 1)):
                with self.subTest(missing=missing, changed=changed):
                    (pr / paths[0]).write_text("new harness" if changed else "test harness")
                    # compare overlays the candidate harness; reset the fixture for each run.
                    (base / paths[0]).write_text("test harness")
                    with patch.object(perf, "revision", return_value="a" * 40), \
                         patch.object(perf, "execute", side_effect=lambda side, _: (
                             ({}, ["missing benchmark"]) if side == missing else (metrics, []))), \
                         redirect_stdout(io.StringIO()) as logs:
                        self.assertEqual(expected, perf.compare(base, pr, output))
                    report = (output / "summary.md").read_text()
                    if missing == base:
                        self.assertNotIn("| Metric |", report)
                    self.assertEqual(expected == 2, "BASELINE_NOT_COMPARABLE" in report)
                    self.assertEqual(expected == 2, "BASELINE_NOT_COMPARABLE" in logs.getvalue())


class ParseTest(unittest.TestCase):
    def parse(self, output, case=""):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "report.xml"
            path.write_text(f'<testsuite name="example"><testcase classname="example">{case}'
                            f'</testcase><system-out>{output}</system-out></testsuite>')
            return perf.parse_report(path, "example", {"a.p95"})

    def test_valid(self):
        self.assertEqual({"a.p95": 1.25}, self.parse("TRIPVENTORY_BENCHMARK a.p95 1.25"))

    def test_real_kotlin_multiplatform_suite_name(self):
        class_name = "io.tripventory.shared.explore.ExploreIndexBenchmarkTest"
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "report.xml"
            path.write_text('<testsuite name="ExploreIndexBenchmarkTest[jvm]">'
                            f'<testcase classname="{class_name}" name="benchmark20kBuildQueryAndNodes()[jvm]"/>'
                            '<system-out>TRIPVENTORY_BENCHMARK explore.build.p50 16.460126</system-out>'
                            '</testsuite>')
            self.assertEqual({"explore.build.p50": 16.460126},
                             perf.parse_report(path, class_name, {"explore.build.p50"}))
            path.write_text(path.read_text().replace(class_name, "unrelated.Test"))
            with self.assertRaises(ValueError):
                perf.parse_report(path, class_name, {"explore.build.p50"})

    def test_rejects_missing_duplicate_extra_and_bad_values(self):
        for output in ("", "TRIPVENTORY_BENCHMARK a.p95 1\nTRIPVENTORY_BENCHMARK a.p95 2",
                       "TRIPVENTORY_BENCHMARK b.p95 1", "TRIPVENTORY_BENCHMARK a.p95 nan",
                       "TRIPVENTORY_BENCHMARK a.p95 inf", "TRIPVENTORY_BENCHMARK a.p95 0",
                       "TRIPVENTORY_BENCHMARK a.p95 -1", "TRIPVENTORY_BENCHMARK a.p95"):
            with self.subTest(output=output), self.assertRaises(ValueError):
                self.parse(output)

    def test_rejects_skipped_and_failed_tests(self):
        for case in ("<skipped/>", "<failure/>", "<error/>"):
            with self.subTest(case=case), self.assertRaises(ValueError):
                self.parse("TRIPVENTORY_BENCHMARK a.p95 1", case)


if __name__ == "__main__":
    unittest.main()
