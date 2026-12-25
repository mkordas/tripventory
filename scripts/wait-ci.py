#!/usr/bin/env python3
"""Quiet exact-HEAD CI status; opt-in narrowly scoped draft retry, not a merge verdict."""
import argparse
import fcntl
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import signal
import stat
import subprocess
import sys
import time
from dataclasses import dataclass
from urllib.parse import quote

ROOT = Path(__file__).resolve().parents[1]
WAIT_LOCK_ROOT = Path("/tmp")  # same host for worktrees, sandbox and trusted /wait
CI_PATH = ".github/workflows/ci.yml"
CORE = {
    CI_PATH: "Tripventory CI",
    ".github/workflows/pr-checks.yml": "PR checks",
}
FAILURES = {"failure", "timed_out", "action_required", "startup_failure"}
OPTIONAL_OK = {"success", "neutral", "skipped"}
READY_STEP = "CI ran for a ready PR"
PERFORMANCE_PATH = ".github/workflows/performance.yml"
PERFORMANCE = "Continuous performance comparison"
MERGE_BOUND = {CI_PATH, PERFORMANCE_PATH}
MERGE_LABEL = "Tested PR merge"
METADATA = {
    ".github/workflows/pr-checks.yml": (("title", "Check Conventional Commit title"),
                                        ("body", "Check PR body")),
}


@dataclass(frozen=True)
class Snapshot:
    number: int
    state: str
    head: str
    base: str
    merge: str
    draft: bool
    mergeable: object
    mergeable_state: str
    title: str = ""
    body: str = ""
    head_repo: str = ""
    head_ref: str = ""
    base_ref: str = ""

    @classmethod
    def from_pr(cls, data):
        return cls(data["number"], data["state"], data["head"]["sha"],
                   data["base"]["sha"], data.get("merge_commit_sha") or "",
                   data["draft"], data.get("mergeable"), data.get("mergeable_state") or "unknown",
                   data["title"], data["body"] or "",
                   (data["head"].get("repo") or {}).get("full_name") or "",
                   data["head"].get("ref") or "", data["base"].get("ref") or "")

    @property
    def revision(self):
        # Base/merge SHA drift alone does not invalidate evidence for this HEAD.
        return self.state, self.head, self.draft, self.head_repo, self.head_ref, self.base_ref

    @property
    def evidence(self):
        return self.revision, self.mergeable, self.mergeable_state, self.title, self.body

    def summary(self):
        return (f"PR #{self.number} (head={self.head[:8]} base={self.base[:8]} "
                f"current_merge={self.merge[:8] or 'pending'}) draft={str(self.draft).lower()} "
                f"mergeable_state={self.mergeable_state}")


def workflow_path(run):
    return str(run.get("path") or "").split("@", 1)[0]


def belongs_to(run, pr):
    return (
        run.get("event") == "pull_request"
        and run.get("head_sha") == pr.head
        and any(link.get("number") == pr.number
                and (link.get("head") or {}).get("sha") == pr.head
                and (not pr.base_ref or (link.get("base") or {}).get("ref") == pr.base_ref)
                for link in run.get("pull_requests") or [])
    )


def latest_runs(pages, pr=None, ready_since=""):
    if isinstance(pages, dict):
        pages = [pages]
    latest = {}
    for page in pages:
        for run in page["workflow_runs"]:
            if pr and not belongs_to(run, pr):
                continue
            path = workflow_path(run)
            if ready_since and path == CI_PATH and (run.get("created_at") or "") < ready_since:
                continue
            key = path or run.get("workflow_id") or run["name"]
            order = (run.get("created_at") or "", run["id"])
            if key not in latest or order > latest[key][0]:
                latest[key] = order, run
    return [run for _, run in latest.values()]


def attempt_jobs(repo, run, cache):
    identity = run["id"], run["run_attempt"], "jobs"
    if identity not in cache:
        endpoint = f"repos/{repo}/actions/runs/{identity[0]}/attempts/{identity[1]}/jobs?per_page=100"
        cache[identity] = [job for page in gh(endpoint, paginate=True) for job in page["jobs"]]
    return cache[identity]


def executed_steps(repo, run, cache):
    identity = run["id"], run["run_attempt"]
    if identity not in cache:
        cache[identity] = {step["name"]
                           for job in attempt_jobs(repo, run, cache)
                           for step in (job.get("steps") or [])
                           if step.get("conclusion") in ("success", "failure")}
    return cache[identity]


