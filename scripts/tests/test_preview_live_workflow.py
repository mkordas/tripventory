"""Guard the trust boundaries of the live preview control workflow."""
from pathlib import Path
import re
import unittest
import subprocess

ROOT = Path(__file__).resolve().parents[2]
WORKFLOW = (ROOT / ".github/workflows/preview-live.yml").read_text()


def job(name):
    marker = re.search(rf"(?m)^  {re.escape(name)}:\s*$", WORKFLOW)
    if not marker:
        raise AssertionError(f"Missing workflow job {name}")
    rest = WORKFLOW[marker.end():]
    next_job = re.search(r"(?m)^  [a-z][a-z-]+:\s*$", rest)
    return rest[:next_job.start()] if next_job else rest


class PreviewLiveWorkflowTest(unittest.TestCase):
    def test_owner_labeled_control_and_secretless_exact_source_build(self):
        admission = job("admission")
        for contract in (
            "github.event_name == 'pull_request_target'", "github.event.label.name == 'preview-live'",
            "github.event.sender.login == github.repository_owner",
            "github.triggering_actor == github.repository_owner",
            "github.event.pull_request.head.repo.full_name == github.repository",
            "python3 scripts/preview-live-admission.py",
        ):
            self.assertIn(contract, admission)
        build = job("build")
        for contract in ("needs: admission", "contents: read", "needs.admission.outputs.head_sha",
                         "test \"$(git rev-parse 'HEAD^{tree}')\"", "persist-credentials: false"):
            self.assertIn(contract, build)
        self.assertNotIn("secrets.", build)
        self.assertNotIn("environment:", build)
        self.assertNotIn("contents: write", build)
        self.assertNotIn("actions/cache", build)

    def test_ai_frame_and_backend_isolation(self):
        runtime = (ROOT / "scripts/preview-live-runtime.sh").read_text()
        frame = runtime[runtime.index("  IFS= read -r live_key"):runtime.index('\nfi\nif [[ "$action" == launch')]
        backend = runtime[runtime.index("  ai_enabled=false"):runtime.index("  exec java")]
        stub = "synthetic_value_for_testing"
        for ai, valid in (("disabled", True), (stub, True), ("", False), ("fail", False),
                          ("bad key" * 5, False), (stub + "\nextra", False)):
            code = "set -eu; provider=true;\n" + frame + "\n" + backend + '\necho "$ai_enabled"'
            result = subprocess.run(["bash", "-c", code], input=f"{stub}\n{ai}\n",
                                    capture_output=True, text=True)
            self.assertEqual(result.returncode == 0, valid)
            self.assertNotIn(stub, result.stdout + result.stderr)
            if valid:
                self.assertEqual(result.stdout.strip(), str(ai != "disabled").lower())
        seed = 'set -eu; provider=false;\n' + backend + '\n[[ "$ai_enabled" == false && -z "${TRIPVENTORY_GEMINI_API_KEY:-}" ]]'
        subprocess.run(["bash", "-c", seed], check=True)

    def test_paid_credentials_exist_in_one_armed_launch_after_reservation(self):
        deploy = job("deploy")
        self.assertEqual(WORKFLOW.count("secrets.TRIPVENTORY_AERODATABOX_API_KEY"), 1)
        self.assertEqual(WORKFLOW.count("secrets.TRIPVENTORY_GEMINI_API_KEY"), 1)
        self.assertIn("vars.TRIPVENTORY_PREVIEW_GEMINI == 'true' && secrets.TRIPVENTORY_GEMINI_API_KEY", deploy)
        self.assertIn("environment: tripventory-preview", deploy)
        self.assertIn("vars.TRIPVENTORY_PREVIEW_LIVE_ARMED", deploy)
        self.assertEqual(deploy.count(".bypass_actors == []"), 2)
        self.assertIn("PREVIEW_LIVE_REVIEWED_HEAD: ${{ steps.readmit.outputs.head_sha }}", deploy)
        ordered = [
            "python3 scripts/preview-live-admission.py",
            'grep -Fxq "head_tree=$PREVIEW_LIVE_TREE"',
            'sha256sum "$PREVIEW_LIVE_ARCHIVE"',
            "bash scripts/preview-live-launch.sh verify-bundle",
            "Verify the approved static fixture is active before reserving",
            'git ls-tree --full-tree "$GITHUB_SHA"',
            "bash scripts/preview-live-launch.sh verify-fixture",
            "python3 scripts/preview-live-reserve.py",
            "secrets.TRIPVENTORY_AERODATABOX_API_KEY",
            "secrets.TRIPVENTORY_GEMINI_API_KEY",
            "bash scripts/preview-live-launch.sh start",
            "always() && steps.budget.outputs.run_id == github.run_id",
            "bash scripts/preview-live-launch.sh stop",
        ]
        positions = [deploy.index(pin) for pin in ordered]
        self.assertEqual(positions, sorted(positions))
        self.assertIn("PREVIEW_LIVE_FIXTURE_SHA256: ${{ steps.fixture.outputs.sha256 }}", deploy)
        self.assertNotIn("TRIPVENTORY_LIVE_PREVIEW_ENABLED", deploy)
        self.assertNotIn("vars.TRIPVENTORY_LIVE_PREVIEW_", deploy)



if __name__ == "__main__":
    unittest.main()
