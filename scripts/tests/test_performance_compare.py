from contextlib import redirect_stdout
import importlib.util
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location(
    "performance_compare", Path(__file__).resolve().parents[1] / "performance_compare.py")
perf = importlib.util.module_from_spec(spec)
spec.loader.exec_module(perf)


class VerdictTest(unittest.TestCase):
    @patch.dict(perf.os.environ, {"GITHUB_ACTIONS": "true", "GITHUB_WORKFLOW": "Continuous performance comparison"})
    def test_hosted_overview_budget(self):
        for metric in ("overview.all.p95", "overview.year.p95", "overview.era.p95"):
            self.assertEqual("within budget", perf.budget_verdict([49] * 4, [59.99] * 4, metric))
            self.assertEqual("NEW BUDGET BREACH", perf.budget_verdict([59] * 6, [60] * 5 + [59], metric))
            self.assertEqual("60 ms misses: base 4/4, PR 0/4", perf.budget_verdict([60] * 4, [59] * 4, metric))
        self.assertEqual("NEW BUDGET BREACH", perf.budget_verdict([49] * 4, [50] * 4, "logbook.first.p95"))
        with patch.dict(perf.os.environ, {}, clear=True):
            self.assertEqual("NEW BUDGET BREACH", perf.budget_verdict([49] * 4, [50] * 4, "overview.all.p95"))

    def test_confirmed_regression(self):
        self.assertEqual("REGRESSION", perf.verdict([10, 11, 9, 10], [15, 16, 14, 15])[0])

    def test_majority_confirmation(self):
        self.assertEqual("REGRESSION", perf.verdict([10] * 4, [15, 15, 15, 10])[0])
        self.assertEqual("REGRESSION", perf.verdict([10] * 6, [15, 15, 15, 15, 15, 10])[0])
        self.assertEqual("INCONCLUSIVE", perf.verdict([10] * 6, [15, 15, 15, 15, 10, 10])[0])

    def test_single_noisy_run_does_not_block(self):
        self.assertEqual("INCONCLUSIVE", perf.verdict([10] * 4, [20, 10, 10, 10])[0])

    def test_tiny_absolute_delta_does_not_block(self):
        self.assertEqual("INCONCLUSIVE", perf.verdict([0.1] * 4, [0.2] * 4)[0])

    def test_warning_and_improvement(self):
        self.assertEqual("WARNING", perf.verdict([10] * 4, [12] * 4)[0])
        self.assertEqual("OK", perf.verdict([10] * 4, [8] * 4)[0])

    def test_exact_threshold_not_blocking(self):
        self.assertEqual("WARNING", perf.verdict([10] * 4, [13] * 4)[0])

    def test_incomplete_pairs(self):
        with self.assertRaises(ValueError):
            perf.verdict([10], [20])


class BudgetTest(unittest.TestCase):
    def test_confirmed_new_breach(self):
        self.assertEqual("NEW BUDGET BREACH", perf.budget_verdict([49] * 4, [50] * 4))

    def test_existing_breach_remains_visible_without_new_failure(self):
        self.assertEqual("50 ms misses: base 4/4, PR 1/4",
                         perf.budget_verdict([52, 50.5, 51, 52], [48, 47, 51, 49]))

    def test_noisy_and_clear_budget(self):
        self.assertEqual("50 ms misses: base 0/4, PR 1/4",
                         perf.budget_verdict([49] * 4, [51, 49, 48, 49]))
        self.assertEqual("within budget", perf.budget_verdict([49] * 4, [49] * 4))