def draft_benchmark_skipped(repo, run, cache):
    """Recognize the exact completed, conditional benchmark job, never missing evidence."""
    try:
        jobs = attempt_jobs(repo, run, cache)
    except (OSError, KeyError, TypeError, ValueError, subprocess.SubprocessError):
        return False
    if len(jobs) != 1 or not isinstance(jobs[0], dict):
        return False
    job = jobs[0]
    steps = job.get("steps")
    if steps is None:
        steps = []
    return (
        job.get("name") == "Paired JVM / PostGIS benchmarks"
        and job.get("run_id") == run["id"]
        and ("run_attempt" not in job or job["run_attempt"] == run["run_attempt"])
        and job.get("status") == "completed"
        and job.get("conclusion") == "skipped"
        and isinstance(steps, list)
        and all(isinstance(step, dict) and step.get("conclusion") == "skipped" for step in steps)
    )


def pending_job_lines(repo, pages, pr, ready_since=""):
    """Diagnose one live attempt, without using partial job state as proof."""
    runs = [r for r in latest_runs(pages, pr, ready_since) if workflow_path(r) == CI_PATH]
    if not runs or runs[0].get("status") not in {"queued", "pending", "in_progress", "requested", "waiting"}:
        return []
    run = runs[0]
    run_id, attempt = run.get("id"), run.get("run_attempt")
    if any(type(value) is not int or value < 1 for value in (run_id, attempt)):
        return []
    heading = f"Pending CI jobs (run {run_id}, attempt {attempt}; diagnostic only)"
    try:
        # Keep the optional queue check to one request, even on large matrices.
        payload = gh(f"repos/{repo}/actions/runs/{run_id}/attempts/{attempt}/jobs?per_page=100")
        jobs = payload["jobs"]
        count = payload["total_count"]
        if not isinstance(jobs, list) or type(count) is not int or count < len(jobs):
            raise ValueError("invalid jobs response")
        active = []
        for job in jobs:
            # The request URL already pins the attempt. GitHub's documented
            # job response can omit run_attempt; reject it only if contradictory.
            if (job.get("run_id") != run_id
                    or ("run_attempt" in job and job["run_attempt"] != attempt)):
                raise ValueError("job does not match the selected attempt")
            status = job.get("status")
            if status in {"queued", "pending", "in_progress", "requested", "waiting"}:
                name = "".join(c if c.isprintable() else " " for c in job["name"]).strip()[:100]
                active.append(f"  {status:11s} {name}")
        lines = [heading, *(active[:8] or ["  No pending jobs registered yet."])]
        if len(active) > 8:
            lines.append(f"  {len(active) - 8} more pending jobs on this page.")
        if count > len(jobs):
            lines.append(f"  First page only ({len(jobs)} of {count} jobs).")
        return lines
    except (OSError, KeyError, TypeError, AttributeError, ValueError, subprocess.SubprocessError):
        return [heading, "  Job details unavailable; CI is still pending."]


def metadata_is_current(repo, run, field, label, pr, cache):
    value = getattr(pr, field)
    expected = f"{label} [sha256={hashlib.sha256(value.encode('utf-8')).hexdigest()}]"
    steps = executed_steps(repo, run, cache)
    if expected in steps:
        return True
    if any(re.fullmatch(re.escape(label) + r" \[sha256=[a-f0-9]{64}\]", step) for step in steps):
        return False
    return None  # The job ended before recording any verifiable input.


def merge_sha_from_steps(steps):
    """Return the unique tested merge marker, or None/False for missing/ambiguous evidence."""
    markers = {step for step in steps
               if re.fullmatch(re.escape(MERGE_LABEL) + r" \[sha=[a-f0-9]{40}\]", step)}
    if not markers:
        return None
    if len(markers) != 1:
        return False
    return next(iter(markers)).split("sha=", 1)[1][:-1]


def attested_merge_sha(repo, run, cache):
    # The run is already bound to this PR, HEAD and target branch. Retain the
    # actual tested revision without requiring today's synthetic merge SHA.
    return merge_sha_from_steps(executed_steps(repo, run, cache))


