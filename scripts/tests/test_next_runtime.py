"""Native runtime reporter: reports only validated Claim IDs and efforts, otherwise unknown."""
import json
from pathlib import Path
import subprocess
import sys
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "next-runtime.py"


def report(stdin_text, *args):
    result = subprocess.run([sys.executable, "-I", str(SCRIPT), *args], input=stdin_text,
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

    def test_next_refreshes_after_switch_without_disclosing_prompt(self):
        payload = {"hook_event_name": "UserPromptSubmit", "prompt": "/next med private"}
        for model in ("gpt-6-luna", "gpt-6.3-astra"):
            _, out = report(json.dumps(dict(payload, model=model, reasoning_effort="high")))
            self.assertIn(f"configured model {model}, effort high", out)
            self.assertNotIn("private", out)
        self.assertIn("stale", report(json.dumps(payload))[1])
        self.assertEqual("", report(json.dumps(dict(payload, prompt="unrelated")))[1])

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


class GrokBuildRuntimeTest(unittest.TestCase):
    def context(self, **fields):
        payload = dict(hook_event_name="postToolUse", tool_name="Shell",
                       tool_input={"command": "python3 -I scripts/next-runtime.py --probe"},
                       user_email="private@example.invalid", tool_output="private",
                       model="legacy-private", model_id="grok-4.7",
                       model_params=[{"id": "effort", "value": "medium"}])
        payload.update(fields)
        rc, output = report(json.dumps(payload), "--cursor")
        self.assertEqual(0, rc)
        self.assertNotIn("private", output)
        return json.loads(output)

    def test_native_model_and_switch(self):
        self.assertIn("grok-4.7, effort medium", self.context(hook_event_name="sessionStart")["additional_context"])
        self.assertIn("claude-sonnet, effort medium", self.context(model_id="claude-sonnet-5-6")["additional_context"])
        self.assertIn("composer-2.5, effort fixed", self.context(model_id="composer-2.5", model_params=[])["additional_context"])

    def test_unknowns_and_unrelated_shell_output(self):
        self.assertEqual({}, self.context(tool_input={"command": "git status"}))
        self.assertEqual({}, self.context(tool_name="Read"))
        self.assertIn("model unknown", self.context(model_id="private")["additional_context"])
        for params in (None, {}, [{"id": "thinking", "value": "true"}],
                       [{"id": "effort", "value": "high"}] * 2, [{"id": "effort", "value": "max"}]):
            self.assertIn("effort unknown", self.context(model_params=params)["additional_context"])


if __name__ == "__main__":
    unittest.main()
