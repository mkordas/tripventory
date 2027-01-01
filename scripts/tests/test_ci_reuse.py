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
    steps = {name: required for lane in ci_reuse.LANES.values() for name, required in lane.items()}
    result += [{"name": name, "conclusion": value,
                "steps": [{"name": step, "conclusion": value} for step in steps[name]]}
               for name, value in conclusions.items()]
    return {"total_count": len(result), "jobs": result}


def lanes(**results):
    return {name: value for lane, value in results.items() for name in ci_reuse.LANES[lane]}


def find(runs, job_sets, revision=None):
    def api(endpoint):
        if "/workflows/" in endpoint:
            return {"workflow_runs": runs}
        return job_sets[int(endpoint.split("/runs/")[1].split("/")[0])]
    return ci_reuse.find(api, "o/r", 7, HEAD, "main", 99, revision)


class ReuseTest(unittest.TestCase):
    def test_exact_draft_build_is_not_web_test_evidence(self):
        draft = dict(run(1), run_attempt=1)
        payload = jobs({"Build web E2E bundle": "success"})
        self.assertEqual({"backend_run": "1"}, find([draft], {1: payload}, MERGE))
        self.assertEqual({}, find([draft], {1: payload}, HEAD))
        self.assertEqual({}, find([dict(draft, run_attempt=2)], {1: payload}, MERGE))
        self.assertEqual({}, find([draft, run(2)], {1: payload, 2: jobs({})}, MERGE))
        payload["jobs"][1]["steps"][0]["conclusion"] = "skipped"
        self.assertEqual({}, find([draft], {1: payload}, MERGE))

    def test_reuses_passed_lanes_with_the_merge_actually_tested(self):
        found = find([run(1)], {1: jobs(lanes(jvm="success", web="success", ios="skipped"))})
        self.assertEqual({"jvm": f"run=1 merge={MERGE}", "web": f"run=1 merge={MERGE}"}, found)

    def test_web_reuse_requires_both_chromium_jobs(self):
        for shard in ("explore-journeys", "discovery"):
            partial = lanes(web="success")
            del partial[f"Web E2E (chromium / {shard})"]
            self.assertEqual({}, find([run(1)], {1: jobs(partial)}))

    def test_webkit_recovery_is_a_required_part_of_web_reuse(self):
        full = lanes(web="success")
        name = "Web E2E (chromium / discovery)"
        self.assertIn(name, full)
        for outcome in ("failure", "cancelled", "skipped", None):
            partial = dict(full, **{name: outcome})
            self.assertEqual({}, find([run(1)], {1: jobs(partial)}), outcome)
        missing = dict(full)
        del missing[name]
        self.assertEqual({}, find([run(1)], {1: jobs(missing)}))
        self.assertEqual({"web": f"run=1 merge={MERGE}"}, find([run(1)], {1: jobs(full)}))
        newer_failed = dict(full, **{name: "failure"})
        self.assertEqual({}, find([run(1), run(2)], {1: jobs(full), 2: jobs(newer_failed)}))
        for outcome in ("failure", "cancelled", "skipped", None):
            payload = jobs(full)
            steps = next(job for job in payload["jobs"] if job["name"] == name)["steps"]
            self.assertEqual(["Run PostGIS-backed web E2E", "Run WebKit recovery"], [s["name"] for s in steps])
            if outcome is None:
                steps.pop()
            else:
                steps[1]["conclusion"] = outcome
            self.assertEqual({}, find([run(1)], {1: payload}), outcome)

    def test_one_missing_or_cancelled_job_keeps_the_lane_running(self):
        partial = lanes(web="success")
        partial[list(ci_reuse.LANES["web"])[0]] = "cancelled"
        del partial["Web E2E (chromium / discovery)"]
        self.assertEqual({}, find([run(1)], {1: jobs(partial)}))

    def test_legacy_or_incomplete_jvm_job_cannot_replace_combined_verification(self):
        payload = jobs(lanes(jvm="success"))
        job = payload["jobs"][1]
        self.assertEqual("JVM, shared, Compose and backend", job["name"])
        job["name"] = "JVM, shared, Compose and profiled backend packages"
        self.assertEqual({}, find([run(1)], {1: payload}))
        job["name"] = "JVM, shared, Compose and backend"
        job["steps"][0]["conclusion"] = "skipped"
        self.assertEqual({}, find([run(1)], {1: payload}))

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

    def test_a_green_job_whose_test_step_did_not_run_is_not_evidence(self):
        for mutation in ("missing", "skipped"):
            payload = jobs(lanes(android="success"))
            steps = payload["jobs"][1]["steps"]
            if mutation == "missing":
                steps.pop()
            else:
                steps[-1]["conclusion"] = "skipped"
            self.assertEqual({}, find([run(1)], {1: payload}), mutation)

    def test_duplicate_job_names_are_not_evidence(self):
        payload = jobs(lanes(android="success"))
        payload["jobs"].append(payload["jobs"][1])
        payload["total_count"] += 1
        self.assertEqual({}, find([run(1)], {1: payload}))

    def test_ambiguous_or_adverse_newer_result_cannot_reuse_older_green(self):
        older = jobs(lanes(android="success"))
        for conclusion in ("action_required", "startup_failure", "stale", None):
            newer = jobs(lanes(android=conclusion))
            self.assertEqual({}, find([run(1), run(2)], {1: older, 2: newer}), conclusion)
        newer = jobs(lanes(android="success"))
        newer["jobs"].append(dict(newer["jobs"][1], conclusion="failure"))
        newer["total_count"] += 1
        self.assertEqual({}, find([run(1), run(2)], {1: older, 2: newer}))

    def test_ambiguous_test_step_or_failed_selector_cannot_reuse_older_green(self):
        older = jobs(lanes(android="success"))
        for mutate in ("duplicate", "selector", "marker", "duplicate-marker", "cancelled-failure"):
            newer = jobs(lanes(android="success"))
            if mutate == "duplicate":
                newer["jobs"][1]["steps"].append(
                    dict(newer["jobs"][1]["steps"][1], conclusion="failure"))
            elif mutate == "selector":
                newer["jobs"][0]["conclusion"] = "failure"
            elif mutate == "marker":
                marker = newer["jobs"][0]["steps"].pop()
                newer["jobs"][1]["steps"].append(marker)
            elif mutate == "duplicate-marker":
                newer["jobs"][0]["steps"].append(
                    dict(newer["jobs"][0]["steps"][0], conclusion="failure"))
            else:
                newer["jobs"][1]["conclusion"] = "cancelled"
                newer["jobs"][1]["steps"][-1]["conclusion"] = "failure"
            self.assertEqual({}, find([run(1), run(2)], {1: older, 2: newer}), mutate)

    def test_job_and_step_names_match_the_workflow(self):
        workflow = (ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8")
        for required in ci_reuse.LANES.values():
            for name, steps in required.items():
                if name.startswith("Web E2E ("):
                    self.assertIn('"label":"%s"' % name.split("(", 1)[1][:-1], workflow)
                else:
                    self.assertIn(f"name: {name}\n", workflow)
                for step in steps:
                    self.assertIn(f"name: {step}\n", workflow)


if __name__ == "__main__":
    unittest.main()
