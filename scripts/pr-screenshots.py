#!/usr/bin/env python3
"""Deterministic PR screenshot selection. No model, shell evaluation or arbitrary URLs."""
import argparse
import ast
import base64
from datetime import datetime, timezone
import hashlib
from fnmatch import fnmatchcase
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import signal
import tempfile
import time
from urllib.parse import quote

# Manifest rules preserve legacy priority; explicit path globs are additive.
REGISTRY_DIR = "scripts/screenshot-views"
PUBLISH_PROTOCOL = 3
FIELD = re.compile(r"(?im)^[ \t]*Screenshots:[ \t]*([^\r\n]*)$")
LEGACY = re.compile(r"(?m)^[ \t]*<!-- pr-evidence-views:[ \t]*(.*?)[ \t]*-->[ \t]*\r?$")
ID = re.compile(r"^[a-z0-9][a-z0-9-]*$")
VIEWPORT_SIZES = {"mobile": (390, 844), "mobile-compact": (360, 800), "desktop": (1440, 1000), "mobile-3x": (1170, 2532)}
# Bound immutable manifest reads independently of legacy rule ordering.
MAX_GROUPS = 192
MAX_RULE_ORDER = 128
MAX_MANIFEST = 16 * 1024
# Optional merge capture has six minutes including cold JVM compilation.
# PR #1179 needed 512 seconds for 77 views. Route large plans to full HEAD.
MAX_MERGE_PREVIEW_VIEWS = 60
# Recent cold HEAD builds took 11–13 minutes. Only an already-running
# exact CI producer near its observed completion window merits a short wait.
MIN_ACTIVE_BUNDLE_AGE_SECONDS = 7 * 60
MAX_ACTIVE_BUNDLE_AGE_SECONDS = 15 * 60
MAX_LATE_BUNDLE_WAIT_SECONDS = 5 * 60
LATE_BUNDLE_POLL_SECONDS = 15
LATE_RESERVATION_CHECK_SECONDS = 60
PATH_PATTERN = re.compile(r"[A-Za-z0-9_./*?\-]{1,200}")


class Registry(dict):
    def __init__(self):
        super().__init__()
        self.paths = {}
        self.rules = {}
        self.legacy = False


def validate_registry(table):
    if not isinstance(table, dict) or not 0 < len(table) <= MAX_GROUPS:
        raise ValueError("Invalid screenshot group count.")
    seen = set()
    for group, entries in table.items():
        if not isinstance(group, str) or len(group) > 80 or not ID.fullmatch(group) or not isinstance(entries, list) or not entries or len(entries) > 32:
            raise ValueError("Invalid screenshot group.")
        for entry in entries:
            if not isinstance(entry, tuple) or len(entry) != 2:
                raise ValueError("Invalid screenshot checkpoint.")
            name, viewport = entry
            if not isinstance(name, str) or len(name) > 100 or not ID.fullmatch(name) or name in seen or not isinstance(viewport, str) or viewport not in VIEWPORT_SIZES:
                raise ValueError("Invalid or duplicate screenshot checkpoint.")
            seen.add(name)
    return table


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("Duplicate JSON field: " + key)
        result[key] = value
    return result


def parse_manifests(documents):
    registry = Registry()
    for group, raw in sorted(documents.items()):
        if not 0 < len(raw) <= MAX_MANIFEST:
            raise ValueError("Missing or oversized screenshot manifest: " + group)
        document = json.loads(raw, object_pairs_hook=unique_object)
        if not isinstance(document, dict) or not {"checkpoints", "paths"} <= set(document) <= {"checkpoints", "paths", "rules"}:
            raise ValueError("Invalid screenshot manifest fields: " + group)
        checkpoints, patterns = document["checkpoints"], document["paths"]
        if not isinstance(checkpoints, list) or any(not isinstance(entry, list) or len(entry) != 2 for entry in checkpoints):
            raise ValueError("Invalid checkpoint list: " + group)
        if not isinstance(patterns, list) or len(patterns) > 32 or any(
            not isinstance(pattern, str) or not PATH_PATTERN.fullmatch(pattern)
            or pattern.startswith("/") or ".." in pattern.split("/") or pattern.count("*") > 6
            or not pattern.lower().startswith(("composeapp/src/", "e2etest/src/"))
            for pattern in patterns
        ):
            raise ValueError("Invalid screenshot path patterns: " + group)
        registry[group] = [tuple(entry) for entry in checkpoints]
        registry.paths[group] = [pattern.lower() for pattern in patterns]
        rules = document.get("rules", [])
        if not isinstance(rules, list) or len(rules) > 32:
            raise ValueError("Invalid screenshot priority rules: " + group)
        for rule in rules:
            if not isinstance(rule, dict) or not {"priority", "patterns"} <= set(rule) <= {"priority", "patterns", "order"}:
                raise ValueError("Invalid screenshot priority rule.")
            priority, globs = rule["priority"], rule["patterns"]
            order = rule.get("order", 0)
            if type(order) is not int or not 0 <= order <= MAX_RULE_ORDER:
                raise ValueError("Invalid screenshot rule order.")
            if type(priority) is not int or not 0 <= priority <= 10000 or not isinstance(globs, list) or not 0 < len(globs) <= 32 or any(
                not isinstance(glob, str) or not PATH_PATTERN.fullmatch(glob) or glob.count("*") > 6 or ".." in glob.split("/")
                for glob in globs
            ):
                raise ValueError("Invalid screenshot priority or pattern.")
            registry.rules.setdefault(group, []).append((priority, order, [glob.lower() for glob in globs]))
    registry.legacy = not any("rules" in json.loads(raw) for raw in documents.values())
    return validate_registry(registry)


def load_local_registry():
    directory = Path(__file__).resolve().parent / "screenshot-views"
    files = sorted(directory.glob("*.json"))
    if not 0 < len(files) <= MAX_GROUPS or any(file.is_symlink() or not file.is_file() or file.stat().st_size > MAX_MANIFEST for file in files):
        raise ValueError("Invalid local screenshot registry.")
    return parse_manifests({file.stem: file.read_bytes() for file in files})


VIEWS = load_local_registry()

def ui_path(path):
    return bool(re.match(r"composeApp/src/(?:commonMain|wasmJsMain)/", path)) or (
        path.startswith("e2eTest/src/") and path.endswith("WebE2ETest.kt"))

def field(body):
    matches = FIELD.findall(body or "")
    if len(matches) > 1:
        raise ValueError("Use exactly one Screenshots: line.")
    if matches:
        return matches[0].strip().lower() or "auto"
    legacy = LEGACY.findall(body or "")
    if len(legacy) > 1:
        raise ValueError("Use exactly one legacy pr-evidence-views marker.")
    return legacy[0].strip().lower() if legacy and legacy[0].strip() else "auto"

