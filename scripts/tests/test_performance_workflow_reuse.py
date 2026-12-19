"""Exercise the hosted performance Ready reuse predicate against GitHub-shaped evidence."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import textwrap
import unittest

WORKFLOW = Path(__file__).resolve().parents[2] / ".github/workflows/performance.yml"
MERGE = "b" * 40
HEAD = "a" * 40
PR = 477


@unittest.skipUnless(shutil.which("jq"), "workflow fixture requires jq")
class PerformanceWorkflowReuseTest(unittest.TestCase):
    def run_reuse(self, steps, conclusion="success", head=HEAD, pr=PR):
        source = WORKFLOW.read_text(encoding="utf-8")
        # Read exactly the configured shell step, not a second predicate used only by tests.
        shell = source.split("        id: reuse\n", 1)[1].split("      - uses: actions/checkout", 1)[0].split("        run: |\n", 1)[1]
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            history, jobs, output = (root / name for name in ("history", "jobs", "output"))
            history.write_text(json.dumps({"workflow_runs": [{
                "id": 8, "run_attempt": 2, "conclusion": conclusion,
                "pull_requests": [{"number": pr, "head": {"sha": head}}],
            }]}))
            jobs.write_text(json.dumps({"jobs": [{"steps": steps}]}))
            mock = 'gh() { if [[ "$2" == "--paginate" ]]; then cat "$HISTORY"; else [[ "$2" == */attempts/2/jobs ]] && cat "$JOBS"; fi; }'
            result = subprocess.run(
                ["bash", "-ec", mock + "\n" + textwrap.dedent(shell)],
                env=dict(os.environ, GITHUB_SHA=MERGE, HEAD_SHA=HEAD, PR=str(PR),
                         GITHUB_REPOSITORY="mkordas/tripventory",
                         GITHUB_OUTPUT=str(output), HISTORY=str(history), JOBS=str(jobs)),
                capture_output=True, text=True, timeout=5,
            )
            self.assertEqual(0, result.returncode, result.stderr)
            return output.read_text() if output.exists() else ""

    def test_exact_paired_product_or_completed_calibration_can_be_reused(self):
        for name in ("Complete paired performance comparison", "Complete benchmark calibration only"):
            with self.subTest(name=name):
                self.assertEqual("passed=true\n", self.run_reuse([
                    {"name": f"{name} [merge={MERGE}]", "conclusion": "success"},
                ]))

    def test_guard_only_wrong_revision_or_unsuccessful_proof_does_not_skip(self):
        name = "Complete benchmark calibration only"
        for step, run_state, head, pr in (
            ({"name": "Select benchmark scope from exact trees", "conclusion": "success"}, "success", HEAD, PR),
            ({"name": f"{name} [merge={'c' * 40}]", "conclusion": "success"}, "success", HEAD, PR),
            ({"name": f"{name} [merge={MERGE}]", "conclusion": "skipped"}, "success", HEAD, PR),
            ({"name": f"{name} [merge={MERGE}]", "conclusion": "success"}, "failure", HEAD, PR),
            ({"name": f"{name} [merge={MERGE}]", "conclusion": "success"}, "success", "c" * 40, PR),
            ({"name": f"{name} [merge={MERGE}]", "conclusion": "success"}, "success", HEAD, PR + 1),
        ):
            with self.subTest(step=step, run_state=run_state, head=head, pr=pr):
                self.assertEqual("", self.run_reuse([step], conclusion=run_state, head=head, pr=pr))
