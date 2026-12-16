#!/usr/bin/env python3
"""Deterministic PR screenshot selection. No model, shell evaluation or arbitrary URLs."""
import argparse
import ast
import base64
import hashlib
from fnmatch import fnmatchcase
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from urllib.parse import quote

# Manifest rules preserve legacy priority; explicit path globs are additive.
REGISTRY_DIR = "scripts/screenshot-views"
PUBLISH_PROTOCOL = 2
FIELD = re.compile(r"(?im)^[ \t]*Screenshots:[ \t]*([^\r\n]*)$")
LEGACY = re.compile(r"(?m)^[ \t]*<!-- pr-evidence-views:[ \t]*(.*?)[ \t]*-->[ \t]*\r?$")
ID = re.compile(r"^[a-z0-9][a-z0-9-]*$")
MAX_IMAGES = 12
MAX_GROUPS = 128
MAX_MANIFEST = 16 * 1024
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
            if not isinstance(name, str) or len(name) > 100 or not ID.fullmatch(name) or name in seen or viewport not in ("desktop", "mobile", "mobile-3x"):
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
            if type(order) is not int or not 0 <= order <= MAX_GROUPS:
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
                raise ValueError("Use comma-separated view IDs with optional mobile/desktop.")
            group = tokens[0]
            viewport = aliases.get(tokens[1], tokens[1]) if len(tokens) == 2 else None
            if viewport not in (None, "mobile", "desktop", "mobile-3x"):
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
    if len(selected) > MAX_IMAGES:
        if spec in ("", "auto"):
            # Never silently truncate; explicitly mark unreviewed coverage.
            unknown.append("Automatic selection exceeds image budget; specify affected views.")
            selected = selected[:MAX_IMAGES]
        else:
            raise ValueError(f"At most {MAX_IMAGES} screenshots per request.")
    return selected, unknown

def gh(*args):
    return json.loads(subprocess.check_output(["gh", "api", *args], text=True))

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


class MergeConflict(ValueError):
    """GitHub confirms that the current head and base cannot be merged."""


class MergePending(ValueError):
    """GitHub has not produced a consistent merge within the request budget."""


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


def merge_parents(repo, revision):
    data = gh(f"repos/{repo}/git/commits/{revision}")
    if data["sha"] != revision:
        raise ValueError("Invalid test merge object.")
    return [parent["sha"] for parent in data["parents"]]


def pr_snapshot(repo, pr, head):
    data = gh(f"repos/{repo}/pulls/{pr}")
    if data["state"] != "open" or data["head"]["sha"] != head or (data["head"].get("repo") or {}).get("full_name") != repo:
        raise StalePlan("PR closed, head changed or not a same-repository PR.")
    if branch_tip(repo, data["head"]["ref"]) != head:
        raise StalePlan("Live head branch advanced.")
    return data


def resolve_current(repo, pr, head, attempts=16, timeout=120):
    """Bounded request retry with exponential backoff; never guess a merge SHA."""
    if pr <= 0 or not re.fullmatch(r"[0-9a-f]{40}", head) or attempts < 1 or timeout < 0:
        raise ValueError("Invalid PR, head or retry budget.")
    deadline = time.monotonic() + timeout
    conflict_base = None
    last_error = None
    for attempt in range(attempts):
        try:
            data = pr_snapshot(repo, pr, head)
            base = branch_tip(repo, data["base"]["ref"])
            revision = data.get("merge_commit_sha") or ""
            last_error = None
            if re.fullmatch(r"[0-9a-f]{40}", revision) and data.get("mergeable") is True:
                try:
                    parents = merge_parents(repo, revision)
                except subprocess.CalledProcessError:
                    parents = []
                if parents == [base, head] and branch_tip(repo, data["base"]["ref"]) == base:
                    return {"base": base, "revision": revision}
            # A false result for old PR metadata can describe the previous base.
            # Require two observations of a conflict for the same live base.
            if data.get("mergeable") is False and data["base"].get("sha") == base:
                if conflict_base == base:
                    raise MergeConflict("Current PR has merge conflicts; resolve them before requesting screenshots.")
                conflict_base = base
            else:
                conflict_base = None
            print(f"Waiting for a consistent test merge (attempt {attempt + 1}): base={base} revision={revision} mergeable={data.get('mergeable')}", file=sys.stderr)
        except subprocess.CalledProcessError as error:
            last_error = error
            conflict_base = None
            print(f"Temporary GitHub API failure during merge resolution (attempt {attempt + 1}).", file=sys.stderr)
        remaining = deadline - time.monotonic()
        if attempt + 1 >= attempts or remaining <= 0:
            break
        time.sleep(min(2 ** min(attempt, 4), 16, remaining))
    if last_error is not None:
        raise last_error
    raise MergePending("GitHub test merge is still pending after the bounded retry; no screenshots were captured.")