def require_named_capture_intent(body, spec):
    # This applies only to the explicit, opt-in capture declaration; V0 and automatic
    # selection remain valid for other PR bodies. A request is not visual approval.
    sections = re.split(r"(?m)^[ \t]*##[ \t]+", body)
    for section in sections[1:]:
        heading, _, content = section.partition("\n")
        if heading.strip().casefold() != "screenshots / visual preview":
            continue
        if not re.search(r"(?im)^[ \t]*Pending CI screenshot capture\b", content):
            continue
        if not FIELD.search(body) or spec in ("auto", "none"):
            raise ValueError(
                "Pending CI screenshot capture needs a named Screenshots: selector. "
                "Add the registry entry and matching capture first if the view is new."
            )

def set_field(body, spec, views=None):
    # Validate before modifying PR metadata. 'auto' is explicit, 'none' is not a visual pass.
    select(spec, [], views=views)
    field(body)
    line = "Screenshots: " + spec
    return FIELD.sub(lambda _: line, body, count=1) if FIELD.search(body) else body.rstrip() + "\n\n" + line + "\n"

def select(spec, files, views=None):
    catalogue = VIEWS if views is None else views
    spec = spec.strip().lower()
    unknown = []
    selected = []
    def add(group, viewport=None):
        for name, size in catalogue[group]:
            if viewport is None or size == viewport:
                if name not in selected:
                    selected.append(name)
    if spec in ("", "auto"):
        for path in sorted(set(files)):
            # A new or edited manifest is itself an explicit request to capture its group.
            if path.startswith(REGISTRY_DIR + "/") and path.endswith(".json"):
                group = Path(path).stem
                if group in catalogue:
                    add(group)
                else:
                    unknown.append(path)
                continue
            mapped = [group for group, patterns in getattr(catalogue, "paths", {}).items()
                      if any(fnmatchcase(path.lower(), pattern) for pattern in patterns)]
            for group in mapped:
                add(group)
            if not ui_path(path):
                continue
            relative = re.sub(r"^.*?/io/tripventory/", "", path).lower()
            rules = VIEWS.rules if not isinstance(catalogue, Registry) or catalogue.legacy else catalogue.rules
            matches = [(priority, order, group) for group, ruleset in rules.items()
                       for priority, order, globs in ruleset if any(fnmatchcase(relative, glob) for glob in globs)]
            if matches:
                priority = min(rank for rank, _, _ in matches)
                groups = list(dict.fromkeys(group for rank, _, group in sorted(matches) if rank == priority))
                for group in groups:
                    if group in catalogue:
                        add(group)
                    else:
                        unknown.append(path)
            elif not mapped:
                unknown.append(path)
        # Unknown paths require explicit evidence; never capture unrelated screens.
    elif spec == "none":
        pass
    else:
        aliases = {"wide": "desktop", "phone": "mobile"}
        # "flights mobile", "flight-detail:desktop, airport-card", or exact checkpoint.
        for part in spec.split(","):
            tokens = part.replace(":", " ").split()
            if len(tokens) not in (1, 2):
                raise ValueError("Use comma-separated view IDs with an optional viewport.")
            group = tokens[0]
            viewport = aliases.get(tokens[1], tokens[1]) if len(tokens) == 2 else None
            if viewport is not None and viewport not in VIEWPORT_SIZES:
                raise ValueError("Unknown viewport: " + str(viewport))
            if group in catalogue:
                if viewport is not None and not any(size == viewport for _, size in catalogue[group]):
                    raise ValueError(f"No {viewport} checkpoint in screenshot group {group}.")
                add(group, viewport)
            elif viewport is None and any(group == n for entries in catalogue.values() for n, _ in entries):
                if group not in selected:
                    selected.append(group)
            else:
                raise ValueError("Unknown screenshot view: " + group + ". Available: " + ", ".join(catalogue))
    return selected, unknown

def gh(*args, timeout=None):
    return json.loads(subprocess.check_output(["gh", "api", *args], text=True, timeout=timeout))

def decode_file(response, limit):
    if response.get("encoding") != "base64" or response.get("type") != "file" or not 0 < response.get("size", 0) <= limit:
        raise ValueError("Missing or oversized tested screenshot registry file.")
    source = base64.b64decode("".join(response["content"].split()), validate=True)
    if len(source) != response["size"]:
        raise ValueError("Incomplete tested screenshot registry file.")
    return source


def fetch_registry(repo, revision):
    """Read immutable declarations as data, supporting old literal registries."""
    if not re.fullmatch(r"[0-9a-f]{40}", revision):
        raise ValueError("Invalid registry revision.")
    source = decode_file(gh(f"repos/{repo}/contents/scripts/pr-screenshots.py?ref={revision}"), 128 * 1024)
    tree = ast.parse(source)
    values = [
        node.value for node in tree.body
        if isinstance(node, ast.Assign) and any(isinstance(target, ast.Name) and target.id == "VIEWS" for target in node.targets)
    ]
    if len(values) != 1:
        raise ValueError("Tested screenshot registry must declare one VIEWS table.")
    value = values[0]
    if isinstance(value, ast.Call) and isinstance(value.func, ast.Name) and value.func.id == "load_local_registry" and not value.args and not value.keywords:
        listing = gh(f"repos/{repo}/contents/{REGISTRY_DIR}?ref={revision}")
        if not isinstance(listing, list) or not 0 < len(listing) <= MAX_GROUPS:
            raise ValueError("Invalid tested manifest directory.")
        names = []
        for entry in listing:
            name = entry.get("name", "")
            if entry.get("type") != "file" or not name.endswith(".json") or not ID.fullmatch(name[:-5]) or name in names or not 0 < entry.get("size", 0) <= MAX_MANIFEST:
                raise ValueError("Invalid tested screenshot manifest entry.")
            names.append(name)

        def read(name):
            response = gh(f"repos/{repo}/contents/{REGISTRY_DIR}/{name}?ref={revision}")
            return name[:-5], decode_file(response, MAX_MANIFEST)

        with ThreadPoolExecutor(max_workers=6) as pool:
            return parse_manifests(dict(pool.map(read, sorted(names))))
    if not isinstance(value, ast.Dict) or len(value.keys) > MAX_GROUPS:
        raise ValueError("Tested screenshot registry must contain only literal data.")
    try:
        keys = [ast.literal_eval(key) for key in value.keys]
        if len(set(keys)) != len(keys):
            raise ValueError("Duplicate legacy screenshot group.")
        table = ast.literal_eval(value)
    except (ValueError, TypeError, RecursionError) as error:
        raise ValueError("Tested screenshot registry must contain only literal data.") from error
    registry = Registry()
    registry.update(validate_registry(table))
    registry.legacy = True
    return registry


