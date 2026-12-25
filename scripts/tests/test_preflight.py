"""Preflight orchestration tests with real Git history and fake expensive checks."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch


SOURCE = Path(__file__).resolve().parents[1]


class PreflightTest(unittest.TestCase):
    def test_coordinate_evidence_runs_replay_tests_even_in_ci_only(self):
        self.write("scripts/data/coordinate-provenance.json", "{}\n")
        for validator in ("data-doctor.py", "validate-coordinate-provenance.py"):
            self.write("scripts/" + validator, "pass\n")
        self.write("scripts/data-doctor.py",
                   "import sys\nassert sys.argv[1:] == ['--baseline', 'scripts/data/quality-baseline.json']\n")
        patterns = ("test_data_doctor.py", "test_validate_coordinate_provenance.py",
                    "test_import_gnis_coordinates.py", "test_import_tigerweb_park_coordinates.py")
        for pattern in patterns:
            self.write("scripts/tests/" + pattern,
                       "import unittest\nclass Test(unittest.TestCase):\n def test_valid(self): pass\n")
        self.commit("coordinate evidence")
        self.assertIn("PASS coordinate evidence replay", self.preflight(0, "--ci-only"))
        self.write("scripts/tests/" + patterns[-1],
                   "import unittest\nclass Test(unittest.TestCase):\n def test_replay(self): self.fail('replay')\n")
        self.commit("broken importer replay")
        self.assertIn("FAIL coordinate evidence replay", self.preflight(1, "--ci-only"))
        (self.repo / "scripts/tests" / patterns[-1]).unlink()
        self.commit("missing importer replay")
        self.assertIn("FAIL coordinate evidence replay", self.preflight(1, "--ci-only"))

    def setUp(self):
        # The launcher environment must not change fixtures that exercise local mode.
        environment = patch.dict(os.environ)
        environment.start()
        self.addCleanup(environment.stop)
        os.environ.pop("TRIPVENTORY_VERIFY_MODE", None)
        os.environ.pop("CI", None)
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        root = Path(self.temp.name)
        # Inside the real Bash/Python entrypoint, mock only the OS query, never command selection.
        # Default existing orchestration fixtures to Linux even when run by a Mac developer.
        python_stubs = root / "python-stubs"
        python_stubs.mkdir()
        (python_stubs / "sitecustomize.py").write_text(
            "import os, platform\nplatform.system = lambda: os.environ.get('PREFLIGHT_TEST_OS', 'Linux')\n",
            encoding="utf-8",
        )
        os.environ["PYTHONPATH"] = str(python_stubs)
        os.environ.pop("PREFLIGHT_TEST_OS", None)
        self.repo = root / "repo"
        self.repo.mkdir()
        self.remote = root / "origin.git"
        self.git("init", "--bare", str(self.remote))
        self.git("init", "-b", "main")
        self.git("config", "user.name", "Preflight test")
        self.git("config", "user.email", "test@example.invalid")
        self.git("config", "commit.gpgsign", "false")
        self.git("remote", "add", "origin", str(self.remote))
        scripts = self.repo / "scripts"
        scripts.mkdir()
        for name in ("preflight.sh", "preflight.py"):
            shutil.copyfile(SOURCE / name, scripts / name)
        self.write("scripts/ci-changes.sh", "printf 'jvm=true\\nweb=false\\nandroid=false\\nios=false\\nui=false\\n'\n")
        self.write("scripts/check-digest.sh", "echo digest-executed\n")
        self.write("scripts/check-changed.sh", 'if [ "$1" = --dry-run ]; then echo "would run: scripts/check.sh shared"; else echo local-checks-executed; fi\n'.replace('"$1"', '"'+chr(36)+'{1:-}"'))
        # The integration tree contains the same Kotlin byte-limit declaration as the real build.
        self.write("build.gradle.kts", "val maxKotlinBytes = 65_536L\n")
        self.write("file.txt", "original\n")
        self.write("docs/implementation/NEXT_BACKLOG.md", "\n".join(f"stable line {n}" for n in range(20)) + "\n")
        self.commit("base")
        self.git("push", "-u", "origin", "main")
        self.git("checkout", "-b", "feature")
        self.write("file.txt", "feature\n")
        self.commit("feature")

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.repo, text=True,
                                       stderr=subprocess.STDOUT).strip()

    def write(self, name, contents):
        path = self.repo / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(contents, encoding="utf-8")

    def commit(self, message):
        self.git("add", "-A")
        self.git("commit", "-m", message)

    def preflight(self, expected, *args):
        before = self.git("rev-parse", "HEAD")
        status = self.git("status", "--porcelain")
        result = subprocess.run(["bash", "scripts/preflight.sh", *args], cwd=self.repo,
                                text=True, stdout=subprocess.PIPE,
                                stderr=subprocess.STDOUT, timeout=30)
        self.assertEqual(expected, result.returncode, result.stdout)
        self.assertEqual(before, self.git("rev-parse", "HEAD"))
        self.assertEqual(status, self.git("status", "--porcelain"))
        return result.stdout

    def private_log(self, output):
        log = Path(next(line[4:] for line in output.splitlines() if line.startswith("LOG ")))
        self.addCleanup(shutil.rmtree, log.parent)
        self.assertEqual(log.parent.stat().st_mode & 0o777, 0o700)
        self.assertEqual(log.stat().st_mode & 0o777, 0o600)
        return log

    def advance_main(self, name, contents):
        self.git("checkout", "main")
        self.write(name, contents)
        self.commit("advance main")
        self.git("push", "origin", "main")
        self.git("checkout", "feature")

    def test_clean_pass(self):
        output = self.preflight(0)
        self.assertIn("PASS local preflight", output)
        self.assertIn("local-checks-executed", output)
        self.assertIn("digest-executed", output)

    def test_rejects_duplicate_platform_flag_before_local_checks(self):
        self.write("scripts/ci-changes.sh",
                   "printf 'jvm=true\\nweb=false\\nandroid=false\\nios=false\\nui=false\\njvm=false\\n'\n")
        self.commit("make classifier emit conflicting JVM flags")
        output = self.preflight(1)
        self.assertIn("FAIL invalid change classification", output)
        self.assertNotIn("digest-executed", output)
        self.assertNotIn("local-checks-executed", output)

    def test_rejects_malformed_platform_scope_before_local_checks(self):
        required = ["jvm=true", "web=false", "android=false", "ios=false", "ui=false"]
        cases = {
            "missing platform": required[:-1],
            "unknown platform": required + ["desktop=false"],
            "non-boolean value": required[:-1] + ["ui=maybe"],
            "malformed output": required + ["unexpected diagnostic"],
        }
        for name, lines in cases.items():
            with self.subTest(case=name):
                output_lines = "\n".join(lines) + "\n"
                self.write("scripts/ci-changes.sh", f"printf '{output_lines}'\n")
                self.commit(f"make classifier emit {name}")
                output = self.preflight(1)
                self.assertIn("FAIL invalid change classification", output)
                self.assertNotIn("digest-executed", output)
                self.assertNotIn("local-checks-executed", output)

    def test_ci_only_checks_curated_nature_set_generator_before_selected_jobs(self):
        self.write("scripts/generate-curated-nature-sets.py", "# changed source")
        self.write(
            "scripts/tests/test_generate_curated_nature_sets.py",
            "import unittest\n"
            "class NatureSets(unittest.TestCase):\n"
            "    def test_drift(self):\n"
            "        self.fail('generated catalogue differs')\n"
            "if __name__ == '__main__': unittest.main()\n",
        )
        self.commit("drift in the curated nature sets")
        output = self.preflight(1, "--ci-only")
        self.assertIn("FAIL curated nature sets differ from generator output", output)
        self.assertNotIn("local-checks-executed", output)

    def test_ci_only_rejects_missing_curated_nature_set_check(self):
        self.write("scripts/generate-curated-nature-sets.py", "# changed source")
        self.commit("requires absent curated nature test")
        output = self.preflight(1, "--ci-only")
        self.assertIn("FAIL curated nature sets differ from generator output", output)
        self.assertNotIn("local-checks-executed", output)

    def test_summary_retains_full_log_and_disables_reruns(self):
        self.write("scripts/check-changed.sh", """if [ "${1:-}" = --dry-run ]; then exit 0; fi
