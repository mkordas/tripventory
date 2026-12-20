from datetime import datetime, timedelta, timezone
from pathlib import Path
import runpy
import json
import subprocess
import tempfile
import os
from contextlib import redirect_stdout
from io import StringIO
import unittest
from unittest.mock import patch


SCRIPT = Path(__file__).resolve().parents[1] / "pr-head-age.py"
MODULE = runpy.run_path(str(SCRIPT))
NOW = datetime(2026, 12, 18, 14, 56, tzinfo=timezone.utc)
A, B, C = "a" * 40, "b" * 40, "c" * 40


def pr(number, sha, *, draft=False):
    return {"number": number, "head": {"sha": sha}, "base": {"ref": "main"}, "draft": draft,
            "updated_at": NOW.isoformat()}


class PullRequestHeadAgeTest(unittest.TestCase):
    def test_roster_only_reads_each_live_base_once_and_skips_commit_reads(self):
        main = MODULE["main"]
        first, second = pr(9, A, draft=True), pr(1, B)
        first["base"]["sha"], second["base"]["sha"] = A, B
        calls = []

        def github(endpoint, **kwargs):
            calls.append(endpoint)
            if kwargs.get("paginated"):
                return [[first], [second]]
            return {"ref": "refs/heads/main", "object": {"type": "commit", "sha": C}}

        stdout = StringIO()
        with patch.dict(main.__globals__, {
                "gh": github,
                "commit_clock": lambda *_args, **_kw: self.fail("unexpected commit lookup"),
        }), redirect_stdout(stdout):
            self.assertEqual(main(["--roster-only"]), 0)
        self.assertEqual(json.loads(stdout.getvalue()), {"total": 2, "prs": [
            {"number": 1, "head": B, "base": "main", "draft": False, "base_sha": C},
            {"number": 9, "head": A, "base": "main", "draft": True, "base_sha": C},
        ]})
        self.assertEqual(calls, [
            "repos/mkordas/tripventory/pulls?state=open&per_page=100",
            "repos/mkordas/tripventory/git/ref/heads/main",
        ])

    def test_roster_rejects_moving_pr_and_mismatched_ref(self):
        first, second = pr(1, A), pr(1, B)
        with self.assertRaisesRegex(ValueError, "changed"):
            MODULE["roster"]([[first], [second]], lambda _: C)
        tip = MODULE["base_tip"]
        with patch.dict(tip.__globals__, {"gh": lambda *_a, **_kw: {
                "ref": "refs/heads/another", "object": {"type": "commit", "sha": A}
        }}):
            with self.assertRaisesRegex(ValueError, "unmatched target"):
                tip("mkordas/tripventory", "main", timeout=1)

    def test_concatenated_rest_pages_use_only_supported_cli_flags(self):
        gh = MODULE["gh"]
        proc = subprocess.CompletedProcess("gh", 0, ' [{"number":1}][{"number":2}]\n [] ', "")
        with patch.object(subprocess, "run", return_value=proc) as call:
            self.assertEqual(gh("repos/mkordas/tripventory/pulls", paginated=True),
                             [[{"number": 1}], [{"number": 2}], []])
        flags = call.call_args.args[0]
        self.assertIn("--paginate", flags)
        self.assertNotIn("--slurp", flags)

    def test_paginated_draft_head_age_inclusive_and_memoized(self):
        calls = []

        def lookup(sha, allow_remote):
            calls.append(sha)
            return NOW - timedelta(seconds={A: 40 * 60, B: 40 * 60 - 1}[sha])

        result = MODULE["inventory"]([[pr(7, A, draft=True), pr(9, B)], [pr(15, A)]], NOW, 40, lookup)
        self.assertEqual(result["total"], 3)
        self.assertEqual([x["number"] for x in result["overdue"]], [7, 15])
        self.assertTrue(result["overdue"][0]["draft"])
        self.assertEqual(calls, [A, B])
        self.assertEqual(result["unknown"], [])

    def test_unknown_does_not_become_fresh_and_remote_throttling_stops(self):
        calls = []

        def lookup(sha, allow_remote):
            calls.append((sha, allow_remote))
            if sha == A:
                raise MODULE["GitHubUnavailable"]
            return NOW + timedelta(minutes=1) if sha == C else None

        result = MODULE["inventory"]([[pr(4, A), pr(5, B), pr(6, C)]], NOW, 40, lookup)
        self.assertEqual(calls, [(A, True), (B, False), (C, False)])
        self.assertEqual([x["number"] for x in result["unknown"]], [4, 5, 6])
        self.assertEqual(result["overdue"], [])

    def test_cli_partial_result_exits_two_with_stale_count_and_unknown(self):
        main = MODULE["main"]
        calls = []

        def pages(endpoint, *, paginated=False, timeout=30):
            calls.append((endpoint, paginated))
            return [[pr(1, A, draft=True), pr(2, B)]]

        current = StringIO()
        with patch.dict(main.__globals__, {
                "gh": pages,
                "commit_clock": lambda _, sha, **__: NOW - timedelta(minutes=41) if sha == A else None,
                "utc_now": lambda: NOW,
        }), redirect_stdout(current):
            status = main([])
        self.assertEqual(status, 2)
        report = json.loads(current.getvalue())
        self.assertEqual(report["total"], 2)
        self.assertEqual([x["number"] for x in report["overdue"]], [1])
        self.assertEqual([x["number"] for x in report["unknown"]], [2])
        self.assertEqual(calls, [("repos/mkordas/tripventory/pulls?state=open&per_page=100", True)])

    def test_malformed_page_metadata_is_not_empty_queue(self):
        with self.assertRaises(ValueError):
            MODULE["inventory"]([], NOW, 40, lambda *_: NOW)
        self.assertEqual(MODULE["inventory"]([[]], NOW, 40, lambda *_: NOW)["total"], 0)

    def test_moving_head_in_pagination_is_not_reported_as_stable(self):
        with self.assertRaises(ValueError):
            MODULE["inventory"]([[pr(8, A)], [pr(8, B)]], NOW, 40, lambda *_: NOW)

    def test_local_committer_clock_never_calls_github(self):
        clock = MODULE["commit_clock"]
        local = subprocess.CompletedProcess("git", 0, "0\n", "")
        with patch.dict(clock.__globals__, {"gh": lambda *_: self.fail("unexpected network read")}), \
                patch.object(subprocess, "run", return_value=local) as runner:
            self.assertEqual(clock("mkordas/tripventory", A), datetime.fromtimestamp(0, timezone.utc))
        self.assertEqual(runner.call_args.kwargs["env"]["GIT_NO_LAZY_FETCH"], "1")
        self.assertEqual(runner.call_args.args[0][-2:], ["--format=%ct", A])

    def test_remote_clock_uses_committer_and_verifies_head(self):
        clock = MODULE["commit_clock"]
        miss = subprocess.CompletedProcess("git", 1, "", "")
        payload = {"sha": A, "commit": {"author": {"date": "2001-01-01T00:00:00Z"},
                                       "committer": {"date": NOW.isoformat()}}}
        with patch.object(subprocess, "run", return_value=miss), \
                patch.dict(clock.__globals__, {"gh": lambda _: payload}):
            self.assertEqual(clock("mkordas/tripventory", A), NOW)
            self.assertIsNone(clock("mkordas/tripventory", A, allow_remote=False))
            with self.assertRaises(ValueError):
                clock("mkordas/tripventory", B)


    def test_local_failure_falls_back_to_remote(self):
        clock = MODULE["commit_clock"]
        payload = {"sha": A, "commit": {"committer": {"date": NOW.isoformat()}}}
        for failure in (FileNotFoundError(), subprocess.TimeoutExpired("git", 5)):
            with self.subTest(failure=failure), patch.object(subprocess, "run", side_effect=failure):
                with patch.dict(clock.__globals__, {"gh": lambda _: payload}):
                    self.assertEqual(clock("mkordas/tripventory", A), NOW)
                    self.assertIsNone(clock("mkordas/tripventory", A, allow_remote=False))

    def test_sort_uses_exact_commit_time(self):
        result = MODULE["inventory"]([[pr(1, A), pr(2, B)]], NOW, 40,
                                     lambda sha, _: NOW - timedelta(seconds={A: 2401, B: 2459}[sha]))
        self.assertEqual([x["number"] for x in result["overdue"]], [2, 1])

    def test_invalid_metadata_is_rejected(self):
        for field, value in (("draft", "false"), ("base", {"ref": ""}), ("base", {"ref": 42})):
            row = pr(1, A)
            row[field] = value
            with self.subTest(field=field, value=value), self.assertRaises(ValueError):
                MODULE["inventory"]([[row]], NOW, 40, lambda *_: NOW)

    def test_invalid_timestamp_types_are_rejected(self):
        for value in (None, 42, [], {}):
            with self.subTest(value=value), self.assertRaises(ValueError):
                MODULE["parse_time"](value)


    def test_remote_transport_failure_stops_further_remote_reads(self):
        gh = MODULE["gh"]
        for failure in (FileNotFoundError(), subprocess.TimeoutExpired("gh", 30)):
            with self.subTest(failure=failure), patch.object(subprocess, "run", side_effect=failure):
                with self.assertRaises(MODULE["GitHubUnavailable"]):
                    gh("repos/mkordas/tripventory/commits/" + A)

    def test_remote_service_outage_is_distinct_from_missing_commit(self):
        gh = MODULE["gh"]
        for status in (401, 429, 500, 502, 503, 504):
            proc = subprocess.CompletedProcess("gh", 1, "", f"HTTP {status}")
            with self.subTest(status=status), patch.object(subprocess, "run", return_value=proc):
                with self.assertRaises(MODULE["GitHubUnavailable"]):
                    gh("endpoint")
        with patch.object(subprocess, "run", return_value=subprocess.CompletedProcess("gh", 1, "", "HTTP 404")):
            with self.assertRaises(ValueError):
                gh("endpoint")

    def test_invalid_lookup_timestamp_is_unknown(self):
        for stamp in ("bad", NOW.replace(tzinfo=None)):
            with self.subTest(stamp=stamp):
                result = MODULE["inventory"]([[pr(1, A)]], NOW, 40, lambda *_: stamp)
                self.assertEqual(len(result["unknown"]), 1)
                self.assertEqual(result["overdue"], [])


    def test_expired_budget_prevents_subprocesses(self):
        clock = MODULE["commit_clock"]
        with patch.object(subprocess, "run") as runner:
            with self.assertRaises(MODULE["GitHubUnavailable"]):
                clock("mkordas/tripventory", A, deadline=0)
            runner.assert_not_called()

    def test_real_git_committer_clock_ignores_replacement(self):
        clock = MODULE["commit_clock"]
        with tempfile.TemporaryDirectory() as directory:
            def git(*args, env=None):
                return subprocess.check_output(["git", *args], cwd=directory, env=env, text=True).strip()
            git("init", "-q")
            env = {**os.environ, "GIT_AUTHOR_NAME": "Test", "GIT_AUTHOR_EMAIL": "test@example.com",
                   "GIT_COMMITTER_NAME": "Test", "GIT_COMMITTER_EMAIL": "test@example.com",
                   "GIT_AUTHOR_DATE": "2001-01-01T00:00:00Z", "GIT_COMMITTER_DATE": NOW.isoformat()}
            git("commit", "--allow-empty", "-qm", "original", env=env)
            original = git("rev-parse", "HEAD")
            git("commit", "--allow-empty", "-qm", "replacement",
                env={**env, "GIT_COMMITTER_DATE": (NOW + timedelta(days=1)).isoformat()})
            git("replace", original, git("rev-parse", "HEAD"))
            with patch.dict(clock.__globals__, {"ROOT": Path(directory),
                                               "gh": lambda *_: self.fail("unexpected network read")}):
                self.assertEqual(clock("mkordas/tripventory", original), NOW)


if __name__ == "__main__":
    unittest.main()
