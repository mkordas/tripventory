from pathlib import Path
import subprocess
import unittest


class ShellContractTest(unittest.TestCase):
    def test_run_local_demo_options(self):
        script = Path(__file__).resolve().parents[1] / "test-run-local-demo-options.sh"
        result = subprocess.run(["bash", str(script)], capture_output=True, text=True, timeout=30)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
