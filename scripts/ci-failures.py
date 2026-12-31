#!/usr/bin/env python3
"""Describe one Actions run without retrying jobs or treating missing evidence as green."""
import argparse
from itertools import chain
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile
import zlib

ROOT = Path(__file__).resolve().parents[1]
# Use the waiter's PR, target branch, workflow, Ready and merge-attestation predicates.
CI = runpy.run_path(str(ROOT / "scripts/wait-ci.py"))
SHA = re.compile(r"[0-9a-f]{40}")
NO_RUNNER = "The job was not acquired by Runner of type hosted even after multiple attempts"
BAD = {"failure", "timed_out", "action_required", "startup_failure", "cancelled"}
TEST_STEPS = {
    "JVM, shared, Compose and backend": ("Run JVM verification", "jvm-test-reports"),
    "JVM, shared and backend": ("Run JVM verification", "jvm-test-reports"),
    "JVM, shared, Compose and profiled backend packages": ("Run JVM verification", "jvm-test-reports"),
    "JVM backend tests (remaining packages)": ("Run remaining backend tests", "jvm-test-reports-backend-remaining"),
    **{f"Web E2E ({browser})": ("Run PostGIS-backed web E2E", f"web-e2e-{browser}")
       for browser in ("chromium", "firefox", "webkit")},
    **{f"Web E2E (chromium / {shard})": ("Run PostGIS-backed web E2E", f"web-e2e-chromium-{shard}")
       for shard in ("explore", "flights", "wrapped", "places", "catalogue", "journeys", "explore-journeys", "discovery")},
    "Web E2E (chromium / full)": ("Run PostGIS-backed web E2E", "web-e2e-chromium"),
}
LIMIT = 60
MAX_ARCHIVE = 64 * 1024 * 1024
MAX_XML = 8 * 1024 * 1024
# Only literal selectors reviewed from the repository's E2E tests may reach output.
# A syntactically valid CSS ID can still contain an account or record identifier.
PLAYWRIGHT_REVIEWED_IDS = frozenset({
    "#discovery-sight-card",
    "#flight-origin-focus-ready",
    "#motion-keyboard",
    "#quick-capture-add-flight",
})
PLAYWRIGHT_TIMEOUT_TYPE = "com.microsoft.playwright.TimeoutError"
COMPOSE_INTRINSIC_BROWSER_FAILURE = (
    "Uncaught browser page errors: kotlin.IllegalStateException: Asking for intrinsic "
    "measurements of SubcomposeLayout layouts is not supported."
)
PLAYWRIGHT_ID_WAIT = re.compile(
    r"""(?m)^[ \t-]*waiting for locator\((?P<quote>["'])(?P<id>#[A-Za-z][A-Za-z0-9_-]{0,62})(?P=quote)\)"""
    r" to be (?P<state>visible|hidden|attached|detached|enabled|disabled)\b"
)


PLAYWRIGHT_TEST_CLASS = re.compile(r"io\.tripventory\.e2e\.([A-Za-z][A-Za-z0-9]{0,60}WebE2ETest)")
PLAYWRIGHT_STACK_FRAME = re.compile(
    r"(?m)^[ \t]+at (?:app//)?(?P<owner>io\.tripventory\.e2e\.[A-Za-z][A-Za-z0-9]{0,70})"
    r"\.[A-Za-z0-9_$]+\((?P<file>[A-Za-z][A-Za-z0-9]{0,70}\.kt):(?P<line>[1-9][0-9]{0,4})\)$"
)


def playwright_source_site(classname, stack):
    owner = PLAYWRIGHT_TEST_CLASS.fullmatch(classname)
    if owner is None:
        return None
    filename = owner[1] + ".kt"
    for frame in PLAYWRIGHT_STACK_FRAME.finditer(stack[:8192]):
        if frame["owner"] == classname and frame["file"] == filename:
            return f"{filename}:{frame['line']}"
    return None


def gh(repo, path, *, paginate=False, output=None):
    if output is not None:
        subprocess.run(["gh", "api", f"repos/{repo}/{path}"], cwd=ROOT, stdout=output,
                       stderr=subprocess.DEVNULL, timeout=30, check=True)
        return None
    # Reuse the waiter's pagination parser (older gh does not support --slurp).
    return CI["gh"](f"repos/{repo}/{path}", paginate=paginate)


