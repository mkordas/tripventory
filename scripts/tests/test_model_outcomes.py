"""Model outcome report: claim parsing, push counting, cost estimate and grouping, with no network."""
from pathlib import Path
import runpy
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "model-outcomes.py"
M = runpy.run_path(str(SCRIPT))
CLAIM = "\n".join([
    "## Claim metadata", "- agent: `claude-code`", "- model: `glm-5.3`", "- tier: `low`",
    "- reasoning_effort: `high`", "- session_id: `tv-claim-" + "a" * 32 + "`",
])


def commit(sha, subject, parents=1, date="2026-12-01T00:00:00Z"):
    return {"sha": sha, "commit": {"message": subject + "\n\nbody", "committer": {"date": date}},
            "parents": [{}] * parents}


def run(conclusion="success", status="completed"):
    return {"status": status, "conclusion": conclusion}


class ModelOutcomesTest(unittest.TestCase):
    def test_versioned_sonnet_claims_keep_a_price(self):
        table = {"claude-sonnet": (2.0, 10.0)}
        self.assertEqual((2.0, 10.0), M["price_for"](table, "claude-sonnet-5-5"))
        self.assertIsNone(M["price_for"](table, "claude-opus-4-6"))

    def test_claim_block_is_parsed_strictly(self):
        self.assertEqual("glm-5.3", M["parse_claim"]("Intro\n\n" + CLAIM + "\n\nMore")["model"])
        self.assertIsNone(M["parse_claim"]("no claim"))
        self.assertIsNone(M["parse_claim"](CLAIM.replace("- tier: `low`", "- tier: low")))
        self.assertIsNone(M["parse_claim"](None))

    def test_only_a_push_after_a_red_head_or_requested_changes_is_a_fix(self):
        commits = [
            commit("c0", "chore(workflow): claim TV-7 (TV-7)", date="2026-12-01T01:00:00Z"),
            commit("c1", "feat(x): part one (TV-7)", date="2026-12-01T02:00:00Z"),  # same push as c2
            commit("c2", "feat(x): part two (TV-7)", date="2026-12-01T02:10:00Z"),
            commit("m1", "Merge branch 'main'", parents=2, date="2026-12-01T03:00:00Z"),
            commit("c3", "docs(status): record evidence (TV-7)", date="2026-12-01T04:00:00Z"),
        ]
        checks = {"c0": [run()], "c2": [run(), run("skipped")], "m1": [run()], "c3": [run("cancelled")]}
        look = lambda sha: checks.get(sha, [])
        # Draft progress, a merge of main and a status commit on a green branch are not fixes.
        self.assertEqual((True, 0), M["pushes"](commits, look))
        checks["c2"] = [run(), run("failure")]
        self.assertEqual((False, 1), M["pushes"](commits, look))  # m1 follows a red head
        checks["c2"] = [run(), run(None, "in_progress")]
        self.assertEqual((True, 0), M["pushes"](commits, look))  # unfinished is not red
        review = [{"state": "CHANGES_REQUESTED", "submitted_at": "2026-12-01T03:30:00Z"}]
        self.assertEqual((False, 1), M["pushes"](commits, look, review))  # c3 answers the review
        approved = [{"state": "APPROVED", "submitted_at": "2026-12-01T03:30:00Z"}]
        self.assertEqual((True, 0), M["pushes"](commits, look, approved))
        self.assertEqual((True, 0), M["pushes"](commits[:1], look))  # abandoned after the claim
        self.assertIsNone(M["pushes"](commits[1:], look))  # no claim commit: not measurable

    def test_merge_without_observed_post_claim_ci_is_not_classified(self):
        commits = [commit("c0", "chore(workflow): claim TV-7 (TV-7)"),
                   commit("c1", "feat(x): thing (TV-7)")]
        for checks in ({}, {"c0": [run()]}, {"c1": [run("cancelled"), run("skipped")]}):
            with self.subTest(checks=checks):
                lookup = lambda sha: checks.get(sha, [])
                self.assertIsNone(M["pushes"](commits, lookup, require_observed=True))
                self.assertEqual((True, 0), M["pushes"](commits, lookup))  # abandoned attempt retained
        for result, clean in (("success", True), ("failure", False)):
            self.assertEqual((clean, 0), M["pushes"](
                commits, lambda sha: [run(result)] if sha == "c1" else [], require_observed=True))

    def test_collect_pages_commits_and_skips_unmeasurable_claims(self):
        claimed = [commit("c0", "chore(workflow): claim TV-7 (TV-7)")] + [
            commit(f"c{i}", f"feat(x): step {i} (TV-7)") for i in range(1, 120)]
        pr = {"number": 5, "title": "feat(x): thing (TV-7)", "body": CLAIM, "created_at": "2026-12-10T00:00:00Z",
              "merged_at": "2026-12-10T05:00:00Z", "updated_at": "2026-12-10T05:00:00Z"}
        legacy = dict(pr, number=6)
        calls = []

        def fake(path):
            calls.append(path)
            if path.startswith("repos/o/r/pulls?"):
                return [pr, legacy] if "page=1" in path else []
            if path.startswith("repos/o/r/pulls/5/commits"):
                return claimed[:100] if path.endswith("page=1") else claimed[100:]
            if path.startswith("repos/o/r/pulls/6/commits"):
                return [commit("x1", "feat(x): no claim (TV-7)")]
            if "/reviews" in path:
                return []
            sha = path.split("/commits/")[1].split("/")[0]
            return {"check_runs": [run()] if sha in ("c0", "c119", "x1") else []}

        M["collect"].__globals__["gh"] = fake
        try:
            from datetime import datetime, timezone
            rows, skipped = M["collect"]("o/r", datetime(2026, 12, 1, tzinfo=timezone.utc), {})
        finally:
            M["collect"].__globals__["gh"] = M["gh"]
        self.assertEqual(1, skipped)
        self.assertEqual([(5, True, 0)], [(r["pr"], r["first_pass"], r["extra_pushes"]) for r in rows])
        self.assertIn("repos/o/r/pulls/5/commits?per_page=100&page=2", calls)

    def test_first_pass_needs_a_merge_and_a_clean_history(self):
        pr = {"number": 1, "title": "feat(x): thing (TV-7)", "created_at": "2026-12-01T00:00:00Z",
              "merged_at": "2026-12-01T06:00:00Z"}
        claim = M["parse_claim"](CLAIM)
        good = M["outcome"](pr, claim, True, 0, (1.40, 4.40))
        self.assertTrue(good["first_pass"])
        self.assertEqual("TV-7", good["ticket"])
        self.assertEqual(6.0, good["hours_to_merge"])
        self.assertAlmostEqual(1.252, good["cost"])  # 0.8 M x 1.40 + 30 K x 4.40, in USD
        self.assertAlmostEqual(1.878, M["outcome"](pr, claim, False, 1, (1.40, 4.40))["cost"])
        self.assertFalse(M["outcome"](pr, claim, False, 0, (1.40, 4.40))["first_pass"])
        abandoned = M["outcome"](dict(pr, merged_at=None), claim, True, 0, (1.40, 4.40))
        self.assertFalse(abandoned["first_pass"])
        self.assertIsNone(abandoned["hours_to_merge"])

    def test_abandoned_attempts_raise_the_cost_of_each_merge(self):
        rows = [
            {"ticket": "TV-7", "model": "glm-5.3", "effort": "high", "merged": True, "first_pass": True,
             "extra_pushes": 0, "hours_to_merge": 2.0, "cost": 1.0},
            {"ticket": "TV-8", "model": "glm-5.3", "effort": "high", "merged": False, "first_pass": False,
             "extra_pushes": 2, "hours_to_merge": None, "cost": 2.0},
        ]
        (group,) = M["aggregate"](rows, {"TV-7": "code", "TV-8": "code"})
        self.assertEqual(("code", 2, 1, 0.5, 3.0), (group["profile"], group["attempts"], group["merged"],
                                                    group["first_pass_rate"], group["est_usd_per_merged_pr"]))

    def test_every_claim_model_in_the_guide_has_a_price_and_every_run_line_a_profile(self):
        guide = (M["ROOT"] / "docs/agent/MODEL_GUIDE.md").read_text(encoding="utf-8")
        table = guide.split("<!-- models:start -->", 1)[1].split("<!-- models:end -->", 1)[0]
        claim_ids = {line.split("`")[1] for line in table.splitlines() if line.count("`") >= 2}
        self.assertTrue(claim_ids)
        self.assertEqual(claim_ids, set(M["prices"](guide)))
        found = M["profiles"]((M["ROOT"] / "docs/implementation/NEXT_BACKLOG.md").read_text(encoding="utf-8"))
        self.assertEqual("code", found["TV-1079"])


if __name__ == "__main__":
    unittest.main()