def registry_at(repo, revision):
    """Cache only validated immutable data in a publisher-owned temporary directory."""
    cache_dir = os.environ.get("SCREENSHOT_REGISTRY_CACHE")
    if not cache_dir:
        return fetch_registry(repo, revision)
    if not re.fullmatch(r"[0-9a-f]{40}", revision):
        raise ValueError("Invalid registry revision.")
    cache = Path(cache_dir) / (hashlib.sha256(repo.encode()).hexdigest() + "-" + revision + ".json")
    if cache.exists():
        data = json.loads(cache.read_text())
        registry = parse_manifests({group: json.dumps(doc).encode() for group, doc in data["manifests"].items()})
        registry.legacy = data["legacy"]
        return registry
    registry = fetch_registry(repo, revision)
    documents = {group: {"checkpoints": checkpoints, "paths": getattr(registry, "paths", {}).get(group, []),
                         "rules": [{"priority": priority, "order": order, "patterns": globs} for priority, order, globs in getattr(registry, "rules", {}).get(group, [])]}
                 for group, checkpoints in registry.items()}
    cache.write_text(json.dumps({"manifests": documents, "legacy": getattr(registry, "legacy", False)}))
    return registry


class StalePlan(ValueError):
    """An obsolete request is not a functional CI failure."""


def tested_merge_base(head, revision):
    """Use the immutable tested merge object, not a possibly older event payload base."""
    if not all(re.fullmatch(r"[0-9a-f]{40}", value) for value in (head, revision)):
        raise ValueError("Invalid expected head or revision.")
    actual = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    if actual != revision:
        raise ValueError("Checked-out revision does not match the workflow revision.")
    # Raw commit headers also work with a shallow checkout; ignore the message.
    headers = subprocess.check_output(["git", "cat-file", "-p", "HEAD"], text=True).split("\n\n", 1)[0]
    parents = [line.removeprefix("parent ") for line in headers.splitlines() if line.startswith("parent ")]
    if len(parents) != 2 or parents[1] != head or not re.fullmatch(r"[0-9a-f]{40}", parents[0]):
        raise ValueError("Unexpected tested merge parents.")
    return parents[0]


def branch_tip(repo, branch):
    """The live Git ref, not the potentially lagging PR metadata snapshot."""
    data = gh(f"repos/{repo}/git/ref/heads/{quote(branch, safe='')}")
    sha = data["object"]["sha"]
    if data["ref"] != "refs/heads/" + branch or data["object"]["type"] != "commit" or not re.fullmatch(r"[0-9a-f]{40}", sha):
        raise ValueError("Invalid live branch ref.")
    return sha


def pr_snapshot(repo, pr, head):
    data = gh(f"repos/{repo}/pulls/{pr}")
    if data["state"] != "open" or data["head"]["sha"] != head or (data["head"].get("repo") or {}).get("full_name") != repo:
        raise StalePlan("PR closed, head changed or not a same-repository PR.")
    if os.environ.get("DEFAULT_BRANCH") and data["base"]["ref"] != os.environ["DEFAULT_BRANCH"]:
        raise StalePlan("PR no longer targets the default branch.")
    if branch_tip(repo, data["head"]["ref"]) != head:
        raise StalePlan("Live head branch advanced.")
    return data


BUNDLE_ARTIFACTS = {"web-e2e-revision", "web-e2e-backend-jar", "web-e2e-wasm-dist"}


def matching_ci_run(run, repo, pr, head):
    return (type(run.get("id")) is int and run["id"] > 0
            and type(run.get("run_attempt")) is int and run["run_attempt"] > 0
            and run.get("head_sha") == head and run.get("event") == "pull_request"
            and (run.get("path") or "").split("@", 1)[0] == ".github/workflows/ci.yml"
            and (run.get("repository") or {}).get("full_name") == repo
            and (run.get("head_repository") or {}).get("full_name") == repo
            and any(p.get("number") == pr for p in run.get("pull_requests", [])))


def bundle_identity(probe, repo, run, attempt, active_job_ids=None, reasons=None):
    """Only a successful exact-attempt producer can authorize its immutable artifacts."""
    def miss(reason):
        if reasons is not None:
            reasons.append(reason)
        return None

    jobs = probe(f"repos/{repo}/actions/runs/{run}/attempts/{attempt}/jobs?per_page=100")
    if type(jobs.get("total_count")) is not int or jobs["total_count"] != len(jobs["jobs"]):
        return miss("producer-list-incomplete")
    producers = [job for job in jobs["jobs"] if job.get("name") == "Build web E2E bundle"]
    if len(producers) != 1:
        return miss("producer-not-unique")
    job = producers[0]
    started, completed = job.get("started_at") or "", job.get("completed_at") or ""
    timestamp = r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z"
    if (type(job.get("id")) is not int or job["id"] <= 0
            or job.get("run_id") != run or ("run_attempt" in job and job["run_attempt"] != attempt)):
        return miss("producer-identity-invalid")
    if job.get("status") in {"queued", "waiting", "pending"}:
        return miss("producer-queued")
    if not re.fullmatch(timestamp, started):
        return miss("producer-start-invalid")
    if job.get("status") == "in_progress" and active_job_ids is not None:
        age = (datetime.now(timezone.utc) - datetime.strptime(started, "%Y-%m-%dT%H:%M:%SZ")
               .replace(tzinfo=timezone.utc)).total_seconds()
        if (job.get("conclusion") is None and not completed and
                MIN_ACTIVE_BUNDLE_AGE_SECONDS <= age <= MAX_ACTIVE_BUNDLE_AGE_SECONDS):
            active_job_ids.append(job["id"])
            return miss("producer-running-eligible")
        return miss("producer-running-outside-wait-window")
    if job.get("status") != "completed":
        return miss("producer-not-complete")
    if job.get("conclusion") != "success":
        return miss("producer-not-successful")
    if not re.fullmatch(timestamp, completed) or started > completed:
        return miss("producer-completion-invalid")
    listing = probe(f"repos/{repo}/actions/runs/{run}/artifacts?per_page=100")
    if type(listing.get("total_count")) is not int or listing["total_count"] != len(listing["artifacts"]):
        return miss("artifact-list-incomplete")
    artifacts = {}
    for artifact in listing["artifacts"]:
        name = artifact.get("name")
        if name not in BUNDLE_ARTIFACTS:
            continue
        created = artifact.get("created_at") or ""
        if (name in artifacts or artifact.get("expired") is not False
                or type(artifact.get("id")) is not int or artifact["id"] <= 0
                or type(artifact.get("size_in_bytes")) is not int or artifact["size_in_bytes"] <= 0
                or not re.fullmatch(timestamp, created) or not started <= created <= completed):
            return miss("artifact-identity-time-invalid")
        artifacts[name] = artifact["id"]
    if set(artifacts) != BUNDLE_ARTIFACTS or len(set(artifacts.values())) != len(artifacts):
        return miss("artifact-set-incomplete-or-ambiguous")
    return {"job": job["id"], "artifacts": artifacts}