def repo_name():
    repo = os.environ.get("GITHUB_REPOSITORY")
    if not repo:
        remote = subprocess.check_output(["git", "remote", "get-url", "origin"], cwd=ROOT, text=True).strip()
        match = re.search(r"github\.com[:/]([^/]+/[^/]+)$", remote)
        repo = match[1].removesuffix(".git") if match else ""
    if not re.fullmatch(r"[\w.-]+/[\w.-]+", repo):
        raise ValueError("invalid GitHub repository")
    return repo


def xml_roots(contents, *, skip_bad_encoding=False):
    for data in contents:
        try:
            yield ET.fromstring(data)
        except ET.ParseError:
            continue
        except (LookupError, ValueError):
            # Expat may raise these for unsupported encodings instead of ParseError.
            if not skip_bad_encoding:
                raise


def junit_roots(contents):
    for root in xml_roots(contents, skip_bad_encoding=True):
        if root.tag == "testsuite" or (
            root.tag == "testsuites" and next(root.iter("testsuite"), None) is not None
        ):
            yield root


def assertions_from_reports(reports):
    seen = set()
    for root in reports:
        for test in root.iter("testcase"):
            for kind in ("failure", "error"):
                element = test.find(kind)
                if element is None:
                    continue
                message = element.get("message") or element.text or ""
                first = next((line.strip() for line in message.splitlines() if line.strip()), kind)
                if (element.get("type") == PLAYWRIGHT_TIMEOUT_TYPE or first == PLAYWRIGHT_TIMEOUT_TYPE
                        or first.startswith(f"{PLAYWRIGHT_TIMEOUT_TYPE}:")):
                    # Even the first Playwright line may contain raw selectors or private URLs.
                    first = PLAYWRIGHT_TIMEOUT_TYPE
                    candidates = chain(
                        PLAYWRIGHT_ID_WAIT.finditer((element.text or "")[:8192]),
                        PLAYWRIGHT_ID_WAIT.finditer(message[:8192]),
                    )
                    call = next((match for match in candidates if match["id"] in PLAYWRIGHT_REVIEWED_IDS), None)
                    if call:
                        first += f"; waiting for {call['id']} to be {call['state']}"
                    if not call:
                        site = playwright_source_site(test.get("classname", ""), element.text or "")
                        if site:
                            first += f"; at {site}"
                elif first.removeprefix("org.opentest4j.AssertionFailedError: ").startswith(COMPOSE_INTRINSIC_BROWSER_FAILURE):
                    # Only this exact leading assertion has a shared diagnostic. Keep the
                    # individual test name; do not infer a cause for any nearby timeout.
                    first = "Compose: SubcomposeLayout cannot be measured intrinsically"
                name = f"{test.get('classname', '')}.{test.get('name', '')}"
                record = name, first[:160]
                if record not in seen:
                    seen.add(record)
                    yield f"  {name} | {record[1]}"


def read_artifact(repo, artifact, temporary_file):
    gh(repo, f"actions/artifacts/{int(artifact['id'])}/zip", output=temporary_file)
    with zipfile.ZipFile(temporary_file) as archive:
        budget = MAX_ARCHIVE
        for member in archive.infolist():
            name = Path(member.filename).name
            if name.startswith("TEST-") and name.endswith(".xml") and member.file_size <= MAX_XML:
                if member.file_size > budget:
                    break
                budget -= member.file_size
                yield archive.read(member)


