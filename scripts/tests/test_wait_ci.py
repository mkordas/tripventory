from dataclasses import replace
import hashlib
import importlib.util
import json
import os
import shutil
from pathlib import Path
import subprocess
import sys
from textwrap import dedent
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
    payload = dict(id=index + 1, run_attempt=1, path=path, name=ci.CORE[path], status=status,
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
            self.assertIs(True, ci.performance_scope("mkordas/tripventory", 27))
        with patch.object(ci, "gh", return_value=[[dict(filename="docs/new.md")]]):
            self.assertIs(False, ci.performance_scope("mkordas/tripventory", 27))

    def test_missing_applicable_performance_job_blocks_live_pass(self):
        opts = SimpleNamespace(pr=27, timeout=1, interval=1, require_workflow=[],
                               no_fail_fast=False, once=True, summary_only=True)
        with patch.object(ci, "get_pr", return_value=PR), \
             patch.object(ci, "gh", return_value=[pages(*green())]), \
             patch.object(ci, "performance_scope", return_value=True), \
             patch.object(ci, "metadata_is_current", return_value=True), \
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
                     patch.object(ci, "performance_scope", return_value=False), \
                     patch.object(ci, "metadata_is_current", return_value=True), \
             patch.object(ci, "show") as show:
                    self.assertEqual(2, ci.wait("mkordas/tripventory", opts))
                    self.assertEqual(2, show.call_args.args[0])
                    self.assertIn("event=pull_request", gh.call_args.args[0])


    def test_title_and_body_proofs_are_current_and_attempt_bound(self):
        opts = SimpleNamespace(pr=27, timeout=1, interval=1, require_workflow=[],
                               no_fail_fast=False, once=True, summary_only=True)
        pr = replace(PR, title="fix: żółć", body="line one\r\nline two\n")

        def api(endpoint, **kwargs):
            if "/actions/runs?" in endpoint:
                return [pages(*green())]
            if "/files?" in endpoint:
                return [[]]
            labels = list(ci.METADATA.values())
            i = 0 if "/2/attempts/1/jobs?" in endpoint else 1
            if i == 1:
                self.assertIn("/3/attempts/1/jobs?", endpoint)
            field, label = labels[i]
            value = getattr(pr, field) if field != stale else "old text"
            name = f"{label} [sha256={hashlib.sha256(value.encode()).hexdigest()}]"
            return [{"jobs": [{"steps": [{"name": name, "conclusion": "success"}]}]}]

        for stale, expected in (("", 0), ("title", 2), ("body", 2)):
            with self.subTest(stale=stale), patch.object(ci, "get_pr", return_value=pr), \
                 patch.object(ci, "gh", side_effect=api), patch.object(ci, "show"):
                self.assertEqual(expected, ci.wait("mkordas/tripventory", opts))
        with patch.object(ci, "get_pr", side_effect=[pr, replace(pr, body="edited while checking")]), \
             patch.object(ci, "gh", side_effect=api), patch.object(ci, "show") as show:
            stale = ""
            self.assertEqual(2, ci.wait("mkordas/tripventory", opts))
            self.assertIn("metadata changed", show.call_args.args[1][0])

    def test_prior_base_runs_stop_with_update_instruction_even_with_a_fresh_ci(self):
        current = replace(PR, base="d" * 40, draft=False)
        new_ci = run(id=21, pull_requests=[dict(number=27, head=dict(sha=HEAD), base=dict(sha=current.base))])
        opts = SimpleNamespace(pr=27, timeout=5400, interval=30, require_workflow=[],
                               no_fail_fast=False, once=False, summary_only=True)
        with patch.object(ci, "get_pr", return_value=current), \
             patch.object(ci, "gh", return_value=[pages(*green(), new_ci)]), \
             patch.object(ci.time, "sleep") as sleep, patch.object(ci, "show") as show:
            self.assertEqual(4, ci.wait("mkordas/tripventory", opts))
            self.assertIn("Update the PR branch", show.call_args.args[1][0])
            sleep.assert_not_called()

    def test_conflict_requires_update_without_reading_workflows(self):
        opts = SimpleNamespace(pr=27, timeout=5400, interval=30, require_workflow=[],
                               no_fail_fast=False, once=False, summary_only=True)
        with patch.object(ci, "get_pr", return_value=replace(PR, mergeable=False, mergeable_state="dirty")), \
             patch.object(ci, "gh") as gh, patch.object(ci, "show") as show:
            self.assertEqual(4, ci.wait("mkordas/tripventory", opts))
            self.assertIn("Merge conflict", show.call_args.args[1][0])
            gh.assert_not_called()

    def test_truncated_diff_requires_verified_benchmark_or_explicitly_reports_unknown(self):
        self.assertIsNone(self.truncated_scope())
        opts = SimpleNamespace(pr=27, timeout=5400, interval=30, require_workflow=[],
                               no_fail_fast=False, once=False, summary_only=True)
        perf = run(id=21, name=ci.PERFORMANCE, path=ci.PERFORMANCE_PATH)
        for runs, expected in ((green(), 5), (green() + [perf], 0),
                               (green() + [dict(perf, conclusion="skipped")], 1)):
            with self.subTest(expected=expected), patch.object(ci, "get_pr", return_value=PR), \
                 patch.object(ci, "gh", return_value=[pages(*runs)]), \
                 patch.object(ci, "performance_scope", return_value=None), \
                 patch.object(ci, "metadata_is_current", return_value=True), patch.object(ci, "show"):
                self.assertEqual(expected, ci.wait("mkordas/tripventory", opts))


    @unittest.skipUnless(shutil.which("jq"), "jq is required for the Actions benchmark shell test")
    def test_ready_benchmark_reuse_only_accepts_a_successful_real_comparison(self):
        workflow = (ROOT / ".github/workflows/performance.yml").read_text()
        action = workflow.split("id: reuse\n", 1)[1]
        script = dedent(action.split("        run: |\n", 1)[1].split("      - uses:", 1)[0])
        link = dict(number=27, head=dict(sha=HEAD), base=dict(sha=BASE))
        def prior(rid, **changes):
            return dict(dict(id=rid, run_attempt=3, conclusion="success", pull_requests=[link]), **changes)

        benchmark = "Compare exact base and proposed merge on one runner"
        for label, runs, steps, expected in (
            ("exact proof", [prior(10)], {10: "success"}, True),
            ("skip-only proof", [prior(10)], {10: "skipped"}, False),
            ("old base", [prior(10, pull_requests=[dict(link, base=dict(sha="d"*40))])], {10: "success"}, False),
            ("wrong PR", [prior(10, pull_requests=[dict(link, number=99)])], {10: "success"}, False),
            ("newer failure", [prior(11, conclusion="failure"), prior(10)], {10: "success"}, False),
            ("skip-only newer", [prior(11), prior(10)], {11: "skipped", 10: "success"}, True),
        ):
            with self.subTest(case=label), tempfile.TemporaryDirectory() as td:
                folder = Path(td)
                tool = folder / "gh"
                results = {str(rid): {"jobs": [{"steps": [{"name": benchmark, "conclusion": outcome}]}]}
                           for rid, outcome in steps.items()}
                tool.write_text(
                    "#!/usr/bin/env python3\n"
                    "import sys, json\n"
                    "arg = sys.argv[-1]\n"
                    f"runs, results = {dict(workflow_runs=runs)!r}, {results!r}\n"
                    'if "/attempts/3/jobs" in arg: print(json.dumps(results[arg.split("/")[-4]]))\n'
                    'elif "/workflows/performance.yml/runs?" in arg: print(json.dumps(runs))\n'
                    'else: sys.exit(1)\n'
                )
                tool.chmod(0o755)
                output = folder / "output"
                output.touch()
                env = dict(os.environ, PATH=f"{td}:{os.environ['PATH']}", GITHUB_OUTPUT=str(output),
                           GITHUB_REPOSITORY="mkordas/tripventory", PR="27", HEAD_SHA=HEAD, BASE_SHA=BASE)
                proc = subprocess.run(["bash", "-e", "-o", "pipefail", "-c", script],
                                      env=env, text=True, capture_output=True)
                self.assertEqual(0, proc.returncode, proc.stderr)
                self.assertEqual(expected, output.read_text() == "passed=true\n", proc.stderr)

    def truncated_scope(self):
        with patch.object(ci, "gh", return_value=[[dict(filename=f"docs/{n}.md") for n in range(3000)]]):
            return ci.performance_scope("mkordas/tripventory", 27)


if __name__ == "__main__":
    unittest.main()
