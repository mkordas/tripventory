"""Run the real web E2E launcher against a stub toolchain to pin failure semantics."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

LAUNCHER = Path(__file__).resolve().parents[1] / "run-web-e2e.sh"


class RunWebE2ETest(unittest.TestCase):
    def launch(self, status, ci):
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
                       'if [ "$1" = ":e2eTest:test" ]; then exit "$TEST_STATUS"; fi\n'
                       'exit 0')
            jar = root / "backend.jar"
            jar.touch()
            dist = root / "web"
            dist.mkdir()
            evidence = root / "screenshots"
            evidence.mkdir()
            (evidence / "first-attempt.png").touch()
            calls = root / "calls"
            env = dict(os.environ, PATH=f"{bin_dir}:{os.environ['PATH']}", CI=ci,
                       TRIPVENTORY_VERIFY_MODE="local",
                       DISPLAY="fixture", CALLS=str(calls), TEST_STATUS=str(status),
                       TRIPVENTORY_BACKEND_JAR=str(jar), TRIPVENTORY_WEB_DIST_DIR=str(dist),
                       TRIPVENTORY_E2E_SKIP_BROWSER_INSTALL="true",
                       TRIPVENTORY_SCREENSHOT_DIR=str(evidence))
            result = subprocess.run(
                ["bash", str(root / "scripts/run-web-e2e.sh"), "--tests", "ExampleTest"],
                env=env, capture_output=True, text=True, timeout=15
            )
            self.assertEqual(status, result.returncode, result.stdout + result.stderr)
            self.assertEqual([":e2eTest:testClasses", ":e2eTest:test --tests ExampleTest"],
                             calls.read_text().splitlines())
            self.assertTrue((evidence / "first-attempt.png").exists())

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
        self.launch(17, "false")


if __name__ == "__main__":
    unittest.main()