def evaluate(pages, extra=(), fail_fast=True, pr=None, ready_since="", metadata=None,
             require_performance=False, ready_in_same_second=None, merge_proof=None,
             skipped_benchmark=None):
    runs = latest_runs(pages, pr, ready_since)
    # Drafts skip the benchmark job. A skipped run is neither a pass nor a failure.
    runs = [run for run in runs
            if not (workflow_path(run) == PERFORMANCE_PATH and run.get("conclusion") == "skipped")]
    if ready_in_same_second and ready_since:
        # GHA timestamps are only second-resolution. In a tie, don't accept a
        # detached draft run that skipped native jobs as evidence for Ready.
        def eligible(run):
            tied_ci = (workflow_path(run) == CI_PATH and run.get("created_at") == ready_since
                       and run.get("status") == "completed")
            return not tied_ci or ready_in_same_second(run)

        runs = [run for run in runs if eligible(run)]
    seen_core = {workflow_path(run) for run in runs}
    missing_metadata, unavailable, missing_merge = [], [], {}
    if metadata:
        for run in runs:
            path = workflow_path(run)
            if path in METADATA and run.get("status") == "completed":
                proofs = [metadata(run, *entry) for entry in METADATA[path]]
                # Older input outranks unavailable evidence: a newer run can still attest it.
                proof = False if False in proofs else None if None in proofs else True
                if proof is not True:
                    missing_metadata.append(run)
                    if proof is None:
                        unavailable.append(run)
    tested_merges, draft_skips = {}, []
    if merge_proof:
        for run in runs:
            if workflow_path(run) in MERGE_BOUND and run.get("status") == "completed":
                proof = merge_proof(run)
                if isinstance(proof, str):
                    tested_merges[run["id"]] = proof
                elif (proof is None and pr is not None and pr.draft and not require_performance
                      and PERFORMANCE not in extra and workflow_path(run) == PERFORMANCE_PATH
                      and run.get("conclusion") == "success" and skipped_benchmark
                      and skipped_benchmark(run)):
                    draft_skips.append(run)
                else:
                    missing_merge[run["id"]] = run, proof
    # Do not accept a green run for old metadata or missing/ambiguous revision provenance.
    runs = [run for run in runs if run not in missing_metadata and run["id"] not in missing_merge
            and run not in draft_skips]
    # Only the offline, legacy fixture format may omit workflow paths.
    names = {run.get("name") for run in runs}
    missing = {name for path, name in CORE.items()
               if path not in seen_core and (pr is not None or name not in names)}
    missing.update(set(extra) - names)
    if require_performance and not any(workflow_path(run) == PERFORMANCE_PATH for run in runs):
        missing.add(PERFORMANCE)

    lines, failed = [], []
    for run in draft_skips:
        lines.append(f"  completed   skipped    {PERFORMANCE} (run {run['id']}; draft only)")
    incomplete = bool(missing)
    hard_fail = False
    for run in sorted(runs, key=lambda x: (x.get("name", ""), x["id"])):
        status, conclusion = run.get("status"), run.get("conclusion")
        name, rid = run.get("name", "workflow"), run["id"]
        core = workflow_path(run) in CORE or (
            pr is None and name in CORE.values())
        required = core or name in extra or (require_performance and workflow_path(run) == PERFORMANCE_PATH)
        if status != "completed":
            incomplete = True
        elif conclusion not in ({"success"} if required else OPTIONAL_OK):
            failed.append(rid)
            hard_fail |= conclusion in FAILURES or (required and conclusion in OPTIONAL_OK)
        tested = f" [tested merge={tested_merges[rid]}]" if rid in tested_merges else ""
        lines.append(f"  {status or 'unknown':11s} {conclusion or '-':10s} {name} (run {rid}){tested}")
    for run in missing_metadata:
        if run in unavailable:
            lines.append(f"{run['name']} ended ({run.get('conclusion') or 'unknown'}) without recording PR metadata "
                         f"(run {run['id']}). Inspect or retry the check; update branches with legacy workflows.")
        else:
            lines.append(f"Awaiting {run['name']} for the current PR metadata (run {run['id']} checked older metadata).")
    for run, proof in missing_merge.values():
        label = f"{run['name']} (run {run['id']})"
        if proof is None:
            lines.append(f"{label} ended without recording the tested merge SHA; inspect the check.")
        else:
            lines.append(f"{label} recorded ambiguous tested merge SHAs; inspect the check.")
    if missing:
        lines.append("Awaiting workflows: " + ", ".join(sorted(missing)))
        if pr:
            lines.append("Only pull_request runs attached to this PR, current HEAD and target branch count.")
    unavailable_merge = bool(missing_merge)
    waiting = incomplete or bool(missing_metadata) or bool(missing_merge)
    if (fail_fast and hard_fail) or (not waiting and failed):
        return 1, lines, failed
    if (unavailable or unavailable_merge) and (fail_fast or not incomplete):
        return 3, lines, []
    if waiting:
        return 2, lines, []
    return 0, lines, []


