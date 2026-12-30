"""Run the real web E2E launcher against a stub toolchain to pin failure semantics."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

LAUNCHER = Path(__file__).resolve().parents[1] / "run-web-e2e.sh"
GATE = LAUNCHER.parent / "lib/wait-for-e2e-readiness.sh"


class RunWebE2ETest(unittest.TestCase):
    def launch(self, status, ci, skip_install=True, prebuilt=True, workers="1", overlap=False,
               failed_probe="", expected_status=None, reject_before_gate=False, shard="all"):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "scripts/lib").mkdir(parents=True)
            shutil.copyfile(LAUNCHER, root / "scripts/run-web-e2e.sh")
            shutil.copyfile(GATE, root / "scripts/lib/wait-for-e2e-readiness.sh")
            (root / "scripts/lib/local-postgis.sh").write_text(
                "local_postgis_init() { :; }\ndocker_usable() { return 0; }\nlocal_postgis_stop() { :; }\n"
            )
            bin_dir = root / "bin"
            bin_dir.mkdir()

            def executable(path, content):
                path.write_text("#!/bin/sh\n" + content + "\n")
                path.chmod(0o755)

            executable(bin_dir / "docker", "exit 0")
            executable(bin_dir / "curl",
                       'case "$*" in *actuator/health) probe=backend;; *localhost*) probe=second;; *) probe=ui;; esac\n'
                       'if [ "$probe" = "$FAILED_PROBE" ]; then exit 1; fi\n'
                       'if [ "$DELAY_PROBES" = true ] && [ ! -f "$CALLS.before-gate" ]; then exit 1; fi\n'
                       'test -f "$CALLS.backend" || exit 1\n'
                       'echo "$probe" >> "$CALLS.probes"')
            executable(bin_dir / "java", 'printf "%s\\n" "$*" > "$CALLS.backend"\n'
                       'if [ "$FAILED_PROBE" = backend ]; then exit 1; fi\nexec sleep 60')
            executable(bin_dir / "jwebserver",
                       'if [ "$FAILED_PROBE" = ui ]; then exit 1; fi\nexec sleep 60')
            executable(root / "gradlew",
                       'printf "%s\\n" "$*" >> "$CALLS"\n'
                       'if [ "$1" = ":e2eTest:test" ]; then\n'
                       'echo "$TRIPVENTORY_E2E_INSTALL_ON_TEST" > "$CALLS.install"\n'
                       'if [ -n "$TRIPVENTORY_E2E_READINESS_DIR" ]; then\n'
                       'echo "$TRIPVENTORY_E2E_READINESS_DIR" > "$CALLS.before-gate"\n'
                       'if [ "$REJECT_BEFORE_GATE" = true ]; then exit "$TEST_STATUS"; fi\n'
                       'bash scripts/lib/wait-for-e2e-readiness.sh "$TRIPVENTORY_E2E_READINESS_DIR" || exit $?\n'
                       'fi\n'
                       'touch "$CALLS.test-entered"\n'
                       'exit "$TEST_STATUS"; fi\n'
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
                       RUNNER_TEMP=str(root), FAILED_PROBE=failed_probe,
                       DELAY_PROBES="true" if overlap and ci == "true" and prebuilt and not failed_probe and not reject_before_gate else "false",
                       REJECT_BEFORE_GATE="true" if reject_before_gate else "false",
                       TRIPVENTORY_E2E_BROWSER="chromium",
                       TRIPVENTORY_E2E_SHARD=shard,
                       TRIPVENTORY_E2E_OVERLAP_READY="true" if overlap else "false",
                       TRIPVENTORY_E2E_READINESS_DIR="",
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
            self.assertEqual(status if expected_status is None else expected_status,
                             result.returncode, result.stdout + result.stderr)
            before_gate = Path(str(calls) + ".before-gate")
            self.assertEqual(overlap and ci == "true" and prebuilt, before_gate.exists())
            if before_gate.exists():
                self.assertFalse(Path(before_gate.read_text().strip()).exists(), "gate directory leaked")
            self.assertEqual(not failed_probe and not reject_before_gate,
                             Path(str(calls) + ".test-entered").exists())
            if not failed_probe and not reject_before_gate:
                self.assertEqual(["backend", "ui"] + (["second"] if workers == "2" else []),
                                 Path(str(calls) + ".probes").read_text().splitlines())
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
            self.assertIn("--tripventory.local.story-fixture=true", backend_args)
            self.assertIn("--tripventory.local.recorded-track-fixture=true", backend_args)
            self.assertEqual(workers == "2", "--tripventory.local.e2e-parallel=true" in backend_args)
            self.assertIn("--tripventory.local.e2e-knowledge-fixture=true", backend_args)
            self.assertEqual(shard in ("all", "catalogue", "discovery"),
                             "--tripventory.local.e2e-country-seal-fixture=true" in backend_args)
            self.assertEqual(workers == "2", "--server.address=127.0.0.1" in backend_args)

    def test_nordic_fixture_is_scoped_to_discovery_catalogue_and_full_processes(self):
        for shard in ("discovery", "catalogue", "smoke-explore", "journeys"):
            with self.subTest(shard=shard):
                self.launch(0, "true", shard=shard)

    def test_prebuilt_ci_preparation_can_start_before_all_successful_probes(self):
        self.launch(0, "true", overlap=True, skip_install=False, workers="2")

    def test_prebuilt_ci_never_enters_test_after_backend_or_ui_failure(self):
        for probe in ("backend", "ui"):
            with self.subTest(probe=probe):
                self.launch(0, "true", overlap=True, failed_probe=probe, expected_status=1)

    def test_preparation_failure_preserves_exit_and_cleans_gate(self):
        self.launch(17, "true", overlap=True, reject_before_gate=True)

    def test_overlap_flag_does_not_change_local_or_nonprebuilt_flow(self):
        self.launch(0, "false", overlap=True)
        self.launch(0, "true", overlap=True, prebuilt=False)

    def test_missing_gate_and_missing_result_fail_closed(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "sleep").write_text("#!/bin/sh\nexit 0\n")
            (root / "sleep").chmod(0o755)
            for directory in (root, root / "absent"):
                with self.subTest(directory=directory):
                    result = subprocess.run(
                        ["bash", str(GATE), str(directory)], capture_output=True, text=True,
                        env=dict(os.environ, PATH=f"{root}:{os.environ['PATH']}"), timeout=15,
                    )
                    self.assertEqual(1, result.returncode, result.stdout + result.stderr)
                    self.assertIn("readiness", result.stderr)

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

    def test_invalid_workers_or_parallel_port_fail_before_postgis_bootstrap(self):
        for workers, port, message in (
            ("4", "8080", "TRIPVENTORY_E2E_WORKERS must be 1 or 2."),
            ("2", "9090", "Two E2E workers require the standard loopback origins and ports."),
        ):
            with self.subTest(workers=workers, port=port), tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                (root / "scripts/lib").mkdir(parents=True)
                launcher = root / "scripts/run-web-e2e.sh"
                shutil.copyfile(LAUNCHER, launcher)
                (root / "scripts/lib/local-postgis.sh").write_text(
                    "local_postgis_init() { :; }\ndocker_usable() { return 1; }\nlocal_postgis_stop() { :; }\n"
                    "local_postgis_toolchain() { touch \"$BOOTSTRAP_MARKER\"; }\nlocal_postgis_start() { :; }\n"
                )
                (root / ".env").write_text(f"TRIPVENTORY_WEB_PORT={port}\n")
                marker = root / "postgis-bootstrap"
                result = subprocess.run(
                    ["bash", str(launcher)], timeout=5, capture_output=True, text=True,
                    env=dict(os.environ, DB_URL="", TRIPVENTORY_VERIFY_MODE="local",
                             TRIPVENTORY_E2E_WORKERS=workers, TRIPVENTORY_WEB_PORT="8080",
                             TRIPVENTORY_WEB_BASE_URL="http://127.0.0.1:8080",
                             TRIPVENTORY_BACKEND_BASE_URL="http://127.0.0.1:8081",
                             SERVER_PORT="8081", BOOTSTRAP_MARKER=str(marker)),
                )
                self.assertEqual(1, result.returncode, result.stdout + result.stderr)
                self.assertIn(message, result.stderr)
                self.assertFalse(marker.exists(), "Invalid configuration started PostGIS bootstrap")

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
