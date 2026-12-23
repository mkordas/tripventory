"""Pin the CI matrix, shard partition and compatibility gate without running browsers."""
import json
from pathlib import Path
import re
import subprocess
import textwrap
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
        self.assertIn('"journeys" -> listOf("flights", "wrapped").flatMap { shardGroups.getValue(it) }.forEach { includeTestsMatching(it) }', gradle)
        self.assertIn('"discovery" -> listOf("explore", "flights", "wrapped").flatMap { shardGroups.getValue(it) }.forEach { excludeTestsMatching(it) }', gradle)
        # Three production shards and the old five-shard debug selectors cover
        # identical classes, including future classes in the complement.
        groups = {name: {cls for group, cls in rows if group == name}
                  for name in ("explore", "flights", "wrapped", "places")}
        universe = set(classes) | {"future_unassigned_test"}
        production = [groups["explore"], groups["flights"] | groups["wrapped"],
                      universe - groups["explore"] - groups["flights"] - groups["wrapped"]]
        self.assertEqual(universe, set.union(*production))
        self.assertEqual(len(universe), sum(map(len, production)))
        self.assertTrue(groups["places"] <= production[2])

    def test_matrix_has_three_smoke_jobs_and_three_full_jobs(self):
        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        line = next(line for line in workflow.splitlines() if "include: $" in line and '"shard":' in line)
        full, smoke = map(json.loads, re.findall(r"'(\[\{.*?\}\])'", line))
        self.assertEqual({"explore", "journeys", "discovery"}, {row["shard"] for row in smoke})
        self.assertEqual(3, len(smoke))
        job = workflow.split("  verify-browser:\n", 1)[1].split("  verify-browser-gate:\n", 1)[0]
        self.assertIn("max-parallel: 3", job)
        self.assertEqual({"chromium"}, {row["browser"] for row in smoke})
        self.assertEqual(3, len({row["artifact"] for row in smoke}))
        self.assertEqual("1", next(row["workers"] for row in smoke if row["shard"] == "explore"))
        self.assertEqual("2", next(row["workers"] for row in smoke if row["shard"] == "discovery"))
        self.assertEqual("2", next(row["workers"] for row in smoke if row["shard"] == "journeys"))
        self.assertEqual({"chromium", "firefox", "webkit"}, {row["browser"] for row in full})
        self.assertEqual(3, len(full))
        self.assertTrue(all(row["shard"] == "all" and row["workers"] == "1" for row in full))
        gate = workflow.split("  verify-browser-gate:\n", 1)[1]
        self.assertIn("name: Web E2E (chromium)", gate)
        self.assertIn("needs: [changes, build-web-e2e, verify-browser]", gate)
        self.assertIn('test "$SELECTOR_RESULT" = success && test "$BUILD_RESULT" = success && test "$MATRIX_RESULT" = success', gate)
        self.assertIn("needs.changes.outputs.reuse_web", gate)
        # Execute the actual gate, not a second implementation of its rules.
        script = textwrap.dedent(gate.split("        run: |\n", 1)[1])
        def accepted(selector, build, matrix, reuse):
            env = dict(__import__("os").environ, SELECTOR_RESULT=selector, BUILD_RESULT=build,
                       MATRIX_RESULT=matrix, EXACT_REUSE=reuse)
            return subprocess.run(["bash", "-c", script], env=env, capture_output=True).returncode == 0
        self.assertTrue(accepted("success", "success", "success", "false"))
        self.assertTrue(accepted("success", "skipped", "skipped", "true"))
        for selector, build, matrix, reuse in (
            ("failure", "skipped", "skipped", "true"), ("success", "skipped", "skipped", "false"),
            ("success", "success", "failure", "true"), ("success", "failure", "skipped", "true"),
            ("success", "success", "cancelled", "false"),
        ):
            self.assertFalse(accepted(selector, build, matrix, reuse))

    def test_artifacts_are_downloaded_together_but_verified_before_execution(self):
        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        job = workflow.split("  verify-browser:\n", 1)[1].split("  verify-browser-gate:\n", 1)[0]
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
