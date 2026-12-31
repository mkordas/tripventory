"""Pin the CI matrix, shard partition and compatibility gate without running browsers."""
import json
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]


class E2EShardsTest(unittest.TestCase):
    def test_explicit_groups_are_disjoint_and_exist(self):
        rows = [line.split("\t") for line in (ROOT / "e2eTest/ci-shards.tsv").read_text().splitlines() if line]
        self.assertEqual({"explore", "flights", "wrapped", "places"}, {group for group, _ in rows})
        classes = [name for _, name in rows]
        self.assertEqual(len(classes), len(set(classes)))
        source = "\n".join(p.read_text() for p in (ROOT / "e2eTest/src/test/kotlin").rglob("*.kt"))
        for name in classes:
            self.assertRegex(source, rf"\bclass {re.escape(name)}\b")
        for name in ("WebPerformanceSmokeTest", "LocalE2EWorkerIsolationTest", "WebE2ELifecycleTest", "BrowserEvidencePlanTest"):
            self.assertNotIn(name, classes, "Exclusive and infrastructure checks must remain in the catch-all shard")
        gradle = (ROOT / "e2eTest/build.gradle.kts").read_text()
        self.assertIn('"catalogue" -> assigned.forEach { excludeTestsMatching(it) }', gradle)
        self.assertIn('else -> shardGroups.getValue(shard).forEach { includeTestsMatching(it) }', gradle)
        self.assertIn('"smoke-explore" -> smokeExplore.forEach { includeTestsMatching(it) }', gradle)
        self.assertIn('"journeys" -> smokeJourneys.forEach { includeTestsMatching(it) }', gradle)
        self.assertIn('val exploreJourneys = smokeExplore + smokeJourneys', gradle)
        self.assertIn('"explore-journeys" -> exploreJourneys.forEach { includeTestsMatching(it) }', gradle)
        self.assertIn('"discovery" -> exploreJourneys.forEach { excludeTestsMatching(it) }', gradle)
        self.assertIn('val rawSmokeExplore = shardGroups.getValue("explore")', gradle)
        self.assertIn('val smokeExplore = rawSmokeExplore.filterNot { it in smokeJourneysFromExplore } + smokeExploreExtra + smokeExploreReassigned', gradle)
        self.assertIn('val rawSmokeJourneys = listOf("flights", "wrapped").flatMap { shardGroups.getValue(it) }', gradle)
        self.assertIn('val smokeJourneys = rawSmokeJourneys.filterNot { it in smokeExploreReassigned } + smokeJourneysFromExplore', gradle)
        self.assertIn('require(rawSmokeExplore.containsAll(smokeJourneysFromExplore))', gradle)
        from_explore = re.search(r'val smokeJourneysFromExplore = listOf\(([^)]*)\)', gradle)
        self.assertIsNotNone(from_explore)
        to_journeys = set(re.findall(r'"([A-Za-z][A-Za-z0-9]*)"', from_explore.group(1)))
        self.assertEqual({"WorldmarkWebE2ETest"}, to_journeys)
        self.assertIn('require(rawSmokeJourneys.containsAll(smokeExploreReassigned))', gradle)
        reassigned_match = re.search(r'val smokeExploreReassigned = listOf\(([^)]*)\)', gradle)
        self.assertIsNotNone(reassigned_match)
        reassigned = set(re.findall(r'"([A-Za-z][A-Za-z0-9]*)"', reassigned_match.group(1)))
        self.assertEqual({"WrappedWebE2ETest"}, reassigned)
        extra = re.search(r'val smokeExploreExtra = listOf\(([^)]*)\)', gradle)
        self.assertIsNotNone(extra)
        moved = re.findall(r'"([A-Za-z][A-Za-z0-9]*)"', extra.group(1))
        self.assertEqual(len(moved), len(set(moved)))
        self.assertEqual({"ExploreFiltersWebE2ETest", "PlaceExperienceWebE2ETest", "LiveFlightJourneyWebE2ETest"}, set(moved))
        for name in moved:
            self.assertRegex(source, rf"\bclass {re.escape(name)}\b")
        # The two CI shards and the focused debug selectors cover
        # identical classes, including future classes in the complement.
        groups = {name: {cls for group, cls in rows if group == name}
                  for name in ("explore", "flights", "wrapped", "places")}
        universe = set(classes) | set(moved) | {"future_unassigned_test", "WebPerformanceSmokeTest",
                                                  "LocalE2EWorkerIsolationTest", "WebE2ELifecycleTest", "BrowserEvidencePlanTest"}
        self.assertTrue(set(moved).isdisjoint(groups["explore"] | groups["flights"] | groups["wrapped"]))
        self.assertTrue(reassigned <= groups["flights"] | groups["wrapped"])
        self.assertTrue(reassigned.isdisjoint(groups["explore"] | set(moved)))
        self.assertTrue(to_journeys <= groups["explore"])
        universe |= {p.stem for p in (ROOT / "e2eTest/src/test/kotlin").rglob("*WebE2ETest.kt")}
        explore = (groups["explore"] - to_journeys) | set(moved) | reassigned
        journeys = ((groups["flights"] | groups["wrapped"]) - reassigned) | to_journeys
        production = [explore | journeys, universe - explore - journeys]
        self.assertEqual(universe, set.union(*production))
        self.assertEqual(len(universe), sum(map(len, production)))
        self.assertTrue(groups["places"] - set(moved) <= production[1])
        self.assertTrue({"OverviewWebE2ETest", "ExploreDetailWebE2ETest"} <= production[0])
        self.assertIn("CandidatePreviewWebE2ETest", production[1])
        self.assertIn("LiveFlightJourneyWebE2ETest", production[0])
        self.assertIn("WorldmarkWebE2ETest", production[0])
        self.assertIn("WorldmarkWebE2ETest", groups["explore"])
        self.assertIn("WrappedWebE2ETest", production[0])
        self.assertNotIn("WrappedWebE2ETest", production[1])
        self.assertIn("WrappedWebE2ETest", groups["wrapped"])
        self.assertTrue({"WebPerformanceSmokeTest", "LocalE2EWorkerIsolationTest", "WebE2ELifecycleTest", "BrowserEvidencePlanTest"} <= production[1])

    def test_backend_package_balancing_retains_complement_and_isolated_gates(self):
        gradle = (ROOT / "backend/build.gradle.kts").read_text()
        match = re.search(r'val profiledPackages = listOf\(([^)]*)\)', gradle)
        self.assertIsNotNone(match)
        patterns = re.findall(r'"([^"]+)"', match.group(1))
        self.assertEqual(len(patterns), len(set(patterns)))
        self.assertEqual({f"io.tripventory.{name}.*" for name in
                          ("performance", "geography", "aviation", "timeline", "achievements", "story")}, set(patterns))
        self.assertIn('if (backendCiShard != "remaining") includeTestsMatching(pattern)', gradle)
        self.assertIn('else excludeTestsMatching(pattern)', gradle)
        self.assertIn('finalizedBy(productionLoggingTest)', gradle)
        self.assertIn('filter { excludeTestsMatching(productionLoggingClass) }', gradle)
        self.assertIn('finalizedBy(queryBudgetTest)', gradle)
        self.assertIn('filter { excludeTestsMatching(queryBudgetClass) }', gradle)
        self.assertIn('includeTestsMatching(productionLoggingClass)', gradle)
        self.assertIn('includeTestsMatching(queryBudgetClass)', gradle)
        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        self.assertIn('tasks.register<Test>("remainingBackendTest")', gradle)
        self.assertIn('mustRunAfter("queryBudgetTest")', gradle)
        self.assertIn('profiledPackages.forEach { excludeTestsMatching(it) }', gradle)
        self.assertIn('remaining.configure {', gradle)
        self.assertNotIn("  verify-jvm-backend-remaining:", workflow)
        job = workflow.split("  verify-jvm:\n", 1)[1].split("  validate-place-art:", 1)[0]
        self.assertIn("--continue verifyJvm :backend:remainingBackendTest -Ptripventory.backendCiShard=combined", job)
        self.assertEqual(1, job.count("gradle/actions/setup-gradle"))
        self.assertIn("name: jvm-test-reports", job)
        self.assertIn("**/build/test-results/**", job)

    def test_matrix_has_two_smoke_jobs_and_three_full_jobs(self):
        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        line = next(line for line in workflow.splitlines() if "include: $" in line and '"shard":' in line)
        full, smoke = map(json.loads, re.findall(r"'(\[\{.*?\}\])'", line))
        self.assertEqual(2, len(smoke))
        self.assertEqual({"chromium"}, {row["browser"] for row in smoke})
        self.assertCountEqual(["explore-journeys", "discovery"], [row["shard"] for row in smoke])
        for row in smoke:
            self.assertEqual("2", row["workers"])
            self.assertEqual("chromium / " + row["shard"], row["label"])
            self.assertEqual("chromium-" + row["shard"], row["artifact"])
        job = workflow.split("  verify-browser:\n", 1)[1]
        self.assertIn("max-parallel: ${{ github.event_name == 'pull_request' && 2 || 4 }}", job)
        self.assertEqual({"chromium", "firefox", "webkit"}, {row["browser"] for row in full})
        self.assertEqual(3, len(full))
        self.assertTrue(all(row["shard"] == "all" and row["workers"] == "1" for row in full))

    def test_recovery_has_isolated_fixtures_and_evidence_after_discovery(self):
        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        primary, recovery = workflow.split("- name: Prepare isolated WebKit recovery")
        self.assertIn("name: web-e2e-${{ matrix.artifact }}", primary)
        self.assertIn("matrix.shard == 'discovery'", recovery)
        self.assertIn("steps.primary.outcome == 'failure'", recovery)
        self.assertLess(recovery.index("docker compose down"), recovery.index("Run WebKit recovery"))
        self.assertIn("steps.isolate.outcome == 'success'", recovery)
        self.assertIn("COMPOSE_PROJECT_NAME: tripventory-webkit", recovery)
        for key, value in (("BROWSER", "webkit"), ("SHARD", "all"), ("WORKERS", '"1"'),
                           ("INCLUDE_TAGS", "webkit-recovery"), ("OVERLAP_READY", '"false"')):
            self.assertIn(f"TRIPVENTORY_E2E_{key}: {value}", recovery)
        self.assertIn("name: web-e2e-webkit-recovery", recovery)
        self.assertIn("steps.recovery.outcome == 'failure'", recovery)
        self.assertNotIn("continue-on-error", recovery)

    def test_artifacts_are_downloaded_together_but_verified_before_execution(self):
        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        job = workflow.split("  verify-browser:\n", 1)[1]
        self.assertEqual(1, job.count("uses: actions/download-artifact@v5"))
        self.assertIn("pattern: 'web-e2e-{revision,backend-jar,wasm-dist}'", job)
        self.assertIn("merge-multiple: false", job)
        verification = job.split("- name: Verify the tested bundle revision", 1)[1].split("- name:", 1)[0]
        self.assertIn('$(cat "$revision")" == "$actual"', verification)
        self.assertIn('"$actual" == "$GITHUB_SHA"', verification)
        self.assertIn("web-e2e-backend-jar/backend-*.jar", verification)
        self.assertIn("$TRIPVENTORY_WEB_DIST_DIR/preview-web-mode.txt", verification)
        self.assertLess(job.index("- name: Verify the tested bundle revision"), job.index("- name: Run PostGIS-backed web E2E"))


if __name__ == "__main__":
    unittest.main()
