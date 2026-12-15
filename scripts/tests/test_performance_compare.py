import importlib.util
from pathlib import Path
import tempfile
import unittest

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


class ParseTest(unittest.TestCase):
    def parse(self, output, case=""):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "report.xml"
            path.write_text(f'<testsuite name="example"><testcase classname="example">{case}'
                            f'</testcase><system-out>{output}</system-out></testsuite>')
            return perf.parse_report(path, "example", {"a.p95"})

    def test_valid(self):
        self.assertEqual({"a.p95": 1.25}, self.parse("TRIPVENTORY_BENCHMARK a.p95 1.25"))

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