def target_key(pr, head, base, spec):
    return hashlib.sha256(json.dumps([pr, head, base, spec], separators=(",", ":")).encode()).hexdigest()[:32]


def bot_comments(repo, pr):
    pages = gh("--paginate", "--slurp", f"repos/{repo}/issues/{pr}/comments?per_page=100")
    return [comment for page in pages for comment in page if comment.get("user", {}).get("login") == "github-actions[bot]"]


def retry_if_advanced(repo, pr, head, base, plan, attempt, default_branch):
    """Retry a stale render once, and only for the same open PR and selection."""
    if attempt != 0:
        print("Screenshot retry budget exhausted.")
        return False
    if not plan.get("views"):
        return False
    if pr <= 0 or not all(re.fullmatch(r"[0-9a-f]{40}", value) for value in (head, base)):
        raise ValueError("Invalid screenshot retry identity.")
    if (plan.get("pr"), plan.get("head"), plan.get("base")) != (pr, head, base):
        raise ValueError("Screenshot retry plan identity mismatch.")
    try:
        current = pr_snapshot(repo, pr, head)
    except StalePlan:
        return False
    if current["base"]["ref"] != default_branch:
        return False
    current_base = branch_tip(repo, default_branch)
    if current_base == base:
        return False
    spec = field(current.get("body") or "")
    if spec != plan.get("spec") or len(spec) > 1024:
        return False
    # During the infrastructure rollout the default branch may not yet accept
    # the retry dispatch. Do not turn obsolete evidence into a failing CI job.
    workflow = decode_file(gh(f"repos/{repo}/contents/.github/workflows/pr-screenshots.yml?ref={current_base}"), 128 * 1024)
    if not re.search(rb"(?m)^  workflow_dispatch:\s*$", workflow) or b"previous_base:" not in workflow:
        print("Screenshot retry workflow is not yet available on the default branch.")
        return False
    key = target_key(pr, head, current_base, spec)
    marker = "<!-- pr-screenshot-retry -->"
    target = "<!-- pr-screenshot-target: " + key + " -->"
    comments = bot_comments(repo, pr)
    current_revision = current.get("merge_commit_sha") or ""
    if current.get("mergeable") is True and re.fullmatch(r"[0-9a-f]{40}", current_revision) and any(
        target in comment["body"] and "Tested revision: " + current_revision in comment["body"]
        for comment in comments if comment["body"].startswith("<!-- pr-evidence -->")
    ):
        print("Current screenshot target already pending or published.")
        return False
    record = next((comment for comment in comments if comment["body"].startswith(marker)), None)
    keys = re.findall(r"(?m)^[0-9a-f]{32}$", record["body"]) if record else []
    if key in keys:
        print("Screenshot retry already dispatched for this target.")
        return False
    # Publishers and request controllers share a per-PR write lock.
    # workflow_dispatch is a GitHub App token exception to recursive workflow suppression.
    # Reserve before dispatch: an ambiguous response must not trigger a duplicate.
    # An explicit /screenshots can recover a failed dispatch.
    body = marker + "\nScreenshot retry deduplication (managed by CI).\n" + "\n".join((keys + [key])[-32:])
    endpoint = f"repos/{repo}/issues/comments/{record['id']}" if record else f"repos/{repo}/issues/{pr}/comments"
    gh("-X", "PATCH" if record else "POST", endpoint, "-f", "body=" + body)
    subprocess.check_call(["gh", "api", "-X", "POST",
                           f"repos/{repo}/actions/workflows/pr-screenshots.yml/dispatches",
                           "-f", f"ref={default_branch}",
                           "-f", f"inputs[pr]={pr}", "-f", f"inputs[head]={head}",
                           "-f", f"inputs[previous_base]={base}", "-f", f"inputs[spec]={spec}",
                           "-f", "inputs[attempt]=1"])
    print("Default branch advanced; requested one fresh screenshot render.")
    return True