def gh(endpoint, paginate=False):
    flags = ["--paginate"] if paginate else []
    command = ["gh", "api", *flags, endpoint]
    # Only idempotent API reads go through this helper. A transient CLI timeout
    # gets one quiet retry, never a retry of an HTTP error, invalid evidence
    # or a write request (rerun/dispatch are separate code paths).
    try:
        output = subprocess.check_output(command, cwd=ROOT, text=True, timeout=30,
                                         stderr=subprocess.PIPE)
    except subprocess.TimeoutExpired:
        time.sleep(2)
        output = subprocess.check_output(command, cwd=ROOT, text=True, timeout=30,
                                         stderr=subprocess.PIPE)
    if not paginate:
        return json.loads(output)
    # Older gh versions can paginate but do not support --slurp.
    # Parse complete JSON values rather than assuming one page per line.
    decoder = json.JSONDecoder()
    pages = []
    position = 0
    while position < len(output):
        while position < len(output) and output[position].isspace():
            position += 1
        if position < len(output):
            value, position = decoder.raw_decode(output, position)
            pages.append(value)
    if not pages:
        raise ValueError("empty GitHub pagination response")
    return pages


def get_pr(repo, number):
    pr = Snapshot.from_pr(gh(f"repos/{repo}/pulls/{number}"))
    if pr.number != number or not pr.base_ref or not all(re.fullmatch(r"[a-f0-9]{40}", sha) for sha in (pr.head, pr.base)):
        raise ValueError("invalid PR metadata")
    return pr


def live_head(pr):
    if not re.fullmatch(r"[\w.-]+/[\w.-]+", pr.head_repo) or not pr.head_ref:
        raise ValueError("the PR head branch is unavailable")
    name = "heads/" + pr.head_ref
    ref = gh(f"repos/{pr.head_repo}/git/ref/heads/{quote(pr.head_ref, safe='')}")
    obj = ref["object"]
    if ref["ref"] != "refs/" + name or obj["type"] != "commit" or not re.fullmatch(r"[a-f0-9]{40}", obj["sha"]):
        raise ValueError("invalid PR head branch ref")
    return obj["sha"]


def ready_event(repo, number):
    timeline = gh(f"repos/{repo}/issues/{number}/timeline?per_page=100", paginate=True)
    return max(((event["created_at"], event["id"]) for page in timeline for event in page
                if event.get("event") == "ready_for_review"), default=("", 0))


def show(code, lines, failed):
    labels = {0: "PASS", 1: "FAIL", 2: "PENDING", 3: "EVIDENCE_UNAVAILABLE",
              4: "UPDATE_REQUIRED", 5: "SCOPE_UNKNOWN"}
    print("STATUS " + labels[code])
    if failed:
        print("FAILED_IDS " + " ".join(map(str, failed)))
    if code == 0:
        print("Current PR workflow run set green; review and merge gates remain separate.")
    if lines:
        print("\n".join(lines))


def screenshot_publication(repo, number, expected, deadline, required=()):
    """Read the trusted publication manifest, not pull_request workflow runs.

    The screenshot pipeline is pull_request_target/issue_comment/dispatch.
    The existing access CLI validates HEAD, selector and publication without
    downloading images; a publication is never a visual-review verdict.
    """
    try:
        result = subprocess.run(
            [sys.executable, "-I", str(ROOT / "scripts/screenshot-access.py"),
             str(number), "--repo", repo, "--json"],
            capture_output=True, text=True,
            timeout=max(1, min(45, deadline - time.monotonic())))
        data = json.loads(result.stdout)
        if result.returncode not in (0, 2) or data.get("error") or data.get("pr") != number:
            return "unavailable"
        if data.get("head") != expected:
            return "stale"
        status = data.get("status")
        if status == "unavailable":
            # The automatic request may not have created its comment yet.
            return "awaiting"
        if status == "ready":
            if result.returncode != 0 or data.get("previous") or not data.get("views"):
                return "unavailable"
        if required and status in {"ready", "incomplete", "none"}:
            missing = sorted(set(required) - {v["id"] for v in data.get("views", [])})
            if missing:
                return "missing:" + ",".join(missing)
        if status in {"ready", "none", "incomplete", "failed", "pending", "stale", "legacy"}:
            return status
    except (OSError, ValueError, TypeError, AttributeError, KeyError, subprocess.SubprocessError):
        pass
    return "unavailable"


