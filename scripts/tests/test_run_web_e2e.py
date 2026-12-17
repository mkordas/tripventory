"""Run the real web E2E launcher against a stub toolchain to pin failure semantics."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

LAUNCHER = Path(__file__).resolve().parents[1] / "run-web-e2e.sh"


class RunWebE2ETest(unittest.TestCase):
    def launch(self, status, ci, skip_install=True, prebuilt=True):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "scripts/lib").mkdir(parents=True)
            shutil.copyfile(LAUNCHER, root / "scripts/run-web-e2e.sh")
            (root / "scripts/lib/local-postgis.sh").write_text(
                "local_postgis_init() { :; }\ndocker_usable() { return 0; }\nlocal_postgis_stop() { :; }\n"
            )
            bin_dir = root / "bin"
            bin_dir.mkdir()

            def executable(path, content):
                path.write_text("#!/bin/sh\n" + content + "\n")
                path.chmod(0o755)

            for name in ("docker", "curl"):
                executable(bin_dir / name, "exit 0")
            for name in ("java", "jwebserver"):
                executable(bin_dir / name, "exec sleep 60")
            executable(root / "gradlew",
                       'printf "%s\\n" "$*" >> "$CALLS"\n'
                       'if [ "$1" = ":e2eTest:test" ]; then printf "%s\\n" "$TRIPVENTORY_E2E_INSTALL_ON_TEST" > "$CALLS.install"; exit "$TEST_STATUS"; fi\n'
                       'exit 0')
            jar = root / ("backend.jar" if prebuilt else "backend/build/libs/backend-test.jar")
            jar.parent.mkdir(parents=True, exist_ok=True)
            jar.touch()
            dist = root / ("web" if prebuilt else "composeApp/build/dist/wasmJs/developmentExecutable")
            dist.mkdir(parents=True)
            evidence = root / "screenshots"
            evidence.mkdir()
            (evidence / "first-attempt.png").touch()
            calls = root / "calls"
            env = dict(os.environ, PATH=f"{bin_dir}:{os.environ['PATH']}", CI=ci,
                       DISPLAY="fixture", CALLS=str(calls), TEST_STATUS=str(status),
                       TRIPVENTORY_BACKEND_JAR=str(jar) if prebuilt else "",
                       TRIPVENTORY_WEB_DIST_DIR=str(dist) if prebuilt else "",
                       TRIPVENTORY_E2E_SKIP_BROWSER_INSTALL="true" if skip_install else "false",
                       TRIPVENTORY_SCREENSHOT_DIR=str(evidence))
            result = subprocess.run(
                ["bash", str(root / "scripts/run-web-e2e.sh"), "--tests", "ExampleTest"],
                env=env, capture_output=True, text=True, timeout=15
            )
            self.assertEqual(status, result.returncode, result.stdout + result.stderr)
            expected = []
            if not prebuilt:
                tasks = [":backend:bootJar", ":composeApp:wasmJsBrowserDevelopmentExecutableDistribution"]
                if not skip_install:
                    tasks.append(":e2eTest:installPlaywrightBrowsers")
                expected.append(" ".join(tasks + [":e2eTest:testClasses"]))
            expected.append(":e2eTest:test --tests ExampleTest")
            self.assertEqual(expected, calls.read_text().splitlines())
            self.assertEqual("true" if prebuilt and not skip_install else "false",
                             Path(str(calls) + ".install").read_text().strip())
            self.assertTrue((evidence / "first-attempt.png").exists())

    def test_ci_failure_is_not_replayed_or_masked(self):
        self.launch(17, "true")

    def test_ci_success_runs_once(self):
        self.launch(0, "true")

    def test_local_failure_is_not_replayed(self):
        self.launch(17, "false", prebuilt=False)

    def test_prebuilt_installs_browser_in_test_invocation(self):
        self.launch(0, "true", skip_install=False)

    def test_local_build_installs_browser_before_server(self):
        self.launch(0, "false", skip_install=False, prebuilt=False)


if __name__ == "__main__":
    unittest.main()
