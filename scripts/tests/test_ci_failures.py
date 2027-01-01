import io
import json
import os
import runpy
from pathlib import Path
import subprocess
import tempfile
import unittest
import zipfile
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[2]
HEAD, BASE, MERGE = "a" * 40, "b" * 40, "c" * 40
PR = 300
RUN = 50102850626
STARTED = "2026-12-17T17:00:00Z"


class RetryClassifierTest(unittest.TestCase):
    def test_only_single_near_budget_assertion_qualifies(self):
        helper = runpy.run_path(str(ROOT / "scripts/ci-failures.py"))
        run = dict(id=1, run_attempt=1, status="completed", conclusion="failure")
        job = dict(id=77, name="JVM, shared, Compose and profiled backend packages",
                   started_at=STARTED, status="completed", conclusion="failure",
                   steps=[dict(name="Run JVM verification", conclusion="failure")])
        assertion = ('<testcase classname="io.tripventory.performance.QueryBudgetPerformanceTest" '
                     'name="overview stats all time and year views stay under 50 ms p95()">'
                     '<failure type="org.opentest4j.AssertionFailedError" '
                     'message="Overview p95 (ms) {all time=50.993, year=21.0, era=42.0}"/>'
                     '</testcase>')
        valid_xml = "<testsuite>" + assertion + "</testsuite>"
        for xml, expected, damage in (
            (valid_xml, 77, ""),
            (valid_xml.replace("50.993", "80.0"), None, ""),
            ("<testsuite>" + assertion + '<testcase><error/></testcase></testsuite>', None, ""),
            ('<?xml version="1.0" encoding="invalid-codec"?>' + valid_xml, None, ""),
            (valid_xml, 77, "missing-remainingBackendTest"),
            (valid_xml, 77, "missing-productionLoggingTest"),
            (valid_xml, None, "encrypted"),
            (valid_xml, None, "corrupt"),
        ):
            data = io.BytesIO()
            with zipfile.ZipFile(data, "w", compression=zipfile.ZIP_DEFLATED) as archive:
                budget_path = "backend/build/test-results/queryBudgetTest/TEST-budget.xml"
                archive.writestr(budget_path, xml)
                for group in ("test", "remainingBackendTest", "productionLoggingTest"):
                    if damage != f"missing-{group}":
                        archive.writestr(f"backend/build/test-results/{group}/TEST-pass.xml",
                                         "<testsuite><testcase/></testsuite>")
            payload = bytearray(data.getvalue())
            if damage == "encrypted":
                # Mark the ZIP member encrypted in both the local and central header.
                payload[6] |= 1
                central = payload.index(b"PK\x01\x02")
                payload[central + 8] |= 1
            elif damage == "corrupt":
                # First deflate block has reserved type 3, rejected by zlib.
                offset = 30 + len(budget_path)
                payload[offset] = 0xff
            def gh(repo, path, **kwargs):
                if path.endswith("/zip"):
                    kwargs["output"].write(payload)
                    return None
                return [{"artifacts": [dict(id=4, name="jvm-test-reports", expired=False,
                    created_at=STARTED, size_in_bytes=len(payload))]}]
            with self.subTest(expected=expected, damage=damage, xml=xml[:50]), patch.dict(helper["sole_query_budget_failure"].__globals__, {
                "jobs_for_attempt": lambda *_: [job], "gh": gh,
            }):
                for name in ("JVM, shared, Compose and backend", "JVM, shared, Compose and profiled backend packages"):
                    job["name"] = name
                    incomplete = name == "JVM, shared, Compose and backend" and damage.startswith("missing-")
                    self.assertEqual(None if incomplete else expected, helper["sole_query_budget_failure"]("repo/name", run))

    def test_expect_head_resolves_local_commit_once(self):
        helper = runpy.run_path(str(ROOT / "scripts/ci-failures.py"))
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            subprocess.run(["git", "init", "-q", str(root)], check=True)
            subprocess.run(["git", "-C", str(root), "-c", "user.name=Test", "-c",
                            "user.email=test@example.invalid", "commit", "--allow-empty", "-qm", "test"], check=True)
            head = subprocess.check_output(["git", "-C", str(root), "rev-parse", "HEAD"], text=True).strip()
            with patch.dict(helper["CI"]["head_sha"].__globals__, {"ROOT": root}), \
                 patch.dict(helper["main"].__globals__, {"repo_name": lambda: "repo/name"}) , \
                 patch.dict(helper["main"].__globals__, {"inspect": lambda repo, ident, expected, logs:
                     (0, []) if (repo, ident, expected, logs) == ("repo/name", 300, head, True) else (1, [])}), \
                 patch("sys.argv", ["ci-failures.py", "300", "--expect-head", "HEAD", "--safe-logs"]):
                self.assertEqual(0, helper["main"]())

    def test_compiler_log_extracts_only_repo_location(self):
        helper = runpy.run_path(str(ROOT / "scripts/ci-failures.py"))
        tracked = {"shared/src/commonMain/Foo.kt", "scripts/tests/test_import.py"}
        def fake_run(cmd, **kwargs):
            flags = ["--allow-escape-sequences"] if modern else []
            self.assertEqual(["gh", "api", *flags, "repos/repo/name/actions/jobs/77/logs"], cmd)
            kwargs["stdout"].write(b"\x1b[31me: file:///home/private/shared/src/commonMain/Foo.kt:12:34 secret\x1b[0m\n")
            kwargs["stdout"].write(b'File "/home/private/scripts/tests/test_import.py", line 94, in test_replay\nsecret\n')
            kwargs["stdout"].write(b'File "/tmp/private/scripts/customer-token.py", line 42\n')
            kwargs["stdout"].write(b"e: file:///tmp/private/shared/src/private/Secret.kt:4:5\n")
        for modern in (False, True):
            with self.subTest(modern=modern), patch("subprocess.run", side_effect=fake_run) as called, \
                 patch("subprocess.check_output", return_value="--allow-escape-sequences" if modern else "--paginate") as help_cmd:
                self.assertEqual([], helper["compiler_locations"]("repo/name", {"id": 77}, set()))
                called.assert_not_called()
                flag = helper["gh_supports_escape_flag"]()
                help_cmd.assert_called_once()
                self.assertEqual(modern, flag)
                self.assertEqual(["  Kotlin compiler error at shared/src/commonMain/Foo.kt:12:34",
                                  "  Python traceback at scripts/tests/test_import.py:94"],
                                 helper["compiler_locations"]("repo/name", {"id": 77}, tracked, flag))

    def test_tracked_sources_pin_commit_exclude_untracked_symlink_and_later_files(self):
        helper = runpy.run_path(str(ROOT / "scripts/ci-failures.py"))
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            def git(*args):
                return subprocess.check_output(["git", *args], cwd=root, stderr=subprocess.DEVNULL).decode().strip()
            git("init")
            git("config", "user.email", "test@example.com")
            git("config", "user.name", "Test")
            (root / "scripts").mkdir()
            (root / "scripts/old.py").write_text("pass\n")
            (root / "scripts/link.py").symlink_to("old.py")
            git("add", "scripts")
            git("commit", "-m", "old")
            head = git("rev-parse", "HEAD")
            (root / "scripts/later.py").write_text("pass\n")
            git("add", "scripts/later.py")
            git("commit", "-m", "later")
            (root / "scripts/untracked.py").write_text("pass\n")
            with patch.dict(helper["tracked_sources"].__globals__, {"ROOT": root}):
                self.assertEqual({"scripts/old.py"}, helper["tracked_sources"](head))
                self.assertEqual(set(), helper["tracked_sources"]("f" * 40))



class CiFailuresEntrypointTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.directory = Path(tmp.name)
        repo = "mkordas/tripventory"
        self.prefix = f"repos/{repo}/"
        self.calls_file = self.directory / "calls"
        self.mock_file = self.directory / "responses.json"
        gh = self.directory / "gh"
        gh.write_text("""#!/usr/bin/env python3
import json, os, sys
from pathlib import Path
if "--slurp" in sys.argv or "--allow-escape-sequences" in sys.argv:
    raise SystemExit(2)
endpoint = sys.argv[-1]
with open(os.environ["CI_FAKE_CALLS"], "a") as out:
    print(endpoint, file=out)
reply = json.loads(Path(os.environ["CI_FAKE_RESPONSES"]).read_text()).get(endpoint)
if reply is None:
    raise SystemExit(1)
if isinstance(reply, dict) and "file" in reply:
    sys.stdout.buffer.write(Path(reply["file"]).read_bytes())
elif "--paginate" in sys.argv:
    for page in reply:
        print(json.dumps(page), end="")
else:
    print(json.dumps(reply))
""", encoding="utf-8")
        gh.chmod(0o755)
        self.env = {**os.environ, "GITHUB_REPOSITORY": repo,
                    "CI_FAKE_RESPONSES": str(self.mock_file), "CI_FAKE_CALLS": str(self.calls_file),
                    "PATH": f"{self.directory}{os.pathsep}{os.environ['PATH']}"}
        self.run = {"id": RUN, "run_attempt": 2, "path": ".github/workflows/ci.yml",
                    "name": "Tripventory CI", "head_sha": HEAD, "event": "pull_request",
                    "status": "completed", "conclusion": "failure", "created_at": STARTED,
                    "pull_requests": [{"number": PR, "head": {"sha": HEAD}, "base": {"sha": BASE, "ref": "main"}}]}
        self.pr = {"number": PR, "head": {"sha": HEAD}, "base": {"sha": BASE, "ref": "main"}, "merge_commit_sha": MERGE,
                   "draft": True, "state": "open", "title": "Title", "body": ""}
        self.jobs = [{"id": 400, "name": "Select jobs for this change", "status": "completed",
                      "conclusion": "success", "steps": [{"name": f"Tested PR merge [sha={MERGE}]",
                                                           "conclusion": "success"}]}]
        self.responses = {f"pulls/{PR}": self.pr, f"actions/runs/{RUN}": self.run,
                          f"actions/runs?event=pull_request&head_sha={HEAD}&per_page=100":
                              [{"workflow_runs": [self.run]}],
                          f"actions/runs/{RUN}/attempts/2/jobs?per_page=100": [{"jobs": self.jobs}]}

    def invoke(self, *args):
        self.mock_file.write_text(json.dumps({self.prefix + path: value for path, value in self.responses.items()}),
                                  encoding="utf-8")
        result = subprocess.run(["bash", "scripts/ci-failures.sh", *map(str, args)], cwd=ROOT, env=self.env,
                                text=True, capture_output=True, timeout=10)
        calls = self.calls_file.read_text().splitlines() if self.calls_file.exists() else []
        return result, [path.removeprefix(self.prefix) for path in calls]

    def test_real_runner_annotation_distinguished_from_unknown_and_pending(self):
        for job_id, name, status, conclusion in (
            (401, "Native iOS", "completed", "cancelled"),
            (402, "Other native", "completed", "cancelled"),
            (403, "Still queued", "queued", None),
            (404, "Cancelled after start", "completed", "cancelled"),
        ):
            self.jobs.append({"id": job_id, "name": name, "status": status, "conclusion": conclusion,
                              "steps": [{"name": "Checkout", "conclusion": "success"}] if job_id == 404 else []})
        match = {"annotation_level": "failure",
                 "message": "The job was not acquired by Runner of type hosted even after multiple attempts"}
        self.responses["check-runs/401/annotations?per_page=100"] = [[match]]
        self.responses["check-runs/404/annotations?per_page=100"] = [[match]]
        result, calls = self.invoke(PR, "--expect-head", HEAD)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("INFRASTRUCTURE Native iOS", result.stdout)
        self.assertIn("NOT_RUN Other native (cancelled; cause unverified)", result.stdout)
        self.assertIn("PENDING Still queued (queued)", result.stdout)
        self.assertIn("CANCELLED Cancelled after start", result.stdout)
        self.assertFalse(any("artifacts" in call or "check-runs/404" in call for call in calls))

    def test_diagnose_failed_run_after_base_advances_on_same_target(self):
        self.pr["base"]["sha"] = "d" * 40
        self.pr["merge_commit_sha"] = "e" * 40
        self.jobs.append({"id": 401, "name": "Validate scripts", "status": "completed",
                          "conclusion": "failure", "steps": [{"name": "Run checks", "conclusion": "failure"}]})
        result, calls = self.invoke(PR, "--expect-head", HEAD)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn(f"Tested merge={MERGE}", result.stdout)
        self.assertIn("FAILURE Validate scripts: Run checks", result.stdout)
        self.assertNotIn(self.pr["merge_commit_sha"], result.stdout)
        self.assertIn(f"actions/runs/{RUN}/attempts/2/jobs?per_page=100", calls)

    def test_no_diagnosis_without_successful_unique_merge_attestation(self):
        marker = self.jobs[0]["steps"][0]
        for steps in ([], [{**marker, "conclusion": "failure"}],
                      [marker, {"name": f"Tested PR merge [sha={'d' * 40}]", "conclusion": "success"}],
                      [marker, {"name": f"Tested PR merge [sha={'d' * 40}]", "conclusion": "failure"}]):
            with self.subTest(steps=steps):
                self.jobs[0]["steps"] = steps
                result, calls = self.invoke(PR, "--expect-head", HEAD)
                self.assertEqual(result.returncode, 2)
                self.assertIn("no CI diagnosis", result.stdout)
                self.assertFalse(any("annotations" in call or "artifacts" in call for call in calls))

    def test_no_diagnosis_after_retarget(self):
        self.pr["base"]["ref"] = "release"
        result, calls = self.invoke(PR, "--expect-head", HEAD)
        self.assertEqual(result.returncode, 2)
        self.assertIn("current PR HEAD and target branch", result.stdout)
        self.assertFalse(any("/jobs?" in call for call in calls))

    def test_no_diagnosis_without_target_branch_metadata(self):
        del self.pr["base"]["ref"]
        result, calls = self.invoke(PR, "--expect-head", HEAD)
        self.assertEqual(result.returncode, 2)
        self.assertIn("CI evidence unavailable", result.stderr)
        self.assertFalse(any("/jobs?" in call for call in calls))

    def test_no_diagnosis_for_other_head(self):
        result, calls = self.invoke(PR, "--expect-head", BASE)
        self.assertEqual(result.returncode, 2)
        self.assertIn("PR HEAD differs", result.stdout)
        self.assertFalse(any("/jobs?" in call for call in calls))

    def test_only_current_relevant_artifact_and_explicit_run_mode(self):
        self.jobs.append({"id": 405, "name": "Web E2E (chromium)", "status": "completed", "conclusion": "failure",
                          "started_at": STARTED,
                          "steps": [{"name": "Run PostGIS-backed web E2E", "conclusion": "failure"}]})
        xml = '<testsuite><testcase classname="MapTest" name="paginates"><failure message="expected 2"/></testcase></testsuite>'
        archive = self.directory / "report.zip"
        data = io.BytesIO()
        with zipfile.ZipFile(data, "w") as out:
            out.writestr("build/TEST-bad-encoding.xml", '<?xml version="1.0" encoding="invalid-codec"?><testsuite/>')
            out.writestr("build/TEST-map.xml", xml)
        archive.write_bytes(data.getvalue())
        self.responses[f"actions/runs/{RUN}/artifacts?per_page=100"] = [
            {"artifacts": [{"id": artifact_id, "name": name, "created_at": date, "size_in_bytes": 100}
                           for artifact_id, name, date in (
                               (1, "web-e2e-chromium", "2026-12-17T16:59:59Z"),
                               (2, "jvm-test-reports", STARTED),
                               (3, "web-e2e-chromium", STARTED),
                           )]}]
        self.responses["actions/artifacts/3/zip"] = {"file": str(archive)}
        result, calls = self.invoke(RUN)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("TEST_STEP_FAILED Web E2E (chromium)", result.stdout)
        self.assertIn("MapTest.paginates | expected 2", result.stdout)
        self.assertIn(
            f"Evidence web-e2e-chromium: job https://github.com/mkordas/tripventory/actions/runs/{RUN}/job/405; artifact ID 3",
            result.stdout,
        )
        self.assertNotIn("artifact ID 1", result.stdout)
        self.assertNotIn("artifact ID 2", result.stdout)
        self.assertEqual([call for call in calls if call.endswith("/zip")], ["actions/artifacts/3/zip"])

    def test_discovery_and_recovery_failures_request_distinct_reports(self):
        for chromium in ("failure", "success"):
            with self.subTest(chromium=chromium):
                job = {"id": 418, "name": "Web E2E (chromium / discovery)", "status": "completed",
                       "conclusion": "failure", "started_at": STARTED,
                       "steps": [{"name": "Run PostGIS-backed web E2E", "conclusion": chromium},
                                 {"name": "Run WebKit recovery", "conclusion": "failure"}]}
                helper = runpy.run_path(str(ROOT / "scripts/ci-failures.py"))
                with patch.dict(helper["analyze"].__globals__, {"gh": lambda *a, **k: []}):
                    lines = helper["analyze"]("repo/name", dict(id=1, run_attempt=1, status="completed",
                                                              head_sha=HEAD), [job])
                self.assertIn("web-e2e-webkit-recovery", "\n".join(lines))
                self.assertEqual(chromium == "failure", "web-e2e-chromium-discovery" in "\n".join(lines))

    def test_browser_shard_failure_reads_only_its_matching_artifact(self):
        lanes = ((419, "explore-journeys", 19, "CombinedTest"),
                 (420, "journeys", 20, "JourneysTest"),
                 (421, "discovery", 21, "DiscoveryTest"),
                 (422, "places", 22, "LegacyPlacesTest"))
        artifacts = []
        for job, shard, artifact_id, test_class in lanes:
            self.jobs.append({"id": job, "name": f"Web E2E (chromium / {shard})",
                              "status": "completed", "conclusion": "failure", "started_at": STARTED,
                              "steps": [{"name": "Run PostGIS-backed web E2E", "conclusion": "failure"}]})
            archive = self.directory / f"report-{artifact_id}.zip"
            with zipfile.ZipFile(archive, "w") as out:
                out.writestr("build/TEST-lane.xml", f'<testsuite><testcase classname="{test_class}" '
                             'name="rejectsMismatch"><failure message="expected fixture"/></testcase></testsuite>')
            artifacts.append({"id": artifact_id, "name": f"web-e2e-chromium-{shard}",
                              "created_at": STARTED, "size_in_bytes": archive.stat().st_size})
            self.responses[f"actions/artifacts/{artifact_id}/zip"] = {"file": str(archive)}
        self.responses[f"actions/runs/{RUN}/artifacts?per_page=100"] = [{"artifacts": artifacts}]
        result, calls = self.invoke(RUN, "--expect-head", HEAD)
        self.assertEqual(result.returncode, 0, result.stderr)
        for _, shard, _, test_class in lanes:
            self.assertIn(f"TEST_STEP_FAILED Web E2E (chromium / {shard})", result.stdout)
            self.assertIn(f"{test_class}.rejectsMismatch | expected fixture", result.stdout)
        self.assertEqual([call for call in calls if call.endswith("/zip")],
                         [f"actions/artifacts/{artifact_id}/zip" for _, _, artifact_id, _ in lanes])

    def test_web_bundle_guard_failure_is_not_a_test_failure_or_artifact_read(self):
        for job_id, name, failed_step in (
            (407, "Web E2E (chromium / wrapped)", "Verify the tested bundle revision"),
            (408, "Web E2E (chromium / explore)", "Download the three prebuilt Web E2E artifacts"),
            (409, "Unrelated check", "Verify the tested bundle revision"),
        ):
            self.jobs.append({"id": job_id, "name": name, "status": "completed",
                              "conclusion": "failure", "started_at": STARTED,
                              "steps": [{"name": failed_step, "conclusion": "failure"}]})
        result, calls = self.invoke(PR, "--expect-head", HEAD)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("BUNDLE_NOT_VERIFIED Web E2E (chromium / wrapped)", result.stdout)
        self.assertIn("no browser test evidence", result.stdout)
        self.assertIn("FAILURE Web E2E (chromium / explore)", result.stdout)
        self.assertIn("FAILURE Unrelated check", result.stdout)
        self.assertNotIn("TEST_STEP_FAILED", result.stdout)
        self.assertFalse(any("artifacts" in call or "annotations" in call for call in calls))

    def test_browser_matrix_gate_does_not_read_junit_or_claim_a_test_failure(self):
        for job_id, name, step in (
            (407, "Web E2E (chromium)", "Require every browser shard to pass"),
            (408, "Web E2E (chromium / catalogue)", "Require every browser shard to pass"),
            (409, "Web E2E (chromium)", "Download bundle revision"),
        ):
            self.jobs.append({"id": job_id, "name": name, "status": "completed", "conclusion": "failure",
                              "started_at": STARTED, "steps": [{"name": step, "conclusion": "failure"}]})
        result, calls = self.invoke(PR, "--expect-head", HEAD)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("MATRIX_GATE_FAILED Web E2E (chromium): this check runs no browser tests.", result.stdout)
        self.assertIn("FAILURE Web E2E (chromium / catalogue): Require every browser shard to pass", result.stdout)
        self.assertIn("FAILURE Web E2E (chromium): Download bundle revision", result.stdout)
        self.assertNotIn("TEST_STEP_FAILED", result.stdout)
        self.assertFalse(any("artifacts" in call or "logs" in call for call in calls))

    def test_combined_jvm_failure_uses_shared_report(self):
        helper = runpy.run_path(str(ROOT / "scripts/ci-failures.py"))
        job = dict(name="JVM, shared, Compose and backend", status="completed", conclusion="failure",
                   started_at=STARTED, steps=[dict(name="Run JVM verification", conclusion="failure")])
        self.assertEqual(("jvm-test-reports", STARTED), helper["typed_job"]("repo/name", job)[1])

    def test_jvm_split_uses_each_failed_lane_artifact_not_the_aggregate(self):
        lanes = (
            (415, "JVM, shared, Compose and profiled backend packages",
             "Run JVM verification", "jvm-test-reports", 15, "ProfiledTest"),
            (416, "JVM backend tests (remaining packages)",
             "Run remaining backend tests", "jvm-test-reports-backend-remaining", 16, "RemainingTest"),
        )
        artifacts = []
        for job, name, step, artifact_name, artifact_id, test_class in lanes:
            self.jobs.append({"id": job, "name": name, "status": "completed", "conclusion": "failure",
                              "started_at": STARTED, "steps": [{"name": step, "conclusion": "failure"}]})
            archive = self.directory / f"report-{artifact_id}.zip"
            with zipfile.ZipFile(archive, "w") as out:
                out.writestr("build/TEST-lane.xml", f'<testsuite><testcase classname="{test_class}" '
                             'name="rejectsMismatch"><failure message="expected fixture"/></testcase></testsuite>')
            artifacts.append({"id": artifact_id, "name": artifact_name, "created_at": STARTED,
                              "size_in_bytes": archive.stat().st_size})
            self.responses[f"actions/artifacts/{artifact_id}/zip"] = {"file": str(archive)}
        self.jobs.append({"id": 417, "name": "JVM, shared and backend", "status": "completed",
                          "conclusion": "failure", "started_at": STARTED,
                          "steps": [{"name": "Require both JVM lanes", "conclusion": "failure"}]})
        self.responses[f"actions/runs/{RUN}/artifacts?per_page=100"] = [{"artifacts": artifacts}]

        result, calls = self.invoke(RUN, "--expect-head", HEAD)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("ProfiledTest.rejectsMismatch | expected fixture", result.stdout)
        self.assertIn("RemainingTest.rejectsMismatch | expected fixture", result.stdout)
        self.assertEqual([call for call in calls if call.endswith("/zip")],
                         ["actions/artifacts/15/zip", "actions/artifacts/16/zip"])

    def test_failed_step_without_an_assertion_points_to_its_exact_job(self):
        for xml in (
            '<testsuite><testcase classname="MapTest" name="paginates"/></testsuite>',
            '<invalid',
            '<unrelated/>',
            '<testsuites/>',
            '<testsuites><unrelated/></testsuites>',
        ):
            with self.subTest(xml=xml):
                self.jobs[1:] = [{"id": 407, "name": "Web E2E (chromium)", "status": "completed",
                                  "conclusion": "failure", "started_at": STARTED,
                                  "steps": [{"name": "Run PostGIS-backed web E2E", "conclusion": "failure"}]}]
                archive = self.directory / "without-assertions.zip"
                with zipfile.ZipFile(archive, "w") as out:
                    out.writestr("build/TEST-map.xml", xml)
                self.responses[f"actions/runs/{RUN}/artifacts?per_page=100"] = [
                    {"artifacts": [{"id": 8, "name": "web-e2e-chromium", "created_at": STARTED,
                                    "size_in_bytes": archive.stat().st_size}]}]
                self.responses["actions/artifacts/8/zip"] = {"file": str(archive)}
                self.calls_file.unlink(missing_ok=True)
                result, calls = self.invoke(RUN, "--expect-head", HEAD)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn("TEST_STEP_FAILED Web E2E (chromium)", result.stdout)
                expected = "JUnit contains no failed assertions" if xml.startswith("<testsuite>") else "No parseable JUnit XML"
                self.assertIn(f"{expected} in web-e2e-chromium (artifact ID 8)", result.stdout)
                self.assertEqual(["actions/artifacts/8/zip"], [call for call in calls if call.endswith("/zip")])
                self.assertIn(f"/actions/runs/{RUN}/job/407", result.stdout)

    def test_unavailable_artifact_paths_keep_exact_failed_job(self):
        for case, reason in (
            ("list unavailable", "Current JUnit artifacts could not be listed"),
            ("artifact missing", "No usable current-attempt JUnit artifact"),
            ("download unavailable", "Could not read current JUnit artifact"),
        ):
            with self.subTest(case=case):
                self.jobs[1:] = [{"id": 408, "name": "Web E2E (chromium)", "status": "completed",
                                  "conclusion": "failure", "started_at": STARTED,
                                  "steps": [{"name": "Run PostGIS-backed web E2E", "conclusion": "failure"}]}]
                endpoint = f"actions/runs/{RUN}/artifacts?per_page=100"
                self.responses.pop(endpoint, None)
                if case != "list unavailable":
                    artifacts = [] if case == "artifact missing" else [
                        {"id": 9, "name": "web-e2e-chromium", "created_at": STARTED, "size_in_bytes": 100}]
                    self.responses[endpoint] = [{"artifacts": artifacts}]
                result, _ = self.invoke(RUN, "--expect-head", HEAD)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn(reason, result.stdout)
                self.assertIn(f"/actions/runs/{RUN}/job/408", result.stdout)

    def test_explicit_run_rejects_wrong_head_before_reading_jobs(self):
        result, calls = self.invoke(RUN, "--expect-head", BASE)
        self.assertEqual(result.returncode, 2)
        self.assertIn("run HEAD differs", result.stdout)
        self.assertEqual(calls, [f"actions/runs/{RUN}"])
        self.assertNotIn("Run ", result.stdout)

    def test_explicit_run_with_matching_head_uses_only_that_attempt(self):
        result, calls = self.invoke(RUN, "--expect-head", HEAD)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn(f"Run {RUN} attempt 2", result.stdout)
        self.assertEqual(calls, [
            f"actions/runs/{RUN}",
            f"actions/runs/{RUN}/attempts/2/jobs?per_page=100",
            f"actions/runs/{RUN}",
        ])

    def test_failed_setup_does_not_read_junit(self):
        self.jobs.append({"id": 406, "name": "Web E2E (chromium)", "status": "completed", "conclusion": "failure",
                          "started_at": STARTED, "steps": [{"name": "Download bundle revision", "conclusion": "failure", "number": 7}]})
        result, calls = self.invoke(RUN)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("FAILURE Web E2E (chromium): Download bundle revision", result.stdout)
        self.assertIn(f"https://github.com/mkordas/tripventory/actions/runs/{RUN}/job/406#step:7:1", result.stdout)
        self.assertFalse(any("artifacts" in call or "logs" in call for call in calls))

    def test_offline_without_junit_reports_is_pending(self):
        def check_pending():
            result, calls = self.invoke("--from-dir", self.directory)
            self.assertEqual(result.returncode, 2)
            self.assertIn("no readable JUnit", result.stderr)
            self.assertFalse(result.stdout)
            self.assertFalse(calls)

        check_pending()
        (self.directory / "TEST-malformed.xml").write_text("<testsuite>", encoding="utf-8")
        (self.directory / "TEST-unrelated.xml").write_text("<not-junit/>", encoding="utf-8")
        (self.directory / "TEST-bad-encoding.xml").write_bytes(
            b'<?xml version="1.0" encoding="no-such-encoding"?><testsuite/>')
        (self.directory / "TEST-empty-wrapper.xml").write_text(
            "<testsuites><unrelated/></testsuites>", encoding="utf-8")
        check_pending()

    def test_offline_accepts_valid_junit_without_assertions(self):
        (self.directory / "TEST-bad-encoding.xml").write_bytes(
            b'<?xml version="1.0" encoding="no-such-encoding"?><testsuite/>')
        (self.directory / "TEST-clean.xml").write_text(
            '<testsuites><testsuite><testcase name="passes"/></testsuite></testsuites>', encoding="utf-8")
        result, calls = self.invoke("--from-dir", self.directory)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse(result.stdout)
        self.assertFalse(calls)

    def test_playwright_timeout_keeps_only_the_safe_id_and_expected_state(self):
        (self.directory / "TEST-playwright.xml").write_text(
            '''<testsuite>
               <testcase classname="FlightsE2E" name="nearby sights">
                 <failure message="com.microsoft.playwright.TimeoutError: #customer-private https://example.invalid/private">
                   Call log:
                   - waiting for locator("#customer-flight-alice-123") to be hidden
                   -   - waiting for locator("#discovery-sight-card") to be visible
                     at irrelevant-stack-frame-https://example.invalid/private
                 </failure>
               </testcase>
               <testcase classname="FlightsE2E" name="non-ID selector">
                 <failure message="com.microsoft.playwright.TimeoutError: Error {">
                   - waiting for locator("text=private customer label") to be hidden
                 </failure>
               </testcase>
               <testcase classname="FlightsE2E" name="unreviewed literal ID">
                 <failure message="com.microsoft.playwright.TimeoutError: Error {">
                   - waiting for locator("#discovery-sight-card-private") to be detached
                 </failure>
               </testcase>
               </testsuite>''', encoding="utf-8")
        result, calls = self.invoke("--from-dir", self.directory)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("nearby sights | com.microsoft.playwright.TimeoutError; "
                      "waiting for #discovery-sight-card to be visible", result.stdout)
        self.assertNotIn("stack-frame", result.stdout)
        self.assertNotIn("customer-private", result.stdout)
        self.assertNotIn("example.invalid/private", result.stdout)
        self.assertNotIn("customer label", result.stdout)
        self.assertNotIn("customer-flight-alice-123", result.stdout)
        self.assertNotIn("discovery-sight-card-private", result.stdout)
        self.assertIn("unreviewed literal ID | com.microsoft.playwright.TimeoutError", result.stdout)
        self.assertEqual(len(result.stdout.splitlines()), 3)
        self.assertFalse(calls)

    def test_logbook_quick_capture_timeout_uses_the_reviewed_static_control_id(self):
        (self.directory / "TEST-logbook.xml").write_text(
            """<testsuite>
               <testcase classname="io.tripventory.e2e.LogbookWebE2ETest" name="quick capture after Back">
                 <failure type="com.microsoft.playwright.TimeoutError">
                   - waiting for locator('#quick-capture-add-flight-private') to be attached
                   - waiting for locator('#quick-capture-add-flight') to be visible
                 </failure>
               </testcase>
               </testsuite>""", encoding="utf-8")
        result, calls = self.invoke("--from-dir", self.directory)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("waiting for #quick-capture-add-flight to be visible", result.stdout)
        self.assertNotIn("add-flight-private", result.stdout)
        self.assertFalse(calls)

    def test_timeout_without_reviewed_selector_only_reports_its_own_kotlin_call_site(self):
        (self.directory / "TEST-explore.xml").write_text(
            """<testsuite>
               <testcase classname="io.tripventory.e2e.OverviewWebE2ETest" name="open card">
                 <failure type="com.microsoft.playwright.TimeoutError">
                   - waiting for locator('#private-locator') to be attached
                   at app//io.tripventory.e2e.FlightsWebE2ETest.lookup(FlightsWebE2ETest.kt:88)
                   at io.tripventory.e2e.OverviewWebE2ETest.lookup(PrivateFile.kt:92)
                   at io.tripventory.e2e.OverviewWebE2ETest.open_card$lambda$0(OverviewWebE2ETest.kt:491)
                   at io.tripventory.e2e.OverviewWebE2ETest.open_card(OverviewWebE2ETest.kt:485)
                 </failure>
               </testcase>
               </testsuite>""", encoding="utf-8")
        result, calls = self.invoke("--from-dir", self.directory)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("TimeoutError; at OverviewWebE2ETest.kt:491", result.stdout)
        for private in ["private-locator", "FlightsWebE2ETest.kt", "PrivateFile.kt", "lambda", ":485"]:
            self.assertNotIn(private, result.stdout)
        self.assertFalse(calls)

    def test_timeout_type_controls_redaction_without_hiding_jvm_assertions(self):
        (self.directory / "TEST-timeout.xml").write_text(
            """<testsuite>
               <testcase classname="MapTest" name="typed browser failure">
                 <failure type="com.microsoft.playwright.TimeoutError" message="https://example.invalid/private">
                   - waiting for locator('#motion-keyboard') to be attached
                 </failure>
               </testcase>
               <testcase classname="BackendTest" name="typed JVM failure">
                 <failure type="io.tripventory.TimeoutError" message="io.tripventory.TimeoutError: expected 2 items"/>
               </testcase>
               <testcase classname="BackendTest" name="untyped assertion">
                 <failure message="Expected TimeoutError but got 42"/>
               </testcase>
               </testsuite>""", encoding="utf-8")
        result, calls = self.invoke("--from-dir", self.directory)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("typed browser failure | com.microsoft.playwright.TimeoutError; waiting for #motion-keyboard to be attached",
                      result.stdout)
        self.assertNotIn("example.invalid/private", result.stdout)
        self.assertIn("typed JVM failure | io.tripventory.TimeoutError: expected 2 items", result.stdout)
        self.assertIn("untyped assertion | Expected TimeoutError but got 42", result.stdout)
        self.assertFalse(calls)

    def test_compose_intrinsics_signature_is_compact_without_hiding_other_assertions(self):
        (self.directory / "TEST-compose.xml").write_text(
            """<testsuite>
               <testcase classname="FlightTest" name="records">
                 <failure message="Uncaught browser page errors: kotlin.IllegalStateException: Asking for intrinsic measurements of SubcomposeLayout layouts is not supported. Long compiler guidance."/>
               </testcase>
               <testcase classname="ExploreTest" name="history">
                 <failure message="org.opentest4j.AssertionFailedError: Uncaught browser page errors: kotlin.IllegalStateException: Asking for intrinsic measurements of SubcomposeLayout layouts is not supported. More guidance."/>
               </testcase>
               <testcase classname="ExploreTest" name="visit">
                 <failure type="com.microsoft.playwright.TimeoutError" message="waiting for Marked as visited"/>
               </testcase>
               <testcase classname="BackendTest" name="unrelated">
                 <failure message="Expected a SubcomposeLayout marker but got none"/>
               </testcase>
               </testsuite>""", encoding="utf-8")
        result, calls = self.invoke("--from-dir", self.directory)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("FlightTest.records | Compose: SubcomposeLayout cannot be measured intrinsically", result.stdout)
        self.assertIn("ExploreTest.history | Compose: SubcomposeLayout cannot be measured intrinsically", result.stdout)
        self.assertIn("ExploreTest.visit | com.microsoft.playwright.TimeoutError", result.stdout)
        self.assertIn("BackendTest.unrelated | Expected a SubcomposeLayout marker but got none", result.stdout)
        self.assertNotIn("guidance", result.stdout)
        self.assertFalse(calls)

    def test_offline_caps_missing_test_assertions_to_sixty_lines(self):
        path = self.directory / "TEST-many.xml"
        path.write_text("<testsuite>" + "".join(
            f'<testcase classname="Test" name="{i}"><error message="{"x" * 230}"/></testcase>'
            for i in range(70)) + "</testsuite>", encoding="utf-8")
        result, calls = self.invoke("--from-dir", self.directory)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(len(result.stdout.splitlines()), 60)
        self.assertFalse(calls)
        self.assertLessEqual(max(map(len, result.stdout.splitlines())), 200)
