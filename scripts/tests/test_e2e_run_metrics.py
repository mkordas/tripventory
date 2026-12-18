import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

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


if __name__ == "__main__":
    unittest.main()