def exact_snapshot(repo, pr, head, revision, base):
    """Retry temporary GitHub metadata gaps, but never substitute a different revision."""
    for attempt in range(5):
        try:
            data = pr_snapshot(repo, pr, head)
            if branch_tip(repo, data["base"]["ref"]) != base:
                raise StalePlan("Live base branch advanced.")
            ready = data.get("mergeable")
            actual = data.get("merge_commit_sha")
            if ready is False or (ready is True and actual and actual != revision):
                raise StalePlan("GitHub test merge changed or is not mergeable.")
            if ready is True and actual == revision:
                if merge_parents(repo, revision) != [base, head]:
                    raise StalePlan("GitHub test merge has different parents.")
                return data
        except subprocess.CalledProcessError:
            if attempt == 4:
                raise
        if attempt < 4:
            time.sleep(2 ** (attempt + 1))
    raise StalePlan("GitHub test merge is not ready after bounded retry.")


def live(repo, pr, head, revision, base):
    if pr <= 0 or not all(re.fullmatch(r"[0-9a-f]{40}", value) for value in (head, revision, base)):
        raise ValueError("Invalid PR or revision.")
    data = exact_snapshot(repo, pr, head, revision, base)
    pages = gh("--paginate", "--slurp", f"repos/{repo}/pulls/{pr}/files?per_page=100")
    files = [p for page in pages for f in page for p in (f["filename"], f.get("previous_filename", f["filename"]))]
    if sum(map(len, pages)) != data["changed_files"]:
        raise ValueError("Incomplete PR file list; cannot select screenshots.")
    spec = field(data.get("body") or "")
    # Infrastructure-only or explicitly disabled evidence does not need to fetch
    # dozens of immutable manifests. Explicit/auto UI requests still validate them.
    relevant = any(path.startswith(("composeApp/src/", "e2eTest/src/", REGISTRY_DIR + "/")) for path in files)
    catalogue = registry_at(repo, revision) if spec != "none" and (spec != "auto" or relevant) else {}
    names, unknown = select(spec, files, views=catalogue)
    viewports = {name: viewport for entries in catalogue.values() for name, viewport in entries if name in names}
    # PR files and body are mutable API resources. Reject a mixed snapshot if the
    # merge identity or requested selection changed during catalogue discovery.
    current = exact_snapshot(repo, pr, head, revision, base)
    if field(current.get("body") or "") != spec or current["changed_files"] != data["changed_files"]:
        raise StalePlan("Screenshot selection changed while preparing the plan.")
    plan = {"pr": int(pr), "head": head, "base": base, "revision": revision, "spec": spec, "views": names, "unmapped": unknown, "viewports": viewports}
    plan["key"] = hashlib.sha256(json.dumps(plan, sort_keys=True).encode()).hexdigest()[:16]
    return plan

def validate_files(directory, plan):
    expected = {name + ".png" for name in plan["views"]}
    viewport_sizes = {"mobile": (390, 844), "desktop": (1440, 1000), "mobile-3x": (1170, 2532)}
    viewports = plan.get("viewports", {name: size for views in VIEWS.values() for name, size in views})
    sizes = {name: viewport_sizes[size] for name, size in viewports.items()}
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

def scenario_filters(root, views):
    """Find exact JUnit methods for selected checkpoints; reject ambiguous owners."""
    owners = {}
    for path in sorted(root.glob("*WebE2ETest.kt")):
        method = None
        for line in path.read_text().splitlines():
            match = re.search(r"fun \x60([^\x60]+)\x60\(", line)
            if match:
                method = path.stem + "." + match[1]
            capture = re.search(r'captureEvidence\("([a-z0-9-]+)"(?:\s*,|\))', line)
            responsive = re.search(r'captureResponsiveEvidence\("([a-z0-9-]+)", "([a-z0-9-]+)"', line)
            for view in (capture.groups() if capture else responsive.groups() if responsive else ()):
                if not method or view in owners:
                    raise ValueError("Ambiguous checkpoint owner: " + view)
                owners[view] = method
    missing = set(views) - owners.keys()
    if missing:
        raise ValueError("No scenario for " + ", ".join(sorted(missing)))
    return list(dict.fromkeys("io.tripventory.e2e." + owners[view] for view in views))


