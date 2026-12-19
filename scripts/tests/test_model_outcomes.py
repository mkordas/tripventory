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


def commit(sha, subject, parents=1):
    return {"sha": sha, "commit": {"message": subject + "\n\nbody"}, "parents": [{}] * parents}


def run(conclusion="success", status="completed"):
    return {"status": status, "conclusion": conclusion}


class ModelOutcomesTest(unittest.TestCase):
    def test_claim_block_is_parsed_strictly(self):
        self.assertEqual("glm-5.3", M["parse_claim"]("Intro\n\n" + CLAIM + "\n\nMore")["model"])
        self.assertIsNone(M["parse_claim"]("no claim"))
        self.assertIsNone(M["parse_claim"](CLAIM.replace("- tier: `low`", "- tier: low")))
        self.assertIsNone(M["parse_claim"](None))

    def test_pushes_count_heads_after_the_claim_and_skip_merges(self):
        commits = [
            commit("c0", "chore(workflow): claim TV-7 (TV-7)"),
            commit("c1", "feat(x): part one (TV-7)"),  # same push as c2: no check runs of its own
            commit("c2", "feat(x): part two (TV-7)"),
            commit("m1", "Merge branch 'main'", parents=2),
            commit("c3", "fix(x): address review (TV-7)"),
        ]
        checks = {"c0": [run()], "c2": [run(), run("skipped")], "m1": [run()], "c3": [run()]}
        self.assertEqual((True, 1), M["pushes"](commits, lambda sha: checks.get(sha, [])))
        checks["c2"] = [run(), run("failure")]
        self.assertEqual((False, 1), M["pushes"](commits, lambda sha: checks.get(sha, [])))
        checks["c2"] = [run(), run(None, "in_progress")]
        self.assertEqual((False, 1), M["pushes"](commits, lambda sha: checks.get(sha, [])))
        self.assertEqual((None, 0), M["pushes"](commits[:1], lambda sha: checks.get(sha, [])))

    def test_first_pass_needs_a_merge_a_green_first_head_and_no_fix_push(self):
        pr = {"number": 1, "title": "feat(x): thing (TV-7)", "created_at": "2026-12-01T00:00:00Z",
              "merged_at": "2026-12-01T06:00:00Z"}
        claim = M["parse_claim"](CLAIM)
        good = M["outcome"](pr, claim, True, 0, (1.40, 4.40))
        self.assertTrue(good["first_pass"])
        self.assertEqual("TV-7", good["ticket"])
        self.assertEqual(6.0, good["hours_to_merge"])
        self.assertAlmostEqual(1.252, good["cost"])  # 0.8 M x 1.40 + 30 K x 4.40, in USD
        self.assertFalse(M["outcome"](pr, claim, True, 1, (1.40, 4.40))["first_pass"])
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