def ready_merge(repo, pr, head, snapshot, active=None, reasons=None):
    """One bounded lookup; optionally identify an eligible in-flight producer."""
    def miss(reason):
        if reasons is not None:
            reasons.append(reason)
        return None

    revision = snapshot.get("merge_commit_sha") or ""
    if snapshot.get("mergeable") is not True or not re.fullmatch(r"[0-9a-f]{40}", revision) or revision == head:
        return miss("mergeability-or-revision-unavailable")
    deadline = time.monotonic() + 8

    def probe(endpoint):
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise TimeoutError("Merge cache probe budget exhausted.")
        return gh(endpoint, timeout=remaining)

    try:
        base_ref = snapshot["base"]["ref"]
        base_data = probe(f"repos/{repo}/git/ref/heads/{quote(base_ref, safe='')}")
        base = base_data["object"]["sha"]
        if (base_data["ref"] != "refs/heads/" + base_ref or base_data["object"]["type"] != "commit"
                or not re.fullmatch(r"[0-9a-f]{40}", base)):
            return miss("live-base-ref-invalid")
        commit = probe(f"repos/{repo}/git/commits/{revision}")
        if commit["sha"] != revision or [p["sha"] for p in commit["parents"]] != [base, head]:
            return miss("ordered-merge-parents-mismatch")
        runs = probe(f"repos/{repo}/actions/workflows/ci.yml/runs?event=pull_request&head_sha={head}&per_page=3")
        matched = False
        for run in runs["workflow_runs"][:3]:
            # PR and run payload base SHAs can lag behind the tested synthetic
            # merge. The live base and immutable ordered parents are authoritative.
            if not matching_ci_run(run, repo, pr, head):
                continue
            matched = True
            run_id, attempt = run["id"], run["run_attempt"]
            active_job_ids = [] if active is not None else None
            identity = bundle_identity(probe, repo, run_id, attempt, active_job_ids, reasons)
            if identity is not None:
                return {"revision": revision, "base": base, "run": run_id, "attempt": attempt, **identity}
            if active_job_ids:
                active.append({"revision": revision, "base": base, "run": run_id,
                               "attempt": attempt, "job": active_job_ids[0]})
        if not matched:
            return miss("no-matching-ci-run")
    except (ValueError, KeyError, TypeError, AttributeError, OSError, subprocess.SubprocessError) as error:
        print(f"Optional merge cache unavailable; using HEAD: {error}", file=sys.stderr)
        return miss("merge-probe-timeout-or-unavailable")
    return None


def immutable_paths(repo, base, head):
    """Compare two immutable commits, with a data-only git fallback for API truncation."""
    if not all(re.fullmatch(r"[0-9a-f]{40}", sha) for sha in (base, head)):
        raise ValueError("Invalid pinned diff identity.")
    try:
        # GitHub compare returns at most 300 files, regardless of pagination.
        comparison = gh(f"repos/{repo}/compare/{base}...{head}?per_page=1", timeout=20)
        files = comparison.get("files")
        if isinstance(files, list) and len(files) < 300:
            return [p for f in files for p in (f["filename"], f.get("previous_filename", f["filename"]))]
    except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError):
        pass
    # Never check out or execute PR code in the trusted controller. A bare,
    # blobless fetch obtains history and trees only; both endpoints stay pinned.
    with tempfile.TemporaryDirectory(prefix="screenshot-diff-") as directory:
        def git(*args):
            return subprocess.check_output(["git", "-C", directory, *args], timeout=120)
        git("init", "--bare", "-q")
        git("remote", "add", "origin", f"https://github.com/{repo}.git")
        git("config", "remote.origin.promisor", "true")
        git("config", "remote.origin.partialclonefilter", "blob:none")
        git("-c", "credential.helper=", "-c", "credential.helper=!gh auth git-credential",
            "fetch", "--no-tags", "--filter=blob:none", "origin", base, head)
        return [os.fsdecode(p) for p in git("diff", "--no-ext-diff", "--no-textconv", "--no-renames",
                                           "--name-only", "-z", base + "..." + head).split(b"\x00") if p]


def head_plan(repo, pr, head):
    """Freeze the selection for an exact branch HEAD; base movement is irrelevant."""
    if pr <= 0 or not re.fullmatch(r"[0-9a-f]{40}", head):
        raise ValueError("Invalid PR or head.")
    data = pr_snapshot(repo, pr, head)
    spec = field(data.get("body") or "")
    files = []
    if spec == "auto":
        files = immutable_paths(repo, data["base"]["sha"], head)
    relevant = any(path.startswith(("composeApp/src/", "e2eTest/src/", REGISTRY_DIR + "/")) for path in files)
    catalogue = registry_at(repo, head) if spec != "none" and (spec != "auto" or relevant) else {}
    names, unknown = select(spec, files, views=catalogue)
    viewports = {name: viewport for entries in catalogue.values() for name, viewport in entries if name in names}
    current = pr_snapshot(repo, pr, head)
    if field(current.get("body") or "") != spec:
        raise StalePlan("Screenshot selection changed while preparing the plan.")
    plan = {"pr": pr, "head": head, "revision": head, "spec": spec, "views": names,
            "unmapped": unknown, "viewports": viewports}
    # HEAD selection remains the authority even for a merge preview.
    # No selected screenshots means no optional API calls or build.
    reasons = []
    candidate = ready_merge(repo, pr, head, current, reasons=reasons) if 0 < len(names) <= MAX_MERGE_PREVIEW_VIEWS else None
    if reasons:
        print("Request reuse miss categories: " + ",".join(sorted(set(reasons))), file=sys.stderr)
    if candidate is not None:
        plan["merge"] = candidate
    plan["key"] = hashlib.sha256(json.dumps(plan, sort_keys=True).encode()).hexdigest()[:16]
    return plan


def read_plan(directory, digest):
    """Validate the immutable trusted request artifact before reading its fields."""
    if not re.fullmatch(r"[0-9a-f]{64}", digest):
        raise ValueError("Invalid screenshot plan digest.")
    path = directory / "plan.json"
    if path.is_symlink() or not path.is_file() or path.stat().st_size > 8 * 1024 * 1024:
        raise ValueError("Invalid screenshot plan artifact.")
    raw = path.read_bytes()
    if hashlib.sha256(raw).hexdigest() != digest:
        raise ValueError("Screenshot plan does not match trusted request digest.")
    return json.loads(raw)