def typed_job(repo, job):
    name = job["name"]
    steps = job.get("steps") or []
    conclusion = job.get("conclusion")
    if job["status"] != "completed":
        return f"  PENDING {name} ({job['status']})", None
    if conclusion not in BAD:
        return None, None
    if not steps:
        try:
            pages = gh(repo, f"check-runs/{int(job['id'])}/annotations?per_page=100", paginate=True)
            reason = any(line.get("annotation_level") == "failure" and line.get("message") == NO_RUNNER
                         for page in pages for line in page)
        except (ValueError, KeyError, subprocess.SubprocessError):
            reason = False
        if reason:
            return f"  INFRASTRUCTURE {name}: hosted runner did not acquire the job; no steps ran.", None
        return f"  NOT_RUN {name} ({conclusion}; cause unverified)", None
    failed_step = next((step["name"] for step in steps if step.get("conclusion") == "failure"), "")
    if (conclusion == "failure" and name == "Web E2E (chromium)"
            and failed_step == "Require every browser shard to pass"):
        return (f"  MATRIX_GATE_FAILED {name}: this check runs no browser tests. "
                "Inspect the shard outcomes before retrying."), None
    match = TEST_STEPS.get(name)
    if name == "Web E2E (chromium / discovery)" and failed_step == "Run WebKit recovery":
        match = ("Run WebKit recovery", "web-e2e-webkit-recovery")
    if (conclusion == "failure" and name.startswith("Web E2E (") and match
            and failed_step == "Verify the tested bundle revision"):
        return (f"  BUNDLE_NOT_VERIFIED {name}: no browser test evidence; "
                "inspect the bundle guard and producer revision before retrying."), None
    if conclusion == "failure" and match and failed_step == match[0] and job.get("started_at"):
        return f"  TEST_STEP_FAILED {name}: {failed_step}", (match[1], job["started_at"])
    return f"  {conclusion.upper()} {name}" + (f": {failed_step}" if failed_step else ""), None


def job_location(repo, run_id, job):
    url = f"https://github.com/{repo}/actions/runs/{run_id}/job/{int(job['id'])}"
    failure = next((step for step in (job.get("steps") or []) if step.get("conclusion") == "failure"), {})
    number = failure.get("number")
    return f"{url}#step:{number}:1" if type(number) is int and number > 0 else url


def analyze(repo, run, jobs):
    lines = [f"Run {run['id']} attempt {run['run_attempt']}: {run['status']}/{run.get('conclusion') or '-'} "
             f"@ {run['head_sha'][:8]}"]
    relevant = {}
    for job in jobs:
        line, test = typed_job(repo, job)
        if line:
            if not test and job.get("status") == "completed" and job.get("conclusion") in BAD:
                line += " — " + job_location(repo, run["id"], job)
            lines.append(line)
        if test:
            name, started = test
            relevant[name] = max(relevant.get(name, ("", 0)), (started, int(job["id"])))
        # A failed Chromium step still permits the independent recovery probe.
        if (job["name"] == "Web E2E (chromium / discovery)" and job.get("status") == "completed"
                and job.get("conclusion") == "failure" and job.get("started_at")
                and any(s["name"] == "Run WebKit recovery" and s.get("conclusion") == "failure"
                        for s in job.get("steps") or [])):
            relevant["web-e2e-webkit-recovery"] = (job["started_at"], int(job["id"]))
    if not jobs:
        lines.append("  No jobs reported; there is no test evidence.")
    if not relevant:
        return lines
    job_urls = {
        name: f"https://github.com/{repo}/actions/runs/{run['id']}/job/{job_id}"
        for name, (_, job_id) in relevant.items()
    }
    try:
        pages = gh(repo, f"actions/runs/{run['id']}/artifacts?per_page=100", paginate=True)
    except (ValueError, subprocess.SubprocessError):
        lines.append("  Current JUnit artifacts could not be listed.")
        lines.extend(f"  Inspect {name} job: {url}" for name, url in job_urls.items())
        return lines
    artifacts = [entry for page in pages for entry in page["artifacts"] if not entry.get("expired")
                 and entry["name"] in relevant and (entry.get("created_at") or "") >= relevant[entry["name"]][0]
                 and 0 < (entry.get("size_in_bytes") or 0) <= MAX_ARCHIVE]
    newest = {}
    for entry in sorted(artifacts, key=lambda a: (a["created_at"], a["id"])):
        newest[entry["name"]] = entry
    for name, job_url in job_urls.items():
        artifact = newest.get(name)
        if not artifact:
            lines.append(f"  No usable current-attempt JUnit artifact for {name}. Inspect job: {job_url}")
            continue
        try:
            before = len(lines)
            with tempfile.TemporaryFile() as output:
                reports = junit_roots(read_artifact(repo, artifact, output))
                first = next(reports, None)
                if first is not None:
                    for finding in assertions_from_reports(chain((first,), reports)):
                        if len(lines) == before and len(lines) + 1 < LIMIT:
                            lines.append(f"  Evidence {name}: job {job_url}; artifact ID {int(artifact['id'])}")
                        if len(lines) >= LIMIT:
                            return lines
                        lines.append(finding)
            if len(lines) == before:
                reason = "No parseable JUnit XML" if first is None else "JUnit contains no failed assertions"
                lines.append(f"  {reason} in {name} (artifact ID {int(artifact['id'])}). Inspect job: {job_url}")
        except (ValueError, OSError, RuntimeError, zipfile.BadZipFile, zlib.error, subprocess.SubprocessError):
            lines.append(f"  Could not read current JUnit artifact {name}. Inspect job: {job_url}")
    return lines


