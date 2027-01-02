#!/usr/bin/env python3
"""Read-only pre-push checks for a committed Tripventory change."""
import argparse
from collections import Counter
import os
import platform
from pathlib import Path
import re
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
BACKLOG_PATH = "docs/implementation/NEXT_BACKLOG.md"
BACKLOG_TICKET = re.compile(r"^### (TV-[0-9]+)[ \t]*-[ \t]*[^\n]+", re.MULTILINE)
COMPILE_ONLY_ARGS = (
    "./gradlew", ":shared:compileKotlinJvm", ":backend:compileKotlin", ":composeApp:compileKotlinJvm",
    "-Ptripventory.jvmOnly=true", "-Pkotlin.compiler.execution.strategy=in-process",
    "-Dorg.gradle.jvmargs=-Xmx1024m -Dfile.encoding=UTF-8",
    "--max-workers=1", "--no-parallel", "--no-configuration-cache",
    "--no-daemon", "--console=plain",
)


def run(args, *, env=None, capture=False, timeout=None):
    return subprocess.run(args, cwd=ROOT, env=env, text=True,
                          stdout=subprocess.PIPE if capture else None,
                          stderr=subprocess.STDOUT if capture else None,
                          timeout=timeout, check=False)


def git(*args):
    result = run(["git", *args], capture=True)
    if result.returncode:
        raise RuntimeError(result.stdout.strip() or "git " + " ".join(args))
    return result.stdout.strip()


def report(status, message):
    print(f"{status} {message}", flush=True)


class Output:
    def __init__(self, log=None):
        self.log = log

    def detail(self, text):
        if self.log:
            self.log.write(text)
            self.log.flush()
        elif text:
            print(text, end="", flush=True)

    def checked(self, args, *, env=None, timeout=None, label=None):
        self.detail("+ " + " ".join(args) + "\n")
        result = run(args, env=env, capture=bool(self.log), timeout=timeout)
        if self.log:
            self.detail(result.stdout or "")
            if result.returncode:
                self.failure(result.stdout or "", label or Path(args[0]).name)
        return result.returncode == 0

    def failure(self, text, label):
        if not self.log:
            return
        lines = [line.strip() for line in text.splitlines() if line.strip()]
        actionable = next((line for line in lines if re.search(
            r"(^e: |^error:|AssertionError|^fatal:|Plugin \[|^FAIL |^expected:)", line)), None)
        if not actionable:
            actionable = next((line for line in lines if line.startswith("FAILED ")),
                              lines[-1] if lines else "no diagnostic emitted")
        report("DETAIL", f"{label}: {actionable[:300]}")


def checkout_unchanged(head):
    if git("rev-parse", "HEAD") != head or git("status", "--porcelain", "--untracked-files=normal"):
        report("NOT_RUN", "checkout changed during verification; evidence is stale.")
        return False
    return True


def oversized_changed_kotlin(common, head, tested_tree):
    names = git("diff", "--name-only", "-z", "--no-renames", "--diff-filter=AMRT", common, head).split("\0")
    paths = [
        path for path in names
        if re.fullmatch(r"[^/]+/src/(?:[^/]*Main|main)/.+\.kt", path)
        and not {"build", ".gradle"}.intersection(path.split("/"))
    ]
    if not paths:
        return None, []
    build = git("cat-file", "blob", f"{tested_tree}:build.gradle.kts")
    limits = re.findall(r"^\s*val maxKotlinBytes = ([0-9_]+)L\s*$", build, re.MULTILINE)
    if len(limits) != 1:
        # Keep Gradle authoritative if its declaration stops being a single literal.
        return None, []
    limit = int(limits[0].replace("_", ""))
    oversized = []
    for path in paths:
        size = int(git("cat-file", "-s", f"{tested_tree}:{path}"))
        if size > limit:
            oversized.append((path, size))
    return limit, oversized


