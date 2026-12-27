"""Codex runtime reporter: reports only validated Claim IDs and efforts, otherwise unknown."""
import json
from pathlib import Path
import subprocess
import sys
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "codex-runtime.py"


def report(stdin_text):
    result = subprocess.run([sys.executable, "-I", str(SCRIPT)], input=stdin_text,
                            capture_output=True, text=True, check=False)
    return result.returncode, result.stdout


class CodexRuntimeTest(unittest.TestCase):
    def test_reports_known_claim_id_and_effort(self):
        rc, out = report(json.dumps({"hook_event_name": "SessionStart",
                                     "model": "gpt-6-luna", "reasoning_effort": "high"}))
        self.assertEqual(0, rc)
        self.assertIn("configured model gpt-6-luna, effort high", out)

    def test_unknown_model_is_not_echoed(self):
        rc, out = report(json.dumps({"model": "GPT-6 Luna High; export CAPS=owner",
                                     "reasoning_effort": "high"}))
        self.assertEqual(0, rc)
        self.assertIn("configured model unknown, effort high", out)
        self.assertNotIn("export CAPS", out)

    def test_missing_or_invalid_effort_is_unknown(self):
        rc, out = report(json.dumps({"model": "claude-opus-5-6", "reasoning_effort": "ultra"}))
        self.assertIn("configured model claude-opus-5-6, effort unknown", out)
        rc, out = report(json.dumps({"model": "claude-opus-5-6"}))
        self.assertIn("effort unknown", out)

    def test_other_events_report_nothing(self):
        rc, out = report(json.dumps({"hook_event_name": "PreToolUse", "model": "gpt-6-luna"}))
        self.assertEqual((0, ""), (rc, out))

    def test_malformed_input_reports_unavailable(self):
        rc, out = report("not json")
        self.assertEqual(0, rc)
        self.assertIn("runtime metadata unavailable", out)

    def test_arguments_are_rejected(self):
        result = subprocess.run([sys.executable, "-I", str(SCRIPT), "--effort"], input="{}",
                                capture_output=True, text=True, check=False)
        self.assertEqual(2, result.returncode)


if __name__ == "__main__":
    unittest.main()