def main():
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="action", required=True)
    for action in ("plan", "check", "check-plan"):
        cmd = sub.add_parser(action)
        cmd.add_argument("--repo", required=True)
        cmd.add_argument("--pr", required=True, type=int)
        cmd.add_argument("--head", required=True)
        cmd.add_argument("--revision", required=True)
        cmd.add_argument("--base", required=True)
        cmd.add_argument("--dir", required=True, type=Path)
    cmd = sub.add_parser("target-key")
    cmd.add_argument("--pr", required=True, type=int)
    cmd.add_argument("--head", required=True)
    cmd.add_argument("--base", required=True)
    cmd.add_argument("--spec", required=True)
    cmd = sub.add_parser("retry")
    cmd.add_argument("--repo", required=True)
    cmd.add_argument("--pr", required=True, type=int)
    cmd.add_argument("--head", required=True)
    cmd.add_argument("--base", required=True)
    cmd.add_argument("--plan", required=True, type=Path)
    cmd.add_argument("--attempt", required=True, type=int)
    cmd.add_argument("--default-branch", required=True)
    cmd = sub.add_parser("resolve")
    cmd.add_argument("--repo", required=True)
    cmd.add_argument("--pr", required=True, type=int)
    cmd.add_argument("--head", required=True)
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
    cmd.add_argument("--syntax-only", action="store_true")
    cmd = sub.add_parser("filters")
    cmd.add_argument("--plan", required=True, type=Path)
    cmd.add_argument("--root", type=Path, default=Path("e2eTest/src/test/kotlin/io/tripventory/e2e"))
    args = parser.parse_args()
    if args.action == "filters":
        for name in scenario_filters(args.root, json.loads(args.plan.read_text())["views"]):
            print(name)
    elif args.action == "target-key":
        print(target_key(args.pr, args.head, args.base, args.spec))
    elif args.action == "retry":
        retry_if_advanced(args.repo, args.pr, args.head, args.base, json.loads(args.plan.read_text()), args.attempt, args.default_branch)
    elif args.action == "resolve":
        print(json.dumps(resolve_current(args.repo, args.pr, args.head)))
    elif args.action == "tested-base":
        print(tested_merge_base(args.head, args.revision))
    elif args.action == "set-body":
        if bool(args.repo) != bool(args.revision):
            raise ValueError("Specify repo and registry revision together.")
        views = registry_at(args.repo, args.revision) if args.repo else None
        print(set_field(args.body.read_text(), args.spec.strip().lower(), views=views), end="")
    elif args.action == "field":
        value = field(args.body.read_text())
        if not args.syntax_only:
            select(value, [])
        print(value)
    elif args.action == "plan":
        plan = live(args.repo, args.pr, args.head, args.revision, args.base)
        args.dir.mkdir(parents=True, exist_ok=True)
        (args.dir / "plan.json").write_text(json.dumps(plan, indent=2) + "\n")
        print(",".join(plan["views"]))
    else:
        stored = json.loads((args.dir / "plan.json").read_text())
        if stored != live(args.repo, args.pr, args.head, args.revision, args.base):
            print("Screenshot plan is stale; refusing publication.", file=sys.stderr)
            return 3
        if args.action == "check":
            validate_files(args.dir, stored)
    return 0

if __name__ == "__main__":
    try:
        sys.exit(main())
    except MergeConflict as error:
        print(error, file=sys.stderr)
        sys.exit(4)
    except MergePending as error:
        print(error, file=sys.stderr)
        sys.exit(5)
    except StalePlan as error:
        print(error, file=sys.stderr)
        sys.exit(3)
    except (ValueError, KeyError, OSError, SyntaxError, subprocess.CalledProcessError) as error:
        print(error, file=sys.stderr)
        sys.exit(1)
