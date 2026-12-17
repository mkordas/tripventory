#!/usr/bin/env python3
"""Read-only pre-push checks for a committed Tripventory change."""
import os
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]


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


def checked(args, *, env=None):
    print("+ " + " ".join(args), flush=True)
    return run(args, env=env).returncode == 0


def main():
    if len(sys.argv) != 1:
        print("Usage: bash scripts/preflight.sh (commit changes first)")
        return 2
    try:
        if git("status", "--porcelain", "--untracked-files=normal"):
            report("NOT_RUN", "preflight requires a clean committed checkout; commit intended changes first.")
            return 2
        head = git("rev-parse", "HEAD")
        # Update only the remote-tracking ref. Never merge, rebase or change the checkout.
        if run(["git", "fetch", "--no-tags", "--no-recurse-submodules", "origin",
                "+refs/heads/main:refs/remotes/origin/main"], timeout=90).returncode:
            report("NOT_RUN", "cannot refresh origin/main; cached main is not sufficient.")
            return 2
        base = git("rev-parse", "refs/remotes/origin/main")
        common = git("merge-base", base, head)
        report("PASS", f"fresh origin/main {base[:12]}; HEAD {head[:12]}")
        if common != base:
            result = run(["git", "merge-tree", "--write-tree", "--name-only", base, head],
                         capture=True)
            if result.returncode:
                print(result.stdout.strip(), flush=True)
                if result.returncode == 1:
                    report("FAIL", "merge conflict against fetched main; reconcile both intents before push.")
                    return 1
                report("NOT_RUN", "merge-tree could not verify integration (Git 2.38+ required).")
                return 2
            report("PASS", "merge simulation is clean; branch is behind main.")
        else:
            report("PASS", "branch includes fetched main.")
        if not checked(["git", "diff", "--check", common, head]):
            report("FAIL", "diff whitespace or conflict markers")
            return 1
        report("PASS", "diff integrity")
        paths = git("diff", "--name-only", "--no-renames", common, head)
        if not paths:
            report("PASS", "no changes relative to main; no local tests applicable.")
            return 0
        # The existing classifier and local selector remain authoritative.
        flags_result = subprocess.run(["bash", "scripts/ci-changes.sh", "--stdin"],
                                      cwd=ROOT, input=paths + "\n", text=True,
                                      capture_output=True, check=False)
        if flags_result.returncode:
            print(flags_result.stderr, flush=True)
            report("FAIL", "change classification")
            return 1
        flags = dict(line.split("=", 1) for line in flags_result.stdout.splitlines()
                     if "=" in line)
        if set(flags) != {"jvm", "web", "android", "ios", "ui"} or any(
                value not in {"true", "false"} for value in flags.values()):
            report("FAIL", "invalid change classification")
            return 1
        report("PASS", "scope " + " ".join(f"{key}={value}" for key, value in flags.items()))
        env = os.environ.copy()
        for key in ("TASK", "CHECK_GRADLE_SCOPE", "CHECK_INCLUDE_PERF"):
            env.pop(key, None)
        env["CHECK_BASE"] = base
        plan = run(["bash", "scripts/check-changed.sh", "--dry-run"], env=env, capture=True)
        if plan.returncode:
            print(plan.stdout, flush=True)
            report("FAIL", "local check plan")
            return 1
        # The digest is an always-on CI gate. Run it early unless the local selector already plans it.
        if "would run: scripts/check-digest.sh" not in plan.stdout.splitlines():
            if not checked(["bash", "scripts/check-digest.sh"], env=env):
                report("FAIL", "repository integrity")
                return 1
            report("PASS", "repository integrity")
        data_prefixes = ("backend/src/main/resources/catalogue/",
                         "composeApp/src/commonMain/composeResources/files/catalogue/",
                         "composeApp/src/commonMain/composeResources/files/i18n/",
                         "scripts/data/")
        if any(path.startswith(data_prefixes) or path in {
                "scripts/data-doctor.py", "scripts/validate-coordinate-provenance.py"
        } for path in paths.splitlines()):
            for validator in ("scripts/data-doctor.py", "scripts/validate-coordinate-provenance.py"):
                if not checked(["python3", validator], env=env):
                    report("FAIL", validator)
                    return 1
                report("PASS", validator)
        print("+ bash scripts/check-changed.sh", flush=True)
        incomplete = False
        with subprocess.Popen(["bash", "scripts/check-changed.sh"], cwd=ROOT, env=env,
                              text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT) as proc:
            for line in proc.stdout:
                print(line, end="", flush=True)
                # check.sh deliberately reports skips/missing reports even on exit 0.
                if (re.search(r"WARNING: \d+ test\(s\) were skipped", line)
                        or "no test reports found" in line
                        or re.search(r"\(0 tests,", line)):
                    incomplete = True
            if proc.wait():
                report("FAIL", "selected local checks")
                return 1
        if incomplete:
            report("NOT_RUN", "some selected tests were skipped or have no reports; fix local environment.")
        else:
            report("PASS", "selected local checks")
        if flags["ui"] == "true" and flags["web"] == "true":
            smoke_env = env.copy()
            for key in ("TRIPVENTORY_BACKEND_JAR", "TRIPVENTORY_WEB_DIST_DIR",
                        "TRIPVENTORY_E2E_EXCLUDE_TAGS"):
                smoke_env.pop(key, None)
            smoke_env.update(TRIPVENTORY_E2E_INCLUDE_TAGS="smoke",
                             TRIPVENTORY_E2E_BROWSER="chromium", CI="false")
            if not checked(["bash", "scripts/run-web-e2e.sh"], env=smoke_env):
                report("FAIL", "local Chromium smoke")
                return 1
            report("PASS", "local Chromium smoke")
        elif flags["web"] == "true":
            report("NOT_RUN", "browser integration smoke (CI gate, no UI change)")
        for platform in ("android", "ios"):
            if flags[platform] == "true":
                report("NOT_RUN", f"{platform} native checks (CI gate)")
        report("NOT_RUN", "exact merge-revision CI, applicable performance and review gates (not local preflight)")
        if git("rev-parse", "HEAD") != head or git("status", "--porcelain", "--untracked-files=normal"):
            report("NOT_RUN", "checkout changed during verification; evidence is stale.")
            return 2
        if incomplete:
            return 2
        report("PASS", "local preflight; CI/review still required")
        return 0
    except (OSError, RuntimeError, subprocess.TimeoutExpired) as exc:
        report("NOT_RUN", f"preflight could not complete: {exc}")
        return 2


if __name__ == "__main__":
    sys.exit(main())