def wait_for_active_bundle(repo, pr, head, spec, candidate, wait_seconds, reservation):
    """Bounded wait for one exact, already-running producer, never for a queued job."""
    deadline = time.monotonic() + min(wait_seconds, MAX_LATE_BUNDLE_WAIT_SECONDS)
    next_identity_check = 0.0

    def current_snapshot():
        if reservation and not reservation_current(repo, pr, head, spec, reservation):
            raise StalePlan("Screenshot reservation was superseded while awaiting CI.")
        snapshot = pr_snapshot(repo, pr, head)
        if field(snapshot.get("body") or "") != spec:
            raise StalePlan("Screenshot selector changed while awaiting CI.")
        # Do not keep occupying a renderer if a new main revision invalidates
        # this candidate while GitHub's PR merge pointer is still catching up.
        if (snapshot.get("merge_commit_sha") != candidate["revision"]
                or branch_tip(repo, snapshot["base"]["ref"]) != candidate["base"]):
            return None
        return snapshot

    while time.monotonic() < deadline:
        now = time.monotonic()
        if now >= next_identity_check:
            if current_snapshot() is None:
                return None
            next_identity_check = now + LATE_RESERVATION_CHECK_SECONDS
        try:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                return None
            job = gh(f"repos/{repo}/actions/jobs/{candidate['job']}", timeout=min(remaining, 8))
            if (job.get("id") != candidate["job"] or job.get("run_id") != candidate["run"]
                    or job.get("name") != "Build web E2E bundle"
                    or ("run_attempt" in job and job["run_attempt"] != candidate["attempt"])):
                return None
            if job.get("status") == "completed":
                if job.get("conclusion") != "success":
                    return None
                # A completed job is only a wake-up signal. The normal immutable
                # plan/producer/artifact checks remain the sole reuse authority.
                snapshot = current_snapshot()
                if snapshot is None or time.monotonic() >= deadline:
                    return None
                return ready_merge(repo, pr, head, snapshot)
            if job.get("status") != "in_progress":
                return None
        except StalePlan:
            raise
        except (ValueError, KeyError, TypeError, AttributeError, OSError, subprocess.SubprocessError):
            return None
        remaining = deadline - time.monotonic()
        if remaining > 0:
            time.sleep(min(LATE_BUNDLE_POLL_SECONDS, remaining))
    return None


def head_cache_wait_gate(repo, pr, head, reservation):
    """Avoid an optional wait when a retained HEAD bundle may already be usable.

    This is only a scheduling hint: the normal restore still authenticates the
    producer and validates the downloaded bundle. An unavailable listing is
    not a reason to occupy a renderer waiting speculatively.
    """
    name = f"screenshot-head-v1-{pr}-{head}"
    try:
        listing = gh(f"repos/{repo}/actions/artifacts?name={name}&per_page=5", timeout=5)
        artifacts = listing["artifacts"]
        if not isinstance(artifacts, list):
            return "head-cache-list-unavailable"
        for artifact in artifacts:
            run = (artifact.get("workflow_run") or {}).get("id")
            if (artifact.get("name") == name and artifact.get("expired") is False
                    and type(artifact.get("size_in_bytes")) is int and artifact["size_in_bytes"] > 0
                    and type(run) is int and run > 0 and str(run) != str(reservation)):
                return "retained-head-cache-possible"
        # If listing is paginated, absence in this page cannot establish a cold path.
        if (type(listing.get("total_count")) is not int
                or listing["total_count"] != len(artifacts)):
            return "head-cache-list-unavailable"
        return None
    except (ValueError, KeyError, TypeError, AttributeError, OSError, subprocess.SubprocessError):
        return "head-cache-list-unavailable"


def late_merge_plan(repo, pr, head, directory, digest, out, wait_seconds=0, reservation=None):
    """Freeze a newly available bundle without changing the existing reservation."""
    original = check_head_plan(repo, pr, head, directory, digest, metadata_only=True)
    if "merge" in original or not 0 < len(original["views"]) <= MAX_MERGE_PREVIEW_VIEWS:
        return None
    snapshot = pr_snapshot(repo, pr, head)
    if field(snapshot.get("body") or "") != original["spec"]:
        raise StalePlan("Screenshot selector changed.")
    if not 0 <= wait_seconds <= MAX_LATE_BUNDLE_WAIT_SECONDS:
        raise ValueError("Invalid late bundle wait budget.")
    active, reasons = [], []
    candidate = (ready_merge(repo, pr, head, snapshot, active=active, reasons=reasons) if wait_seconds
                 else ready_merge(repo, pr, head, snapshot))
    if candidate is None and reasons:
        print("Late reuse miss categories: " + ",".join(sorted(set(reasons))), file=sys.stderr)
    if candidate is None and active:
        skip_wait = head_cache_wait_gate(repo, pr, head, reservation)
        if skip_wait is not None:
            print(f"Late active wait skipped: {skip_wait}", file=sys.stderr)
            return None
        print("Exact CI bundle already running; waiting within bounded render budget.", file=sys.stderr)
        started = time.monotonic()
        candidate = wait_for_active_bundle(repo, pr, head, original["spec"], active[0],
                                           wait_seconds, reservation)
        outcome = "verified-hit" if candidate is not None else "fallback"
        print(f"Late active wait: {outcome}, seconds={int(time.monotonic() - started)}", file=sys.stderr)
    if candidate is None:
        return None
    augmented = {**original, "merge": candidate}
    selected_source(augmented, "merge")
    out.mkdir(parents=True, exist_ok=False)
    (out / "plan.json").write_text(json.dumps(augmented, indent=2) + "\n")
    return candidate


def verify_late_plan(original_dir, original_digest, directory, digest):
    original = read_plan(original_dir, original_digest)
    augmented = read_plan(directory, digest)
    if "merge" in original or {k: v for k, v in augmented.items() if k != "merge"} != original:
        raise ValueError("Late plan changes the original immutable reservation.")
    selected_source(augmented, "merge")


def selected_source(plan, mode):
    if mode == "head":
        return {"revision": plan["head"]}
    if mode != "merge" or not plan.get("views") or not isinstance(plan.get("merge"), dict):
        raise ValueError("Merge source was not authorized by the trusted request.")
    candidate = plan["merge"]
    if (not all(re.fullmatch(r"[0-9a-f]{40}", candidate[k]) for k in ("revision", "base"))
            or candidate["revision"] == plan["head"] or type(candidate["run"]) is not int or candidate["run"] <= 0
            or type(candidate.get("attempt")) is not int or candidate["attempt"] <= 0
            or type(candidate.get("job")) is not int or candidate["job"] <= 0
            or not isinstance(candidate.get("artifacts"), dict) or set(candidate["artifacts"]) != BUNDLE_ARTIFACTS
            or any(type(a) is not int or a <= 0 for a in candidate["artifacts"].values())
            or len(set(candidate["artifacts"].values())) != len(BUNDLE_ARTIFACTS)):
        raise ValueError("Invalid trusted merge source.")
    return candidate


def verify_merge_bundle(repo, pr, head, run, revision, directory, digest):
    plan = read_plan(directory, digest)
    candidate = selected_source(plan, "merge")
    if (plan["pr"], plan["head"], plan["revision"], candidate["run"], candidate["revision"]) != (pr, head, head, run, revision):
        raise ValueError("Bundle does not match the trusted plan.")
    def probe(endpoint):
        return gh(endpoint, timeout=15)
    metadata = probe(f"repos/{repo}/actions/runs/{run}")
    if not matching_ci_run(metadata, repo, pr, head) or (metadata["id"], metadata["run_attempt"]) != (run, candidate["attempt"]):
        raise ValueError("Reserved CI run/attempt changed; falling back to HEAD.")
    if bundle_identity(probe, repo, run, candidate["attempt"]) != {key: candidate[key] for key in ("job", "artifacts")}:
        raise ValueError("Reserved CI producer/artifacts changed; falling back to HEAD.")