echo noisy-local-check
test "${CHECK_NO_RETRY:-}" = 1 || exit 1
echo 'WARNING: 1 test(s) were skipped'
""")
        self.commit("session-specific test launcher")
        output = self.preflight(2, "--summary-only")
        self.assertIn("NOT_RUN some selected tests", output)
        self.assertNotIn("noisy-local-check", output)
        log = self.private_log(output)
        self.assertIn("noisy-local-check", log.read_text())

    def test_summary_keeps_first_actionable_failure(self):
        self.write("scripts/check-changed.sh", """if [ "${1:-}" = --dry-run ]; then exit 0; fi
for i in 1 2 3 4 5 6 7 8 9; do echo noise; done
echo 'e: broken-contract.kt:42'
exit 1
""")
        self.commit("failing test")
        output = self.preflight(1, "--summary-only")
        self.assertIn("DETAIL selected local checks: e: broken-contract.kt:42", output)
        self.assertNotIn("noise", output)
        self.private_log(output)

    def test_compile_only_runs_exact_main_source_tasks_with_private_log(self):
        self.write("gradlew", """#!/bin/bash
printf 'ARG=%s\\n' "$@"
echo compiler-diagnostic-on-stderr >&2
exit "${MOCK_GRADLE_EXIT:-0}"
""")
        (self.repo / "gradlew").chmod(0o755)
        self.write("scripts/check-changed.sh", "exit 93\n")
        self.write("scripts/run-web-e2e.sh", "exit 94\n")
        self.write("scripts/tests/test_generate_curated_nature_sets.py", "raise SystemExit(95)\n")
        self.commit("fake compile and fail-fast non-compile entrypoints")

        with patch.dict(os.environ, {"TASK": "test", "CHECK_RERUN": "1", "CHECK_GRADLE_SCOPE": "full"}):
            output = self.preflight(0, "--compile-only")
        self.assertIn("PASS local JVM compile only", output)
        self.assertIn("remain in CI", output)
        self.assertNotIn("compiler-diagnostic-on-stderr", output)
        log = self.private_log(output).read_text()
        self.assertIn("compiler-diagnostic-on-stderr", log)
        self.assertLess(log.index("digest-executed"), log.index("compiler-diagnostic-on-stderr"))
        self.assertEqual(
            [line[4:] for line in log.splitlines() if line.startswith("ARG=")],
            [":shared:compileKotlinJvm", ":backend:compileKotlin", ":composeApp:compileKotlinJvm",
             "-Ptripventory.jvmOnly=true", "-Pkotlin.compiler.execution.strategy=in-process",
             "-Dorg.gradle.jvmargs=-Xmx1024m -Dfile.encoding=UTF-8", "--max-workers=1",
             "--no-parallel", "--no-configuration-cache", "--no-daemon", "--console=plain"],
        )

        with patch.dict(os.environ, {"MOCK_GRADLE_EXIT": "17"}):
            output = self.preflight(1, "--summary-only", "--compile-only")
        self.assertIn("FAIL local JVM compile (Gradle exit 17)", output)
        self.assertNotIn("PASS local JVM compile", output)
        self.assertIn("compiler-diagnostic-on-stderr", self.private_log(output).read_text())

    def test_compile_only_stops_before_gradle_when_digest_fails(self):
        self.write("gradlew", "#!/bin/bash\necho unexpected-gradle\n")
        (self.repo / "gradlew").chmod(0o755)
        self.write("scripts/check-digest.sh", "exit 92\n")
        self.commit("failing digest")
        output = self.preflight(1, "--compile-only")
        self.assertIn("FAIL repository integrity", output)
        self.assertNotIn("unexpected-gradle", self.private_log(output).read_text())

    def test_compile_only_stops_before_gradle_when_data_is_invalid(self):
        self.write("gradlew", "#!/bin/bash\necho unexpected-gradle\n")
        (self.repo / "gradlew").chmod(0o755)
        self.write("backend/src/main/resources/catalogue/test.tsv", "data\n")
        self.write("scripts/data-doctor.py", "raise SystemExit(1)\n")
        self.commit("failing catalogue validation")
        output = self.preflight(1, "--compile-only")
        self.assertIn("FAIL scripts/data-doctor.py", output)
        self.assertNotIn("unexpected-gradle", self.private_log(output).read_text())

    def test_compile_only_rejects_a_checkout_changed_during_gradle(self):
        self.write("gradlew", "#!/bin/bash\necho changed >> file.txt\n")
        (self.repo / "gradlew").chmod(0o755)
        self.commit("test drift during Gradle")
        result = subprocess.run(
            ["bash", "scripts/preflight.sh", "--compile-only"], cwd=self.repo,
            text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=30,
        )
        self.assertEqual(2, result.returncode, result.stdout)
        self.assertIn("checkout changed during verification", result.stdout)
        self.assertNotIn("PASS local JVM compile only", result.stdout)
        self.private_log(result.stdout)

    def test_compile_only_never_overrides_ci_only(self):
        output = self.preflight(2, "--compile-only", "--ci-only")
        self.assertIn("not allowed with argument", output)
        with patch.dict(os.environ, {"TRIPVENTORY_VERIFY_MODE": "ci-only"}):
            output = self.preflight(2, "--compile-only")
        self.assertIn("local Gradle disabled in ci-only mode", output)
        self.assertNotIn("LOG ", output)
        self.assertNotIn("RUN backend", output)

    def test_mac_defaults_to_compile_but_explicit_no_compile_defers(self):
        self.write("gradlew", '#!/bin/bash\nprintf "gradle-compile %s\\n" "$*"\n')
        (self.repo / "gradlew").chmod(0o755)
        self.write("scripts/check-changed.sh", 'printf "selected-mode %s\\n" "$*"\n')
        self.commit("fake Gradle and alternate modes")

        with patch.dict(os.environ, {"PREFLIGHT_TEST_OS": "Darwin"}):
            output = self.preflight(0)
            self.assertIn("PASS local JVM compile only", output)
            self.assertIn("gradle-compile :shared:compileKotlinJvm", self.private_log(output).read_text())
            for mode in ("--no-compile", "--ci-only"):
                output = self.preflight(0, mode)
                self.assertIn("selected-mode --digest-already-passed --ci-only", output)
                self.assertNotIn("RUN backend", output)
            output = self.preflight(0, "--ci-integration")
            self.assertIn("selected-mode --digest-already-passed --ci-backend", output)
            self.assertNotIn("RUN backend", output)
            with patch.dict(os.environ, {"TRIPVENTORY_VERIFY_MODE": "ci-only"}):
                output = self.preflight(0)
                self.assertIn("selected-mode --digest-already-passed --ci-only", output)
                self.assertNotIn("RUN backend", output)
            with patch.dict(os.environ, {"CI": "true"}):
                output = self.preflight(0)
                self.assertIn("selected-mode --digest-already-passed\n", output)
                self.assertNotIn("RUN backend", output)
            self.assertIn("not allowed with argument", self.preflight(2, "--no-compile", "--compile-only"))

        output = self.preflight(0)
        self.assertIn("selected-mode --digest-already-passed\n", output)
        self.assertNotIn("RUN backend", output)
        output = self.preflight(0, "--no-compile")
        self.assertIn("selected-mode --digest-already-passed --ci-only", output)

    def test_backend_without_docker_hands_off_to_ci_and_keeps_raw_gradle_log(self):
        # Exercise the actual selector/Gradle wrapper path from a backend change.
        self.git("checkout", "main")
        for name in ("check-changed.sh", "check.sh"):
            shutil.copyfile(SOURCE / name, self.repo / "scripts" / name)
            (self.repo / "scripts" / name).chmod(0o755)
        (self.repo / "scripts" / "ci-changes.sh").chmod(0o755)
        self.write("gradlew", """#!/bin/bash
