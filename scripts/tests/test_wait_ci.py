from dataclasses import replace
import hashlib
import importlib.util
import json
import os
import shutil
import signal
from pathlib import Path
import subprocess
import sys
from textwrap import dedent
import tempfile
import time
from types import SimpleNamespace
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("wait_ci", ROOT / "scripts/wait-ci.py")
ci = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = ci
SPEC.loader.exec_module(ci)
HEAD, BASE, MERGE = "a" * 40, "b" * 40, "c" * 40
PR = ci.Snapshot(27, "open", HEAD, BASE, MERGE, True, True, "clean", base_ref="main")
PATHS = list(ci.CORE)


def run(index=0, status="completed", conclusion="success", **changes):
    path = PATHS[index]
    payload = dict(id=index + 1, run_attempt=1, path=path, name=ci.CORE[path], status=status,
                   conclusion=conclusion, event="pull_request", head_sha=HEAD,
                   pull_requests=[dict(number=27, head=dict(sha=HEAD), base=dict(sha=BASE, ref="main"))])
    return dict(payload, **changes)


def pages(*runs):
    return {"workflow_runs": list(runs)}


def green():
    return [run(i) for i in range(len(PATHS))]


def performance_run(**changes):
    return run(**dict(dict(id=21, name=ci.PERFORMANCE, path=ci.PERFORMANCE_PATH), **changes))


def live_green():
    return green() + [performance_run()]