def check_head_plan(repo, pr, head, directory, digest, mode="head", metadata_only=False):
    """Use the immutable request, not the current merge or a moving PR diff."""
    if pr <= 0 or not re.fullmatch(r"[0-9a-f]{40}", head):
        raise ValueError("Invalid head evidence identity.")
    plan = read_plan(directory, digest)
    selected_source(plan, mode)
    if (plan["pr"], plan["head"], plan["revision"]) != (pr, head, head):
        raise ValueError("Screenshot plan does not match PR HEAD.")
    current = pr_snapshot(repo, pr, head)
    if field(current.get("body") or "") != plan["spec"]:
        raise StalePlan("Screenshot selector changed.")
    if not metadata_only:
        validate_files(directory, plan)
    return plan


def reservation_current(repo, pr, head, spec, run):
    """Only confirmed obsolescence stops work; temporary API failures do not."""
    try:
        data = gh(f"repos/{repo}/pulls/{pr}", timeout=5)
        if (data["state"] != "open" or data["head"]["sha"] != head
                or (data["head"].get("repo") or {}).get("full_name") != repo
                or field(data.get("body") or "") != spec
                or (os.environ.get("DEFAULT_BRANCH") and data["base"]["ref"] != os.environ["DEFAULT_BRANCH"])):
            return False
        pages = gh("--paginate", "--slurp", f"repos/{repo}/issues/{pr}/comments?per_page=100", timeout=5)
        comment = next((c["body"] for page in pages for c in page
                        if c.get("user", {}).get("login") == "github-actions[bot]"
                        and c.get("body", "").startswith("<!-- pr-evidence -->")), "")
        return f"<!-- pr-screenshot-run: {run} -->" in comment
    except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError) as error:
        print(f"Reservation probe unavailable; keeping current work: {error}", file=sys.stderr)
        return True


def capture_viewport_contract(plan):
    views, modes = plan.get("views"), plan.get("viewports")
    if (not isinstance(views, list)
            or not all(isinstance(v, str) and ID.fullmatch(v) for v in views)
            or len(set(views)) != len(views) or not isinstance(modes, dict) or set(modes) != set(views)):
        raise ValueError("Invalid screenshot viewport contract.")
    entries = []
    for view in views:
        mode = modes[view]
        if not isinstance(mode, str) or mode not in VIEWPORT_SIZES:
            raise ValueError("Invalid screenshot viewport mode.")
        width, height = VIEWPORT_SIZES[mode]
        scale = 3 if mode == "mobile-3x" else 1
        entries.append(f"{view}:{width // scale}x{height // scale}@{scale}")
    return ",".join(entries)


