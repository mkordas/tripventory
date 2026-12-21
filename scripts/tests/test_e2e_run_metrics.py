import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

SCRIPT = Path(__file__).resolve().parents[1] / "e2e-run-metrics.py"


class E2eRunMetricsTest(unittest.TestCase):
    def test_command_exit_code_and_metrics_survive_failure(self):
        with tempfile.TemporaryDirectory() as tmp:
            output = Path(tmp) / "artifacts/run-metrics.json"
            result = subprocess.run([sys.executable, str(SCRIPT), "run", "--output", str(output),
                                     "--", sys.executable, "-c", "raise SystemExit(17)"], check=False)
            self.assertEqual(17, result.returncode)
            metrics = json.loads(output.read_text())
            self.assertEqual(17, metrics["exit_code"])
            self.assertGreater(metrics["elapsed_seconds"], 0)
            self.assertGreaterEqual(metrics["memory_samples"], 0)

    def test_records_peak_and_count_across_wait_timeouts(self):
        spec = importlib.util.spec_from_file_location("e2e_run_metrics", SCRIPT)
        metrics_module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(metrics_module)
        command = ["e2e-command"]
        with tempfile.TemporaryDirectory() as tmp:
            output = Path(tmp) / "run-metrics.json"
            with mock.patch.object(metrics_module, "host_memory_used_bytes", side_effect=[100, 700, None, 300]), \
                    mock.patch.object(metrics_module.subprocess, "Popen") as popen:
                process = popen.return_value.__enter__.return_value
                process.wait.side_effect = [subprocess.TimeoutExpired(command, 1) for _ in range(3)] + [17]
                self.assertEqual(17, metrics_module.measure(command, output))
            metrics = json.loads(output.read_text())
            self.assertEqual(3, metrics["memory_samples"])
            self.assertEqual(700, metrics["peak_sampled_host_used_bytes"])

    def test_summary_includes_launches_slowest_tests_and_missing_metrics(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            artifacts = root / "artifacts"
            launches = artifacts / "browser-launches"
            launches.mkdir(parents=True)
            (launches / "browser-launch-1.tsv").write_text("standard\tpassed\t200\n")
            for name, row in [("fast", "fast\tpassed\t5\t20\t20\t10\t50\n"),
                              ("slow", "slow|case\tfailed\t10\t100\t400\t20\t520\n"),
                              ("broken", "broken\n")]:
                folder = artifacts / name
                folder.mkdir()
                (folder / "timing.tsv").write_text(row)
            output = root / "summary.md"
            subprocess.run([sys.executable, str(SCRIPT), "summary", "--artifacts", str(artifacts),
                            "--output", str(output)], check=True)
            report = output.read_text()
            self.assertIn("Launcher wall time and memory unavailable", report)
            self.assertIn("Browser session launches: 1", report)
            self.assertIn("Tests measured: 2", report)
            self.assertIn("slow/case", report)
            self.assertLess(report.index("slow/case"), report.index("| fast |"))
            self.assertIn("Uncompressed evidence size", report)

    def test_summary_ranks_class_workload_without_replacing_individual_timings(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "timing.tsv").write_text(
                "HeavyTest.first\tpassed\t5\t20\t400\t10\t430\n"
                "HeavyTest.second\tfailed\t5\t20\t300\t10\t330\n"
                "SlowTest.single\tpassed\t5\t20\t500\t10\t530\n"
                "unclassified\tpassed\t5\t20\t20\t10\t50\n"
            )
            output = root / "summary.md"
            subprocess.run([sys.executable, str(SCRIPT), "summary", "--artifacts", str(root),
                            "--output", str(output)], check=True)
            report = output.read_text()
            self.assertIn("Largest test classes by summed lifecycle (not wall time)", report)
            self.assertLess(report.index("| HeavyTest | 2 | 1 | 760 |"), report.index("| SlowTest | 1 | 0 | 530 |"))
            self.assertLess(report.index("| SlowTest.single |"), report.index("| HeavyTest.first |"))
            self.assertIn("| unclassified | passed |", report)
            self.assertNotIn("| unclassified | 1 |", report)


if __name__ == "__main__":
    unittest.main()