echo raw-gradle-secret-diagnostic-not-in-summary
printf '%s\n' "$*"
if [ "$1" != :backend:testClasses ]; then exit 13; fi
if [ "${FAIL_GRADLE:-0}" = 1 ]; then echo 'e: could not compile backend tests'; exit 1; fi
""")
        (self.repo / "gradlew").chmod(0o755)
        self.commit("local runner fixture")
        self.git("push", "origin", "main")
        self.git("checkout", "-B", "feature", "main")
        self.write("backend/src/main/kotlin/Fake.kt", "// test only\n")
        self.commit("backend feature")
        output = self.preflight(0, "--summary-only", "--ci-integration")
        self.assertIn("CI_ONLY backend tests / PostGIS", output)
        self.assertIn("PASS local preflight", output)
        self.assertNotIn("raw-gradle-secret-diagnostic", output)
        log = self.private_log(output)
        self.assertEqual(log.read_text().count("digest-executed"), 1)
        gradle, = log.parent.glob("gradle.*")
        self.assertEqual(gradle.stat().st_mode & 0o777, 0o600)
        self.assertIn("raw-gradle-secret-diagnostic", gradle.read_text())
        self.assertIn(":backend:testClasses", gradle.read_text())
        self.assertNotIn(":backend:test ", gradle.read_text())
        with patch.dict(os.environ, {"FAIL_GRADLE": "1"}):
            output = self.preflight(1, "--summary-only", "--ci-integration")
        self.assertIn("e: could not compile backend tests", output)
        self.assertNotIn("PASS local preflight", output)
        self.private_log(output)

    def test_ci_integration_explicitly_defers_chromium_smoke(self):
        self.write("scripts/ci-changes.sh", "printf 'jvm=true\\nweb=true\\nandroid=false\\nios=false\\nui=true\\n'\n")
        self.write("scripts/run-web-e2e.sh", "exit 48\n")
        self.commit("UI checks")
        self.assertIn("CI_ONLY Chromium smoke", self.preflight(0, "--ci-integration"))
        self.assertIn("FAIL local Chromium smoke", self.preflight(1))

    def test_ci_only_defers_gradle_and_smoke_but_keeps_lightweight_gates(self):
        self.git("checkout", "main")
        for name in ("check-changed.sh", "check.sh"):
            shutil.copyfile(SOURCE / name, self.repo / "scripts" / name)
            (self.repo / "scripts" / name).chmod(0o755)
        self.write("scripts/ci-changes.sh",
                   'printf "jvm=true\\nweb=%s\\nandroid=true\\nios=false\\nui=true\\n" "${TEST_WEB:-true}"\n')
        (self.repo / "scripts/ci-changes.sh").chmod(0o755)
        self.write("scripts/run-web-e2e.sh", "echo unexpected-smoke; exit 48\n")
        self.write("gradlew", "#!/bin/bash\necho unexpected-gradle; exit 47\n")
        (self.repo / "gradlew").chmod(0o755)
        self.commit("local runner fixture")
        self.git("push", "origin", "main")
        self.git("checkout", "-B", "feature", "main")
        self.write("backend/src/main/kotlin/Fake.kt", "// backend\n")
        self.write("composeApp/src/commonMain/kotlin/Fake.kt", "// UI\n")
        self.write("e2eTest/src/test/kotlin/Fake.kt", "// e2e\n")
        self.commit("mixed feature")
        output = self.preflight(0, "--summary-only", "--ci-only")
        self.assertIn("CI_ONLY JVM compilation/tests", output)
        self.assertIn("CI_ONLY Wasm build and E2E compilation", output)
        self.assertIn("CI_ONLY Chromium smoke", output)
        self.assertIn("draft push only", output)
        log = self.private_log(output).read_text()
        self.assertIn("digest-executed", log)
        self.assertNotIn("unexpected-gradle", log)
        self.assertNotIn("unexpected-smoke", log)
        with patch.dict(os.environ, {"TRIPVENTORY_VERIFY_MODE": "ci-only"}):
            self.assertIn("draft push only", self.preflight(0, "--ci-integration"))
            guarded = subprocess.run(["bash", "scripts/check.sh", "composeApp"],
                                     cwd=self.repo, capture_output=True, text=True)
            self.assertEqual(2, guarded.returncode)
            self.assertIn("local Gradle disabled", guarded.stderr)
        with patch.dict(os.environ, {"TEST_WEB": "false"}):
            self.assertIn("FAIL cannot defer Wasm/E2E", self.preflight(1, "--ci-only"))

    def test_conflict_blocks_expensive_checks(self):
        self.advance_main("file.txt", "conflict\n")
        output = self.preflight(1)
        self.assertIn("FAIL merge conflict", output)
        self.assertNotIn("local-checks-executed", output)

    def test_clean_text_merge_with_duplicate_ticket_stops_before_checks(self):
        path = "docs/implementation/NEXT_BACKLOG.md"
        self.git("checkout", "main")
        original = (self.repo / path).read_text(encoding="utf-8")
        self.git("checkout", "feature")
        self.write(path, "### TV-902 - Feature insertion\n\n" + original)
        self.commit("feature assigns a new ID")
        self.advance_main(path, original + "\n### TV-902 - Independent main insertion\n")
        output = self.preflight(1, "--ci-only")
        self.assertIn("PASS merge simulation is clean", output)
        self.assertIn("FAIL duplicate backlog ticket IDs in tested integration: TV-902", output)
        self.assertNotIn("digest-executed", output)

    def test_duplicate_ticket_already_in_head_stops_before_checks(self):
        path = "docs/implementation/NEXT_BACKLOG.md"
        self.write(path, "### TV-7 - One\n\n### TV-7 - Two\n")
        self.commit("duplicate ticket in branch")
        self.assertIn("FAIL duplicate backlog ticket IDs in tested integration: TV-7", self.preflight(1, "--ci-only"))

    def test_behind_without_conflict(self):
        self.advance_main("unrelated.txt", "main\n")
        self.assertIn("branch is behind main", self.preflight(0))

    def test_dirty_checkout(self):
        self.write("new.txt", "uncommitted")
        self.assertIn("NOT_RUN preflight requires", self.preflight(2))

    def test_fetch_failure(self):
        self.git("remote", "set-url", "origin", str(self.remote / "missing"))
        self.assertIn("NOT_RUN cannot refresh", self.preflight(2))

    def test_whitespace_error(self):
        self.write("file.txt", "bad whitespace \n")
        self.commit("bad")
        self.assertIn("FAIL diff whitespace", self.preflight(1))

    def test_failed_checks(self):
        self.write("scripts/check-changed.sh", 'if [ "$1" = --dry-run ]; then exit 0; fi\nexit 1\n'.replace('"$1"', '"'+chr(36)+'{1:-}"'))
        self.commit("failed check")
        self.assertIn("FAIL selected local checks", self.preflight(1))

    def test_skipped_tests_not_passed(self):
        self.write("scripts/check-changed.sh", "echo 'WARNING: 1 test(s) were skipped'\n")
        self.commit("skipped checks")
        output = self.preflight(2)
        self.assertIn("NOT_RUN some selected tests", output)
        self.assertNotIn("PASS local preflight", output)

    def test_no_executed_local_tests_remains_not_run(self):
        self.write("scripts/check-changed.sh", "echo 'NOT_RUN :backend:test - no executed tests'\nexit 2\n")
        self.commit("tests did not execute")
        output = self.preflight(2)
        self.assertIn("NOT_RUN some selected tests had no executed results", output)
        self.assertNotIn("PASS selected local checks", output)
        self.assertNotIn("FAIL selected local checks", output)

    def test_ui_smoke_and_native_deferred(self):
        self.write("scripts/ci-changes.sh", "printf 'jvm=true\\nweb=true\\nandroid=true\\nios=true\\nui=true\\n'\n")
        self.write("scripts/run-web-e2e.sh", "echo smoke-executed\n")
        self.commit("UI checks")
        output = self.preflight(0)
        self.assertIn("PASS local Chromium smoke", output)
        self.assertIn("NOT_RUN android native", output)
        self.assertIn("NOT_RUN ios native", output)

    def test_data_validator_failure(self):
        self.write("backend/src/main/resources/catalogue/test.tsv", "data\n")
        self.write("scripts/data-doctor.py", "raise SystemExit(1)\n")
        self.commit("data")
        output = self.preflight(1)
        self.assertIn("FAIL scripts/data-doctor.py", output)
        self.assertNotIn("local-checks-executed", output)


class DigestContextOnlyTest(unittest.TestCase):
    def test_exact_backlog_ticket_check_does_not_run_the_heavy_suites(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            script = root / "scripts/check-digest.sh"
            script.parent.mkdir()
            shutil.copyfile(SOURCE / script.name, script)
            # Omit the full suite's executables: the fast mode must not touch them.
            backlog = root / "docs/implementation/NEXT_BACKLOG.md"
            digest = root / "docs/agent/CONTEXT_DIGEST.md"
            backlog.parent.mkdir(parents=True)
            digest.parent.mkdir()
            backlog.write_text("### TV-1234 - prior\n### TV-12345 - new\n")
            digest.write_text("Only TV-123456 and TV-12345-preview.\n")
            command = ["bash", str(script), "--context-only"]
            missing = subprocess.run(command, capture_output=True, text=True)
            self.assertEqual(1, missing.returncode)
            self.assertIn("backlog goes up to TV-12345", missing.stderr)
            digest.write_text("Current reference: TV-12345.\n")
            current = subprocess.run(command, capture_output=True, text=True)
            self.assertEqual(0, current.returncode, current.stderr)
            self.assertIn("OK digest mentions TV-12345", current.stdout)
            self.assertNotEqual(0, subprocess.run(["bash", str(script)], capture_output=True).returncode)
            backlog.write_text("")
            empty = subprocess.run(command, capture_output=True, text=True)
            self.assertEqual(1, empty.returncode)
            self.assertIn("has no ticket headings", empty.stderr)


if __name__ == "__main__":
    unittest.main()