class WaitCiTest(unittest.TestCase):
    def test_bounded_wait_lock_is_cross_process_and_exact_head(self):
        opts = SimpleNamespace(pr=27, once=False, expect_head=HEAD)
        with tempfile.TemporaryDirectory() as root, patch.object(ci, "WAIT_LOCK_ROOT", Path(root)), \
             patch.object(ci, "wait", return_value=0) as wait, patch.object(ci, "show") as show:
            self.assertEqual(0, ci.exclusive_wait("mkordas/tripventory", opts))
            lock, = Path(root).glob("tripventory-ci-waits-*/*")
            child = subprocess.Popen([sys.executable, "-c",
                "import fcntl,sys; f=open(sys.argv[1],'r+'); fcntl.flock(f,fcntl.LOCK_EX); print('ready',flush=True); input()",
                str(lock)], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
            try:
                self.assertEqual("ready", child.stdout.readline().strip())
                self.assertEqual(2, ci.exclusive_wait("MKORDAS/tripventory", opts))
                wait.assert_called_once()
                self.assertIn("already owns", " ".join(show.call_args.args[1]))
                self.assertEqual(0, ci.exclusive_wait("mkordas/tripventory", SimpleNamespace(pr=27, once=False, expect_head=BASE)))
                self.assertEqual(0, ci.exclusive_wait("mkordas/tripventory", SimpleNamespace(pr=27, once=True, expect_head=HEAD)))
            finally:
                child.communicate("\n", timeout=5)
            self.assertEqual(0, ci.exclusive_wait("mkordas/tripventory", opts))

    def test_interrupted_wait_releases_lock_without_traceback(self):
        with tempfile.TemporaryDirectory() as root, patch.object(ci, "WAIT_LOCK_ROOT", Path(root)), \
             patch.dict(os.environ, {"GITHUB_REPOSITORY": "mkordas/tripventory"}), \
             patch.object(sys, "argv", ["wait-ci.py", "27", "--expect-head", HEAD]), \
             patch.object(ci, "wait", side_effect=[KeyboardInterrupt, 0]), patch.object(ci, "show") as show:
            self.assertEqual(130, ci.main())
            self.assertIn("interrupted", " ".join(show.call_args.args[1]))
            self.assertEqual(0, ci.main())

    def test_signals_reap_inflight_gh_and_emit_terminal_status(self):
        for sig in (signal.SIGTERM, signal.SIGINT):
            with self.subTest(signal=sig), tempfile.TemporaryDirectory() as root:
                directory = Path(root)
                pid_file = directory / "pid"
                gh = directory / "gh"
                gh.write_text("#!/usr/bin/env python3\nimport os,time\nfrom pathlib import Path\n"
                              "p=Path(os.environ['FAKE_GH_PID']); q=p.with_suffix('.tmp')\n"
                              "q.write_text(str(os.getpid())); q.replace(p)\ntime.sleep(60)\n")
                gh.chmod(0o700)
                env = dict(os.environ, PATH=f"{root}:{os.environ['PATH']}", FAKE_GH_PID=str(pid_file),
                           GITHUB_REPOSITORY="synthetic/wait-test")
                process = subprocess.Popen([sys.executable, "-I", str(ROOT / "scripts/wait-ci.py"),
                    str(os.getpid()), "--expect-head", HEAD, "--timeout", "60", "--summary-only"],
                    env=env, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
                try:
                    deadline = time.monotonic() + 5
                    while not pid_file.exists() and time.monotonic() < deadline:
                        time.sleep(.02)
                    self.assertTrue(pid_file.exists(), "fake gh did not start")
                    pid = int(pid_file.read_text())
                    process.send_signal(sig)
                    out, err = process.communicate(timeout=5)
                    self.assertEqual(130, process.returncode, out + err)
                    self.assertIn("CI wait interrupted", out)
                    self.assertNotIn("Traceback", err)
                    with self.assertRaises(ProcessLookupError):
                        os.kill(pid, 0)
                    with patch.object(ci, "wait", return_value=0) as wait:
                        opts = SimpleNamespace(pr=os.getpid(), once=False, expect_head=HEAD)
                        self.assertEqual(0, ci.exclusive_wait("synthetic/wait-test", opts))
                        wait.assert_called_once()
                finally:
                    if process.poll() is None:
                        process.kill()
                        process.communicate(timeout=5)

    def test_head_resolution_and_narrow_retry(self):
        with patch.object(ci.subprocess, "check_output", return_value=HEAD + "\n") as git:
            self.assertEqual(HEAD, ci.head_sha("HEAD"))
        git.assert_called_once_with(["git", "rev-parse", "--verify", "HEAD^{commit}"],
                                    cwd=ROOT, text=True, timeout=10)
        opts = SimpleNamespace(pr=27, timeout=30, interval=1, require_workflow=[],
                               no_fail_fast=False, once=False, summary_only=True,
                               expect_head=HEAD, retry_query_budget=True)
        first = [pages(run(conclusion="failure"), *green()[1:])]
        for result in ("success", "failure"):
            last = [pages(run(conclusion=result, run_attempt=2), *green()[1:])]
            with self.subTest(result=result), patch.object(ci, "get_pr", return_value=PR), \
                 patch.object(ci, "live_head", return_value=HEAD), \
                 patch.object(ci, "gh", side_effect=[first, first, first, last]), \
                 patch.object(ci, "attested_merge_sha", return_value=MERGE), \
                 patch.object(ci, "metadata_is_current", return_value=True), \
                 patch.object(ci.runpy, "run_path", return_value={"sole_query_budget_failure": lambda *_: 77}), \
                 patch.object(ci.subprocess, "run") as rerun, patch.object(ci.time, "sleep") as sleep, \
                 patch.object(ci, "show") as show:
                self.assertEqual(0 if result == "success" else 1, ci.wait("mkordas/tripventory", opts))
                rerun.assert_called_once()
                self.assertIn("repos/mkordas/tripventory/actions/jobs/77/rerun", rerun.call_args.args[0])
                self.assertEqual(2, sleep.call_count)
                self.assertIn("Retried query-budget job 77 once", " ".join(show.call_args.args[1]))

    def test_fail_fast_classifies_before_waiting_for_other_workflow(self):
        opts = SimpleNamespace(pr=27, timeout=30, interval=1, require_workflow=[],
                               no_fail_fast=False, once=False, summary_only=True,
                               expect_head=HEAD, retry_query_budget=True)
        failed = run(conclusion="failure")
        pending = [pages(failed, run(1, status="in_progress", conclusion=None))]
        with patch.object(ci, "get_pr", return_value=PR), \
             patch.object(ci, "live_head", return_value=HEAD), \
             patch.object(ci, "gh", return_value=pending), \
             patch.object(ci, "attested_merge_sha", return_value=MERGE), \
             patch.object(ci.runpy, "run_path", return_value={"sole_query_budget_failure": lambda *_: None}) as helper, \
             patch.object(ci.subprocess, "run") as rerun, patch.object(ci.time, "sleep") as sleep, \
             patch.object(ci, "show"):
            self.assertEqual(1, ci.wait("mkordas/tripventory", opts))
            helper.assert_called_once()
            sleep.assert_not_called()
            rerun.assert_not_called()

    def test_classified_retry_waits_for_peer_and_reuses_evidence(self):
        opts = SimpleNamespace(pr=27, timeout=30, interval=1, require_workflow=[],
                               no_fail_fast=False, once=False, summary_only=True,
                               expect_head=HEAD, retry_query_budget=True)
        failed = run(conclusion="failure")
        pending = [pages(failed, run(1, status="in_progress", conclusion=None))]
        terminal = [pages(failed, *green()[1:])]
        successful = [pages(run(run_attempt=2), *green()[1:])]
        with patch.object(ci, "get_pr", return_value=PR), \
             patch.object(ci, "live_head", return_value=HEAD), \
             patch.object(ci, "gh", side_effect=[pending, pending, terminal, terminal, successful]), \
             patch.object(ci, "attested_merge_sha", return_value=MERGE), \
             patch.object(ci, "metadata_is_current", return_value=True), \
             patch.object(ci.runpy, "run_path", return_value={"sole_query_budget_failure": lambda *_: 77}) as helper, \
             patch.object(ci.subprocess, "run") as rerun, patch.object(ci.time, "sleep") as sleep, \
             patch.object(ci, "show"):
            self.assertEqual(0, ci.wait("mkordas/tripventory", opts))
            helper.assert_called_once()
            rerun.assert_called_once()
            self.assertEqual(3, sleep.call_count)

    def test_retry_rejects_branch_move_during_diagnosis(self):
        opts = SimpleNamespace(pr=27, timeout=30, interval=1, require_workflow=[],
                               no_fail_fast=False, once=False, summary_only=True,
                               expect_head=HEAD, retry_query_budget=True)
        first = [pages(run(conclusion="failure"), *green()[1:])]
        with patch.object(ci, "get_pr", return_value=PR), \
             patch.object(ci, "live_head", side_effect=[HEAD, "d" * 40]), \
             patch.object(ci, "gh", return_value=first), \
             patch.object(ci, "attested_merge_sha", return_value=MERGE), \
             patch.object(ci, "metadata_is_current", return_value=True), \
             patch.object(ci.runpy, "run_path", return_value={"sole_query_budget_failure": lambda *_: 77}), \
             patch.object(ci.subprocess, "run") as rerun, patch.object(ci, "show"):
            self.assertEqual(4, ci.wait("mkordas/tripventory", opts))
            rerun.assert_not_called()

    def test_publication_probe_is_read_only_and_exact_head(self):
        for status, expected_status, extra, rc in (
            ("ready", "ready", {"views": [{"id": "test"}]}, 0),
            ("ready", "stale", {"head": "d" * 40, "views": [{"id": "test"}]}, 0),
            ("ready", "unavailable", {"previous": True, "views": [{"id": "test"}]}, 0),
            ("unavailable", "awaiting", {}, 2),
            ("unavailable", "unavailable", {"error": "TimeoutError"}, 2),
            ("none", "none", {}, 0),
            ("incomplete", "incomplete", {}, 2),
        ):
            with self.subTest(status=status, extra=extra):
                data = dict({"pr": 27, "head": HEAD, "status": status}, **extra)
                with patch.object(ci.subprocess, "run", return_value=SimpleNamespace(
                        stdout=json.dumps(data), returncode=rc)) as cli:
                    self.assertEqual(expected_status, ci.screenshot_publication(
                        "mkordas/tripventory", 27, HEAD, ci.time.monotonic() + 10))
                    args = cli.call_args.args[0]
                    self.assertEqual(["27", "--repo", "mkordas/tripventory", "--json"], args[-4:])
                    self.assertTrue(args[2].endswith("screenshot-access.py"))

    def test_wait_accepts_all_required_views(self):
        views = [f"view-{i}" for i in range(20)]
        argv = ["wait-ci.py", "27", "--expect-head", HEAD, "--wait-screenshots"]
        for view in views:
            argv.extend(["--require-view", view])
        with patch.dict(os.environ, {"GITHUB_REPOSITORY": "mkordas/tripventory"}), \
             patch.object(sys, "argv", argv), patch.object(ci, "exclusive_wait", return_value=0) as wait:
            self.assertEqual(ci.main(), 0)
            self.assertEqual(wait.call_args.args[1].require_view, views)

    def test_named_view_missing_from_ready_manifest(self):
        data = {"pr": 27, "head": HEAD, "status": "ready", "views": [{"id": "a"}]}
        with patch.object(ci.subprocess, "run", return_value=SimpleNamespace(
                returncode=0, stdout=json.dumps(data))):
            self.assertEqual("missing:b", ci.screenshot_publication(
                "mkordas/tripventory", 27, HEAD, ci.time.monotonic() + 30, ["a", "b"]))

    def test_v0_red_then_repaired_head_waits_for_pending_workflows_without_images(self):
        opts = SimpleNamespace(pr=27, timeout=30, interval=1, require_workflow=[],
                               no_fail_fast=False, once=False, summary_only=True,
                               expect_head=HEAD, wait_screenshots=False)
        fixed = replace(PR, head="d" * 40, merge="e" * 40)
        def workflows(snapshot, **changes):
            runs = [run(0, **changes), *green()[1:]]
            for item in runs:
                item["head_sha"] = item["pull_requests"][0]["head"]["sha"] = snapshot.head
            return [pages(*runs)]

        with patch.object(ci, "get_pr", return_value=PR) as current, \
             patch.object(ci, "live_head", return_value=HEAD) as live, \
             patch.object(ci, "gh", side_effect=[workflows(PR, conclusion="failure"),
                 workflows(fixed, status="in_progress", conclusion=None), workflows(fixed)]) as api, \
             patch.object(ci, "attested_merge_sha", return_value=MERGE) as merge, \
             patch.object(ci, "metadata_is_current", return_value=True), \
             patch.object(ci, "screenshot_publication") as images, \
             patch.object(ci.time, "sleep") as sleep, patch.object(ci, "show") as show:
            self.assertEqual(1, ci.wait("mkordas/tripventory", opts))
            sleep.assert_not_called()
            current.return_value, live.return_value = fixed, fixed.head
            opts.expect_head, merge.return_value = fixed.head, fixed.merge
            self.assertEqual(0, ci.wait("mkordas/tripventory", opts))
            self.assertEqual([1, 0], [call.args[0] for call in show.call_args_list])
            self.assertEqual(3, api.call_count)
            for call, sha in zip(api.call_args_list, [HEAD, fixed.head, fixed.head]):
                self.assertIn("head_sha=" + sha, call.args[0])
            sleep.assert_called_once()
            images.assert_not_called()

    def test_named_view_recovery_requests_once_and_waits_silently(self):
        opts = SimpleNamespace(pr=27, timeout=30, interval=1, require_workflow=[],
                               no_fail_fast=False, once=False, summary_only=True,
                               expect_head=HEAD, wait_screenshots=True,
                               require_view=["a", "b"], recover_screenshots=True)
        with patch.object(ci, "get_pr", return_value=PR), \
             patch.object(ci, "live_head", return_value=HEAD), \
             patch.object(ci, "gh", return_value=[pages(*green())]), \
             patch.object(ci, "attested_merge_sha", return_value=MERGE), \
             patch.object(ci, "metadata_is_current", return_value=True), \
             patch.object(ci, "screenshot_publication", side_effect=["missing:b", "missing:b", "ready"]), \
             patch.object(ci.subprocess, "run") as request, \
             patch.object(ci.time, "sleep") as sleep, patch.object(ci, "show") as show:
            self.assertEqual(0, ci.wait("mkordas/tripventory", opts))
            request.assert_called_once()
            self.assertIn("body=/screenshots --head " + HEAD + " a,b", request.call_args.args[0])
            self.assertEqual(2, sleep.call_count)
            show.assert_called_once()

    def test_combined_wait_is_quiet_and_does_not_stop_on_red_before_publication(self):
        for conclusion, expected_code in (("success", 0), ("failure", 1)):
            with self.subTest(conclusion=conclusion):
                opts = SimpleNamespace(pr=27, timeout=30, interval=1, require_workflow=[],
                                       no_fail_fast=False, once=False, summary_only=True,
                                       expect_head=HEAD, wait_screenshots=True)
                runs = pages(run(conclusion=conclusion), *green()[1:])
                with patch.object(ci, "get_pr", return_value=PR), \
                     patch.object(ci, "live_head", return_value=HEAD), \
                     patch.object(ci, "gh", return_value=[runs]), \
                     patch.object(ci, "attested_merge_sha", return_value=MERGE), \
                     patch.object(ci, "metadata_is_current", return_value=True), \
                     patch.object(ci, "screenshot_publication", side_effect=["stale", "pending", "ready"]) as poll, \
                     patch.object(ci.time, "sleep") as sleep, patch.object(ci, "show") as show:
                    self.assertEqual(expected_code, ci.wait("mkordas/tripventory", opts))
                    self.assertEqual(3, poll.call_count)
                    self.assertEqual(2, sleep.call_count)
                    show.assert_called_once()
                    self.assertIn("SCREENSHOTS ready", " ".join(show.call_args.args[1]))

    def test_combined_wait_never_passes_missing_or_failed_visual_evidence(self):
        for publication in ("none", "failed", "incomplete", "unavailable"):
            with self.subTest(publication=publication):
                opts = SimpleNamespace(pr=27, timeout=30, interval=1, require_workflow=[],
                                       no_fail_fast=False, once=False, summary_only=True,
                                       expect_head=HEAD, wait_screenshots=True)
                with patch.object(ci, "get_pr", return_value=PR), \
                     patch.object(ci, "live_head", return_value=HEAD), \
                     patch.object(ci, "gh", return_value=[pages(*green())]), \
                     patch.object(ci, "attested_merge_sha", return_value=MERGE), \
                     patch.object(ci, "metadata_is_current", return_value=True), \
                     patch.object(ci, "screenshot_publication", return_value=publication), \
                     patch.object(ci, "show") as show:
                    self.assertEqual(3, ci.wait("mkordas/tripventory", opts))
                    self.assertIn("SCREENSHOTS " + publication, " ".join(show.call_args.args[1]))

    def test_combined_wait_reports_timeout_and_rejects_moved_head(self):
        opts = SimpleNamespace(pr=27, timeout=1, interval=1, require_workflow=[],
                               no_fail_fast=False, once=False, summary_only=True,
                               expect_head=HEAD, wait_screenshots=True)
        for live, expected in ((HEAD, 124), ("d" * 40, 4)):
            with self.subTest(live=live), patch.object(ci, "get_pr", return_value=PR), \
                 patch.object(ci, "live_head", return_value=live), \
                 patch.object(ci, "gh", return_value=[pages(*green())]), \
                 patch.object(ci, "attested_merge_sha", return_value=MERGE), \
                 patch.object(ci, "metadata_is_current", return_value=True), \
                 patch.object(ci, "screenshot_publication", return_value="pending"), \
                 patch.object(ci.time, "monotonic", return_value=0) as clock, \
                 patch.object(ci, "show") as show:
                clock.side_effect = [0, 2, 2, 2, 2]
                self.assertEqual(expected, ci.wait("mkordas/tripventory", opts))
                show.assert_called_once()

    def test_gh_retries_only_read_timeouts_once(self):
        timed_out = subprocess.TimeoutExpired(["gh", "api"], 30)
        with patch.object(ci.time, "sleep") as pause, \
             patch.object(ci.subprocess, "check_output", side_effect=[timed_out, '{"number":27}']) as gh:
            self.assertEqual({"number": 27}, ci.gh("repos/mkordas/tripventory/pulls/27"))
            self.assertEqual(2, gh.call_count)
            self.assertEqual(gh.call_args_list[0], gh.call_args_list[1])
            pause.assert_called_once_with(2)
        with patch.object(ci.time, "sleep"), \
             patch.object(ci.subprocess, "check_output", side_effect=timed_out) as gh:
            with self.assertRaises(subprocess.TimeoutExpired):
                ci.gh("example")
            self.assertEqual(2, gh.call_count)
        for error in (subprocess.CalledProcessError(1, ["gh", "api"]), OSError("denied")):
            with patch.object(ci.time, "sleep") as pause, \
                 patch.object(ci.subprocess, "check_output", side_effect=error) as gh:
                with self.assertRaises(type(error)):
                    ci.gh("example")
                gh.assert_called_once()
                pause.assert_not_called()

    def test_paginated_gh_does_not_require_slurp_or_line_delimiters(self):
        replies = [pages(run(0)), pages(*green()[1:])]
        output = "  " + json.dumps(replies[0], indent=2) + json.dumps(replies[1]) + "\n"
        with patch.object(ci.subprocess, "check_output", return_value=output) as gh:
            self.assertEqual(replies, ci.gh("example", paginate=True))
        gh.assert_called_once_with(["gh", "api", "--paginate", "example"], cwd=ROOT, text=True, timeout=30,
                                   stderr=subprocess.PIPE)

    def test_paginated_gh_rejects_empty_or_truncated_evidence(self):
        for output in ("   ", json.dumps(pages(*green())) + "{"):
            with self.subTest(output=output), patch.object(ci.subprocess, "check_output", return_value=output):
                with self.assertRaises(ValueError):
                    ci.gh("example", paginate=True)

    def test_unavailable_evidence_always_emits_machine_status(self):
        launcher = ["bash", "scripts/wait-ci.sh"]
        with tempfile.TemporaryDirectory() as td:
            fixture = Path(td) / "runs.json"
            fixture.write_text("{", encoding="utf-8")
            fake_gh = Path(td) / "gh"
            fake_gh.write_text("#!/bin/sh\nprintf 'offline fixture\\n' >&2\nexit 42\n", encoding="utf-8")
            fake_gh.chmod(0o755)
            env = dict(os.environ, GITHUB_REPOSITORY="example/repo", PATH=td + os.pathsep + os.environ["PATH"])
            for arguments in (["--evaluate-json", str(fixture)], ["27", "--once", "--summary-only"]):
                with self.subTest(arguments=arguments):
                    result = subprocess.run(launcher + arguments, cwd=ROOT, env=env,
                                            capture_output=True, text=True, timeout=5)
                    self.assertEqual(3, result.returncode, result.stderr)
                    self.assertEqual("STATUS EVIDENCE_UNAVAILABLE", result.stdout.strip())
                    self.assertIn("CI status unavailable:", result.stderr)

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

    def test_wrong_event_pr_head_target_branch_and_workflow_path(self):
        for changes in (
            dict(event="push"),
            dict(pull_requests=[]),
            dict(pull_requests=[dict(number=28, head=dict(sha=HEAD), base=dict(sha=BASE))]),
            dict(pull_requests=[dict(number=27, head=dict(sha=HEAD), base=dict(sha=BASE, ref="release"))]),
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

    def test_performance_workflow_owns_scope_for_every_pr(self):
        workflow = (ROOT / ".github/workflows/performance.yml").read_text()
        trigger = workflow.split("  pull_request:\n", 1)[1].split("permissions:", 1)[0]
        self.assertNotIn("paths:", trigger)
        self.assertNotIn("paths-ignore:", trigger)
        self.assertIn("ready_for_review", trigger)
        self.assertIn("--scope-only", workflow)
        self.assertIn("--affected", workflow)

    def test_missing_performance_job_blocks_every_live_pass(self):
        opts = SimpleNamespace(pr=27, timeout=1, interval=1, require_workflow=[],
                               no_fail_fast=False, once=True, summary_only=True)
        with patch.object(ci, "get_pr", return_value=replace(PR, draft=False)), \
             patch.object(ci, "ready_event", return_value=("", 0)), \
             patch.object(ci, "gh", return_value=[pages(*green())]), \
             patch.object(ci, "attested_merge_sha", return_value=MERGE), \
             patch.object(ci, "metadata_is_current", return_value=True), \
             patch.object(ci, "show") as show:
            self.assertEqual(2, ci.wait("mkordas/tripventory", opts))
            self.assertIn(ci.PERFORMANCE, " ".join(show.call_args.args[1]))

    def test_head_target_or_draft_transition_never_returns_old_green(self):
        opts = SimpleNamespace(pr=27, timeout=1, interval=1, require_workflow=[],
                               no_fail_fast=False, once=True, summary_only=True)
        for changes in (dict(head="d" * 40), dict(base_ref="release"), dict(mergeable=False),
                        dict(draft=False), dict(state="closed")):
            with self.subTest(changes=changes):
                changed = ci.Snapshot(**dict(PR.__dict__, **changes))
                with patch.object(ci, "get_pr", side_effect=[PR, changed]), \
                     patch.object(ci, "gh", return_value=[pages(*live_green())]) as gh, \
                     patch.object(ci, "attested_merge_sha", return_value=MERGE), \
                     patch.object(ci, "metadata_is_current", return_value=True), \
             patch.object(ci, "show") as show:
                    self.assertEqual(2, ci.wait("mkordas/tripventory", opts))
                    self.assertEqual(2, show.call_args.args[0])
                    self.assertIn("event=pull_request", gh.call_args.args[0])


    def test_expected_head_rejects_another_push_before_or_during_the_snapshot(self):
        opts = SimpleNamespace(pr=27, timeout=1, interval=1, require_workflow=[],
                               no_fail_fast=False, once=True, summary_only=True, expect_head=HEAD)
        other = replace(PR, head="d" * 40)
        for snapshots in ([other], [PR, other], [PR, PR]):
            with self.subTest(snapshots=snapshots), patch.object(ci, "get_pr", side_effect=snapshots), \
                 patch.object(ci, "gh", return_value=[pages(*live_green())]) as gh, \
                 patch.object(ci, "live_head", return_value=other.head), \
                 patch.object(ci, "attested_merge_sha", return_value=MERGE), \
                 patch.object(ci, "metadata_is_current", return_value=True), patch.object(ci, "show") as show:
                self.assertEqual(4, ci.wait("mkordas/tripventory", opts))
                self.assertEqual(4, show.call_args.args[0])
                self.assertIn("no workflow evidence accepted", show.call_args.args[1][0])
                self.assertEqual(len(snapshots) - 1, gh.call_count)

    def test_expected_head_pending_when_the_pr_snapshot_lags_the_live_branch(self):
        opts = SimpleNamespace(pr=27, timeout=30, interval=1, require_workflow=[],
                               no_fail_fast=False, once=True, summary_only=True, expect_head=HEAD)
        lagging = replace(PR, head="d" * 40)
        with patch.object(ci, "get_pr", return_value=lagging), \
             patch.object(ci, "live_head", return_value=HEAD), patch.object(ci, "gh") as gh, \
             patch.object(ci.time, "sleep") as sleep, patch.object(ci, "show") as show:
            self.assertEqual(2, ci.wait("mkordas/tripventory", opts))
            self.assertIn("awaiting GitHub's synchronize event", show.call_args.args[1][0])
            gh.assert_not_called()
            sleep.assert_not_called()
        opts.once = False
        with patch.object(ci, "get_pr", side_effect=[lagging, PR, PR]), \
             patch.object(ci, "live_head", return_value=HEAD), patch.object(ci, "gh", return_value=[pages(*live_green())]), \
             patch.object(ci, "metadata_is_current", return_value=True), \
             patch.object(ci, "attested_merge_sha", return_value=MERGE), \
             patch.object(ci.time, "sleep") as sleep, patch.object(ci, "show"):
            self.assertEqual(0, ci.wait("mkordas/tripventory", opts))
            sleep.assert_called_once()

    def test_live_ref_is_for_the_actual_head_repository_and_branch(self):
        pr = replace(PR, head_repo="contributor/fork", head_ref="topic/review#one")
        raw = dict(ref="refs/heads/topic/review#one", object=dict(sha=HEAD, type="commit"))
        with patch.object(ci, "gh", return_value=raw) as gh:
            self.assertEqual(HEAD, ci.live_head(pr))
            gh.assert_called_once_with("repos/contributor/fork/git/ref/heads/topic%2Freview%23one")

    def test_tested_merge_proof_accepts_prior_merge_but_requires_unambiguous_marker(self):
        for path, issue, expected in ((ci.CI_PATH, "stale", 0),
                                       (ci.PERFORMANCE_PATH, "stale", 0),
                                       (ci.CI_PATH, "ambiguous", 3),
                                       (ci.CI_PATH, "missing", 3),
                                       (ci.PERFORMANCE_PATH, "missing", 3),
                                       (ci.CI_PATH, "current", 0)):
            with self.subTest(path=path, issue=issue):
                opts = SimpleNamespace(pr=27, timeout=1, interval=1, require_workflow=[],
                                       no_fail_fast=False, once=True, summary_only=True)
                runs = pages(*green(), run(id=21, name=ci.PERFORMANCE, path=ci.PERFORMANCE_PATH))
                def step_names(repo, workflow, cache):
                    if workflow["path"] == path and issue == "missing":
                        return set()
                    sha = "d" * 40 if workflow["path"] == path and issue == "stale" else MERGE
                    markers = {f"{ci.MERGE_LABEL} [sha={sha}]"}
                    if workflow["path"] == path and issue == "ambiguous":
                        markers.add(f"{ci.MERGE_LABEL} [sha={HEAD}]")
                    return markers
                with patch.object(ci, "get_pr", return_value=PR), \
                     patch.object(ci, "gh", return_value=[runs]), \
                     patch.object(ci, "metadata_is_current", return_value=True), \
                     patch.object(ci, "executed_steps", side_effect=step_names), patch.object(ci, "show") as show:
                    self.assertEqual(expected, ci.wait("mkordas/tripventory", opts))
                    self.assertEqual([], show.call_args.args[2])

    def test_title_and_body_proofs_are_current_and_attempt_bound(self):
        opts = SimpleNamespace(pr=27, timeout=1, interval=1, require_workflow=[],
                               no_fail_fast=False, once=True, summary_only=True)
        pr = replace(PR, title="fix: żółć", body="line one\r\nline two\n")

        def api(endpoint, **kwargs):
            if "/actions/runs?" in endpoint:
                return [pages(*live_green())]
            if "/1/attempts/1/jobs?" in endpoint or "/21/attempts/1/jobs?" in endpoint:
                return [{"jobs": [{"steps": [{"name": f"{ci.MERGE_LABEL} [sha={MERGE}]",
                                              "conclusion": "success"}]}]}]
            self.assertIn("/2/attempts/1/jobs?", endpoint)
            steps = []
            for field, label in ci.METADATA[".github/workflows/pr-checks.yml"]:
                value = getattr(pr, field) if field != stale else "old text"
                name = f"{label} [sha256={hashlib.sha256(value.encode()).hexdigest()}]"
                steps.append({"name": name, "conclusion": "success"})
            return [{"jobs": [{"steps": steps}]}]

        for stale, expected in (("", 0), ("title", 2), ("body", 2)):
            with self.subTest(stale=stale), patch.object(ci, "get_pr", return_value=pr), \
                 patch.object(ci, "gh", side_effect=api), patch.object(ci, "show"):
                self.assertEqual(expected, ci.wait("mkordas/tripventory", opts))
        with patch.object(ci, "get_pr", side_effect=[pr, replace(pr, body="edited while checking")]), \
             patch.object(ci, "gh", side_effect=api), patch.object(ci, "show") as show:
            stale = ""
            self.assertEqual(2, ci.wait("mkordas/tripventory", opts))
            self.assertIn("metadata changed", show.call_args.args[1][0])

    def test_prior_base_runs_pass_for_unchanged_head_even_if_main_moves_during_check(self):
        current = replace(PR, base="d" * 40, merge="e" * 40)
        opts = SimpleNamespace(pr=27, timeout=1, interval=1, require_workflow=[],
                               no_fail_fast=False, once=True, summary_only=True)
        for snapshots in ([current, current], [PR, current]):
            with self.subTest(snapshots=snapshots), patch.object(ci, "get_pr", side_effect=snapshots), \
                 patch.object(ci, "gh", return_value=[pages(*live_green())]), \
                 patch.object(ci, "metadata_is_current", return_value=True), \
                 patch.object(ci, "executed_steps", return_value={f"{ci.MERGE_LABEL} [sha={MERGE}]"}), \
                 patch.object(ci, "show") as show:
                self.assertEqual(0, ci.wait("mkordas/tripventory", opts))
                self.assertEqual(0, show.call_args.args[0])
                self.assertIn(f"tested merge={MERGE}", "\n".join(show.call_args.args[1]))

    def test_newer_failure_on_another_base_still_blocks_same_head(self):
        newer = run(id=100, conclusion="failure",
                    pull_requests=[dict(number=27, head=dict(sha=HEAD),
                                        base=dict(sha="d" * 40, ref="main"))])
        self.assertEqual(1, ci.evaluate(pages(*green(), newer), pr=PR)[0])

    def test_conflict_requires_update_without_reading_workflows(self):
        opts = SimpleNamespace(pr=27, timeout=5400, interval=30, require_workflow=[],
                               no_fail_fast=False, once=False, summary_only=True)
        with patch.object(ci, "get_pr", return_value=replace(PR, mergeable=False, mergeable_state="dirty")), \
             patch.object(ci, "gh") as gh, patch.object(ci, "show") as show:
            self.assertEqual(4, ci.wait("mkordas/tripventory", opts))
            self.assertIn("Merge conflict", show.call_args.args[1][0])
            gh.assert_not_called()

    def test_false_without_confirmed_dirty_state_waits_without_accepting_workflows(self):
        opts = SimpleNamespace(pr=27, timeout=5400, interval=30, require_workflow=[],
                               no_fail_fast=False, once=True, summary_only=True)
        for state in ("unknown", "blocked", "unstable"):
            with self.subTest(state=state), \
                 patch.object(ci, "get_pr", return_value=replace(PR, mergeable=False, mergeable_state=state)), \
                 patch.object(ci, "gh") as gh, patch.object(ci, "show") as show:
                self.assertEqual(2, ci.wait("mkordas/tripventory", opts))
                self.assertIn("not confirmed", show.call_args.args[1][0])
                gh.assert_not_called()

    def test_live_performance_gate_needs_no_changed_file_listing(self):
        opts = SimpleNamespace(pr=27, timeout=1, interval=1, require_workflow=[],
                               no_fail_fast=False, once=True, summary_only=True)
        for runs, expected in ((green(), 2), (live_green(), 0),
                               (green() + [performance_run(conclusion="skipped")], 2),
                               (green() + [performance_run(conclusion="failure")], 1)):
            with self.subTest(expected=expected), patch.object(ci, "get_pr", return_value=replace(PR, draft=False)), \
             patch.object(ci, "ready_event", return_value=("", 0)), \
                 patch.object(ci, "gh", return_value=[pages(*runs)]) as gh, \
                 patch.object(ci, "attested_merge_sha", return_value=MERGE), \
                 patch.object(ci, "metadata_is_current", return_value=True), patch.object(ci, "show"):
                self.assertEqual(expected, ci.wait("mkordas/tripventory", opts))
                gh.assert_called_once_with(
                    f"repos/mkordas/tripventory/actions/runs?event=pull_request&head_sha={HEAD}&per_page=100",
                    paginate=True)

    @unittest.skipUnless(shutil.which("jq"), "jq is required for the Actions benchmark shell test")
    def test_ready_benchmark_reuse_only_accepts_a_successful_real_comparison(self):
        workflow = (ROOT / ".github/workflows/performance.yml").read_text()
        action = workflow.split("id: reuse\n", 1)[1]
        script = dedent(action.split("        run: |\n", 1)[1].split("      - uses:", 1)[0])
        link = dict(number=27, head=dict(sha=HEAD), base=dict(sha=BASE))
        def prior(rid, **changes):
            return dict(dict(id=rid, run_attempt=3, conclusion="success", pull_requests=[link]), **changes)

        benchmark = f"Complete paired performance comparison [merge={MERGE}]"
        for label, runs, steps, expected in (
            ("exact proof", [prior(10)], {10: "success"}, True),
            ("skip-only proof", [prior(10)], {10: "skipped"}, False),
            ("legacy false green", [prior(10)], {10: ("Compare exact base and proposed merge on one runner", "success")}, False),
            ("another synthetic merge", [prior(10)], {10: (benchmark.replace(MERGE, HEAD), "success")}, False),
            ("stale REST base with exact synthetic merge", [prior(10, pull_requests=[dict(link, base=dict(sha="d"*40))])], {10: "success"}, True),
            ("wrong PR", [prior(10, pull_requests=[dict(link, number=99)])], {10: "success"}, False),
            ("newer failure", [prior(11, conclusion="failure"), prior(10)], {10: "success"}, False),
            ("skip-only newer", [prior(11), prior(10)], {11: "skipped", 10: "success"}, True),
        ):
            with self.subTest(case=label), tempfile.TemporaryDirectory() as td:
                folder = Path(td)
                tool = folder / "gh"
                results = {str(rid): {"jobs": [{"steps": [{"name": outcome[0], "conclusion": outcome[1]} if isinstance(outcome, tuple)
                                                             else {"name": benchmark, "conclusion": outcome}]}]}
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
                           GITHUB_REPOSITORY="mkordas/tripventory", PR="27", HEAD_SHA=HEAD, BASE_SHA=BASE,
                           GITHUB_SHA=MERGE)
                proc = subprocess.run(["bash", "-e", "-o", "pipefail", "-c", script],
                                      env=env, text=True, capture_output=True)
                self.assertEqual(0, proc.returncode, proc.stderr)
                self.assertEqual(expected, output.read_text() == "passed=true\n", proc.stderr)


    def test_workflow_benchmarks_first_parent_even_with_stale_event_base(self):
        workflow = (ROOT / ".github/workflows/performance.yml").read_text()
        action = workflow.split("id: tested-base\n", 1)[1]
        script = dedent(action.split("        run: |\n", 1)[1].split("      - ", 1)[0])
        self.assertIn("BASE_SHA: ${{ steps.tested-base.outputs.sha }}", workflow)
        with tempfile.TemporaryDirectory() as td:
            checkout = Path(td)
            scripts = checkout / "scripts"
            scripts.mkdir()
            shutil.copyfile(ROOT / "scripts" / "pr-screenshots.py", scripts / "pr-screenshots.py")
            shutil.copytree(ROOT / "scripts" / "screenshot-views", scripts / "screenshot-views")

            def git(*args, **kwargs):
                return subprocess.check_output(["git", "-C", str(checkout), *args],
                                               text=True, stderr=subprocess.PIPE, **kwargs).strip()
            git("init")
            git("config", "user.name", "Benchmark test")
            git("config", "user.email", "bench@example.invalid")
            git("commit", "--allow-empty", "-m", "stale event base")
            old = git("rev-parse", "HEAD")
            tree = git("rev-parse", "HEAD^{tree}")
            head = git("commit-tree", tree, "-p", old, "-m", "PR branch head")
            base = git("commit-tree", tree, "-p", old, "-m", "updated base")
            merge = git("commit-tree", tree, "-p", base, "-p", head, "-m", "synthetic merge")
            git("checkout", "--detach", merge)
            output = checkout / "output"
            env = dict(os.environ, HEAD_SHA=head, BASE_SHA=old, GITHUB_SHA=merge, GITHUB_OUTPUT=str(output))
            result = subprocess.run(["bash", "-e", "-o", "pipefail", "-c", script], cwd=checkout,
                                    env=env, text=True, capture_output=True)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(f"sha={base}\n", output.read_text())
            output.unlink()
            result = subprocess.run(["bash", "-e", "-o", "pipefail", "-c", script], cwd=checkout,
                                    env=dict(env, HEAD_SHA=old), text=True, capture_output=True)
            self.assertNotEqual(0, result.returncode)
            self.assertFalse(output.exists())

    def test_wait_reloads_latest_ready_event_after_polling(self):
        opts = SimpleNamespace(pr=27, timeout=5400, interval=1, require_workflow=[],
                               no_fail_fast=False, once=False, summary_only=True)
        pr = replace(PR, draft=False)
        old_ci = run(created_at="2026-12-17T14:10:01Z")
        perf = run(id=21, name=ci.PERFORMANCE, path=ci.PERFORMANCE_PATH)
        runs = [pages(old_ci, *green()[1:]), pages(old_ci, *green()[1:], perf)]
        times = iter((0, 1, 2, 5401))
        with patch.object(ci, "get_pr", return_value=pr), \
             patch.object(ci, "gh", side_effect=[[page] for page in runs]), \
             patch.object(ci, "ready_event", side_effect=[
                 ("2026-12-17T14:10:00Z", 5), ("2026-12-17T14:15:00Z", 8)]), \
             patch.object(ci, "attested_merge_sha", return_value=MERGE), \
             patch.object(ci, "metadata_is_current", return_value=True), \
             patch.object(ci.time, "monotonic", side_effect=lambda: next(times)), \
             patch.object(ci.time, "sleep"), patch.object(ci, "show") as show:
            self.assertEqual(124, ci.wait("mkordas/tripventory", opts))
            self.assertIn("Tripventory CI", " ".join(show.call_args.args[1]))

    def test_ready_event_changes_between_proof_and_verdict_even_in_same_second(self):
        opts = SimpleNamespace(pr=27, timeout=1, interval=1, require_workflow=[],
                               no_fail_fast=False, once=True, summary_only=True)
        stamp = "2026-12-17T14:10:00Z"
        runs = pages(run(created_at=stamp), *live_green()[1:])
        for steps, final_event, expected in ((set(), (stamp, 5), 2),
                                              ({ci.READY_STEP}, (stamp, 6), 2),
                                              ({ci.READY_STEP}, (stamp, 5), 0)):
            with self.subTest(steps=steps, final_event=final_event), \
                 patch.object(ci, "get_pr", return_value=replace(PR, draft=False)), \
                 patch.object(ci, "gh", return_value=[runs]), \
                 patch.object(ci, "ready_event", side_effect=[(stamp, 5), final_event]), \
                 patch.object(ci, "attested_merge_sha", return_value=MERGE), \
                 patch.object(ci, "metadata_is_current", return_value=True), \
                 patch.object(ci, "executed_steps", return_value=steps), patch.object(ci, "show") as show:
                self.assertEqual(expected, ci.wait("mkordas/tripventory", opts))
                if final_event != (stamp, 5):
                    self.assertIn("review state changed", show.call_args.args[1][0])

    def test_completed_check_without_proof_is_not_waiting_for_new_metadata(self):
        opts = SimpleNamespace(pr=27, timeout=5400, interval=30, require_workflow=[],
                               no_fail_fast=False, once=False, summary_only=True)
        with patch.object(ci, "get_pr", return_value=PR), \
             patch.object(ci, "gh", return_value=[pages(*live_green(), run(1, id=22, conclusion="failure"))]), \
             patch.object(ci, "attested_merge_sha", return_value=MERGE), \
             patch.object(ci, "metadata_is_current", side_effect=lambda repo, run, *args:
                          None if run["id"] == 22 else True), \
             patch.object(ci.time, "sleep") as sleep, patch.object(ci, "show") as show:
            self.assertEqual(3, ci.wait("mkordas/tripventory", opts))
            self.assertIn("ended (failure) without recording PR metadata", " ".join(show.call_args.args[1]))
            self.assertEqual([], show.call_args.args[2])
            sleep.assert_not_called()

    def test_early_metadata_attestation_survives_a_checkout_failure(self):
        path = ROOT / ".github/workflows/pr-checks.yml"
        workflow = path.read_text()
        self.assertLess(workflow.index("Check PR body [sha256="), workflow.index("uses: actions/checkout"))
        body_run = run(1, id=22, conclusion="failure")
        label = "Check PR body"
        steps = {f"{label} [sha256={hashlib.sha256(PR.body.encode()).hexdigest()}]"}
        with patch.object(ci, "executed_steps", return_value=steps):
            proof = ci.metadata_is_current("mkordas/tripventory", body_run, "body", label, PR, {})
        self.assertIs(True, proof)
        code, _, failed = ci.evaluate(pages(*green(), body_run), pr=PR,
                                      metadata=lambda r, *args: proof if r["id"] == 22 else True)
        self.assertEqual((1, [22]), (code, failed))

    def test_draft_needs_no_benchmark_and_ready_does_not_accept_the_skipped_one(self):
        skipped = performance_run(conclusion="skipped")
        opts = SimpleNamespace(pr=27, timeout=1, interval=30, require_workflow=[],
                               no_fail_fast=False, once=True, summary_only=True)
        for draft, expected in ((True, 0), (False, 2)):
            with self.subTest(draft=draft), \
                 patch.object(ci, "get_pr", return_value=replace(PR, draft=draft)), \
                 patch.object(ci, "gh", return_value=[pages(*green(), skipped)]), \
                 patch.object(ci, "ready_event", return_value=("", 0)), \
                 patch.object(ci, "attested_merge_sha", return_value=MERGE), \
                 patch.object(ci, "metadata_is_current", return_value=True), \
                 patch.object(ci.time, "sleep"), patch.object(ci, "show"):
                self.assertEqual(expected, ci.wait("mkordas/tripventory", opts))

    def test_draft_success_run_with_proven_skipped_benchmark_requires_no_merge_marker(self):
        benchmark = performance_run()
        job = dict(name="Paired JVM / PostGIS benchmarks", run_id=benchmark["id"],
                   run_attempt=benchmark["run_attempt"], status="completed",
                   conclusion="skipped", steps=[])
        cases = [
            ("draft proven", PR, False, [job], 0),
            ("ready proven", replace(PR, draft=False), True, [job], 3),
            ("draft explicitly required", PR, True, [job], 3),
            ("no jobs", PR, False, [], 3),
            ("wrong attempt", PR, False, [dict(job, run_attempt=99)], 3),
            ("wrong job", PR, False, [dict(job, name="Unrelated")], 3),
            ("success without proof", PR, False, [dict(job, conclusion="success")], 3),
            ("executed step", PR, False, [dict(job, steps=[dict(name="Checkout", conclusion="success")])], 3),
            ("multiple jobs", PR, False, [job, job], 3),
            ("malformed steps", PR, False, [dict(job, steps={})], 3),
            ("optional explicit name", PR, True, [job], 3),
        ]
        for label, pr, required, jobs, expected in cases:
            with self.subTest(label=label), patch.object(ci, "gh", return_value=[{"jobs": jobs}]) as gh:
                cache = {}
                code, lines, _ = ci.evaluate(pages(*green(), benchmark), pr=pr,
                    require_performance=required,
                    merge_proof=lambda r: None if r["id"] == benchmark["id"] else MERGE,
                    skipped_benchmark=lambda r: ci.draft_benchmark_skipped("mkordas/tripventory", r, cache))
                self.assertEqual(expected, code)
                if expected == 0:
                    self.assertIn("draft only", " ".join(lines))
                    gh.assert_called_once_with("repos/mkordas/tripventory/actions/runs/21/attempts/1/jobs?per_page=100", paginate=True)

    def test_explicit_performance_requirement_cannot_pass_without_evidence(self):
        opts = SimpleNamespace(pr=27, timeout=1, interval=30, require_workflow=[ci.PERFORMANCE],
                               no_fail_fast=False, once=True, summary_only=True)
        with patch.object(ci, "get_pr", return_value=PR), \
             patch.object(ci, "gh", return_value=[pages(*green())]), \
             patch.object(ci, "attested_merge_sha", return_value=MERGE), \
             patch.object(ci, "metadata_is_current", return_value=True), \
             patch.object(ci.time, "sleep") as sleep, patch.object(ci, "show") as show:
            self.assertEqual(2, ci.wait("mkordas/tripventory", opts))
            self.assertIn(ci.PERFORMANCE, " ".join(show.call_args.args[1]))
            sleep.assert_not_called()


if __name__ == "__main__":
    unittest.main()