def verify(output, ci_integration=False, ci_only=False, compile_only=False):
    try:
        if git("status", "--porcelain", "--untracked-files=normal"):
            report("NOT_RUN", "preflight requires a clean committed checkout; commit intended changes first.")
            return 2
        head = git("rev-parse", "HEAD")
        # Update only the remote-tracking ref. Never merge, rebase or change the checkout.
        if not output.checked(["git", "fetch", "--no-tags", "--no-recurse-submodules", "origin",
                               "+refs/heads/main:refs/remotes/origin/main"], timeout=90):
            report("NOT_RUN", "cannot refresh origin/main; cached main is not sufficient.")
            return 2
        base = git("rev-parse", "refs/remotes/origin/main")
        common = git("merge-base", base, head)
        report("PASS", f"fresh origin/main {base[:12]}; HEAD {head[:12]}")
        tested_tree = head
        if common != base:
            result = run(["git", "merge-tree", "--write-tree", "--name-only", base, head],
                         capture=True)
            if result.returncode:
                output.detail(result.stdout)
                output.failure(result.stdout, "merge simulation")
                if result.returncode == 1:
                    report("FAIL", "merge conflict against fetched main; reconcile both intents before push.")
                    return 1
                report("NOT_RUN", "merge-tree could not verify integration (Git 2.38+ required).")
                return 2
            tested_tree = result.stdout.splitlines()[0].strip()
            report("PASS", "merge simulation is clean; branch is behind main.")
        else:
            report("PASS", "branch includes fetched main.")
        titles = Counter(BACKLOG_TICKET.findall(git("cat-file", "blob", f"{tested_tree}:{BACKLOG_PATH}")))
        duplicates = sorted(ticket for ticket, count in titles.items() if count > 1)
        if duplicates:
            shown = ", ".join(duplicates[:10])
            extra = f" (+{len(duplicates) - 10} more)" if len(duplicates) > 10 else ""
            report("FAIL", f"duplicate backlog ticket IDs in tested integration: {shown}{extra}")
            return 1
        if not output.checked(["git", "diff", "--check", common, head]):
            report("FAIL", "diff whitespace or conflict markers")
            return 1
        report("PASS", "diff integrity")
        kotlin_limit, oversized_kotlin = oversized_changed_kotlin(common, head, tested_tree)
        if oversized_kotlin:
            for path, size in oversized_kotlin:
                report("FAIL", f"{path} is {size} bytes in the tested integration; Kotlin source limit is {kotlin_limit}.")
            return 1
        paths = git("diff", "--name-only", "--no-renames", common, head)
        if not paths:
            report("PASS", "no changes relative to main; no local tests applicable.")
            return 0
        # The existing classifier and local selector remain authoritative.
        flags_result = subprocess.run(["bash", "scripts/ci-changes.sh", "--stdin"],
                                      cwd=ROOT, input=paths + "\n", text=True,
                                      capture_output=True, check=False)
        if flags_result.returncode:
            output.detail(flags_result.stderr)
            output.failure(flags_result.stderr, "change classification")
            report("FAIL", "change classification")
            return 1
        expected_flags = {"jvm", "web", "android", "ios", "ui"}
        flags = {}
        for line in flags_result.stdout.splitlines():
            key, separator, value = line.partition("=")
            if not separator or key not in expected_flags or key in flags or value not in {"true", "false"}:
                report("FAIL", "invalid change classification")
                return 1
            flags[key] = value
        if flags.keys() != expected_flags:
            report("FAIL", "invalid change classification")
            return 1
        report("PASS", "scope " + " ".join(f"{key}={value}" for key, value in flags.items()))
        env = os.environ.copy()
        # Pass the mode as an explicit selector flag; local contract fixtures exercise both modes.
        for key in ("TASK", "CHECK_GRADLE_SCOPE", "CHECK_INCLUDE_PERF", "CHECK_LOG_DIR",
                    "TRIPVENTORY_VERIFY_MODE"):
            env.pop(key, None)
        env["CHECK_BASE"] = base
        if output.log:
            env["CHECK_NO_RETRY"] = "1"
            env["CHECK_LOG_DIR"] = str(Path(output.log.name).parent)
        if not output.checked(["bash", "scripts/check-digest.sh"], env=env):
            report("FAIL", "repository integrity")
            return 1
        report("PASS", "repository integrity")
        nature_set_paths = {
            "scripts/generate-curated-nature-sets.py",
            "scripts/data/curated-nature-sets-i18n.json",
            "scripts/data/water-sets.json",
            "scripts/tests/test_generate_curated_nature_sets.py",
            *(f"backend/src/main/resources/catalogue/sets/{name}" for name in (
                "manifest.json", "world-icons-250.tsv", "islands.tsv",
                "national-parks.tsv", "peaks-volcanoes.tsv", "waterfalls.tsv", "caves.tsv", "deserts.tsv",
                "rivers-longest-100.tsv", "rivers-beautiful.tsv", "lakes-largest-100.tsv", "lakes-beautiful.tsv",
            )),
        }
        if not compile_only and any(
            path in nature_set_paths or path.startswith("backend/src/main/resources/catalogue/sets-i18n/")
            for path in paths.splitlines()
        ):
            command = ["python3", "-B", "scripts/tests/test_generate_curated_nature_sets.py"]
            if not output.checked(command, env=env):
                report("FAIL", "curated nature sets differ from generator output")
                return 1
            report("PASS", "curated nature sets match generator output")
        data_prefixes = ("backend/src/main/resources/catalogue/",
                         "composeApp/src/commonMain/composeResources/files/catalogue/",
                         "composeApp/src/commonMain/composeResources/files/i18n/",
                         "scripts/data/")
        legal_paths = (
            "docs/legal/DATA_SOURCES.md",
            "composeApp/src/commonMain/composeResources/files/legal/",
            "backend/src/main/resources/catalogue/data-source-header-refs.tsv",
            "backend/src/main/resources/catalogue/airport-passengers.tsv",
            "backend/src/main/resources/catalogue/country-classifications.properties",
            "scripts/check-data-sources.py",
            "scripts/tests/test_check_data_sources.py",
        )
        if any(path.startswith(data_prefixes) or path in {
                "scripts/data-doctor.py", "scripts/validate-coordinate-provenance.py"
        } for path in paths.splitlines()):
            for validator in ("scripts/data-doctor.py", "scripts/validate-coordinate-provenance.py"):
                args = ["python3", validator]
                if validator == "scripts/data-doctor.py" and "scripts/data/coordinate-provenance.json" in paths.splitlines():
                    args += ["--baseline", "scripts/data/quality-baseline.json"]
                if not output.checked(args, env=env):
                    report("FAIL", validator)
                    return 1
                report("PASS", validator)
        if "scripts/data/coordinate-provenance.json" in paths.splitlines():
            # Match the lightweight coordinate-evidence CI suite before push,
            # including the importer replay invariants (no Gradle or network).
            coordinate_tests = """import unittest
for pattern in ("test_data_doctor.py", "test_validate_coordinate_provenance.py",
                "test_import_gnis_coordinates.py", "test_import_tigerweb_park_coordinates.py"):
    suite = unittest.TestLoader().discover("scripts/tests", pattern=pattern)
    if not suite.countTestCases():
        raise SystemExit(f"Required tests not discovered: {pattern}")
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    if not result.wasSuccessful() or result.testsRun <= len(result.skipped):
        raise SystemExit(f"Required tests failed or were all skipped: {pattern}")
"""
            if not output.checked(["python3", "-B", "-c", coordinate_tests], env=env,
                                  label="coordinate evidence replay"):
                report("FAIL", "coordinate evidence replay")
                return 1
            report("PASS", "coordinate evidence replay")
        if any(
            path.startswith(legal_paths) or path in legal_paths for path in paths.splitlines()
        ):
            validator = "scripts/check-data-sources.py"
            if not output.checked(["python3", validator], env=env):
                report("FAIL", validator)
                return 1
            report("PASS", validator)
        if compile_only:
            report("RUN", "backend, shared and Compose JVM main sources; no local tests")
            # Direct task allowlist; do not inherit check.sh's TASK or test-selection behavior.
            # Stream Gradle output to the private log instead of buffering a build in memory.
            output.detail("+ " + " ".join(COMPILE_ONLY_ARGS) + "\n")
            result = subprocess.run(COMPILE_ONLY_ARGS, cwd=ROOT, stdout=output.log,
                                    stderr=subprocess.STDOUT, check=False)
            if result.returncode:
                report("FAIL", f"local JVM compile (Gradle exit {result.returncode}); see private log")
                return 1
            if not checkout_unchanged(head):
                return 2
            report("PASS", "local JVM compile only (backend + shared/Compose commonMain/jvmMain)")
            report("CI_ONLY", "tests and Android, iOS and Wasm verification remain in CI")
            return 0
        selected_checks = ["bash", "scripts/check-changed.sh", "--digest-already-passed"]
        if ci_only:
            selected_checks.append("--ci-only")
        elif ci_integration:
            selected_checks.append("--ci-backend")
        output.detail("+ " + " ".join(selected_checks) + "\n")
        incomplete = False
        no_test_evidence = False
        first_lines, diagnostic_lines = [], []
        with subprocess.Popen(selected_checks, cwd=ROOT, env=env,
                              text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT) as proc:
            for line in proc.stdout:
                output.detail(line)
                if line.startswith("DEFER "):
                    report("CI_ONLY", line.removeprefix("DEFER ").strip())
                if output.log and len(first_lines) < 8:
                    first_lines.append(line)
                if output.log and len(diagnostic_lines) < 8 and re.search(
                        r"^FAILED |^error:|^e: |AssertionError|^Plugin \[", line):
                    diagnostic_lines.append(line)
                if line.startswith("NOT_RUN :") and "no executed tests" in line:
                    no_test_evidence = True
                # Individual skips can still accompany executed tests and exit 0.
                if (re.search(r"WARNING: \d+ test\(s\) were skipped", line)
                        or "no test reports found" in line
                        or re.search(r"\(0 tests,", line)):
                    incomplete = True
            code = proc.wait()
            if code == 2 and no_test_evidence:
                report("NOT_RUN", "some selected tests had no executed results; verify them in CI.")
                return 2
            if code:
                output.failure("".join(diagnostic_lines or first_lines), "selected local checks")
                report("FAIL", "selected local checks")
                return 1
        if incomplete:
            report("NOT_RUN", "some selected tests were skipped or have no reports; fix local environment.")
        else:
            report("PASS", "selected local checks")
        if flags["ui"] == "true" and flags["web"] == "true" and (ci_integration or ci_only):
            report("CI_ONLY", "Chromium smoke (Tripventory CI); visual review still required")
        elif flags["ui"] == "true" and flags["web"] == "true":
            smoke_env = env.copy()
            for key in ("TRIPVENTORY_BACKEND_JAR", "TRIPVENTORY_WEB_DIST_DIR",
                        "TRIPVENTORY_E2E_EXCLUDE_TAGS"):
                smoke_env.pop(key, None)
            smoke_env.update(TRIPVENTORY_E2E_INCLUDE_TAGS="smoke",
                             TRIPVENTORY_E2E_BROWSER="chromium", CI="false")
            if not output.checked(["bash", "scripts/run-web-e2e.sh"], env=smoke_env):
                report("FAIL", "local Chromium smoke")
                return 1
            report("PASS", "local Chromium smoke")
        elif flags["web"] == "true":
            report("NOT_RUN", "browser integration smoke (CI gate, no UI change)")
        for platform in ("android", "ios"):
            if flags[platform] == "true":
                report("NOT_RUN", f"{platform} native checks (CI gate)")
        report("NOT_RUN", "exact merge-revision CI, applicable performance and review gates (not local preflight)")
        if not checkout_unchanged(head):
            return 2
        if incomplete:
            return 2
        if ci_only:
            report("PASS", "lightweight preflight; PR push only, exact CI/review still required")
        else:
            report("PASS", "local preflight; CI/review still required")
        return 0
    except (OSError, RuntimeError, subprocess.TimeoutExpired) as exc:
        output.detail(str(exc) + "\n")
        message = str(exc).splitlines()[0][:300] if output.log and str(exc) else str(exc)
        report("NOT_RUN", f"preflight could not complete: {message}")
        return 2