def sole_query_budget_failure(repo, run):
    """Return one retryable failed job, or None. Missing/partial evidence never qualifies."""
    if run.get("run_attempt") != 1 or run.get("status") != "completed" or run.get("conclusion") != "failure":
        return None
    try:
        jobs = jobs_for_attempt(repo, run)
        if not jobs or any(j.get("status") != "completed" for j in jobs):
            return None
        bad = [j for j in jobs if j.get("conclusion") not in {"success", "skipped", "neutral"}]
        if len(bad) != 1:
            return None
        job = bad[0]
        if job.get("name") not in {"JVM, shared, Compose and backend",
                                   "JVM, shared, Compose and profiled backend packages"} or job.get("conclusion") != "failure":
            return None
        failures = [s.get("name") for s in job.get("steps", []) if s.get("conclusion") == "failure"]
        if failures != ["Run JVM verification"] or not job.get("started_at"):
            return None
        pages = gh(repo, f"actions/runs/{run['id']}/artifacts?per_page=100", paginate=True)
        artifacts = [a for page in pages for a in page["artifacts"]
                     if a.get("name") == "jvm-test-reports" and not a.get("expired")
                     and (a.get("created_at") or "") >= job["started_at"]
                     and 0 < (a.get("size_in_bytes") or 0) <= MAX_ARCHIVE]
        if len(artifacts) != 1:
            return None
        failed = []
        with tempfile.TemporaryFile() as output:
            gh(repo, f"actions/artifacts/{int(artifacts[0]['id'])}/zip", output=output)
            with zipfile.ZipFile(output) as archive:
                members = [m for m in archive.infolist()
                           if Path(m.filename).name.startswith("TEST-") and m.filename.endswith(".xml")]
                if (not members or sum(m.file_size for m in members) > MAX_ARCHIVE
                        or any(m.file_size > MAX_XML for m in members)):
                    return None
                # A second JVM group can now crash in the same step without writing XML.
                # Never classify a lone budget assertion from a partial combined report.
                if job["name"] == "JVM, shared, Compose and backend":
                    reported = {Path(m.filename).parent.as_posix() for m in members}
                    groups = ("test", "queryBudgetTest", "remainingBackendTest", "productionLoggingTest")
                    if any(f"backend/build/test-results/{group}" not in reported for group in groups):
                        return None
                for member in members:
                    root = ET.fromstring(archive.read(member))
                    if root.tag not in {"testsuite", "testsuites"}:
                        return None
                    if not list(root.iter("testcase")):
                        return None
                    count = len(list(root.iter("failure"))) + len(list(root.iter("error")))
                    before = len(failed)
                    for test in root.iter("testcase"):
                        for kind in ("failure", "error"):
                            for item in test.findall(kind):
                                failed.append((test, kind, item))
                    if len(failed) - before != count:
                        return None
        if len(failed) != 1:
            return None
        test, kind, item = failed[0]
        if (kind != "failure" or test.get("classname") != "io.tripventory.performance.QueryBudgetPerformanceTest"
                or not (test.get("name") or "").startswith("overview stats all time and year views stay under 50 ms p95")
                or item.get("type") != "org.opentest4j.AssertionFailedError"):
            return None
        message = item.get("message") or ""
        match = re.search(r"Overview p95 \(ms\) \{all time=([0-9.]+), year=([0-9.]+), era=([0-9.]+)\}", message)
        if not match:
            return None
        maximum = max(map(float, match.groups()))
        # Only the observed gate, within 10% of its existing threshold; never waive it.
        return int(job["id"]) if 50.0 <= maximum <= 55.0 else None
    except (OSError, ValueError, TypeError, LookupError, RuntimeError, ET.ParseError,
            zipfile.BadZipFile, zlib.error, subprocess.SubprocessError):
        return None


