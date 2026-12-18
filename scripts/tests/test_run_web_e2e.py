"""Run the real web E2E launcher against a stub toolchain to pin failure semantics."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

LAUNCHER = Path(__file__).resolve().parents[1] / "run-web-e2e.sh"


class RunWebE2ETest(unittest.TestCase):
    def launch(self, status, ci, skip_install=True, prebuilt=True, workers="1"):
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

            executable(bin_dir / "docker", "exit 0")
            executable(bin_dir / "curl", 'test -f "$CALLS.backend"')
            executable(bin_dir / "java", 'printf "%s\\n" "$*" > "$CALLS.backend"\nexec sleep 60')
            executable(bin_dir / "jwebserver", "exec sleep 60")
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
                       TRIPVENTORY_VERIFY_MODE="local",
                       DISPLAY="fixture", CALLS=str(calls), TEST_STATUS=str(status),
                       TRIPVENTORY_BACKEND_JAR=str(jar) if prebuilt else "",
                       TRIPVENTORY_WEB_DIST_DIR=str(dist) if prebuilt else "",
                       TRIPVENTORY_E2E_SKIP_BROWSER_INSTALL="true" if skip_install else "false",
                       TRIPVENTORY_SCREENSHOT_DIR=str(evidence), TRIPVENTORY_E2E_WORKERS=workers,
                       TRIPVENTORY_WEB_BASE_URL="http://127.0.0.1:8080",
                       TRIPVENTORY_BACKEND_BASE_URL="http://127.0.0.1:8081",
                       TRIPVENTORY_WEB_PORT="8080", SERVER_PORT="8081")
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
            scope = " -Ptripventory.e2eOnly=true" if prebuilt else ""
            expected.append(f":e2eTest:test{scope} --tests ExampleTest")
            self.assertEqual(expected, calls.read_text().splitlines())
            self.assertEqual("true" if prebuilt and not skip_install else "false",
                             Path(str(calls) + ".install").read_text().strip())
            self.assertTrue((evidence / "first-attempt.png").exists())
            backend_args = Path(str(calls) + ".backend").read_text()
            self.assertEqual(workers == "2", "--tripventory.local.e2e-parallel=true" in backend_args)
            self.assertEqual(workers == "2", "--server.address=127.0.0.1" in backend_args)

    def test_help_stops_before_toolchain_or_service_startup(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "scripts").mkdir()
            launcher = root / "scripts/run-web-e2e.sh"
            shutil.copyfile(LAUNCHER, launcher)
            for mode in ("local", "ci-only"):
                for flag in ("--help", "-h"):
                    with self.subTest(mode=mode, flag=flag):
                        result = subprocess.run(
                            ["bash", str(launcher), flag], cwd=root.parent,
                            env=dict(os.environ, TRIPVENTORY_VERIFY_MODE=mode),
                            capture_output=True, text=True, timeout=5,
                        )
                        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
                        self.assertIn("--tests '*Explore*'", result.stdout)
                        self.assertFalse((root / "e2eTest").exists())

    def test_ci_only_stops_before_toolchain_or_service_startup(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "scripts").mkdir()
            shutil.copyfile(LAUNCHER, root / "scripts/run-web-e2e.sh")
            result = subprocess.run(
                ["bash", str(root / "scripts/run-web-e2e.sh")],
                env=dict(os.environ, TRIPVENTORY_VERIFY_MODE="ci-only"),
                capture_output=True, text=True, timeout=5,
            )
            self.assertEqual(2, result.returncode, result.stdout + result.stderr)
            self.assertIn("local Playwright disabled", result.stderr)
            self.assertFalse((root / "e2eTest").exists())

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

    def test_parallel_mode_binds_the_local_fixture_backend(self):
        self.launch(0, "true", workers="2")


if __name__ == "__main__":
    unittest.main()
