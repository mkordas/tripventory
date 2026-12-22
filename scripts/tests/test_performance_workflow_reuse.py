"""Exercise the hosted performance Ready reuse predicate against GitHub-shaped evidence."""
import itertools
import json
import os
import shlex
from pathlib import Path
import shutil
import subprocess
import tempfile
import textwrap
import unittest

WORKFLOW = Path(__file__).resolve().parents[2] / ".github/workflows/performance.yml"
MERGE = "b" * 40
HEAD = "a" * 40
PR = 477


@unittest.skipUnless(shutil.which("jq"), "workflow fixture requires jq")
class PerformanceWorkflowReuseTest(unittest.TestCase):
    def run_reuse(self, steps, conclusion="success", head=HEAD, pr=PR):
        source = WORKFLOW.read_text(encoding="utf-8")
        # Read exactly the configured shell step, not a second predicate used only by tests.
        shell = source.split("        id: reuse\n", 1)[1].split("      - uses: actions/checkout", 1)[0].split("        run: |\n", 1)[1]
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            history, jobs, output = (root / name for name in ("history", "jobs", "output"))
            history.write_text(json.dumps({"workflow_runs": [{
                "id": 8, "run_attempt": 2, "conclusion": conclusion,
                "pull_requests": [{"number": pr, "head": {"sha": head}}],
            }]}))
            jobs.write_text(json.dumps({"jobs": [{"steps": steps}]}))
            mock = 'gh() { if [[ "$2" == "--paginate" ]]; then cat "$HISTORY"; else [[ "$2" == */attempts/2/jobs ]] && cat "$JOBS"; fi; }'
            result = subprocess.run(
                ["bash", "-ec", mock + "\n" + textwrap.dedent(shell)],
                env=dict(os.environ, GITHUB_SHA=MERGE, HEAD_SHA=HEAD, PR=str(PR),
                         GITHUB_REPOSITORY="mkordas/tripventory",
                         GITHUB_OUTPUT=str(output), HISTORY=str(history), JOBS=str(jobs)),
                capture_output=True, text=True, timeout=5,
            )
            self.assertEqual(0, result.returncode, result.stderr)
            return output.read_text() if output.exists() else ""

    def test_exact_paired_product_or_completed_calibration_can_be_reused(self):
        for name in ("Complete paired performance comparison", "Complete benchmark calibration only"):
            with self.subTest(name=name):
                self.assertEqual("passed=true\n", self.run_reuse([
                    {"name": f"{name} [merge={MERGE}]", "conclusion": "success"},
                ]))

    def test_only_exact_successful_scope_receipt_is_reused(self):
        for merge, outcome, expected in (
            (MERGE, "success", "passed=true\n"),
            ("c" * 40, "success", ""),
            (MERGE, "skipped", ""),
            (MERGE, "failure", ""),
        ):
            with self.subTest(merge=merge, outcome=outcome):
                self.assertEqual(expected, self.run_reuse([
                    {"name": f"Complete benchmark scope only [merge={merge}]", "conclusion": outcome},
                ]))

    def test_guard_only_wrong_revision_or_unsuccessful_proof_does_not_skip(self):
        name = "Complete benchmark calibration only"
        for step, run_state, head, pr in (
            ({"name": "Select benchmark scope from exact trees", "conclusion": "success"}, "success", HEAD, PR),
            ({"name": f"{name} [merge={'c' * 40}]", "conclusion": "success"}, "success", HEAD, PR),
            ({"name": f"{name} [merge={MERGE}]", "conclusion": "skipped"}, "success", HEAD, PR),
            ({"name": f"{name} [merge={MERGE}]", "conclusion": "success"}, "failure", HEAD, PR),
            ({"name": f"{name} [merge={MERGE}]", "conclusion": "success"}, "success", "c" * 40, PR),
            ({"name": f"{name} [merge={MERGE}]", "conclusion": "success"}, "success", HEAD, PR + 1),
        ):
            with self.subTest(step=step, run_state=run_state, head=head, pr=pr):
                self.assertEqual("", self.run_reuse([step], conclusion=run_state, head=head, pr=pr))

