import importlib.util
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("ci_reuse", ROOT / "scripts/ci-reuse.py")
ci_reuse = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(ci_reuse)

HEAD, MERGE = "a" * 40, "b" * 40


def run(run_id, head=HEAD, base="main", number=7):
    return {"id": run_id, "head_sha": head, "created_at": f"2026-01-01T00:00:{run_id:02d}Z",
            "pull_requests": [{"number": number, "head": {"sha": head}, "base": {"ref": base}}]}


def jobs(conclusions, merge=MERGE):
    marker = {"name": f"Tested PR merge [sha={merge}]", "conclusion": "success"}
    result = [{"name": "Select jobs for this change", "conclusion": "success", "steps": [marker]}]
    result += [{"name": name, "conclusion": value} for name, value in conclusions.items()]
    return {"total_count": len(result), "jobs": result}


def lanes(**results):
    return {name: value for lane, value in results.items() for name in ci_reuse.LANES[lane]}


def find(runs, job_sets):
    def api(endpoint):
        if "/workflows/" in endpoint:
            return {"workflow_runs": runs}
        return job_sets[int(endpoint.split("/runs/")[1].split("/")[0])]
    return ci_reuse.find(api, "o/r", 7, HEAD, "main", 99)


class ReuseTest(unittest.TestCase):
    def test_reuses_passed_lanes_with_the_merge_actually_tested(self):
        found = find([run(1)], {1: jobs(lanes(jvm="success", web="success", ios="skipped"))})
        self.assertEqual({"jvm": f"run=1 merge={MERGE}", "web": f"run=1 merge={MERGE}"}, found)

    def test_one_missing_or_cancelled_job_keeps_the_lane_running(self):
        partial = lanes(web="success")
        partial[ci_reuse.LANES["web"][0]] = "cancelled"
        partial[ci_reuse.LANES["jvm"][0]] = "success"
        self.assertEqual({}, find([run(1)], {1: jobs(partial)}))

    def test_newer_failure_beats_older_success(self):
        found = find([run(1), run(2)], {1: jobs(lanes(android="success")),
                                        2: jobs(lanes(android="failure"))})
        self.assertEqual({}, found)

    def test_skipped_newer_run_falls_through_to_older_evidence(self):
        found = find([run(1), run(2)], {1: jobs(lanes(android="success")),
                                        2: jobs(lanes(android="skipped"))})
        self.assertEqual({"android": f"run=1 merge={MERGE}"}, found)

    def test_ignores_other_head_base_pr_and_the_current_run(self):
        runs = [run(1, head="c" * 40), run(2, base="other"), run(3, number=8), run(99)]
        self.assertEqual({}, find(runs, {}))

    def test_requires_a_tested_merge_marker(self):
        payload = jobs(lanes(android="success"))
        payload["jobs"][0]["steps"] = []
        self.assertEqual({}, find([run(1)], {1: payload}))

    def test_lane_names_match_the_workflow(self):
        workflow = (ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8")
        for name in ci_reuse.LANES["jvm"] + ci_reuse.LANES["android"] + ci_reuse.LANES["ios"]:
            self.assertIn(f"name: {name}\n", workflow)
        for name in ci_reuse.LANES["web"]:
            self.assertIn('"label":"%s"' % name.split("(", 1)[1][:-1], workflow)


if __name__ == "__main__":
    unittest.main()
