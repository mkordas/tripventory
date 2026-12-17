import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("wait_ci", ROOT / "scripts/wait-ci.py")
ci = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = ci
SPEC.loader.exec_module(ci)
HEAD, BASE, MERGE = "a" * 40, "b" * 40, "c" * 40
PR = ci.Snapshot(27, "open", HEAD, BASE, MERGE, True, True, "clean")
PATHS = list(ci.CORE)


def run(index=0, status="completed", conclusion="success", **changes):
    path = PATHS[index]
    payload = dict(id=index + 1, path=path, name=ci.CORE[path], status=status,
                   conclusion=conclusion, event="pull_request", head_sha=HEAD,
                   pull_requests=[dict(number=27, head=dict(sha=HEAD), base=dict(sha=BASE))])
    return dict(payload, **changes)


def pages(*runs):
    return {"workflow_runs": list(runs)}


def green():
    return [run(i) for i in range(len(PATHS))]


class WaitCiTest(unittest.TestCase):
    def test_title_only_cli_never_passes(self):
        with tempfile.TemporaryDirectory() as td:
            fixture = Path(td) / "runs.json"
            fixture.write_text(json.dumps(pages(run(1))), encoding="utf-8")
            result = subprocess.run(["bash", "scripts/wait-ci.sh", "--evaluate-json", str(fixture)],
                                    cwd=ROOT, capture_output=True, text=True)
        self.assertEqual(result.returncode, 2, result.stdout + result.stderr)
        self.assertIn("Tripventory CI", result.stdout)

    def test_ready_core_workflows_across_pages(self):
        self.assertEqual(0, ci.evaluate([pages(*green()[:2]), pages(*green()[2:])], pr=PR)[0])

    def test_wrong_event_pr_head_base_and_workflow_path(self):
        for changes in (
            dict(event="push"),
            dict(pull_requests=[]),
            dict(pull_requests=[dict(number=28, head=dict(sha=HEAD), base=dict(sha=BASE))]),
            dict(pull_requests=[dict(number=27, head=dict(sha=HEAD), base=dict(sha="d" * 40))]),
            dict(head_sha="d" * 40),
            dict(path=".github/workflows/other.yml"),
        ):
            with self.subTest(changes=changes):
                self.assertEqual(2, ci.evaluate(pages(run(**changes), *green()[1:]), pr=PR)[0])

    def test_newest_cancelled_fails_but_superseded_does_not(self):
        self.assertEqual(1, ci.evaluate(pages(*green(), run(id=10, conclusion="cancelled")), pr=PR)[0])
        self.assertEqual(0, ci.evaluate(pages(*green(), run(id=0, conclusion="cancelled")), pr=PR)[0])

    def test_latest_pending_and_failure_policy(self):
        data = pages(*green(), run(id=10, status="in_progress", conclusion=None),
                     run(1, id=11, conclusion="failure"))
        self.assertEqual(1, ci.evaluate(data, pr=PR)[0])
        self.assertEqual(2, ci.evaluate(data, fail_fast=False, pr=PR)[0])

    def test_skipped_core_is_not_green(self):
        self.assertEqual(1, ci.evaluate(pages(*green(), run(id=10, conclusion="skipped")), pr=PR)[0])

    def test_path_scoped_required_is_not_optional(self):
        name = "Continuous performance comparison"
        self.assertEqual(2, ci.evaluate(pages(*green()), [name], pr=PR)[0])
        perf = run(id=21, name=name, path=".github/workflows/performance.yml")
        self.assertEqual(0, ci.evaluate(pages(*green(), perf), [name], pr=PR)[0])

    def test_ready_for_review_waits_for_new_ci_on_same_head(self):
        old = "2026-12-17T10:00:00Z"
        ready = "2026-12-17T10:30:00Z"
        newer = "2026-12-17T10:30:01Z"
        self.assertEqual(2, ci.evaluate(pages(run(created_at=old), *green()[1:]), pr=PR, ready_since=ready)[0])
        self.assertEqual(0, ci.evaluate(pages(run(created_at=newer), *green()[1:]), pr=PR, ready_since=ready)[0])

    def test_performance_path_contract_and_renames(self):
        workflow = (ROOT / ".github/workflows/performance.yml").read_text()
        block = workflow.split("    paths:\n", 1)[1].split("permissions:", 1)[0]
        patterns = {line.strip().removeprefix("- ").strip("'") for line in block.splitlines()}
        self.assertEqual(patterns, {prefix + "**" for prefix in ci.PERFORMANCE_PREFIXES}
                         | ci.PERFORMANCE_FILES | {"*.gradle.kts"})
        with patch.object(ci, "gh", return_value=[[dict(filename="docs/new.md", previous_filename="shared/old.kt")]]):
            self.assertEqual((ci.PERFORMANCE,), ci.required_for_paths("mkordas/tripventory", 27))
        with patch.object(ci, "gh", return_value=[[dict(filename="docs/new.md")]]):
            self.assertEqual((), ci.required_for_paths("mkordas/tripventory", 27))

    def test_missing_applicable_performance_job_blocks_live_pass(self):
        opts = SimpleNamespace(pr=27, timeout=1, interval=1, require_workflow=[],
                               no_fail_fast=False, once=True, summary_only=True)
        with patch.object(ci, "get_pr", return_value=PR), \
             patch.object(ci, "gh", return_value=[pages(*green())]), \
             patch.object(ci, "required_for_paths", return_value=(ci.PERFORMANCE,)), \
             patch.object(ci, "show") as show:
            self.assertEqual(2, ci.wait("mkordas/tripventory", opts))
            self.assertIn(ci.PERFORMANCE, " ".join(show.call_args.args[1]))

    def test_head_base_or_draft_transition_never_returns_old_green(self):
        opts = SimpleNamespace(pr=27, timeout=1, interval=1, require_workflow=[],
                               no_fail_fast=False, once=True, summary_only=True)
        for changes in (dict(head="d" * 40), dict(base="d" * 40), dict(draft=False), dict(state="closed")):
            with self.subTest(changes=changes):
                changed = ci.Snapshot(**dict(PR.__dict__, **changes))
                with patch.object(ci, "get_pr", side_effect=[PR, changed]), \
                     patch.object(ci, "gh", return_value=[pages(*green())]) as gh, \
                     patch.object(ci, "required_for_paths", return_value=()), \
                     patch.object(ci, "show") as show:
                    self.assertEqual(2, ci.wait("mkordas/tripventory", opts))
                    self.assertEqual(2, show.call_args.args[0])
                    self.assertIn("event=pull_request", gh.call_args.args[0])


if __name__ == "__main__":
    unittest.main()