class CalibrationProofProducerTest(unittest.TestCase):
    def test_only_successful_calibration_without_product_comparison_can_publish_proof(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        steps = source.split("\n      - ")
        calibration = next(step for step in steps if "\n        id: calibration\n" in step)
        producer = next(step for step in steps if step.startswith("name: Complete benchmark calibration only "))
        self.assertIn("steps.scope.outputs.calibrate == 'true'", calibration)
        self.assertNotIn("continue-on-error:", calibration)
        self.assertLess(steps.index(calibration), steps.index(producer))

        # Parse the workflow's small conjunction instead of reproducing its policy in a stub.
        condition = producer.split("\n        if: >-\n", 1)[1].split("\n        run:", 1)[0]
        clauses = [shlex.split(part.strip()) for part in condition.split("&&")]
        self.assertTrue(all(len(clause) == 3 and clause[1] in {"==", "!="} for clause in clauses))
        keys = (
            "steps.reuse.outputs.passed",
            "steps.calibration.outcome",
            "steps.scope.outputs.selected",
        )
        self.assertEqual(set(keys), {clause[0] for clause in clauses})

        for reused, outcome, selected in itertools.product(
            ("", "true"), ("success", "failure", "skipped"), ("", "false", "true")
        ):
            with self.subTest(reused=reused, outcome=outcome, selected=selected):
                values = dict(zip(keys, (reused, outcome, selected)))
                eligible = all((values[field] == target) == (op == "==") for field, op, target in clauses)
                self.assertEqual(not reused and outcome == "success" and selected == "false", eligible)


class ScopeOnlyProofProducerTest(unittest.TestCase):
    def test_receipt_requires_verified_non_applicability(self):
        steps = WORKFLOW.read_text(encoding="utf-8").split("\n      - ")
        scope = next(step for step in steps if "\n        id: scope\n" in step)
        compare = next(step for step in steps if step.startswith("name: Compare exact base"))
        producer = next(step for step in steps if step.startswith("name: Complete benchmark scope only "))
        self.assertLess(steps.index(scope), steps.index(compare))
        self.assertLess(steps.index(compare), steps.index(producer))
        self.assertNotIn("continue-on-error:", compare)
        predicate = producer.split("\n        if: >-\n", 1)[1].split("\n        run:", 1)[0]
        clauses = [shlex.split(part.strip()) for part in predicate.split("&&")]
        self.assertTrue(all(len(clause) == 3 and clause[1] in {"==", "!="} for clause in clauses))
        keys = (
            "steps.reuse.outputs.passed",
            "steps.scope.outputs.selected",
            "steps.scope.outputs.calibrate",
            "steps.scope.outcome",
        )
        self.assertEqual(set(keys), {clause[0] for clause in clauses})
        for reused, selected, calibrate, outcome in itertools.product(
            ("", "true"), ("", "false", "true"), ("", "false", "true"), ("success", "failure", "skipped")
        ):
            with self.subTest(reused=reused, selected=selected, calibrate=calibrate, outcome=outcome):
                values = dict(zip(keys, (reused, selected, calibrate, outcome)))
                eligible = all((values[field] == target) == (op == "==") for field, op, target in clauses)
                self.assertEqual(not reused and selected == "false" and calibrate == "false" and outcome == "success", eligible)

    def test_shallow_merge_proves_exact_scope_without_materializing_the_baseline(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        steps = source.split("\n      - ")
        tested_base = next(step for step in steps if "\n        id: tested-base\n" in step)
        prepare = next(step for step in steps if step.startswith("name: Prepare exact baseline"))
        compare = next(step for step in steps if step.startswith("name: Compare exact base"))
        base_shell = textwrap.dedent(tested_base.split("        run: |\n", 1)[1])
        prepare_shell = textwrap.dedent(prepare.split("        run: |\n", 1)[1])
        self.assertIn("fetch-depth: 2", source)
        self.assertIn("steps.scope.outputs.selected == 'true'", compare)
        self.assertLess(compare.index('reset --hard "$BASE_SHA"'), compare.index("--affected"))
        scripts = WORKFLOW.parents[2] / "scripts"
        for path, should_compare in [
            ("docs/agent/DOMAIN_RULES.md", False),
            ("scripts/unknown-impact-input.py", True),
        ]:
            with self.subTest(path=path), tempfile.TemporaryDirectory() as temp:
                root = Path(temp)
                upstream, candidate = root / "upstream", root / "candidate"
                upstream.mkdir()

                def git(repo, *args):
                    return subprocess.check_output(
                        ["git", "-C", repo, *args], text=True, stderr=subprocess.PIPE,
                    ).strip()

                git(upstream, "init", "--quiet", "-b", "base")
                git(upstream, "config", "user.name", "Fixture")
                git(upstream, "config", "user.email", "fixture@example.test")
                git(upstream, "config", "commit.gpgsign", "false")
                (upstream / "scripts").mkdir()
                shutil.copyfile(scripts / "pr-screenshots.py", upstream / "scripts/pr-screenshots.py")
                views = upstream / "scripts/screenshot-views"
                views.mkdir()
                (views / "fixture.json").write_text(json.dumps({
                    "checkpoints": [["fixture", "desktop"]], "paths": [],
                }))
                git(upstream, "add", ".")
                git(upstream, "commit", "-qm", "root")
                (upstream / "base.txt").write_text("baseline")
                git(upstream, "add", ".")
                git(upstream, "commit", "-qm", "base")
                base = git(upstream, "rev-parse", "HEAD")
                git(upstream, "switch", "-qc", "candidate")
                changed = upstream / path
                changed.parent.mkdir(parents=True, exist_ok=True)
                changed.write_text("changed")
                git(upstream, "add", ".")
                git(upstream, "commit", "-qm", path)
                head = git(upstream, "rev-parse", "HEAD")
                git(upstream, "switch", "-q", "base")
                git(upstream, "merge", "--no-ff", "-qm", "synthetic merge", "candidate")
                merge = git(upstream, "rev-parse", "HEAD")
                git(root, "clone", "--quiet", "--depth", "2", upstream.as_uri(), str(candidate))
                self.assertEqual("true", git(candidate, "rev-parse", "--is-shallow-repository"))
                self.assertEqual(merge, git(candidate, "rev-parse", "HEAD"))
                output = root / "github-output"
                wrong = subprocess.run(
                    ["bash", "-ec", base_shell], cwd=candidate, capture_output=True,
                    env=dict(os.environ, HEAD_SHA=base, GITHUB_SHA=merge, GITHUB_OUTPUT=str(output)),
                )
                self.assertNotEqual(0, wrong.returncode)
                self.assertFalse(output.exists())
                resolved = subprocess.run(
                    ["bash", "-ec", base_shell], cwd=candidate, capture_output=True, text=True,
                    env=dict(os.environ, HEAD_SHA=head, GITHUB_SHA=merge, GITHUB_OUTPUT=str(output)),
                )
                self.assertEqual(0, resolved.returncode, resolved.stderr)
                self.assertEqual(f"sha={base}\n", output.read_text())
                subprocess.run(
                    ["bash", "-ec", prepare_shell], cwd=root, check=True, capture_output=True,
                    env=dict(os.environ, BASE_SHA=base),
                )
                baseline = root / "baseline"
                self.assertEqual(base, git(baseline, "rev-parse", "HEAD"))
                self.assertFalse((baseline / "base.txt").exists())
                result = root / "result"
                subprocess.run(
                    ["python3", scripts / "performance_compare.py", baseline, candidate, result, "--scope-only"],
                    check=True, capture_output=True,
                )
                scope = json.loads((result / "scope.json").read_text())
                self.assertEqual(should_compare, bool(scope["selected"]))
                self.assertEqual([path], scope["changed_paths"])
                if should_compare:
                    git(baseline, "reset", "--hard", base)
                    self.assertEqual("baseline", (baseline / "base.txt").read_text())
                    self.assertFalse((baseline / path).exists())
                else:
                    self.assertFalse((baseline / "base.txt").exists())
