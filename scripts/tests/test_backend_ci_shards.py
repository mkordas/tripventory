from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]


class BackendCiShardsTest(unittest.TestCase):
    def test_partition_keeps_profiled_and_unknown_packages(self):
        gradle = (ROOT / "backend/build.gradle.kts").read_text()
        groups = {}
        for variable in ("profiledPackages", "remainingFocusPackages"):
            entries = re.search(rf"val {variable} = listOf\(([^\n]+)\)", gradle).group(1)
            groups[variable] = set(re.findall(r'"io\.tripventory\.([a-z]+)\.\*"', entries))
        self.assertEqual({"performance", "geography", "aviation", "timeline"}, groups["profiledPackages"])
        self.assertEqual({"imports", "achievements", "explore"}, groups["remainingFocusPackages"])
        self.assertFalse(groups["profiledPackages"] & groups["remainingFocusPackages"])
        self.assertIn('"profiled" -> profiledPackages.forEach { includeTestsMatching(it) }', gradle)
        self.assertIn('"remaining-focus" -> remainingFocusPackages.forEach { includeTestsMatching(it) }', gradle)
        self.assertIn('"remaining-core" -> (profiledPackages + remainingFocusPackages).forEach { excludeTestsMatching(it) }', gradle)
        self.assertIn('if (backendCiShard == "remaining" || backendCiShard == "remaining-core")', gradle)
        self.assertIn("finalizedBy(productionLoggingTest)", gradle)

    def test_required_aggregate_covers_both_owners_and_keeps_reports_distinct(self):
        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        matrix, aggregate = workflow.split("  verify-jvm-backend-remaining:", 1)[1].split("  verify-jvm:", 1)
        self.assertEqual({"remaining-core", "remaining-focus"}, set(re.findall(r"shard: ([\w-]+)", matrix)))
        self.assertEqual(2, len(set(re.findall(r"artifact: (jvm-test-reports-[\w-]+)", matrix))))
        self.assertIn("fail-fast: false", matrix)
        self.assertIn("backendCiShard=${{ matrix.shard }}", matrix)
        self.assertIn("name: JVM, shared and backend", aggregate)
        self.assertIn("REMAINING_RESULT: ${{ needs.verify-jvm-backend-remaining.result }}", aggregate)
        self.assertIn('"$PROFILED_RESULT" "$REMAINING_RESULT"', aggregate)
