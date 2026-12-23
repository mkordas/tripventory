import importlib.util
import pathlib
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("ci_ready_reuse", pathlib.Path(__file__).resolve().parents[1] / "ci-ready-reuse.py")
reuse = importlib.util.module_from_spec(spec)
spec.loader.exec_module(reuse)
HEAD, MERGE = "a" * 40, "b" * 40


def run(rid=101, conclusion="success", **overrides):
    return dict(id=rid, run_attempt=1, event="pull_request", status="completed", conclusion=conclusion,
                head_sha=HEAD, path=".github/workflows/ci.yml", pull_requests=[{"number": 44, "head": {"sha": HEAD}}]) | overrides


def job(name, conclusion="success", **overrides):
    return dict(name=name, run_id=101, status="completed", conclusion=conclusion, steps=[]) | overrides


def jobs():
    result = [job("Select jobs for this change", steps=[{"name": f"Tested PR merge [sha={MERGE}]", "conclusion": "success", "status": "completed"}])] + [job(n) for ns in reuse.LANES.values() for n in ns]
    android = next(j for j in result if j["name"] == reuse.LANES["android"][0])
    android["steps"] = [dict(name=n, status="completed", conclusion="success") for n in ("Build Android debug and instrumentation APKs", "Run Android instrumentation tests")]
    return result


class ReadyReuseTest(unittest.TestCase):
    def test_exact_prior(self):
        self.assertEqual(reuse.candidate([run()], 44, HEAD, 102)["id"], 101)
        self.assertTrue(all(reuse.reuse_lanes(jobs(), 101, MERGE).values()))

    def test_mismatched_sha_pr_workflow_and_event(self):
        for modified in (run(head_sha="c" * 40), run(pull_requests=[{"number": 45, "head": {"sha": HEAD}}]), run(path="other.yml"), run(event="push")):
            self.assertIsNone(reuse.candidate([modified], 44, HEAD, 102))

    def test_newest_red_blocks_older_success(self):
        self.assertIsNone(reuse.candidate([run(102,"failure"),run()], 44, HEAD, 103))
        self.assertIsNone(reuse.candidate([run(),run(102,"failure")], 44, HEAD, 103))

    def test_current_run_excluded(self):
        self.assertIsNone(reuse.candidate([run()], 44, HEAD, 101))

    def test_invalid_attempt_rejected(self):
        self.assertIsNone(reuse.candidate([run(run_attempt=None)], 44, HEAD, 102))

    def test_different_merge_and_missing_marker(self):
        self.assertFalse(any(reuse.reuse_lanes(jobs(), 101, "c" * 40).values()))
        self.assertFalse(any(reuse.reuse_lanes(jobs()[1:], 101, MERGE).values()))

    def test_duplicate_skipped_or_incomplete_selector_marker(self):
        for mutation in ("duplicate", "skipped", "incomplete"):
            js=jobs(); steps=js[0]["steps"]
            if mutation == "duplicate": steps.append(steps[0])
            elif mutation == "skipped": steps[0]["conclusion"]="skipped"
            else: steps[0]["status"]="in_progress"
            self.assertFalse(any(reuse.reuse_lanes(js,101,MERGE).values()))

    def test_skipped_worker_not_reused(self):
        js=jobs();js[1]["conclusion"]="skipped"
        self.assertEqual(reuse.reuse_lanes(js,101,MERGE),{"jvm":False,"android":True,"web":True})

    def test_failed_or_wrong_attempt_job_not_reused(self):
        js=jobs();js[-1]["run_id"]=102
        self.assertFalse(reuse.reuse_lanes(js,101,MERGE)["web"])
        js[-1]["run_id"]=101;js[-1]["conclusion"]="failure"
        self.assertFalse(reuse.reuse_lanes(js,101,MERGE)["web"])

    def test_duplicate_job_name_fail_closed(self):
        js=jobs();js += [js[1]]
        self.assertFalse(reuse.reuse_lanes(js,101,MERGE)["jvm"])

    def test_all_three_shards_required(self):
        for name in reuse.LANES["web"]:
            self.assertFalse(reuse.reuse_lanes([j for j in jobs() if j["name"]!=name],101,MERGE)["web"])

    def test_android_reuse_only_step_never_reusable(self):
        js=jobs(); android=next(j for j in js if j["name"] == reuse.LANES["android"][0])
        android["steps"] = [dict(name="Use verified exact prior Android device evidence", status="completed", conclusion="success")]
        self.assertFalse(reuse.reuse_lanes(js,101,MERGE)["android"])

    def test_android_missing_skipped_duplicate_actual_steps(self):
        for mutation in ("missing", "skipped", "duplicate"):
            js=jobs(); android=next(j for j in js if j["name"] == reuse.LANES["android"][0]); steps=android["steps"]
            if mutation == "missing": steps.pop()
            elif mutation == "skipped": steps[-1]["conclusion"]="skipped"
            else: steps.append(steps[0])
            self.assertFalse(reuse.reuse_lanes(js,101,MERGE)["android"])

    def test_wrong_reported_attempt_rejected(self):
        js=jobs(); js[1]["run_attempt"]=2
        self.assertFalse(reuse.reuse_lanes(js,101,MERGE,1)["jvm"])

    def test_api_pinned_attempt(self):
        with patch.object(reuse, "gh", side_effect=[[{"workflow_runs":[run()]}],[{"jobs":jobs()}]]) as gh:
            proof, lanes=reuse.resolve("owner/repo",44,HEAD,MERGE,102)
        self.assertEqual(proof,(101,1)); self.assertTrue(all(lanes.values()))
        self.assertIn("/runs/101/attempts/1/jobs", gh.call_args_list[1].args[0])

if __name__ == "__main__": unittest.main()