def wait(repo, opts):
    deadline = time.monotonic() + opts.timeout
    interval = opts.interval
    pr = get_pr(repo, opts.pr)
    extra = [name for name in opts.require_workflow if name != PERFORMANCE]
    proofs = {}
    expected = getattr(opts, "expect_head", None)
    visual = getattr(opts, "wait_screenshots", False)
    required_views = getattr(opts, "require_view", [])
    requested_views = False
    retried = None
    retry_note = []
    retry_candidates = {}

    def retry_job(candidate):
        key = candidate["id"], candidate["run_attempt"]
        if key not in retry_candidates:
            helper = runpy.run_path(str(ROOT / "scripts/ci-failures.py"))
            retry_candidates[key] = helper["sole_query_budget_failure"](repo, candidate)
        return retry_candidates[key]

    def head_status(snapshot):
        actual = live_head(snapshot)
        if actual != expected:
            return 4, [f"Expected pushed HEAD {expected[:8]}, but the live branch is at {actual[:8]}; "
                       "no workflow evidence accepted."]
        if snapshot.head != expected:
            return 2, [f"The live branch is at {expected[:8]}, but the PR snapshot is still at "
                       f"{snapshot.head[:8]}; awaiting GitHub's synchronize event."]
        return None

    def head_result(snapshot, verdict):
        code, lines = verdict
        print(snapshot.summary())
        show(code, lines, [])
        return 124 if code == 2 and not opts.once else code

    while True:
        if pr.state != "open":
            raise ValueError(f"PR #{opts.pr} is {pr.state}, not open")
        if expected and pr.head != expected:
            verdict = head_status(pr)
            if verdict[0] != 2 or opts.once or time.monotonic() >= deadline:
                return head_result(pr, verdict)
            time.sleep(min(interval, max(0, deadline - time.monotonic())))
            interval = min(90, interval * 2) if opts.interval <= 90 else opts.interval
            pr = get_pr(repo, opts.pr)
            continue
        code, lines, failed = 2, [], []
        ready = None
        pages = None
        if pr.mergeable is False:
            if pr.mergeable_state == "dirty":
                code, lines = 4, ["Merge conflict: resolve the conflict and push an updated branch."]
            else:
                code, lines = 2, ["GitHub has not confirmed mergeability or a conflict for this revision; "
                                  "no workflow evidence accepted yet."]
        else:
            pages = gh(f"repos/{repo}/actions/runs?event=pull_request&head_sha={pr.head}&per_page=100",
                       paginate=True)
            def verdict(scope=False, verify_metadata=False):
                check = (lambda run, field, label: metadata_is_current(
                    repo, run, field, label, pr, proofs)) if verify_metadata else None
                ready_proof = (lambda run: READY_STEP in executed_steps(
                    repo, run, proofs)) if verify_metadata else None
                merge_proof = (lambda run: attested_merge_sha(
                    repo, run, proofs)) if verify_metadata else None
                return evaluate(pages, extra, not opts.no_fail_fast, pr, ready[0] if ready else "",
                                check, require_performance=scope, ready_in_same_second=ready_proof,
                                merge_proof=merge_proof,
                                skipped_benchmark=(lambda run: draft_benchmark_skipped(repo, run, proofs))
                                if verify_metadata else None)

            code, lines, failed = verdict()
            if code in (0, 1) and not pr.draft:
                ready = ready_event(repo, opts.pr)
                code, lines, failed = verdict()
            if code in (0, 1):
                # Every Ready PR runs the performance workflow. Its exact-tree scope step owns
                # applicability (including explicit N/A); no REST file-list approximation.
                code, lines, failed = verdict(not pr.draft or PERFORMANCE in opts.require_workflow,
                                              verify_metadata=True)
            if (code == 1 and getattr(opts, "retry_query_budget", False) and pr.draft
                    and len(failed) == 1 and not opts.once and time.monotonic() < deadline):
                latest = latest_runs(pages, pr)
                candidate = next((r for r in latest if r["id"] == failed[0]), None)
                if (candidate and workflow_path(candidate) == CI_PATH
                        and candidate.get("run_attempt") == 1
                        and (any(r.get("status") != "completed" for r in latest)
                             or not {workflow_path(r) for r in latest} >= set(CORE))
                        and retried is None and retry_job(candidate) is not None
                        and time.monotonic() < deadline):
                    code = 2
                    lines.append("Awaiting remaining workflows before retrying the classified query-budget failure.")
            if code == 0 and pr.mergeable is not True:
                code = 2
                lines.append("Awaiting a current mergeable PR revision.")
        if visual and code not in (4, 5):
            publication = (screenshot_publication(repo, opts.pr, expected, deadline, required_views)
                           if required_views else screenshot_publication(repo, opts.pr, expected, deadline))
            if (required_views and getattr(opts, "recover_screenshots", False)
                    and (publication in {"incomplete", "none"} or publication.startswith("missing:"))):
                if not requested_views and time.monotonic() < deadline:
                    current = get_pr(repo, opts.pr)
                    if current.state != "open" or current.head != expected or current.evidence != pr.evidence:
                        print(current.summary())
                        show(4, ["PR changed before screenshot request; not refreshing."], [])
                        return 4
                    requested_views = True
                    # The trusted controller checks the requested SHA before changing the selector.
                    try:
                        subprocess.run(["gh", "api", "--method", "POST", "--silent",
                                         f"repos/{repo}/issues/{opts.pr}/comments", "-f",
                                         "body=/screenshots --head " + expected + " " + ",".join(required_views)],
                                       cwd=ROOT, timeout=30, check=True, stdout=subprocess.DEVNULL,
                                       stderr=subprocess.DEVNULL)
                    except (OSError, subprocess.SubprocessError):
                        lines.append("Screenshot request unconfirmed; never replayed.")
                        print(current.summary())
                        show(3, lines, failed)
                        return 3
                if requested_views:
                    lines.append("Requested exact named evidence once; waiting for publication.")
                    publication = "pending"

            lines += [f"CI status before screenshot gate: {('PASS', 'FAIL', 'PENDING', 'EVIDENCE_UNAVAILABLE')[code]}",
                      f"SCREENSHOTS {publication} (publication only; inspect originals separately)"]
            if publication in {"awaiting", "pending", "stale", "legacy"}:
                # A red CI job must not end the wait before screenshot publication.
                code = 2
            elif code == 0 and publication != "ready":
                code = 3
        if code != 2 or opts.once or time.monotonic() >= deadline:
            current = get_pr(repo, opts.pr)
            if expected and current.state == "open" and (current.head != expected or code in (0, 1) or visual):
                head_verdict = head_status(current)
                if head_verdict:
                    if head_verdict[0] != 2 or opts.once or time.monotonic() >= deadline:
                        return head_result(current, head_verdict)
                    pr = current
                    interval = opts.interval
                    continue
            changed = current.evidence != pr.evidence
            changed_ready = not changed and ready is not None and code != 2 and ready_event(repo, opts.pr) != ready
            if changed or changed_ready:
                pr = current
                pages = None
                reason = "PR review state changed" if changed_ready else "PR revision or metadata changed"
                code, lines, failed = 2, [f"{reason}; previous evidence discarded."], []
                if not opts.once and time.monotonic() < deadline:
                    interval = opts.interval
                    continue
            # A single opt-in retry is restricted to the known query-budget assertion,
            # after *all* workflows terminate and exact live HEAD/metadata are rechecked.
            if (code == 1 and getattr(opts, "retry_query_budget", False) and pages is not None
                    and not opts.once and current.draft and len(failed) == 1
                    and time.monotonic() < deadline):
                latest = latest_runs(pages, current)
                candidate = next((r for r in latest if r["id"] == failed[0]), None)
                if (candidate and workflow_path(candidate) == CI_PATH
                        and candidate.get("run_attempt") == 1
                        and all(r.get("status") == "completed" for r in latest)
                        and {workflow_path(r) for r in latest} >= set(CORE)
                        and all(r.get("conclusion") == "success" for r in latest
                                if workflow_path(r) in CORE and r is not candidate)):
                    if retried is None:
                        job = retry_job(candidate)
                        # Evidence collection may take time: recheck the branch/run first.
                        fresh_pages = gh(f"repos/{repo}/actions/runs?event=pull_request&head_sha={current.head}&per_page=100",
                                         paginate=True) if job is not None else []
                        if job is not None:
                            fresh_pr = get_pr(repo, opts.pr)
                            stale = head_status(fresh_pr)
                            if stale:
                                return head_result(fresh_pr, stale)
                            if fresh_pr.evidence != current.evidence or latest_runs(fresh_pages, current) != latest:
                                pr = fresh_pr
                                continue
                        if job is not None and time.monotonic() < deadline:
                            retried = candidate["id"]
                            try:
                                subprocess.run(
                                    ["gh", "api", "--method", "POST", "--silent",
                                     f"repos/{repo}/actions/jobs/{job}/rerun"],
                                    cwd=ROOT, check=True, stdout=subprocess.DEVNULL,
                                    stderr=subprocess.DEVNULL, timeout=30)
                                retry_note = [f"Retried query-budget job {job} once; original run {retried} attempt 1 failed."]
                            except (OSError, subprocess.SubprocessError):
                                retry_note = ["Query-budget retry could not be confirmed; no second request sent."]
                                print(current.summary())
                                show(code, lines + retry_note, failed)
                                return code
                    if retried == candidate["id"]:
                        time.sleep(min(interval, max(0, deadline - time.monotonic())))
                        interval = min(90, interval * 2) if opts.interval <= 90 else opts.interval
                        pr = get_pr(repo, opts.pr)
                        continue
            if code == 2 and pages is not None and getattr(opts, "pending_jobs", False):
                lines += pending_job_lines(repo, pages, current, ready[0] if ready else "")
            print(current.summary())
            show(code, lines + retry_note, failed)
            if code == 1 and not opts.summary_only:
                for run_id in failed:
                    subprocess.run(["bash", "scripts/ci-failures.sh", str(run_id)], cwd=ROOT, check=False)
            return 124 if code == 2 and not opts.once else code
        # Back off without emitting per-poll output to the calling agent.
        time.sleep(min(interval, max(0, deadline - time.monotonic())))
        interval = min(90, interval * 2) if opts.interval <= 90 else opts.interval
        pr = get_pr(repo, opts.pr)


