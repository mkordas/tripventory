"""Opt-in live queue diagnostics for the exact attached CI attempt."""
import subprocess
from types import SimpleNamespace
import unittest
from unittest.mock import patch

from test_wait_ci import HEAD, PR, ci, pages, run


class PendingJobsTest(unittest.TestCase):
    def test_pending_jobs_uses_one_exact_attempt_and_bounds_the_summary(self):
        newest = run(id=10, run_attempt=2, status="queued", conclusion=None)
        wrong_target = run(id=11, status="queued", conclusion=None,
                         pull_requests=[dict(number=27, head=dict(sha=HEAD), base=dict(sha="d" * 40, ref="release"))])
        active = [dict(name=f"Job {i}", run_id=10, run_attempt=2, status="queued") for i in range(10)]
        completed = dict(name="Do not print", run_id=10, run_attempt=2, status="completed", conclusion="failure")
        with patch.object(ci, "gh", return_value={"jobs": [completed] + active, "total_count": 105}) as gh:
            lines = ci.pending_job_lines("example/repo", pages(run(), newest, wrong_target), PR)
        gh.assert_called_once_with("repos/example/repo/actions/runs/10/attempts/2/jobs?per_page=100")
        self.assertIn("run 10, attempt 2", lines[0])
        self.assertEqual(8, sum("queued" in line for line in lines))
        self.assertIn("2 more pending jobs", lines[-2])
        self.assertIn("First page only (11 of 105 jobs)", lines[-1])
        self.assertNotIn("Do not print", "\n".join(lines))

    def test_documented_job_payload_can_omit_attempt_from_exact_attempt_endpoint(self):
        pending = run(id=10, run_attempt=2, status="in_progress", conclusion=None)
        job = dict(id=14, run_id=10, head_sha=HEAD, name="Backend",
                   status="in_progress", conclusion=None, steps=[])
        with patch.object(ci, "gh", return_value={"jobs": [job], "total_count": 1}) as gh:
            lines = ci.pending_job_lines("example/repo", pages(pending), PR)
        gh.assert_called_once_with("repos/example/repo/actions/runs/10/attempts/2/jobs?per_page=100")
        self.assertIn("run 10, attempt 2", lines[0])
        self.assertIn("in_progress Backend", lines[1])

    def test_failed_or_timed_out_diagnostic_request_has_no_verdict(self):
        pending = run(status="queued", conclusion=None)
        for error in (
            subprocess.TimeoutExpired("gh api", 30),
            subprocess.CalledProcessError(1, "gh api"),
        ):
            with self.subTest(error=error), patch.object(ci, "gh", side_effect=error) as gh:
                lines = ci.pending_job_lines("example/repo", pages(pending), PR)
                self.assertIn("diagnostic only", lines[0])
                self.assertEqual("  Job details unavailable; CI is still pending.", lines[1])
                gh.assert_called_once()

    def test_pending_jobs_no_current_run_or_finished_run_makes_no_request(self):
        for available in (pages(), pages(run(conclusion="failure")), pages(run())):
            with self.subTest(available=available), patch.object(ci, "gh") as gh:
                self.assertEqual([], ci.pending_job_lines("example/repo", available, PR))
                gh.assert_not_called()

    def test_pending_jobs_uncertain_job_payload_does_not_turn_pending_into_failure_or_pass(self):
        pending = run(status="queued", conclusion=None)
        stale_job = dict(name="Wrong attempt", run_id=1, run_attempt=2, status="queued")
        for payload in (
            {"jobs": [stale_job], "total_count": 1},
            {"jobs": [], "total_count": 0},
        ):
            with self.subTest(payload=payload), patch.object(ci, "gh", return_value=payload):
                lines = ci.pending_job_lines("example/repo", pages(pending), PR)
                self.assertNotIn(stale_job["name"], "\n".join(lines))
                self.assertIn("diagnostic only", lines[0])

    def test_pending_jobs_diagnostic_is_opt_in_and_keeps_pending_exit(self):
        for enabled in (False, True):
            with self.subTest(enabled=enabled):
                opts = SimpleNamespace(pr=27, timeout=1, interval=1, require_workflow=[],
                                       expect_head=HEAD, once=True, summary_only=True,
                                       no_fail_fast=False, pending_jobs=enabled)
                pending = run(status="queued", conclusion=None)
                with patch.object(ci, "get_pr", return_value=PR), \
                     patch.object(ci, "gh", return_value=[pages(pending)]), \
                     patch.object(ci, "pending_job_lines", return_value=["test queue summary"]) as details:
                    self.assertEqual(2, ci.wait("example/repo", opts))
                self.assertEqual(int(enabled), details.call_count)