def run_current(repo, pr, head, directory, digest, run, command, interval=15):
    """Stop only a superseded renderer's process group, never another job or publisher."""
    plan = read_plan(directory, digest)
    if (plan["pr"], plan["head"]) != (pr, head) or not re.fullmatch(r"[0-9]+", run) or not command:
        raise ValueError("Invalid renderer reservation.")
    if not reservation_current(repo, pr, head, plan["spec"], run):
        return 75
    env = dict(os.environ)
    env.pop("GH_TOKEN", None)
    env.pop("GITHUB_TOKEN", None)
    env["TRIPVENTORY_SCREENSHOT_VIEWPORTS"] = capture_viewport_contract(plan)
    env["TRIPVENTORY_SCREENSHOT_VIEWS"] = ",".join(plan["views"])
    # No daemon survives a superseded Gradle build. All spawned processes belong
    # to this job's own process group, not another request's runner.
    child = subprocess.Popen(command, env=env, start_new_session=True)
    try:
        while True:
            try:
                code = child.wait(timeout=interval)
                return 1 if code == 75 else code
            except subprocess.TimeoutExpired:
                if not reservation_current(repo, pr, head, plan["spec"], run):
                    print("Renderer superseded; stopping its process group.", file=sys.stderr)
                    return 75
    finally:
        if child.poll() is None:
            try:
                os.killpg(child.pid, signal.SIGTERM)
                child.wait(timeout=5)
            except (ProcessLookupError, subprocess.TimeoutExpired):
                pass
            finally:
                try:
                    os.killpg(child.pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass
                child.wait()


def validate_files(directory, plan):
    expected = {name + ".png" for name in plan["views"]}
    viewports = plan.get("viewports", {name: size for views in VIEWS.values() for name, size in views})
    sizes = {name: VIEWPORT_SIZES[size] for name, size in viewports.items()}
    actual = set()
    for path in directory.iterdir():
        if path.name == "plan.json":
            continue
        if not path.is_file() or path.is_symlink() or path.suffix != ".png" or not ID.fullmatch(path.stem):
            raise ValueError("Unexpected screenshot artifact: " + path.name)
        if path.stat().st_size > 20 * 1024 * 1024 or path.stat().st_size < 24:
            raise ValueError("Invalid screenshot size: " + path.name)
        with path.open("rb") as image:
            header = image.read(24)
            if header[:16] != b"\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR":
                raise ValueError("Invalid PNG header: " + path.name)
            dimensions = (int.from_bytes(header[16:20], "big"), int.from_bytes(header[20:24], "big"))
            if path.stem not in sizes or dimensions != sizes[path.stem]:
                raise ValueError("Unexpected screenshot viewport: " + path.name)
        actual.add(path.name)
    if expected != actual:
        raise ValueError(f"Screenshot mismatch: missing {sorted(expected - actual)}, unexpected {sorted(actual - expected)}")

KOTLIN_CHECKPOINT_TOKEN = re.compile(
    r'//[^\n]*|/\*|"""|["\x27]|\x60[^\x60]*\x60|[A-Za-z_][A-Za-z_0-9]*|[{}@(),.:=]'
)
BLOCK_COMMENT_EDGE = re.compile(r"/\*|\*/")


def kotlin_block_comment_end(source, offset):
    depth = 1
    while depth and (edge := BLOCK_COMMENT_EDGE.search(source, offset)):
        depth += 1 if edge[0] == "/*" else -1
        offset = edge.end()
    return len(source) if depth else offset


def kotlin_quoted_end(source, offset, quote, nesting=0):
    """Skip a Kotlin literal, including nested quotes inside a string template."""
    if nesting == 32:
        raise ValueError("Too many nested Kotlin strings while locating screenshot owners")
    while offset < len(source):
        if source.startswith(quote, offset):
            end = offset + len(quote)
            if quote == '"""':
                while end < len(source) and source[end] == '"':
                    end += 1
            return end
        if quote != '"""' and source[offset] == "\\":
            offset += 2
        elif quote != "'" and source.startswith("${", offset):
            depth = 1
            offset += 2
            while depth and (match := KOTLIN_CHECKPOINT_TOKEN.search(source, offset)):
                token = match[0]
                offset = match.end()
                if token in ('"', "'", '"""'):
                    offset = kotlin_quoted_end(source, offset, token, nesting + 1)
                elif token == "/*":
                    offset = kotlin_block_comment_end(source, offset)
                elif token in ("{", "}"):
                    depth += 1 if token == "{" else -1
            if depth:
                return len(source)
        else:
            offset += 1
    return len(source)


def kotlin_checkpoint_tokens(source):
    """Treat comments and string contents as opaque when locating literal capture calls."""
    offset = 0
    while match := KOTLIN_CHECKPOINT_TOKEN.search(source, offset):
        token = match[0]
        offset = match.end()
        if token.startswith("//"):
            continue
        if token == "/*":
            offset = kotlin_block_comment_end(source, offset)
            continue
        if token in ('"', "'", '"""'):
            offset = kotlin_quoted_end(source, offset, token)
            token = source[match.start():offset]
        yield token


def reachable_checkpoint_offsets(tokens, start, end, checkpoint_offsets):
    """Keep captures in the test body or uniquely named local block helpers it calls.

    This is lexical lookup for direct unqualified calls, not Kotlin overload or
    control-flow analysis. Keep other capture calls directly in the test body.
    """
    pairs, stack = {}, []
    for i in range(start, end):
        token = tokens[i]
        if token in ("(", "{"):
            stack.append(i)
        elif token in (")", "}") and stack:
            pairs[stack.pop()] = i
    helpers = {}
    declarations = set()
    declaration_counts = {}
    for i in range(start, end - 2):
        if tokens[i] != "fun" or tokens[i + 2] != "(" or i + 2 not in pairs:
            continue
        declarations.add(i + 1)
        name = tokens[i + 1]
        declaration_counts[name] = declaration_counts.get(name, 0) + 1
        j = pairs[i + 2] + 1
        if j < end and tokens[j] == ":":
            j += 1
            while j < end and tokens[j] not in ("{", "}", "=", "fun", "val", "var", "("):
                j += 1
        if j < end and tokens[j] == "{" and j in pairs:
            helpers[j] = (name, pairs[j])
    if not helpers:
        return set(checkpoint_offsets)

    def scope(index):
        return max((left for left, (_, right) in helpers.items() if left < index < right), default=None)

    by_name = {}
    for helper, (name, _) in helpers.items():
        by_name.setdefault(name, []).append(helper)
    edges = {}
    for i in range(start, end - 1):
        name = tokens[i]
        targets = by_name.get(name, ())
        if i not in declarations and len(targets) == declaration_counts.get(name) == 1 and (
            tokens[i + 1] in ("(", "{") and tokens[i - 1] != "."
        ):
            edges.setdefault(scope(i), set()).add(targets[0])
    reachable, pending = {None}, [None]
    while pending:
        for helper in edges.get(pending.pop(), ()):
            if helper not in reachable:
                reachable.add(helper)
                pending.append(helper)
    return {i for i in checkpoint_offsets if scope(i) in reachable}


def literal_checkpoint_arguments(tokens, index):
    """Return only the direct literal IDs understood by screenshot selection."""
    expected = 1 if tokens[index] == "captureEvidence" else 2
    args = tokens[index + 1:index + 2 * expected + 3]
    if not args or args[0] != "(":
        return ()
    views = []
    for i in range(expected):
        pair = args[1 + 2 * i:3 + 2 * i]
        if len(pair) != 2 or pair[1] not in (",", ")") or (i < expected - 1 and pair[1] != ","):
            return ()
        raw = pair[0]
        if not raw.startswith('"') or not raw.endswith('"') or not ID.fullmatch(raw[1:-1]):
            return ()
        views.append(raw[1:-1])
    return views


def source_capture_ids(source):
    """Inventory literal calls, retaining duplicates for registry validation."""
    tokens = list(kotlin_checkpoint_tokens(source))
    return [
        view for index, token in enumerate(tokens)
        if token in ("captureEvidence", "captureResponsiveEvidence")
        for view in literal_checkpoint_arguments(tokens, index)
    ]


def scenario_owners(root):
    """Index literal capture calls inside the lexical body of annotated JUnit methods."""
    owners = {}
    for path in sorted(root.glob("*WebE2ETest.kt")):
        tokens = list(kotlin_checkpoint_tokens(path.read_text(encoding="utf-8")))
        depth = 0
        test_depth = None
        method = None
        method_depth = None
        in_body = False
        body_start = None
        checkpoints = []
        for index, token in enumerate(tokens):
            if token == "@":
                end = index + 1
                while end + 2 < len(tokens) and tokens[end + 1] == ".":
                    end += 2
                if end < len(tokens) and tokens[end] == "Test":
                    test_depth = depth
            elif token == "fun":
                # A sibling declaration cannot open the body of a previous expression-only test.
                if method is not None and depth == method_depth:
                    method, method_depth, in_body = None, None, False
                if test_depth == depth and index + 2 < len(tokens):
                    name = tokens[index + 1]
                    if tokens[index + 2] == "(" and (
                        name.startswith("\x60") or re.fullmatch(r"[A-Za-z_][A-Za-z_0-9]*", name)
                    ):
                        label = name[1:-1] if name.startswith("\x60") else name
                        method, method_depth, in_body = path.stem + "." + label, depth, False
                if test_depth == depth:
                    test_depth = None
            elif (token in ("val", "var", "class", "object", "interface", "init") and method is not None
                  and not in_body and depth == method_depth):
                method, method_depth = None, None
            elif token == "{":
                if method is not None and depth == method_depth:
                    in_body, body_start, checkpoints = True, index + 1, []
                depth += 1
            elif token == "}":
                depth -= 1
                if method is not None and in_body and depth == method_depth:
                    reachable = reachable_checkpoint_offsets(
                        tokens, body_start, index, [offset for offset, _ in checkpoints],
                    )
                    for offset, view in checkpoints:
                        if offset not in reachable:
                            continue
                        if view in owners:
                            raise ValueError("Ambiguous checkpoint owner: " + view)
                        owners[view] = method
                    method, method_depth, in_body = None, None, False
                if test_depth is not None and test_depth > depth:
                    test_depth = None
            elif in_body and token in ("captureEvidence", "captureResponsiveEvidence"):
                checkpoints.extend((index, view) for view in literal_checkpoint_arguments(tokens, index))
    return owners

def filters_from_owners(owners, views):
    missing = set(views) - owners.keys()
    if missing:
        names = ", ".join(sorted(missing))
        raise ValueError(
            f"No scenario for {names}. Declare each checkpoint as a literal captureEvidence or "
            "captureResponsiveEvidence argument in its owning JUnit test method. "
            "A variable passed to a helper is not discoverable."
        )
    return list(dict.fromkeys("io.tripventory.e2e." + owners[view] for view in views))


def scenario_filters(root, views):
    """Find exact JUnit methods for selected checkpoints on the current checkout."""
    return filters_from_owners(scenario_owners(root), views)


def capture_budget(filters):
    """Bound prebuilt capture time by exact unique JUnit methods, not view count."""
    methods = filters.splitlines()
    prefix = "io.tripventory.e2e."
    if not methods or any(
        not method.startswith(prefix) or not method[len(prefix):].strip()
        or any(ord(char) < 32 or ord(char) == 127 for char in method)
        for method in methods
    ):
        raise ValueError("Invalid screenshot method filters.")
    if len(set(methods)) != len(methods):
        raise ValueError("Duplicate screenshot method filters.")
    return min(30, 5 + (len(methods) + 1) // 2)


def main():
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="action", required=True)
    for action in ("head-plan", "head-check"):
        cmd = sub.add_parser(action)
        cmd.add_argument("--repo", required=True)
        cmd.add_argument("--pr", required=True, type=int)
        cmd.add_argument("--head", required=True)
        cmd.add_argument("--dir", required=True, type=Path)
        if action == "head-check":
            cmd.add_argument("--digest", required=True)
            cmd.add_argument("--source", choices=("head", "merge"), default="head")
            cmd.add_argument("--metadata-only", action="store_true")
    cmd = sub.add_parser("run-current")
    cmd.add_argument("--repo", required=True)
    cmd.add_argument("--pr", required=True, type=int)
    cmd.add_argument("--head", required=True)
    cmd.add_argument("--dir", required=True, type=Path)
    cmd.add_argument("--digest", required=True)
    cmd.add_argument("--run", required=True)
    cmd.add_argument("command", nargs=argparse.REMAINDER)
    cmd = sub.add_parser("verify-merge-bundle")
    cmd.add_argument("--repo", required=True)
    cmd.add_argument("--pr", required=True, type=int)
    cmd.add_argument("--head", required=True)
    cmd.add_argument("--run", required=True, type=int)
    cmd.add_argument("--revision", required=True)
    cmd.add_argument("--dir", required=True, type=Path)
    cmd.add_argument("--digest", required=True)
    cmd = sub.add_parser("late-merge-plan")
    cmd.add_argument("--repo", required=True)
    cmd.add_argument("--pr", required=True, type=int)
    cmd.add_argument("--head", required=True)
    cmd.add_argument("--dir", required=True, type=Path)
    cmd.add_argument("--digest", required=True)
    cmd.add_argument("--out", required=True, type=Path)
    cmd.add_argument("--wait-seconds", type=int, default=0)
    cmd.add_argument("--reservation")
    cmd = sub.add_parser("verify-late-plan")
    cmd.add_argument("--original-dir", required=True, type=Path)
    cmd.add_argument("--original-digest", required=True)
    cmd.add_argument("--dir", required=True, type=Path)
    cmd.add_argument("--digest", required=True)
    cmd = sub.add_parser("verify-captures")
    cmd.add_argument("--dir", required=True, type=Path)
    cmd.add_argument("--digest", required=True)
    cmd = sub.add_parser("tested-base")
    cmd.add_argument("--head", required=True)
    cmd.add_argument("--revision", required=True)
    cmd = sub.add_parser("set-body")
    cmd.add_argument("--body", required=True, type=Path)
    cmd.add_argument("--spec", required=True)
    cmd.add_argument("--repo")
    cmd.add_argument("--revision")
    cmd = sub.add_parser("field")
    cmd.add_argument("--body", required=True, type=Path)
    cmd.add_argument("--check-intent", action="store_true", help="require named selectors for declared pending CI capture")
    field_mode = cmd.add_mutually_exclusive_group()
    field_mode.add_argument("--syntax-only", action="store_true")
    field_mode.add_argument("--check-owners", action="store_true", help="verify explicit views have literal JUnit capture owners in this checkout")
    cmd.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1] / "e2eTest/src/test/kotlin/io/tripventory/e2e")
    cmd = sub.add_parser("filters")
    cmd.add_argument("--plan", required=True, type=Path)
    cmd.add_argument("--root", type=Path, default=Path("e2eTest/src/test/kotlin/io/tripventory/e2e"))
    cmd = sub.add_parser("capture-budget")
    cmd.add_argument("--filters", required=True, type=Path)
    args = parser.parse_args()
    if args.action == "capture-budget":
        print(capture_budget(args.filters.read_text()))
    elif args.action == "filters":
        for name in scenario_filters(args.root, json.loads(args.plan.read_text())["views"]):
            print(name)
    elif args.action == "tested-base":
        print(tested_merge_base(args.head, args.revision))
    elif args.action == "set-body":
        if bool(args.repo) != bool(args.revision):
            raise ValueError("Specify repo and registry revision together.")
        views = registry_at(args.repo, args.revision) if args.repo else None
        print(set_field(args.body.read_text(), args.spec.strip().lower(), views=views), end="")
    elif args.action == "field":
        body = args.body.read_text()
        value = field(body)
        if args.check_intent:
            require_named_capture_intent(body, value)
        if not args.syntax_only:
            views, _ = select(value, [])
            if args.check_owners:
                if value in ("", "auto"):
                    raise ValueError("Check capture owners with an explicit Screenshots: request, not auto.")
                if views:
                    scenario_filters(args.root, views)
        print(value)
    elif args.action == "head-plan":
        plan = head_plan(args.repo, args.pr, args.head)
        args.dir.mkdir(parents=True, exist_ok=True)
        (args.dir / "plan.json").write_text(json.dumps(plan, indent=2) + "\n")
        print(",".join(plan["views"]))
    elif args.action == "run-current":
        command = args.command[1:] if args.command[:1] == ["--"] else args.command
        return run_current(args.repo, args.pr, args.head, args.dir, args.digest, args.run, command)
    elif args.action == "verify-merge-bundle":
        verify_merge_bundle(args.repo, args.pr, args.head, args.run, args.revision, args.dir, args.digest)
    elif args.action == "late-merge-plan":
        candidate = late_merge_plan(args.repo, args.pr, args.head, args.dir, args.digest, args.out, args.wait_seconds, args.reservation)
        if candidate is not None:
            print(json.dumps(candidate, separators=(",", ":")))
    elif args.action == "verify-late-plan":
        verify_late_plan(args.original_dir, args.original_digest, args.dir, args.digest)
    elif args.action == "verify-captures":
        validate_files(args.dir, read_plan(args.dir, args.digest))
    else:
        check_head_plan(args.repo, args.pr, args.head, args.dir, args.digest, args.source, args.metadata_only)
    return 0

if __name__ == "__main__":
    try:
        sys.exit(main())
    except StalePlan as error:
        print(error, file=sys.stderr)
        sys.exit(3)
    except (ValueError, KeyError, OSError, SyntaxError, subprocess.CalledProcessError) as error:
        print(error, file=sys.stderr)
        sys.exit(1)
