"""Require literal capture calls before pushing a new explicit screenshot request."""
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


SCRIPT = Path(__file__).resolve().parents[1] / "pr-screenshots.py"


class ScreenshotOwnerFieldTest(unittest.TestCase):
    def run_field(self, spec, capture, *flags, annotated=True):
        source = ("@Test\n" if annotated else "") + "fun `current phone fixture`() {\n" + capture + "\n}\n"
        return self.run_source(spec, source, *flags)

    def run_source(self, spec, source, *flags):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            (root / "ExampleWebE2ETest.kt").write_text(source, encoding="utf-8")
            body = root / "body.md"
            body.write_text(f"Screenshots: {spec}\n", encoding="utf-8")
            return subprocess.run(
                [sys.executable, str(SCRIPT), "field", "--body", str(body), "--root", str(root), *flags],
                capture_output=True, text=True, check=False,
            )

    def test_literal_owner_passes(self):
        result = self.run_field("flight-list-phone", 'captureEvidence("flight-list-phone")', "--check-owners")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), "flight-list-phone")

    def test_regular_junit_method_has_an_owner(self):
        source = '@Test fun ordinaryPhoneFixture() { captureEvidence("flight-list-phone") }'
        result = self.run_source("flight-list-phone", source, "--check-owners")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), "flight-list-phone")

    def test_dynamic_capture_rejected_without_changing_normal_field_behavior(self):
        capture = 'val view = "flight-list-phone"\ncaptureEvidence(view)'
        result = self.run_field("flight-list-phone", capture, "--check-owners")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("No scenario for flight-list-phone", result.stderr)
        self.assertEqual(self.run_field("flight-list-phone", capture).returncode, 0)

    def test_commented_capture_is_not_a_valid_owner(self):
        for capture in (
            '// captureEvidence("flight-list-phone")',
            '/*\n * captureEvidence("flight-list-phone")\n */',
        ):
            with self.subTest(capture=capture):
                result = self.run_field("flight-list-phone", capture, "--check-owners")
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("No scenario for flight-list-phone", result.stderr)

    def test_plain_backticked_function_is_not_a_test(self):
        result = self.run_field("flight-list-phone", 'captureEvidence("flight-list-phone")',
                                "--check-owners", annotated=False)
        self.assertIn("No scenario for flight-list-phone", result.stderr)

    def test_helper_after_test_does_not_inherit_owner(self):
        result = self.run_field("flight-list-phone", 'println("test")\n}\n'
                                'private fun helper() {\n    captureEvidence("flight-list-phone")',
                                "--check-owners")
        self.assertIn("No scenario for flight-list-phone", result.stderr)

    def test_local_block_helper_requires_reachability_from_test_body(self):
        for call, expected in (("", 1), ("outerHelper()", 0)):
            with self.subTest(call=call):
                source = f"""
                    @Test fun currentPhoneFixture() {{
                        fun innerHelper() {{ captureEvidence("flight-list-phone") }}
                        fun outerHelper() {{ innerHelper() }}
                        {call}
                    }}
                """
                result = self.run_source("flight-list-phone", source, "--check-owners")
                self.assertEqual(expected, result.returncode, result.stderr)
                if expected:
                    self.assertIn("No scenario for flight-list-phone", result.stderr)

    def test_simple_local_helper_can_be_called_with_a_trailing_lambda(self):
        source = """
            @Test fun currentPhoneFixture() {
                fun captureCard(action: () -> Unit) {
                    action()
                    captureEvidence("flight-list-phone")
                }
                captureCard {}
            }
        """
        result = self.run_source("flight-list-phone", source, "--check-owners")
        self.assertEqual(0, result.returncode, result.stderr)

    def test_ambiguous_local_overloads_are_not_guessed(self):
        source = """
            @Test fun currentPhoneFixture() {
                fun helper() { println("not a screenshot") }
                fun helper(mode: Int) { captureEvidence("flight-list-phone") }
                helper()
            }
        """
        result = self.run_source("flight-list-phone", source, "--check-owners")
        self.assertEqual(1, result.returncode)
        self.assertIn("No scenario for flight-list-phone", result.stderr)

    def test_expression_overload_does_not_reach_block_overload(self):
        source = """
            @Test fun currentPhoneFixture() {
                fun helper() = Unit
                fun helper(mode: Int) { captureEvidence("flight-list-phone") }
                helper()
            }
        """
        result = self.run_source("flight-list-phone", source, "--check-owners")
        self.assertEqual(1, result.returncode)
        self.assertIn("No scenario for flight-list-phone", result.stderr)

    def test_expression_body_does_not_assign_sibling_capture(self):
        for member in ("private fun helper()", "val helper = run"):
            with self.subTest(member=member):
                # The closing brace ends the sibling, not the expression-only test.
                source = f"@Test fun `does not capture`() = Unit\n{member} {{\n"
                result = self.run_source("flight-list-phone",
                                         source + 'captureEvidence("flight-list-phone")\n}\n',
                                         "--check-owners")
                self.assertIn("No scenario for flight-list-phone", result.stderr)

    def test_inline_comment_or_string_is_not_executable_capture(self):
        for capture in (
            'val placeholder = 1 // captureEvidence("flight-list-phone")',
            'val placeholder = """captureEvidence("flight-list-phone")"""',
        ):
            with self.subTest(capture=capture):
                result = self.run_field("flight-list-phone", capture, "--check-owners")
                self.assertIn("No scenario for flight-list-phone", result.stderr)

    def test_auto_cannot_look_like_a_successful_owner_check(self):
        result = self.run_field("auto", "", "--check-owners")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("explicit Screenshots", result.stderr)


if __name__ == "__main__":
    unittest.main()