class ComparisonTest(unittest.TestCase):
    def test_incomplete_baseline_never_reports_a_passing_comparison(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            base, pr, output = (root / side for side in ("base", "pr", "output"))
            paths = [source for source, *_ in perf.BENCHMARKS.values()]
            for root_dir in (base, pr):
                for source in paths:
                    path = root_dir / source
                    path.parent.mkdir(parents=True, exist_ok=True)
                    path.write_text("test harness")
            metrics = {name: 10.0 for _, _, _, names in perf.BENCHMARKS.values() for name in names}
            for missing, changed, expected in ((None, False, 0), (base, False, 1),
                                                (base, True, 2), (pr, True, 1)):
                with self.subTest(missing=missing, changed=changed):
                    (pr / paths[0]).write_text("new harness" if changed else "test harness")
                    # compare overlays the candidate harness; reset the fixture for each run.
                    (base / paths[0]).write_text("test harness")
                    with patch.object(perf, "revision", return_value="a" * 40), \
                         patch.object(perf, "execute", side_effect=lambda side, _, selected: (
                             ({}, ["missing benchmark"]) if side == missing else (metrics, []))), \
                         redirect_stdout(io.StringIO()) as logs:
                        self.assertEqual(expected, perf.compare(base, pr, output))
                    report = (output / "summary.md").read_text()
                    if missing == base:
                        self.assertNotIn("| Metric |", report)
                    self.assertEqual(expected == 2, "BASELINE_NOT_COMPARABLE" in report)
                    self.assertEqual(expected == 2, "BASELINE_NOT_COMPARABLE" in logs.getvalue())


    def test_candidate_kotlin_compile_failure_stops_remaining_pairs(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            base, pr, output = (root / side for side in ("base", "pr", "output"))
            suite = perf.BENCHMARKS["backend"]
            for side in (base, pr):
                fixture = side / suite[0]
                fixture.parent.mkdir(parents=True)
                fixture.write_text("test harness")

            def execute(side, destination, selected):
                if side == pr:
                    destination.mkdir(parents=True)
                    (destination / "gradle.log").write_text("> Task :backend:compileTestKotlin FAILED\n")
                    return {}, ["Gradle exit 1"]
                return {name: 10.0 for name in suite[3]}, []

            with patch.object(perf, "revision", return_value="a" * 40), \
                 patch.object(perf, "execute", side_effect=execute) as run, \
                 redirect_stdout(io.StringIO()):
                self.assertEqual(1, perf.compare(base, pr, output, {"backend"}))
            self.assertEqual(2, run.call_count)
            self.assertIn("Stopped after the first candidate Kotlin compile failure",
                          (output / "summary.md").read_text())
            self.assertTrue((output / "pair-1-pr" / "gradle.log").is_file())


class ScopeTest(unittest.TestCase):
    def test_ci_status_reader_does_not_select_product_benchmarks(self):
        reader, fixture = "scripts/wait-ci.py", "scripts/tests/test_wait_ci.py"
        for paths in ([reader], [fixture], [reader, fixture]):
            self.assertEqual(set(), perf.select_benchmarks(paths))
        self.assertEqual({"backend"}, perf.select_benchmarks([reader, fixture, "backend/src/main/Query.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks([reader, "shared/src/commonMain/Index.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks([reader, "scripts/wait-ci-experimental.py"]))

    def test_static_readers_and_literal_fixture_test_do_not_select_runtime_benchmarks(self):
        paths = [
            "scripts/ci-failures.py",
            "scripts/tests/test_ci_failures.py",
            "scripts/tests/test_local_country_fixture_ids.py",
            "scripts/tests/test_privacy_scan.py",
            "scripts/test-claim-integration.sh",
            "scripts/tests/test_next_packet.py",
        ]
        for path in paths:
            with self.subTest(path=path):
                self.assertEqual(set(), perf.select_benchmarks([path]))
        self.assertEqual(set(), perf.select_benchmarks(paths))
        self.assertEqual({"backend"}, perf.select_benchmarks(paths + ["backend/src/main/Query.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["scripts/test-unknown.py"]))

    def test_protected_main_preview_admission_does_not_select_product_benchmarks(self):
        paths = ["scripts/preview-main-preflight.sh", "scripts/preview-main-admission.sh",
                 "scripts/tests/test_preview_main_admission.py"]
        for exact in ([paths[0]], [paths[1]], [paths[2]], paths):
            self.assertEqual(set(), perf.select_benchmarks(exact))
        self.assertEqual({"backend"}, perf.select_benchmarks(paths + ["backend/src/main/Query.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["shared/src/commonMain/Index.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["scripts/preview-main-experimental.sh"]))

    def test_merge_matrix_diagnostics_do_not_select_product_benchmarks(self):
        diagnostic = "scripts/pr-merge-matrix.py"
        fixture = "scripts/tests/test_pr_merge_matrix.py"
        paths = [diagnostic, fixture, "docs/agent/PR_MERGE_MATRIX.md"]
        for exact in ([diagnostic], [fixture], paths):
            self.assertEqual(set(), perf.select_benchmarks(exact))
        self.assertEqual({"backend"}, perf.select_benchmarks(paths + ["backend/src/main/Query.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["shared/src/commonMain/Index.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["scripts/pr-merge-matrix-extra.py"]))

    def test_browser_launcher_changes_do_not_select_product_benchmarks(self):
        paths = ["scripts/run-web-e2e.sh", "scripts/tests/test_run_web_e2e.py"]
        self.assertEqual(set(), perf.select_benchmarks(paths))
        self.assertEqual({"backend"}, perf.select_benchmarks(paths + ["backend/src/main/Query.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["shared/src/commonMain/Index.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["scripts/lib/local-postgis.sh"]))

    def test_wrapped_and_motion_only_keep_backend(self):
        self.assertEqual({"backend"}, perf.select_benchmarks([
            "shared/src/commonMain/kotlin/io/tripventory/shared/domain/wrapped/WrappedDeckBuilder.kt",
            "shared/src/commonTest/kotlin/io/tripventory/shared/domain/motion/MotionTest.kt",
            "composeApp/src/commonMain/kotlin/io/tripventory/compose/wrapped/WrappedVideoPanel.kt",
            "docs/implementation/status/TV-511.md",
            "e2eTest/src/test/kotlin/WrappedWebE2ETest.kt",
            "backend/src/main/kotlin/io/tripventory/motion/application/MotionExportFactsService.kt",
            "scripts/screenshot-views/wrapped-studio.json",
        ]))

    def test_backlog_tooling_does_not_launch_runtime_benchmarks(self):
        paths = ["AGENTS.md", "scripts/backlog-item.sh", "scripts/test-backlog-item.sh",
                 "docs/implementation/NEXT_BACKLOG.md", "docs/product/PRODUCTION_READINESS.md",
                 "scripts/tests/test_release_graph.py"]
        self.assertEqual(set(), perf.select_benchmarks(paths))
        self.assertEqual({"backend"}, perf.select_benchmarks(paths + ["backend/src/main/Query.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["shared/src/commonMain/Index.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["scripts/backlog-item-unknown.sh"]))

    def test_coordinate_evidence_only_does_not_run_product_benchmarks(self):
        ledger = "scripts/data/coordinate-provenance.json"
        paths = [ledger, "docs/implementation/status/TV-1020.md"]
        for exact in ([ledger], paths):
            self.assertEqual(set(), perf.select_benchmarks(exact))
        self.assertEqual({"backend"}, perf.select_benchmarks(paths + ["backend/src/main/Query.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["shared/src/commonMain/Index.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["scripts/data/coordinate-provenance-extra.json"]))

    def test_exact_runner_maintenance_diff_does_not_run_product_benchmarks(self):
        paths = [
            ".agents/skills/next/SKILL.md", "docs/agent/LOCAL_NEXT.md", "docs/agent/MODEL_GUIDE.md",
            "scripts/backlog-item.sh", "scripts/check-changed.sh", "scripts/next-local.zsh",
            "scripts/next-packet.py", "scripts/next-workflow.sh", "scripts/preflight-push.sh",
            "scripts/test-backlog-item.sh", "scripts/test-check-changed.sh", "scripts/test-claim-integration.sh",
            "scripts/tests/test_next_local.py", "scripts/tests/test_next_packet.py",
            "scripts/tests/test_preflight_push.py",
        ]
        self.assertEqual(set(), perf.select_benchmarks(paths))
        self.assertEqual({"backend"}, perf.select_benchmarks(paths + ["backend/src/main/Query.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["shared/src/commonMain/Index.kt"]))
        for unknown in (
            "scripts/check-changed-extra.sh", "scripts/test-check-changed-extra.sh", "scripts/next-packet-extra.py",
            "scripts/preflight-push-extra.sh", "scripts/tests/test_preflight_push_extra.py",
        ):
            with self.subTest(unknown=unknown):
                self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + [unknown]))

    def test_preflight_only_does_not_run_product_benchmarks(self):
        paths = ["scripts/preflight.py", "scripts/tests/test_preflight.py"]
        self.assertEqual(set(), perf.select_benchmarks(paths))
        self.assertEqual({"backend"}, perf.select_benchmarks(paths + ["backend/src/main/Query.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["scripts/preflight_other.py"]))

    def test_local_launcher_and_its_fixture_do_not_launch_product_benchmarks(self):
        launcher = "scripts/next-local.zsh"
        fixture = "scripts/tests/test_next_local.py"
        for paths in ([launcher], [fixture], [launcher, fixture, "docs/agent/MODEL_GUIDE.md"]):
            with self.subTest(paths=paths):
                self.assertEqual(set(), perf.select_benchmarks(paths))
                self.assertEqual({"backend"}, perf.select_benchmarks(paths + ["backend/src/main/Query.kt"]))
                self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["shared/src/commonMain/Index.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(["scripts/next-local-extra.zsh"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(["scripts/tests/test_next_local_extra.py"]))

    def test_research_and_agent_dispatch_do_not_benchmark_unchanged_product(self):
        workflow = ".github/workflows/top-1000-research.yml"
        paths = {
            workflow, "docs/research/top-1000/validate_ratings.py",
            ".agents/skills/next/SKILL.md", "scripts/next-workflow.sh",
        }
        for exact in ([workflow], paths):
            self.assertEqual(set(), perf.select_benchmarks(exact))
            with tempfile.TemporaryDirectory() as directory:
                with patch.object(perf, "changed_paths", return_value=exact):
                    target = Path(directory)
                    perf.write_scope(target, target, target)
                    self.assertFalse(json.loads((target / "scope.json").read_text())["calibrate"])
        self.assertEqual({"backend"}, perf.select_benchmarks(
            paths | {"backend/src/main/resources/catalogue/candidate-preview.tsv"},
        ))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(
            paths | {".github/workflows/new-unclassified.yml"},
        ))

    def test_screenshot_failure_evidence_does_not_select_runtime_benchmarks(self):
        renderer = ".github/workflows/render-pr-screenshots.yml"
        fixture = "scripts/tests/test_pr_screenshot_workflow.py"
        for paths in ([renderer], [fixture], [renderer, fixture]):
            with self.subTest(paths=paths):
                self.assertEqual(set(), perf.select_benchmarks(paths))
                self.assertEqual({"backend"}, perf.select_benchmarks(paths + ["backend/src/main/Query.kt"]))
                self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["shared/src/commonMain/Index.kt"]))
                self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["backend/build.gradle.kts"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks([".github/workflows/render-pr-screenshots-extra.yml"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(["scripts/tests/test_pr_screenshot_workflow_extra.py"]))

    def test_performance_workflow_calibrates_without_benchmarking_unchanged_product(self):
        workflow = ".github/workflows/performance.yml"
        proof_fixture = "scripts/tests/test_performance_workflow_reuse.py"
        for changes, expected, calibrate in (
            ({workflow, proof_fixture}, set(), True),
            ({proof_fixture}, set(), False),
            ({workflow, "backend/src/main/Query.kt"}, {"backend"}, True),
            ({workflow, "shared/src/commonMain/Index.kt"}, set(perf.BENCHMARKS), True),
            ({".github/workflows/ci.yml"}, set(perf.BENCHMARKS), False),
            ({"shared/src/commonTest/kotlin/io/tripventory/shared/explore/ExploreIndexBenchmarkTest.kt"},
             set(perf.BENCHMARKS), True),
        ):
            with self.subTest(changes=changes), tempfile.TemporaryDirectory() as directory:
                with patch.object(perf, "changed_paths", return_value=changes):
                    target = Path(directory)
                    self.assertEqual(expected, perf.write_scope(target, target, target))
                    self.assertEqual(calibrate, json.loads((target / "scope.json").read_text())["calibrate"])

    def test_comparator_tooling_uses_calibration_without_product_comparison(self):
        paths = ["scripts/performance_compare.py", "scripts/tests/test_performance_compare.py"]
        for exact in ([paths[0]], [paths[1]], paths):
            with self.subTest(paths=exact):
                self.assertEqual(set(), perf.select_benchmarks(exact))
        self.assertEqual({"backend"}, perf.select_benchmarks(paths + ["backend/src/main/Query.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["shared/src/commonMain/Index.kt"]))
        self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks(paths + ["scripts/performance_other.py"]))

    def test_explore_dependencies_and_unknowns_run_everything(self):
        for path in (
            "shared/src/commonMain/kotlin/io/tripventory/shared/explore/ExploreIndex.kt",
            "shared/src/commonMain/kotlin/io/tripventory/shared/domain/RarityTier.kt",
            "shared/src/commonTest/kotlin/io/tripventory/shared/explore/ExploreFixtures.kt",
            "shared/build.gradle.kts", "backend/build.gradle.kts", "gradle/libs.versions.toml",
            ".github/workflows/performance-unknown.yml", "unclassified/new-input.tsv",
        ):
            with self.subTest(path=path):
                self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks([path]))
        self.assertEqual({"backend"}, perf.select_benchmarks(["backend/src/main/resources/db/migration/V1.sql"]))
        self.assertEqual(set(), perf.select_benchmarks(["docs/README.md", "composeApp/src/commonMain/Foo.kt"]))

    def test_catalogue_prose_does_not_run_benchmarks(self):
        paths = {
            "docs/implementation/NEXT_BACKLOG.md",
            "docs/explore-art/GOLDEN_SET_EXECUTION.md",
            "catalogue-art/pilot/COMPARISON.md",
        }
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            base, pr, output = (root / side for side in ("base", "pr", "output"))
            with patch.object(perf, "changed_paths", return_value=paths), \
                 patch.object(perf, "revision", return_value="a" * 40), \
                 patch.object(perf, "execute") as execute, redirect_stdout(io.StringIO()):
                selected = perf.write_scope(base, pr, output)
                self.assertEqual(set(), selected)
                self.assertEqual(0, perf.compare(base, pr, output, selected))
            execute.assert_not_called()
            self.assertIn("no affected benchmark suite", (output / "summary.md").read_text())

    def test_catalogue_prose_does_not_mask_real_changes(self):
        prose = "catalogue-art/pilot/COMPARISON.md"
        for path in ("catalogue-art/pilot/concept-3/unesco-996.svg",
                     "catalogue-art/manifest.json", "catalogue-art/registry/unesco-cultural-11.tsv",
                     "shared/src/commonMain/kotlin/io/tripventory/shared/explore/ExploreIndex.kt"):
            with self.subTest(path=path):
                self.assertEqual(set(perf.BENCHMARKS), perf.select_benchmarks([prose, path]))
        self.assertEqual({"backend"}, perf.select_benchmarks([prose, "backend/src/main/Query.kt"]))

    def test_tree_differences_include_deletions_additions_and_mode_changes(self):
        with patch.object(perf, "tracked_tree", side_effect=[
            {"same": b"100644 blob x", "deleted": b"100644 blob d", "mode": b"100644 blob m"},
            {"same": b"100644 blob x", "added": b"100644 blob a", "mode": b"100755 blob m"},
        ]):
            self.assertEqual({"deleted", "added", "mode"}, perf.changed_paths(Path("base"), Path("pr")))


class ConfirmationTest(unittest.TestCase):
    def test_balanced_fixed_orders(self):
        for rounds in (perf.ROUNDS, perf.CONFIRMATION_ROUNDS):
            self.assertEqual(len(rounds) // 2, rounds.count(("base", "pr")))
            self.assertEqual(len(rounds) // 2, rounds.count(("pr", "base")))

    def test_confirmation_retains_all_evidence(self):
        cases = [
            ("clear", [10] * 4, 0, 8),
            ("confirmed", [15] * 6, 1, 12),
            ("mixed", [15] * 4 + [10] * 2, 0, 12),
            ("one_outlier", [15] * 5 + [10], 1, 12),
            ("initial_outlier", [15, 15, 10, 15, 15, 15], 1, 12),
        ]
        for label, series, exit_code, calls in cases:
            with self.subTest(label=label), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                base, pr, output = (root / side for side in ("base", "pr", "output"))
                for side in (base, pr):
                    path = side / perf.BENCHMARKS["shared"][0]
                    path.parent.mkdir(parents=True)
                    path.write_text("test harness")
                values = iter(series)
                def execute(side, destination, selected):
                    self.assertEqual({"shared"}, selected)
                    value = 10.0 if side == base else next(values)
                    return {metric: value for metric in perf.BENCHMARKS["shared"][3]}, []
                with patch.object(perf, "revision", return_value="a" * 40), \
                     patch.object(perf, "execute", side_effect=execute) as run, \
                     redirect_stdout(io.StringIO()):
                    self.assertEqual(exit_code, perf.compare(base, pr, output, {"shared"}))
                    self.assertEqual(calls, run.call_count)
                report = (output / "summary.md").read_text()
                self.assertIn("Not measured: backend", report)
                self.assertEqual(label != "clear", "Initial four-pair hard findings" in report)
                if label == "mixed":
                    self.assertIn("INCONCLUSIVE", report)
                self.assertNotIn("overview.all.p95", report)

    def test_no_affected_suite_is_not_a_measured_pass(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            with patch.object(perf, "revision", return_value="a" * 40), \
                 patch.object(perf, "execute") as run, redirect_stdout(io.StringIO()):
                self.assertEqual(0, perf.compare(root / "base", root / "pr", root / "output", set()))
                run.assert_not_called()
            self.assertIn("not a measured performance pass", (root / "output/summary.md").read_text())

    def test_confirmation_budget_rule_uses_all_six_pairs(self):
        self.assertEqual("NEW BUDGET BREACH", perf.budget_verdict([49] * 6, [51] * 6))
        self.assertEqual("NEW BUDGET BREACH", perf.budget_verdict([49] * 6, [51] * 5 + [49]))
        self.assertEqual("NEW BUDGET BREACH", perf.budget_verdict([49] * 4, [51] * 3 + [49]))
        self.assertEqual("NEW BUDGET BREACH", perf.budget_verdict([49] * 5 + [51], [51] * 6))
        self.assertEqual("50 ms misses: base 2/6, PR 6/6",
                         perf.budget_verdict([49] * 4 + [51] * 2, [51] * 6))
        self.assertEqual("50 ms misses: base 0/6, PR 4/6",
                         perf.budget_verdict([49] * 6, [51] * 4 + [49] * 2))


class CalibrationTest(unittest.TestCase):
    def test_calibration_injects_real_query_delay_and_restores_source(self):
        for detected, baseline, delay in ((True, 5.0, 10_000_000), (False, 0.7, 3_000_000)):
            with self.subTest(detected=detected, baseline=baseline), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                base, pr, output = (root / side for side in ("base", "pr", "output"))
                path = pr / "shared/src/commonMain/kotlin/io/tripventory/shared/explore/ExploreIndex.kt"
                path.parent.mkdir(parents=True)
                original = "fun query(q: ExploreQuery, state: ExploreState): ExploreResult {"
                path.write_text(original)
                def compare(a, b, destination, selected):
                    self.assertEqual((base, pr, {"shared"}), (a, b, selected))
                    if destination.name == "aa":
                        self.assertEqual(original, path.read_text())
                        for pair in range(1, 5):
                            result = destination / f"pair-{pair}-base/result.json"
                            result.parent.mkdir(parents=True)
                            result.write_text(json.dumps({"metrics": {"explore.global.p50": baseline}}))
                        return 0
                    self.assertIn(f"{delay}L", path.read_text())
                    self.assertIn("q.bounds == null", path.read_text())
                    destination.mkdir()
                    (destination / "verdict.json").write_text(json.dumps({
                        "regressions": ["explore.global.p50"] if detected else [],
                        "failures": {"base": [], "pr": []}, "pairs": 6,
                    }))
                    return int(detected)
                with (patch.object(perf, "revision", return_value="a" * 40),
                      patch.object(perf.subprocess, "check_output", return_value=b""),
                      patch.object(perf, "compare", side_effect=compare), redirect_stdout(io.StringIO())):
                    self.assertEqual(int(not detected), perf.calibrate(base, pr, output))
                self.assertEqual(original, path.read_text())


class ParseTest(unittest.TestCase):
    def parse(self, output, case=""):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "report.xml"
            path.write_text(f'<testsuite name="example"><testcase classname="example">{case}'
                            f'</testcase><system-out>{output}</system-out></testsuite>')
            return perf.parse_report(path, "example", {"a.p95"})

    def test_valid(self):
        self.assertEqual({"a.p95": 1.25}, self.parse("TRIPVENTORY_BENCHMARK a.p95 1.25"))

    def test_real_kotlin_multiplatform_suite_name(self):
        class_name = "io.tripventory.shared.explore.ExploreIndexBenchmarkTest"
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "report.xml"
            path.write_text('<testsuite name="ExploreIndexBenchmarkTest[jvm]">'
                            f'<testcase classname="{class_name}" name="benchmark20kBuildQueryAndNodes()[jvm]"/>'
                            '<system-out>TRIPVENTORY_BENCHMARK explore.build.p50 16.460126</system-out>'
                            '</testsuite>')
            self.assertEqual({"explore.build.p50": 16.460126},
                             perf.parse_report(path, class_name, {"explore.build.p50"}))
            path.write_text(path.read_text().replace(class_name, "unrelated.Test"))
            with self.assertRaises(ValueError):
                perf.parse_report(path, class_name, {"explore.build.p50"})

    def test_rejects_missing_duplicate_extra_and_bad_values(self):
        for output in ("", "TRIPVENTORY_BENCHMARK a.p95 1\nTRIPVENTORY_BENCHMARK a.p95 2",
                       "TRIPVENTORY_BENCHMARK b.p95 1", "TRIPVENTORY_BENCHMARK a.p95 nan",
                       "TRIPVENTORY_BENCHMARK a.p95 inf", "TRIPVENTORY_BENCHMARK a.p95 0",
                       "TRIPVENTORY_BENCHMARK a.p95 -1", "TRIPVENTORY_BENCHMARK a.p95"):
            with self.subTest(output=output), self.assertRaises(ValueError):
                self.parse(output)

    def test_rejects_skipped_and_failed_tests(self):
        for case in ("<skipped/>", "<failure/>", "<error/>"):
            with self.subTest(case=case), self.assertRaises(ValueError):
                self.parse("TRIPVENTORY_BENCHMARK a.p95 1", case)


if __name__ == "__main__":
    unittest.main()