def tracked_sources(head):
    """Only regular files in the exact requested commit, never the working tree."""
    if not SHA.fullmatch(head or ""):
        return set()
    try:
        tree = subprocess.check_output(["git", "ls-tree", "-r", "-z", "--full-tree", head],
                                       cwd=ROOT, stderr=subprocess.DEVNULL, timeout=10)
        return {entry.partition(b"\t")[2].decode("utf-8", errors="replace")
                for entry in tree.split(b"\0")
                if entry.startswith((b"100644 blob ", b"100755 blob "))}
    except (OSError, subprocess.SubprocessError):
        return set()


def gh_supports_escape_flag():
    # Recent gh may reject terminal escapes even with redirected stdout.
    # Older gh rejects the opt-in flag itself; probe the installed CLI once.
    try:
        help_text = subprocess.check_output(["gh", "api", "--help"], cwd=ROOT, text=True,
                                            stderr=subprocess.DEVNULL, timeout=10)
        return "--allow-escape-sequences" in help_text
    except (OSError, subprocess.SubprocessError):
        return False


def compiler_locations(repo, job, tracked, allow_escapes=False):
    """Fetch logs without gh's HOME cache; emit only tracked source locations."""
    if not tracked:
        return []
    flags = ["--allow-escape-sequences"] if allow_escapes else []
    cmd = ["gh", "api", *flags, f"repos/{repo}/actions/jobs/{int(job['id'])}/logs"]
    pattern = re.compile(r"\be: (?:file://)?[^\r\n]*?((?:shared|composeApp|backend|e2eTest)/src/[A-Za-z0-9_./-]+\.kt):(\d{1,6}):(\d{1,5})")
    python_location = re.compile(r'File "[^"\r\n]*?((?:scripts/)[A-Za-z0-9_./-]+\.py)", line (\d{1,6})')
    ansi = re.compile(r"\x1b\[[0-?]*[ -/]*[@-~]")
    found = set()
    try:
        with tempfile.TemporaryFile() as output:
            subprocess.run(cmd, cwd=ROOT, stdout=output, stderr=subprocess.DEVNULL, timeout=30, check=True)
            if output.tell() > MAX_ARCHIVE:
                return []
            output.seek(0)
            for raw in output:
                clean = ansi.sub("", raw.decode("utf-8", errors="replace"))
                for match in pattern.finditer(clean):
                    path, line, col = match.groups()
                    if path not in tracked or ".." in path.split("/"):
                        continue
                    found.add(f"  Kotlin compiler error at {path}:{line}:{col}")
                    if len(found) >= 20:
                        return sorted(found)
                for match in python_location.finditer(clean):
                    path, line = match.groups()
                    if path in tracked and ".." not in path.split("/"):
                        found.add(f"  Python traceback at {path}:{line}")
                    if len(found) >= 20:
                        return sorted(found)
    except (OSError, subprocess.SubprocessError):
        pass
    return sorted(found)


def pr_snapshot(repo, number):
    data = gh(repo, f"pulls/{number}")
    fields = CI["Snapshot"].from_pr(data)
    if (fields.number != number or not fields.base_ref
            or any(not SHA.fullmatch(sha) for sha in (fields.head, fields.base))):
        raise ValueError("invalid PR metadata")
    return fields


def jobs_for_attempt(repo, run):
    run_id, attempt = int(run["id"]), int(run["run_attempt"])
    pages = gh(repo, f"actions/runs/{run_id}/attempts/{attempt}/jobs?per_page=100", paginate=True)
    return [job for page in pages for job in page["jobs"]]


def pr_run(repo, pr, ready):
    pages = gh(repo, f"actions/runs?event=pull_request&head_sha={pr.head}&per_page=100", paginate=True)
    latest = CI["latest_runs"](pages, pr, ready[0])
    return next((run for run in latest if CI["workflow_path"](run) == CI["CI_PATH"]), None)