def positive(value):
    number = int(value)
    if number < 1:
        raise argparse.ArgumentTypeError("must be a positive integer")
    return number


def head_sha(value):
    if value == "HEAD":
        try:
            value = subprocess.check_output(
                ["git", "rev-parse", "--verify", "HEAD^{commit}"], cwd=ROOT,
                text=True, timeout=10).strip()
        except (OSError, subprocess.SubprocessError) as exc:
            raise argparse.ArgumentTypeError("cannot resolve local HEAD") from exc
    if not re.fullmatch(r"[a-fA-F0-9]{40}", value):
        raise argparse.ArgumentTypeError("expected a full 40-character commit SHA")
    return value.lower()


def exclusive_wait(repo, opts):
    """One bounded exact-HEAD waiter per host; one-shot read-only snapshots remain independent."""
    if opts.once or not opts.expect_head:
        return wait(repo, opts)
    directory = WAIT_LOCK_ROOT / f"tripventory-ci-waits-{os.getuid()}"
    directory.mkdir(mode=0o700, exist_ok=True)
    info = directory.lstat()
    if not stat.S_ISDIR(info.st_mode) or info.st_uid != os.getuid() or stat.S_IMODE(info.st_mode) != 0o700:
        raise ValueError("unsafe CI waiter lock directory")
    key = hashlib.sha256(f"{repo.lower()}:{opts.pr}:{opts.expect_head}".encode()).hexdigest()
    fd = os.open(directory / key, os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW, 0o600)
    try:
        info = os.fstat(fd)
        if not stat.S_ISREG(info.st_mode) or info.st_uid != os.getuid() or stat.S_IMODE(info.st_mode) != 0o600:
            raise ValueError("unsafe CI waiter lock file")
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            show(2, ["A bounded waiter already owns this PR/HEAD on this host. Rejoin it or wait for its terminal result."], [])
            return 2
        return wait(repo, opts)
    finally:
        # Keep the inode stable; the kernel releases the lock on exit,
        # including a killed process. No stale PID files or lease expiry.
        os.close(fd)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pr", nargs="?", type=positive)
    parser.add_argument("--evaluate-json", type=Path, help="evaluate an offline workflow-run fixture")
    parser.add_argument("--expect-head", type=head_sha, help="full pushed SHA, or HEAD to pin the local commit once")
    parser.add_argument("--retry-query-budget", action="store_true",
                        help="once, retry a sole near-threshold query-budget failure in bounded draft CI")
    parser.add_argument("--once", action="store_true", help="return 2 immediately when still pending")
    parser.add_argument("--summary-only", action="store_true", help="omit failed job log excerpts")
    parser.add_argument("--pending-jobs", action="store_true",
                        help="include a bounded queue summary for the latest attached, pending CI attempt")
    parser.add_argument("--timeout", type=positive, default=5400, help="maximum wait in seconds")
    parser.add_argument("--interval", type=positive, default=30, help="initial polling interval in seconds")
    parser.add_argument("--no-fail-fast", action="store_true")
    parser.add_argument("--wait-screenshots", action="store_true",
                        help="also await trusted exact-HEAD screenshot publication (V1–V3; no image downloads)")
    parser.add_argument("--require-view", action="append", default=[], metavar="CHECKPOINT",
                        help="required registered checkpoint (repeat for every applicable view)")
    parser.add_argument("--recover-screenshots", action="store_true",
                        help="once request the exact named selector when publication is incomplete or missing views")
    parser.add_argument("--require-workflow", action="append", default=[], metavar="NAME",
                        help="also require this path-scoped workflow by its displayed name")
    opts = parser.parse_args()
    if (opts.pr is None) == (opts.evaluate_json is None):
        parser.error("provide a PR number or --evaluate-json")
    if opts.wait_screenshots and (not opts.expect_head or not opts.pr or opts.once):
        parser.error("--wait-screenshots requires a live PR, --expect-head and a bounded wait (no --once)")
    if opts.require_view and (not opts.wait_screenshots or len(opts.require_view) > 12
                              or len(set(opts.require_view)) != len(opts.require_view)
                              or any(not re.fullmatch(r"[a-z0-9][a-z0-9-]*", v) for v in opts.require_view)):
        parser.error("--require-view requires --wait-screenshots and up to 12 distinct checkpoint IDs")
    if opts.recover_screenshots and not opts.require_view:
        parser.error("--recover-screenshots requires explicit --require-view checkpoints")
    if opts.retry_query_budget and (opts.once or not opts.pr or not opts.expect_head):
        parser.error("--retry-query-budget requires a bounded exact-HEAD PR wait")
    if opts.evaluate_json and opts.expect_head:
        parser.error("--expect-head requires a live PR")
    if opts.evaluate_json and opts.pending_jobs:
        parser.error("--pending-jobs requires a live PR")
    try:
        if opts.evaluate_json:
            pages = json.loads(opts.evaluate_json.read_text(encoding="utf-8"))
            code, lines, failed = evaluate(pages, opts.require_workflow, not opts.no_fail_fast)
            show(code, lines, failed)
            return code
        repo = os.environ.get("GITHUB_REPOSITORY")
        if not repo:
            remote = subprocess.check_output(["git", "remote", "get-url", "origin"], cwd=ROOT, text=True).strip()
            repo = re.sub(r"^.*github\.com[:/]", "", remote).removesuffix(".git")
        if not re.fullmatch(r"[\w.-]+/[\w.-]+", repo):
            raise ValueError("not a GitHub owner/repository")
        return exclusive_wait(repo, opts)
    except (KeyboardInterrupt, WaitInterrupted):
        show(3, ["CI wait interrupted; no terminal CI evidence was accepted."], [])
        return 130
    except (OSError, KeyError, TypeError, ValueError, subprocess.SubprocessError) as exc:
        show(3, [], [])
        print(f"CI status unavailable: {exc}", file=sys.stderr)
        return 3


class WaitInterrupted(BaseException):
    """CLI signal: unwind subprocess cleanup without KeyboardInterrupt's short grace wait."""


def terminate_wait(signum, frame):
    # subprocess.run kills and waits for its child on an ordinary unwind.
    # Do not raise KeyboardInterrupt here: Popen.__exit__ treats it specially
    # and may leave an unreaped process after its short grace wait.
    raise WaitInterrupted


if __name__ == "__main__":
    signal.signal(signal.SIGINT, terminate_wait)
    signal.signal(signal.SIGTERM, terminate_wait)
    sys.exit(main())
