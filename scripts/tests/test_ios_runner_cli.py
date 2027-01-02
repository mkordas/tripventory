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
        for outcome in ("complete", "missing-resources", "stale-binary", "gradle-failed", "explicit-memory-override"):
            with self.subTest(outcome=outcome), tempfile.TemporaryDirectory() as directory:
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
                framework_root = root / "composeApp/build/xcode-frameworks"
                binary = framework_root / "Debug/iphonesimulator27.2/ComposeApp.framework/ComposeApp"
                binary.parent.mkdir(parents=True)
                binary.write_text("stale cached binary", encoding="utf-8")
                marker = framework_root / ".tripventory-framework-ready"
                marker.touch()
                resources = root / "composeApp/build/compose-resources-cache"
                resources.mkdir()
                (resources / "stale.txt").write_text("stale cached resources", encoding="utf-8")
                # DerivedData is independently cached; prove old app resources are cleared too.
                old_app = root / "iosApp/build/DerivedData/Build/Products/Debug-iphonesimulator/Tripventory.app/compose-resources"
                old_app.mkdir(parents=True)
                (old_app / "old-app.txt").write_text("stale DerivedData resources", encoding="utf-8")
                stubs = {
                    "xcodebuild": 'if [[ "$*" != "-version" ]]; then exit 90; fi\necho Xcode 27.2\n',
                    "xcrun": "exit 91\n",  # No simulator action before early cache publication.
                    "gradlew": 'if [[ "$1" == "--stop" ]]; then exit 0; fi\n'
                    'echo "gradle $*" >> "$CALLS"\n'
                    'echo "launcher ${GRADLE_OPTS-unset}" >> "$CALLS"\n'
                    'if [[ "$OUTCOME" == "gradle-failed" ]]; then exit 7; fi\n'
                    'if [[ "$OUTCOME" != "stale-binary" ]]; then\n'
                    '  mkdir -p composeApp/build/xcode-frameworks/Debug/iphonesimulator27.2/ComposeApp.framework\n'
                    '  echo fresh-binary > composeApp/build/xcode-frameworks/Debug/iphonesimulator27.2/ComposeApp.framework/ComposeApp\n'
                    'fi\n'
                    'if [[ "$OUTCOME" != "missing-resources" ]]; then\n'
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
                    "TRIPVENTORY_IOS_SIMULATOR_ID": "",  # verify/prepare must work with no simulator discovery
                    "TRIPVENTORY_IOS_PREBUILT_FRAMEWORK": "false",
                    "TRIPVENTORY_IOS_REQUIRE_PREBUILT_FRAMEWORK": "false",
                    "OUTCOME": outcome,
                }
                # Do not inherit the invoking launcher memory profile; exercise
                # the actual hosted default and preserve an explicit override.
                env.pop("GRADLE_OPTS", None)
                env.pop("TRIPVENTORY_IOS_GRADLE_ARGS", None)
                complete = outcome in ("complete", "explicit-memory-override")
                if outcome == "explicit-memory-override":
                    env["GRADLE_OPTS"] = "-Xmx384m"
                    env["TRIPVENTORY_IOS_GRADLE_ARGS"] = "--no-daemon --max-workers=2 -Dorg.gradle.jvmargs=-Xmx5g -Pkotlin.daemon.jvmargs=-Xmx1g"
                for phase in ("--framework-only", "--verify-framework"):
                    result = subprocess.run(
                        ["bash", runner, phase], capture_output=True, text=True, timeout=5, env=env,
                    )
                    expected = 0 if complete else 7 if outcome == "gradle-failed" and phase == "--framework-only" else 1
                    self.assertEqual(expected, result.returncode, result.stderr)
                    self.assertNotIn("Running Tripventory XCUITest", result.stdout)
                self.assertEqual(complete, marker.is_file())
                if outcome == "stale-binary":
                    self.assertFalse(binary.exists(), "A cached binary must not survive cold fallback")
                if complete:
                    self.assertEqual("fresh-binary", binary.read_text(encoding="utf-8").strip())
                    self.assertFalse((resources / "stale.txt").exists())
                    self.assertFalse((resources / "old-app.txt").exists())
                    # Nonempty corruption must not pass a cache readiness marker.
                    (resources / "fixture.txt").write_text("corrupted resource", encoding="utf-8")
                    corrupt = subprocess.run(["bash", runner, "--verify-framework"],
                                             capture_output=True, text=True, timeout=5, env=env)
                    self.assertEqual(1, corrupt.returncode)
                    (resources / "fixture.txt").write_text("resource\n", encoding="utf-8")
                    binary.write_text("corrupted framework", encoding="utf-8")
                    corrupt = subprocess.run(["bash", runner, "--verify-framework"],
                                             capture_output=True, text=True, timeout=5, env=env)
                    self.assertEqual(1, corrupt.returncode)
                gradle_call, wrapper_opts = calls.read_text(encoding="utf-8").splitlines()
                self.assertIn(":composeApp:embedAndSignAppleFrameworkForXcode", gradle_call)
                self.assertIn("-Ptripventory.iosSimOnly=true", gradle_call)
                self.assertIn("--no-daemon", gradle_call)
                if outcome == "explicit-memory-override":
                    self.assertIn("--max-workers=2 -Dorg.gradle.jvmargs=-Xmx5g -Pkotlin.daemon.jvmargs=-Xmx1g", gradle_call)
                    self.assertEqual("launcher -Xmx384m", wrapper_opts)
                else:
                    self.assertIn("--max-workers=1 -Dorg.gradle.jvmargs=-Xmx4g -Pkotlin.daemon.jvmargs=-Xmx768m", gradle_call)
                    self.assertEqual("launcher -Xmx256m", wrapper_opts)
                    self.assertNotIn("-Xmx2g", gradle_call)

    def test_workflow_saves_only_verified_framework_before_running_full_xcuitest(self):
        workflow = (SCRIPT.parents[1] / ".github/workflows/ci.yml").read_text(encoding="utf-8")
        job = workflow.split("  verify-ios:\n", 1)[1]
        restore = job.index("actions/cache/restore@v5")
        verify = job.index("--verify-framework")
        prep = job.index("--framework-only")
        save = job.index("actions/cache/save@v5")
        tests = job.index('TRIPVENTORY_IOS_REQUIRE_PREBUILT_FRAMEWORK: "true"')
        self.assertEqual([restore, verify, prep, save, tests], sorted([restore, verify, prep, save, tests]))
        self.assertIn("ios-framework-v2-jdk${{ env.JAVA_VERSION }}", job[restore:verify])
        self.assertIn("steps.ios-framework-build.outcome == 'success'", job[prep:save])
        self.assertIn("steps.ios-framework-cache.outputs.cache-hit != 'true'", job[prep:save])
        self.assertIn("steps.ios-framework-cache.outputs.cache-primary-key", job[save:tests])

    def test_konan_cache_warming_is_bounded_and_only_after_successful_tests(self):
        workflow = (SCRIPT.parents[1] / ".github/workflows/ci.yml").read_text(encoding="utf-8")
        job = workflow.split("  verify-ios:\n", 1)[1].split("  build-web-e2e:\n", 1)[0]
        restore = job.split("      - name: Restore Kotlin/Native toolchain and compiler caches\n", 1)[1].split("      - ", 1)[0]
        self.assertIn("id: ios-konan-cache", restore)
        self.assertIn("steps.ios-framework-verified.outputs.reuse != 'true'", restore)
        self.assertIn("uses: actions/cache/restore@v5", restore)
        self.assertIn("path: ~/.konan", restore)
        self.assertIn("key: ${{ runner.os }}-konan-${{ hashFiles('gradle/libs.versions.toml') }}", restore)
        self.assertIn("${{ runner.os }}-konan-", restore)
        xcuitest = job.split("      - name: Build framework, Xcode app, and run XCUITest\n", 1)[1].split("      - ", 1)[0]
        self.assertIn("id: ios-xcuitest", xcuitest)
        self.assertNotIn("continue-on-error", xcuitest)
        save_name = "      - name: Save Kotlin/Native toolchain and compiler caches (optional)\n"
        save = job.split(save_name, 1)[1].split("      - ", 1)[0]
        for guard in ("success()", "steps.ios-framework-build.outcome == 'success'",
                      "steps.ios-xcuitest.outcome == 'success'",
                      "steps.ios-konan-cache.outputs.cache-hit != 'true'",
                      "steps.ios-konan-cache.outputs.cache-primary-key != ''"):
            self.assertIn(guard, save)
        self.assertIn("continue-on-error: true", save)
        self.assertIn("timeout-minutes: 4", save)
        self.assertIn("uses: actions/cache/save@v5", save)
        self.assertIn("path: ~/.konan", save)
        self.assertIn("key: ${{ steps.ios-konan-cache.outputs.cache-primary-key }}", save)
        self.assertLess(job.index("name: ios-xcresult"), job.index(save_name))
        self.assertLess(job.index("name: ios-swiftpm-resolved"), job.index(save_name))
        self.assertLess(job.index(save_name), job.index("name: Collect CoreSimulator logs"))
        self.assertEqual(2, job.count("path: ~/.konan"))

    def test_native_chrome_evidence_is_passed_only_to_hosted_automatic_simulator_tests(self):
        # Exercise the actual launcher with an already verified local test framework
        # and fake Xcode binaries. Do not boot or erase a real simulator.
        import hashlib
        import shutil
        marker_name = "TEST_RUNNER_TRIPVENTORY_NATIVE_CHROME_EVIDENCE"
        direct_name = "TRIPVENTORY_NATIVE_CHROME_EVIDENCE"
        cases = [
            ("hosted", "true", "github-hosted", "true", None, True),
            ("local", "", "", "", None, False),
            ("self-hosted", "true", "self-hosted", "true", None, False),
            ("missing-actions", "", "github-hosted", "true", None, False),
            ("missing-ci", "true", "github-hosted", "", None, False),
            ("unknown-runner", "true", "", "true", None, False),
            ("explicit-device", "true", "github-hosted", "true", "PRIVATE-SIMULATOR", False),
            ("explicit-empty-override", "true", "github-hosted", "true", "", False),
        ]
        for name, actions, runner_env, ci, override, enabled in cases:
            for xctestrun in ("true", "false"):
                with self.subTest(case=name, xctestrun=xctestrun), tempfile.TemporaryDirectory() as directory:
                    root = Path(directory)
                    scripts = root / "scripts"
                    scripts.mkdir()
                    launcher = scripts / SCRIPT.name
                    launcher.write_bytes(SCRIPT.read_bytes())
                    package = root / "iosApp/Tripventory.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved"
                    package.parent.mkdir(parents=True)
                    package.write_text("fixture", encoding="utf-8")
                    binary = root / "composeApp/build/xcode-frameworks/Debug/iphonesimulator27.2/ComposeApp.framework/ComposeApp"
                    binary.parent.mkdir(parents=True)
                    binary.write_bytes(b"fixture framework")
                    resource = root / "composeApp/build/compose-resources-cache/resource.txt"
                    resource.parent.mkdir(parents=True)
                    resource.write_bytes(b"fixture resource")
                    marker = root / "composeApp/build/xcode-frameworks/.tripventory-framework-ready"
                    marker.write_text("".join(sorted(
                        hashlib.sha256(path.read_bytes()).hexdigest() + "  " + str(path.relative_to(root)) + "\n"
                        for path in (binary, resource)
                    )), encoding="utf-8")
                    bin_dir = root / "bin"
                    bin_dir.mkdir()
                    calls = root / "calls"
                    stubs = {
                        "xcodebuild": '''if [[ "$*" == "-version" ]]; then echo Xcode 27.2; exit 0; fi
if [[ "$*" == *"build-for-testing"* ]]; then
  echo "build|${TEST_RUNNER_TRIPVENTORY_NATIVE_CHROME_EVIDENCE-unset}|${TRIPVENTORY_NATIVE_CHROME_EVIDENCE-unset}" >> "$CALLS"
  mkdir -p iosApp/build/DerivedData/Build/Products/Debug-iphonesimulator/Tripventory.app
  if [[ "$XCTESTRUN" == true ]]; then touch iosApp/build/DerivedData/Build/Products/Tripventory.xctestrun; fi
elif [[ "$*" == *"test-without-building"* ]]; then
  echo "test|${TEST_RUNNER_TRIPVENTORY_NATIVE_CHROME_EVIDENCE-unset}|${TRIPVENTORY_NATIVE_CHROME_EVIDENCE-unset}" >> "$CALLS"
else exit 98; fi
''',
                        "xcrun": '''if [[ "$*" == "simctl list devices available" ]]; then echo fixture-automatic-selection
elif [[ "$*" == "simctl boot "* || "$*" == "simctl bootstatus "* ]]; then :
else exit 99; fi
''',
                        # The macOS awk parser is independent of this privacy gate.
                        # Supply its automatic simulator result portably on Linux.
                        "awk": '''if [[ "${1:-}" == "-v" && "${2:-}" == target=* ]]; then
  cat >/dev/null
  echo "AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE|iOS 27.2|iPhone 17e"
else exec "$REAL_AWK" "$@"; fi
''',
                    }
                    for stub_name, content in stubs.items():
                        path = bin_dir / stub_name
                        path.write_text("#!/usr/bin/env bash\nset -eu\n" + content, encoding="utf-8")
                        path.chmod(0o755)
                    env = {
                        **os.environ,
                        "GITHUB_ACTIONS": actions, "RUNNER_ENVIRONMENT": runner_env, "CI": ci,
                        marker_name: "github-hosted-ephemeral-v1", direct_name: "inherited-invalid",
                        "PATH": f"{bin_dir}{os.pathsep}{os.environ['PATH']}", "CALLS": str(calls),
                        "REAL_AWK": shutil.which("awk"), "XCTESTRUN": xctestrun,
                        "TRIPVENTORY_IOS_PREBUILT_FRAMEWORK": "true",
                        "TRIPVENTORY_IOS_REQUIRE_PREBUILT_FRAMEWORK": "true",
                        "TRIPVENTORY_IOS_DERIVED_CACHE_HIT": "false",
                        "TRIPVENTORY_IOS_SOURCE_PACKAGES_DIR": str(root / "packages"),
                        "TRIPVENTORY_XCODE_RESULT_BUNDLE": str(root / "result.xcresult"),
                    }
                    env.pop("TRIPVENTORY_IOS_SIMULATOR_ID", None)
                    if override is not None:
                        env["TRIPVENTORY_IOS_SIMULATOR_ID"] = override
                    result = subprocess.run(["bash", launcher], capture_output=True, text=True, timeout=5, env=env)
                    self.assertEqual(0, result.returncode, result.stderr)
                    expected = "github-hosted-ephemeral-v1" if enabled else "unset"
                    self.assertEqual(["build|unset|unset", f"test|{expected}|unset"], calls.read_text().splitlines())
                    self.assertEqual(enabled, "Native chrome evidence enabled" in result.stdout)

    def test_default_still_checks_the_exact_xcode_version(self):
        result, calls = self.invoke()
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertIn("found 0.1", result.stderr)
        self.assertEqual(1, len(calls.splitlines()))
        self.assertIn("xcodebuild -version", calls)


if __name__ == "__main__":
    unittest.main()