def inspect(repo, ident, expected, compiler_logs=False):
    by_pr = ident < 1_000_000_000
    if by_pr:
        pr = pr_snapshot(repo, ident)
        if pr.state != "open":
            return 2, ["PR is not open; no current CI diagnosis."]
        if expected and pr.head != expected:
            return 2, ["PR HEAD differs from the requested SHA; no CI diagnosis."]
        ready = ("", 0) if pr.draft else CI["ready_event"](repo, ident)
        run = pr_run(repo, pr, ready)
        if not run:
            return 2, ["PENDING: no Tripventory CI run for the current PR HEAD and target branch."]
    else:
        run = gh(repo, f"actions/runs/{ident}")
        if run["id"] != ident or not SHA.fullmatch(run.get("head_sha") or ""):
            raise ValueError("invalid run metadata")
        if expected and run["head_sha"] != expected:
            return 2, ["Workflow run HEAD differs from the requested SHA; no CI diagnosis."]

    jobs = jobs_for_attempt(repo, run)
    if by_pr:
        executed = {step["name"] for job in jobs for step in job.get("steps") or []
                    if step.get("conclusion") in ("success", "failure")}
        successful_steps = {step["name"] for job in jobs for step in job.get("steps") or []
                            if step.get("conclusion") == "success"}
        tested_merge = CI["merge_sha_from_steps"](executed)
        if not isinstance(tested_merge, str) or f"{CI['MERGE_LABEL']} [sha={tested_merge}]" not in successful_steps:
            return 2, ["Missing, failed or ambiguous tested merge attestation; no CI diagnosis."]
        if ready[0] and ready[0] == run.get("created_at") and CI["READY_STEP"] not in successful_steps:
            return 2, ["No Ready attestation for this run; no CI diagnosis."]
    lines = analyze(repo, run, jobs)
    if compiler_logs and not any(" | " in line for line in lines):
        tracked = tracked_sources(run["head_sha"])
        if not tracked:
            lines.append("  Safe source locations unavailable: exact HEAD tree not present locally.")
        else:
            allow_escapes = gh_supports_escape_flag()
            for job in jobs:
                if job.get("conclusion") == "failure":
                    lines.extend(compiler_locations(repo, job, tracked, allow_escapes))
    if by_pr:
        lines.insert(1, f"  Tested merge={tested_merge}")
        current = pr_snapshot(repo, ident)
        if current.revision != pr.revision or (not pr.draft and CI["ready_event"](repo, ident) != ready):
            return 2, ["PR revision changed; previous diagnosis discarded."]
        current_run = pr_run(repo, current, ready)
    else:
        current_run = gh(repo, f"actions/runs/{ident}")
    if not current_run or any(current_run.get(key) != run.get(key)
                              for key in ("id", "run_attempt", "head_sha")):
        return 2, ["Workflow run or attempt changed; previous diagnosis discarded."]
    return 0, lines


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pr_or_run", type=int, nargs="?", help="PR number or Actions run ID (>= 1000000000)")
    parser.add_argument("--expect-head", type=CI["head_sha"],
                        help="verify the exact pushed SHA, or HEAD to resolve the local commit once")
    parser.add_argument("--safe-logs", "--compiler-logs", dest="compiler_logs", action="store_true",
                        help="retrieve safe Kotlin compiler/Python traceback locations when JUnit has no assertions")
    parser.add_argument("--from-dir", type=Path, help="read JUnit XML offline")
    args = parser.parse_args()
    ident = args.pr_or_run
    try:
        if args.from_dir:
            if ident is not None or args.expect_head or args.compiler_logs or not args.from_dir.is_dir():
                parser.error("--from-dir requires one existing directory and no other arguments")
            files = sorted(args.from_dir.rglob("TEST-*.xml"))
            reports = junit_roots(
                path.read_bytes() for path in files if path.stat().st_size <= MAX_XML
            )
            first = next(reports, None)
            if first is None:
                print("CI evidence unavailable: no readable JUnit TEST-*.xml reports within the size limit.",
                      file=sys.stderr)
                return 2
            lines = assertions_from_reports(chain((first,), reports))
            code = 0
        else:
            if not ident or ident < 1 or (args.expect_head is not None and not SHA.fullmatch(args.expect_head)):
                parser.error("provide a positive PR/run ID; --expect-head requires a full SHA")
            if args.compiler_logs and not args.expect_head:
                parser.error("--compiler-logs requires an exact HEAD")
            code, lines = inspect(repo_name(), ident, args.expect_head, args.compiler_logs)
        for i, line in enumerate(lines):
            if i >= LIMIT:
                break
            print("".join(c if c.isprintable() else " " for c in line)[:200])
        return code
    except (ValueError, OSError, KeyError, subprocess.SubprocessError) as error:
        # The failure is missing evidence, not an assertion or a green run.
        print(f"CI evidence unavailable ({type(error).__name__}).", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
