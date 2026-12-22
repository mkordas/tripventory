"""Argument smoke for the real iOS launcher; never requires Xcode or a simulator."""

import os
from pathlib import Path
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "run-ios-xcode-tests.sh"


class IosRunnerArgumentsTest(unittest.TestCase):
    def invoke(self, *args):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            calls = root / "calls"
            for name in ("xcodebuild", "xcrun"):
                stub = root / name
                stub.write_text(
                    '#!/usr/bin/env bash\n'
                    'echo "$0 $*" >> "$CALLS"\n'
                    'echo Xcode 0.1\n',
                    encoding="utf-8",
                )
                stub.chmod(0o755)
            res = subprocess.run(
                ["bash", SCRIPT, *args], capture_output=True, text=True, timeout=5,
                env={**os.environ, "PATH": f"{root}{os.pathsep}{os.environ['PATH']}", "CALLS": str(calls)},
            )
            return res, calls.read_text(encoding="utf-8") if calls.exists() else ""

    def test_help_before_toolchain_and_with_supported_override(self):
        for flag in ("-h", "--help"):
            with self.subTest(flag=flag):
                result, calls = self.invoke(flag)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertIn("TRIPVENTORY_IOS_SIMULATOR_ID", result.stdout)
                self.assertEqual("", calls)

    def test_typo_or_extra_argument_is_rejected_without_toolchain(self):
        for args in (("--dry-run",), ("--help", "extra")):
            with self.subTest(args=args):
                result, calls = self.invoke(*args)
                self.assertEqual(2, result.returncode, result.stderr)
                self.assertIn("Usage:", result.stderr)
                self.assertEqual("", calls)

    def test_framework_only_accepts_complete_artifact_without_running_xcode_tests(self):
        for complete in (True, False):
            with self.subTest(complete=complete), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                scripts = root / "scripts"
                scripts.mkdir()
                runner = scripts / SCRIPT.name
                runner.write_bytes(SCRIPT.read_bytes())
                package = root / "iosApp/Tripventory.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved"
                package.parent.mkdir(parents=True)
                package.write_text("fixture", encoding="utf-8")
                bin_dir = root / "bin"
                bin_dir.mkdir()
                calls = root / "calls"
                stubs = {
                    "xcodebuild": 'if [[ "$*" != "-version" ]]; then exit 90; fi\necho Xcode 27.2\n',
                    "xcrun": "exit 91\n",  # No simulator action before early cache publication.
                    "gradlew": 'if [[ "$1" == "--stop" ]]; then exit 0; fi\n'
                    'echo "gradle $*" >> "$CALLS"\n'
                    'mkdir -p composeApp/build/xcode-frameworks/Debug/iphonesimulator27.2/ComposeApp.framework\n'
                    'echo binary > composeApp/build/xcode-frameworks/Debug/iphonesimulator27.2/ComposeApp.framework/ComposeApp\n'
                    'if [[ "$COMPLETE" == "true" ]]; then\n'
                    '  mkdir -p "$BUILT_PRODUCTS_DIR/Tripventory.app/compose-resources"\n'
                    '  echo resource > "$BUILT_PRODUCTS_DIR/Tripventory.app/compose-resources/fixture.txt"\n'
                    'fi\n',
                }
                for name, script in stubs.items():
                    target = (root if name == "gradlew" else bin_dir) / name
                    target.write_text("#!/usr/bin/env bash\nset -eu\n" + script, encoding="utf-8")
                    target.chmod(0o755)
                env = {
                    **os.environ,
                    "CI": "true",
                    "CALLS": str(calls),
                    "PATH": f"{bin_dir}{os.pathsep}{os.environ['PATH']}",
                    "TRIPVENTORY_IOS_SIMULATOR_ID": "fixture",
                    "TRIPVENTORY_IOS_PREBUILT_FRAMEWORK": "false",
                    "TRIPVENTORY_IOS_REQUIRE_PREBUILT_FRAMEWORK": "false",
                    "COMPLETE": str(complete).lower(),
                }
                for phase in ("--framework-only", "--verify-framework"):
                    result = subprocess.run(
                        ["bash", runner, phase], capture_output=True, text=True, timeout=5, env=env,
                    )
                    self.assertEqual(0 if complete else 1, result.returncode, result.stderr)
                    self.assertNotIn("Running Tripventory XCUITest", result.stdout)
                self.assertIn(":composeApp:embedAndSignAppleFrameworkForXcode", calls.read_text(encoding="utf-8"))

    def test_workflow_saves_only_verified_framework_before_running_full_xcuitest(self):
        workflow = (SCRIPT.parents[1] / ".github/workflows/ci.yml").read_text(encoding="utf-8")
        job = workflow.split("  verify-ios:\n", 1)[1]
        restore = job.index("actions/cache/restore@v5")
        verify = job.index("--verify-framework")
        prep = job.index("--framework-only")
        save = job.index("actions/cache/save@v5")
        tests = job.index('TRIPVENTORY_IOS_REQUIRE_PREBUILT_FRAMEWORK: "true"')
        self.assertEqual([restore, verify, prep, save, tests], sorted([restore, verify, prep, save, tests]))
        self.assertIn("steps.ios-framework-build.outcome == 'success'", job[prep:save])
        self.assertIn("steps.ios-framework-cache.outputs.cache-hit != 'true'", job[prep:save])
        self.assertIn("steps.ios-framework-cache.outputs.cache-primary-key", job[save:tests])

    def test_default_still_checks_the_exact_xcode_version(self):
        result, calls = self.invoke()
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertIn("found 0.1", result.stderr)
        self.assertEqual(1, len(calls.splitlines()))
        self.assertIn("xcodebuild -version", calls)


if __name__ == "__main__":
    unittest.main()