def main():
    parser = argparse.ArgumentParser(
        description=__doc__,
        epilog="Mac defaults to compile-only outside CI. Use --no-compile for lightweight "
               "checks without Gradle. Explicit CI modes and CI-only launcher sessions keep "
               "their existing behavior.",
    )
    parser.add_argument("--summary-only", action="store_true", help="print verdicts; retain complete local stdout/stderr")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--ci-only", action="store_true",
                      help="no local Gradle or Chromium; require equivalent exact-merge CI before merge")
    mode.add_argument("--ci-integration", action="store_true",
                        help="compile backend tests locally; require backend/PostGIS and UI smoke in CI")
    mode.add_argument("--compile-only", action="store_true",
                      help="low-memory backend + shared/Compose JVM main compilation; no tests")
    mode.add_argument("--no-compile", action="store_true",
                      help="run lightweight preflight without Gradle or Chromium; verify builds/tests in CI")
    opts = parser.parse_args()
    launcher_ci_only = os.environ.get("TRIPVENTORY_VERIFY_MODE") == "ci-only"
    if opts.compile_only and launcher_ci_only:
        report("NOT_RUN", "local Gradle disabled in ci-only mode; unset TRIPVENTORY_VERIFY_MODE to opt in")
        return 2
    ci_only = opts.ci_only or opts.no_compile or launcher_ci_only
    running_in_ci = os.environ.get("CI", "").strip().lower() not in ("", "0", "false", "no", "off")
    compile_only = opts.compile_only or (
        not ci_only and not opts.ci_integration and not running_in_ci and platform.system() == "Darwin"
    )
    if not opts.summary_only and not compile_only:
        return verify(Output(), opts.ci_integration, ci_only)
    try:
        # Keep logs out of the committed checkout and readable only by the caller.
        logs = Path(tempfile.mkdtemp(prefix="tripventory-preflight-"))
        with open(logs / "preflight.log", "w", encoding="utf-8",
                  opener=lambda path, flags: os.open(path, flags, 0o600)) as log:
            report("LOG", log.name)
            return verify(Output(log), opts.ci_integration, ci_only, compile_only)
    except OSError as exc:
        report("NOT_RUN", f"could not create preflight log: {exc}")
        return 2


if __name__ == "__main__":
    sys.exit(main())
