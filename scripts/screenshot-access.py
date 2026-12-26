#!/usr/bin/env python3
"""Read CI evidence; never render, poll, retry or mutate GitHub."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import tempfile
import time

MARKER = "<!-- pr-screenshot-manifest: "
SHA = re.compile(r"[0-9a-f]{40}")
HASH = re.compile(r"[0-9a-f]{64}")
KEY = re.compile(r"[0-9a-f]{16}")
VIEW = re.compile(r"[a-z0-9][a-z0-9-]{0,99}")
SIZES = {"mobile": (390, 844), "mobile-compact": (360, 800), "desktop": (1440, 1000), "mobile-3x": (1170, 2532)}
LIMIT = 20 * 1024 * 1024
RECEIPT_LIMIT = 2 * 1024 * 1024
TTL = 30 * 86400
ROOT = Path(__file__).resolve().parent
ERRORS = (OSError, ValueError, KeyError, TypeError, AttributeError, ImportError, subprocess.SubprocessError)
METRICS = {"metadata_requests": 0, "image_requests": 0, "download_bytes": 0}
PUBLIC_SCREENSHOT_REPO = "mkordas/tripventory"


def selector(body):
    fields = re.findall(r"(?im)^[ \t]*Screenshots:[ \t]*([^\r\n]*)$", body or "")
    if not fields:
        fields = re.findall(r"(?m)^[ \t]*<!-- pr-evidence-views:[ \t]*(.*?)[ \t]*-->[ \t]*\r?$", body or "")
    if len(fields) > 1:
        raise ValueError("Ambiguous screenshot selector")
    return (fields[0].strip().lower() if fields else "") or "auto"


def supported(snapshot, repo):
    return (snapshot["state"] == "open" and (snapshot["head"].get("repo") or {}).get("full_name") == repo
            and snapshot["base"]["ref"] == "main" and SHA.fullmatch(snapshot["head"]["sha"]))


def evidence(snapshot, comments, repo, pr):
    head = snapshot["head"]["sha"]
    result = {"pr": pr, "head": head, "status": "unavailable"}
    if not supported(snapshot, repo):
        return result
    comment = next((c for c in comments if (c.get("user") or {}).get("login") == "github-actions[bot]"
                    and (c.get("body") or "").startswith("<!-- pr-evidence -->\n")), None)
    if not comment:
        return result
    body = comment["body"]
    lines = body.splitlines()
    comment_id = comment.get("id")
    if type(comment_id) is not int or comment_id <= 0:
        raise ValueError("Missing evidence comment ID")
    result["comment_id"] = comment_id
    if f"### UI evidence · PR #{pr} · {head}" not in lines:
        return dict(result, status="stale")
    refresh = [state for state in ("Pending", "Failed")
               if any(line.startswith(f"**Status: {state}**") for line in lines)]
    if len(refresh) > 1:
        raise ValueError("Conflicting screenshot statuses")
    previous = bool(refresh and "**Previous evidence: Published**" in lines)
    if refresh:
        result["status"] = refresh[0].lower()
        if not previous:
            return result
    markers = [line for line in lines if line.startswith(MARKER) and line.endswith(" -->")]
    if len(markers) != 1:
        return result if refresh else dict(result, status="legacy")
    m = json.loads(markers[0][len(MARKER):-4])
    selections = re.findall(r"(?m)^<!-- pr-screenshot-selection: ([0-9a-f]{64}) -->$", body)
    targets = re.findall(r"(?m)^<!-- pr-screenshot-target: ([0-9a-f]{16}) -->$", body)
    runs = re.findall(r"(?m)^<!-- pr-screenshot-run: ([0-9]+) -->$", body)
    if "spec_sha256" in m:
        spec = selector(snapshot.get("body"))
        if "spec" in m or m.pop("spec_sha256") != hashlib.sha256(spec.encode()).hexdigest():
            return dict(result, status="stale")
        m["spec"] = spec
    if (m["schema"] != 1 or m["pr"] != pr or m["head"] != head or m["spec"] != selector(snapshot.get("body"))
            or selections != [m["selection"]] or len(targets) != 1 or len(runs) != 1
            or not KEY.fullmatch(m["key"]) or not SHA.fullmatch(m["revision"])
            or m["source"] not in ("head", "merge") or (m["source"] == "head" and m["revision"] != head)):
        return dict(result, status="stale")
    if previous:
        # A new optional merge candidate changes the reservation key, not the
        # retained source. Match the retained publication's own visible key.
        if not any(line.startswith(f"Selection: {m['key']} · ") for line in lines):
            return dict(result, status="stale")
    elif targets != [m["key"]]:
        return dict(result, status="stale")
    if type(m["unmapped"]) is not int or m["unmapped"] < 0 or not isinstance(m["views"], list):
        raise ValueError("Invalid screenshot manifest")
    seen = set()
    for v in m["views"]:
        if (not VIEW.fullmatch(v["id"]) or v["id"] in seen or v["viewport"] not in SIZES
                or not HASH.fullmatch(v["sha256"])):
            raise ValueError("Invalid screenshot view")
        seen.add(v["id"])
    if seen:
        if (not previous and "**Status: Published**" not in lines) or not SHA.fullmatch(m["commit"]):
            raise ValueError("Unpublished screenshot manifest")
    elif previous or not any(line.startswith("**Status: No screenshots**") for line in lines) or m["commit"] is not None:
        raise ValueError("Invalid empty screenshot manifest")
    status = result["status"] if previous else ("incomplete" if m["unmapped"] else ("ready" if seen else "none"))
    return dict(m, status=status, previous=previous, comment_id=comment_id, request_run=runs[0])


def gh(repo, deadline, endpoint, output=None, raw=False):
    remaining = min(8, deadline - time.monotonic())
    if remaining <= 0:
        raise TimeoutError("Screenshot access budget exhausted")
    args = ["gh", "api", "--hostname", "github.com", f"repos/{repo}/{endpoint}"]
    if raw:
        args += ["-H", "Accept: application/vnd.github.raw+json"]
    env = dict(os.environ, GH_PROMPT_DISABLED="1", GH_NO_UPDATE_NOTIFIER="1", GH_PAGER="cat")
    METRICS["image_requests" if output is not None else "metadata_requests"] += 1
    try:
        return subprocess.run(args, stdout=output if output is not None else subprocess.PIPE,
                              stderr=subprocess.DEVNULL, env=env, timeout=remaining, check=True).stdout
    finally:
        if raw and output is not None:
            METRICS["download_bytes"] += os.fstat(output.fileno()).st_size


def public_png(commit, path, output, deadline):
    # The official gh client can try to decode this binary API response as text
    # ("short source buffer"). Public originals can use GitHub's raw host without
    # credentials and without a second request or a redirect.
    remaining = min(8, deadline - time.monotonic())
    if remaining <= 0:
        raise TimeoutError("Screenshot access budget exhausted")
    url = f"https://raw.githubusercontent.com/{PUBLIC_SCREENSHOT_REPO}/{commit}/{path}"
    args = ["curl", "-q", "--proto", "=https", "--fail", "--silent", "--show-error",
            "--max-time", str(remaining), "--max-filesize", str(LIMIT), "--", url]
    # Preserve the Codex sandbox proxy, but not GitHub tokens, user curl settings or other credentials.
    env = {key: value for key, value in os.environ.items()
           if key.lower() in {"http_proxy", "https_proxy", "all_proxy", "no_proxy", "ssl_cert_file", "ssl_cert_dir"}}
    METRICS["image_requests"] += 1
    try:
        subprocess.run(args, stdout=output, stderr=subprocess.DEVNULL, env=env,
                       timeout=remaining, check=True)
    finally:
        METRICS["download_bytes"] += os.fstat(output.fileno()).st_size


def get_comment(repo, pr, comment_id, deadline):
    comment = json.loads(gh(repo, deadline, f"issues/comments/{comment_id}"))
    if comment.get("id") != comment_id or comment.get("issue_url") != f"https://api.github.com/repos/{repo}/issues/{pr}":
        raise ValueError("Comment does not belong to this PR")
    return comment


def lookup(repo, pr, deadline, comment_id=None):
    snapshot = json.loads(gh(repo, deadline, f"pulls/{pr}"))
    if not supported(snapshot, repo):
        return {"pr": pr, "head": snapshot["head"]["sha"], "status": "unavailable"}
    if comment_id is not None:
        return evidence(snapshot, [get_comment(repo, pr, comment_id, deadline)], repo, pr)
    for page in range(1, 4):
        comments = json.loads(gh(repo, deadline, f"issues/{pr}/comments?per_page=100&page={page}"))
        result = evidence(snapshot, comments, repo, pr)
        if result["status"] != "unavailable" or len(comments) < 100:
            return result
    # Only needed when all three pages are full and the bot comment is absent.
    # A locator is a hint, not evidence. Never retry a failed API request.
    try:
        locator = json.loads(gh(repo, deadline, f"contents/PR-{pr}/review.json?ref=pr-evidence", raw=True))
        comment_id = locator["comment_id"]
        if locator["schema"] != 1 or locator["pr"] != pr or type(comment_id) is not int or comment_id <= 0:
            return result
        return evidence(snapshot, [get_comment(repo, pr, comment_id, deadline)], repo, pr)
    except ERRORS:
        return result


def confirm(repo, manifest, deadline):
    """Check exact HEAD, selector, reservation and publication after network retrieval."""
    try:
        return "current" if lookup(repo, manifest["pr"], deadline, manifest["comment_id"]) == manifest else "stale"
    except ERRORS:
        return "unverified"


def confirmation_reserve(lookup_seconds, requests):
    # Two final metadata requests; estimate from observed lookup latency, with
    # a floor for transient jitter and the original worst-case ceiling.
    return min(16, max(4, 2 * lookup_seconds / max(1, requests) + 2))


def valid(path, view):
    try:
        if path.is_symlink() or not 24 <= path.stat().st_size <= LIMIT:
            return False
        data = path.read_bytes()
        return (data[:16] == b"\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR"
                and struct.unpack(">II", data[16:24]) == SIZES[view["viewport"]]
                and hashlib.sha256(data).hexdigest() == view["sha256"])
    except OSError:
        return False


def touch(path):
    try:
        os.utime(path, None)
    except OSError:
        pass


def cached(view, cache):
    path = cache / view["sha256"] / "image.png"
    if valid(path, view):
        touch(path)
        return path
    return None


def download(repo, manifest, view, cache, deadline):
    hit = cached(view, cache)
    if hit is not None:
        return hit, True
    path = cache / view["sha256"] / "image.png"
    path.parent.mkdir(parents=True, exist_ok=True)
    prefix = f"PR-{manifest['pr']}/{manifest['head']}/{manifest['key']}"
    relative = f"{prefix}/{view['id']}.png"
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as out:
        temp = Path(out.name)
        try:
            if repo == PUBLIC_SCREENSHOT_REPO:
                public_png(manifest["commit"], relative, out, deadline)
            else:
                endpoint = f"contents/{relative}?ref={manifest['commit']}"
                gh(repo, deadline, endpoint, output=out, raw=True)
            out.close()
            if not valid(temp, view):
                raise ValueError("Screenshot digest or viewport mismatch")
            temp.replace(path)
        finally:
            temp.unlink(missing_ok=True)
    return path, False


def collect(repo, manifest, views, cache, deadline):
    images, missing, hits = [], [], 0
    for view in views:
        if missing:
            # First failure ends network access (including rate-limit failures).
            # Still expose every available cache hit, including later views.
            path = cached(view, cache)
            if path is None:
                missing.append((view["id"], "not_attempted"))
                continue
            hit = True
        else:
            try:
                path, hit = download(repo, manifest, view, cache, deadline)
            except ERRORS as error:
                missing.append((view["id"], type(error).__name__))
                continue
        images.append((view, path))
        hits += hit
    return images, missing, hits


def prune_cache(cache, now=None):
    """Best-effort daily TTL cleanup; never follow symlinks or touch other files."""
    try:
        cache.mkdir(parents=True, exist_ok=True)
        now = time.time() if now is None else now
        stamp = cache / ".pruned-v1"
        if stamp.is_symlink() or (stamp.exists() and stamp.stat().st_mtime > now - 86400):
            return
        stamp.touch()
        os.utime(stamp, (now, now))
        groups = [cache, cache / "previews-v1"]
        for group in groups:
            if group.is_symlink() or not group.is_dir():
                continue
            for directory in group.iterdir():
                if not HASH.fullmatch(directory.name) or directory.is_symlink() or not directory.is_dir():
                    continue
                for path in directory.iterdir():
                    known = path.name == "image.png" if group == cache else (
                        path.suffix == ".png" and VIEW.fullmatch(path.stem))
                    if known and not path.is_symlink() and path.is_file() and path.stat().st_mtime < now - TTL:
                        path.unlink(missing_ok=True)
                # Don't remove directories: a concurrent writer may need one.
    except OSError:
        pass


def registry(query):
    found = False
    for path in sorted((ROOT / "screenshot-views").glob("*.json")):
        entries = json.loads(path.read_text())["checkpoints"]
        for name, viewport in entries:
            if query in f"{path.stem} {name} {viewport}":
                print(f"{path.stem}\t{name}\t{viewport}")
                found = True
    if not found:
        print("NO_MATCH")
    return 0 if found else 2


def previews(images, cache, sheet):
    """Local derived images, cached by ordered content identity and mode."""
    from PIL import Image, ImageDraw
    def target_for(identity, filename):
        key = hashlib.sha256(json.dumps(identity).encode()).hexdigest()
        return cache / "previews-v1" / key / filename

    targets = ([("contact-sheet", target_for(["sheet", [(v["id"], v["sha256"]) for v, _ in images]], "sheet.png"))]
               if sheet else [(v["id"], target_for(["preview", 960, v["sha256"]], "preview.png")) for v, _ in images])

    def reusable(target):
        try:
            if target.is_symlink() or not target.is_file():
                return False
            with Image.open(target) as image:
                image.verify()
            touch(target)
            return True
        except (OSError, SyntaxError):
            return False

    def thumb(path):
        with Image.open(path) as original:
            image = original.convert("RGB")
        image.thumbnail((480, 520) if sheet else (960, 960))
        return image

    def save(image, target):
        target.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.NamedTemporaryFile(dir=target.parent, suffix=".png", delete=False) as out:
            temp = Path(out.name)
        try:
            image.save(temp, format="PNG")
            temp.replace(target)
        finally:
            temp.unlink(missing_ok=True)

    hits = 0
    if sheet:
        target = targets[0][1]
        if reusable(target):
            hits = 1
        else:
            columns = min(3, len(images))
            canvas = Image.new("RGB", (columns * 500, ((len(images) + columns - 1) // columns) * 550), "#222222")
            draw = ImageDraw.Draw(canvas)
            for index, (view, path) in enumerate(images):
                x, y = index % columns * 500, index // columns * 550
                draw.text((x + 8, y + 5), view["id"], fill="white")
                canvas.paste(thumb(path), (x + 8, y + 24))
            save(canvas, target)
    else:
        for (_, path), (_, target) in zip(images, targets):
            if reusable(target):
                hits += 1
            else:
                save(thumb(path), target)
    return targets, hits


def report(manifest, access, started, paths=(), missing=(), hits=0, derived_hits=0, freshness="initial"):
    print(f"PUBLICATION={manifest['status']} ACCESS={access} PR={manifest['pr']} HEAD={manifest.get('head', 'unknown')}"
          f" FRESHNESS={freshness}" + (" PREVIOUS=triage-only" if manifest.get("previous") else ""))
    identity = [f"{key}={manifest[key]}" for key in ("comment_id", "source", "revision", "selection", "key", "request_run", "unmapped")
                if key in manifest]
    if identity:
        print(" ".join(identity))
    hashes = {v["id"]: v["sha256"] for v in manifest.get("views", [])}
    for name, path in paths:
        digest = hashes.get(name.removeprefix("original:"))
        print(f"{name}\t{path}" + (f"\t{digest}" if digest else ""))
    for name, reason in missing:
        print(f"MISSING\t{name}\t{reason}")
    print(f"cache_hits={hits} preview_hits={derived_hits} " +
          " ".join(f"{key}={value}" for key, value in METRICS.items()) +
          f" retries=0 renders=0 elapsed={time.monotonic() - started:.1f}s")


def review_identity(repo, manifest, reviewer):
    return {"schema": 1, "repo": repo, "pr": manifest["pr"], "reviewer": reviewer,
            "spec": manifest["spec"], "source": manifest["source"],
            # The publication selection hash includes HEAD. Compare stable
            # capture scope instead, then require each original's exact digest.
            "coverage": sorted(f"{v['id']}:{v['viewport']}" for v in manifest["views"])}


def review_views(views):
    return {view["id"]: {"viewport": view["viewport"], "sha256": view["sha256"]} for view in views}


def record_review(args, manifest, deadline):
    if manifest["status"] != "ready" or manifest["key"] != args.evidence_key:
        raise ValueError("the inspected publication is no longer current")
    inspected = {}
    current = review_views(manifest["views"])
    for entry in args.inspected:
        name, sep, digest = entry.partition("=")
        if not sep or name in inspected or name not in current or current[name]["sha256"] != digest:
            raise ValueError("inspect original screenshots and supply current unique view=sha256 pairs")
        inspected[name] = current[name]
    if confirm(args.repo, manifest, deadline) != "current":
        raise ValueError("cannot confirm current publication")
    receipt = dict(review_identity(args.repo, manifest, args.reviewer),
                   head=manifest["head"], key=manifest["key"], revision=manifest["revision"],
                   selection=manifest["selection"], views=inspected)
    fd = os.open(args.record_review, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as file:
        json.dump(receipt, file, separators=(",", ":"))
        file.write("\n")


def review_delta(args, manifest, views):
    if manifest["status"] != "ready":
        return views, []
    with args.since_review.open(encoding="utf-8") as file:
        payload = file.read(RECEIPT_LIMIT + 1)
    if len(payload) > RECEIPT_LIMIT:
        raise ValueError("review receipt is too large")
    previous = json.loads(payload)
    if not isinstance(previous, dict) or type(previous.get("views")) is not dict:
        raise ValueError("invalid review receipt")
    if any(previous.get(k) != v for k, v in review_identity(args.repo, manifest, args.reviewer).items()):
        # Another paper trail cannot satisfy this review. Still provide current originals.
        return views, []
    acknowledged = set(args.reuse_view)
    current = review_views(views)
    reused = [v for v in views if v["id"] in acknowledged
              and previous["views"].get(v["id"]) == current[v["id"]]]
    return [v for v in views if v not in reused], reused


def identical_captures(views):
    groups = {}
    for view in views:
        key = (view["viewport"], view["sha256"])
        groups.setdefault(key, []).append(view["id"])
    return [names for names in groups.values() if len(names) > 1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pr", type=int, nargs="?")
    parser.add_argument("--repo", default="mkordas/tripventory")
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--registry", nargs="?", const="", metavar="FILTER")
    modes.add_argument("--status", action="store_true")
    modes.add_argument("--list", action="store_true")
    modes.add_argument("--json", action="store_true")
    modes.add_argument("--preview", action="store_true")
    modes.add_argument("--contact-sheet", action="store_true")
    modes.add_argument("--record-review", type=Path, metavar="RECEIPT")
    modes.add_argument("--since-review", type=Path, metavar="RECEIPT")
    parser.add_argument("--view", action="append", default=[])
    parser.add_argument("--comment-id", type=int, help="Reuse a known evidence comment ID")
    parser.add_argument("--previous", action="store_true", help="Allow retained images for triage only")
    parser.add_argument("--reviewer", help="stable private review-pass identity; use a distinct ID for each reviewer or separate pass")
    parser.add_argument("--evidence-key", help="exact key from the already inspected original screenshot output")
    parser.add_argument("--inspected", action="append", default=[], metavar="VIEW=SHA256")
    parser.add_argument("--reuse-view", action="append", default=[], metavar="ID",
                        help="explicitly assert this view's relevant UI inputs and behavior are unchanged")
    args = parser.parse_args()
    if args.record_review or args.since_review:
        if not args.reviewer or not VIEW.fullmatch(args.reviewer) or args.previous:
            parser.error("review receipts need --reviewer ID and cannot use --previous")
    elif args.reviewer or args.evidence_key or args.inspected or args.reuse_view:
        parser.error("receipt options need --record-review or --since-review")
    if args.record_review and (not args.evidence_key or not KEY.fullmatch(args.evidence_key)
                               or not args.inspected or args.reuse_view or args.view):
        parser.error("record requires --evidence-key and explicit --inspected VIEW=SHA256 pairs")
    if args.record_review:
        seen = set()
        for entry in args.inspected:
            name, sep, digest = entry.partition("=")
            if not sep or not VIEW.fullmatch(name) or not HASH.fullmatch(digest) or name in seen:
                parser.error("--inspected needs unique VIEW=SHA256 pairs (lowercase hexadecimal hashes)")
            seen.add(name)
    if args.since_review and (args.evidence_key or args.inspected or not args.reuse_view):
        parser.error("delta requires explicit --reuse-view IDs")
    if args.registry is not None:
        try:
            return registry(args.registry.lower())
        except ERRORS as error:
            print(f"UNAVAILABLE: {type(error).__name__}")
            return 2
    if not args.pr or args.pr < 1 or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.-]*/[A-Za-z0-9][A-Za-z0-9_.-]*", args.repo):
        parser.error("Supply a positive PR number and valid owner/repository")
    if args.comment_id is not None and args.comment_id < 1:
        parser.error("Supply a positive comment ID")
    started = time.monotonic()
    deadline = started + 40
    METRICS.update(metadata_requests=0, image_requests=0, download_bytes=0)
    manifest = {"pr": args.pr, "status": "unavailable"}
    try:
        manifest = lookup(args.repo, args.pr, deadline, args.comment_id)
        reserve = confirmation_reserve(time.monotonic() - started, METRICS["metadata_requests"])
        status = manifest["status"]
        if args.record_review:
            record_review(args, manifest, deadline)
            report(manifest, "receipt", started, freshness="current")
            print("RECEIPT " + str(args.record_review))
            return 0
        views = [v for v in manifest.get("views", []) if not args.view or v["id"] in args.view]
        unknown = [(v, "unknown_view" if "views" in manifest else "no_manifest")
                   for v in sorted(set(args.view) - {v["id"] for v in views})]
        metadata_access = ("partial" if views else "unavailable") if unknown else "metadata"
        metadata_ok = status in ("ready", "none") and not unknown
        if args.json:
            result = dict(manifest, access=metadata_access, metrics=METRICS)
            duplicates = identical_captures(views)
            if duplicates:
                # Evidence of identical pixels, not of independent actions. Keep
                # every requested view and all readiness/status rules unchanged.
                result["identical_captures"] = duplicates
            if args.view:
                result.update(views=views, missing=[{"id": v, "reason": reason} for v, reason in unknown])
            print(json.dumps(result, separators=(",", ":")))
            return 0 if metadata_ok else 2
        if args.status or args.list:
            report(manifest, metadata_access, started, missing=unknown)
            if args.list:
                for v in views:
                    print(f"{v['id']}\t{v['viewport']}\t{v['sha256']}")
            return 0 if metadata_ok else 2
        if status not in ("ready", "incomplete") and not (args.previous and manifest.get("previous")):
            report(manifest, "none", started, missing=unknown)
            return 0 if metadata_ok else 2
        reused = []
        if args.since_review and views:
            views, reused = review_delta(args, manifest, views)
        if not views and not reused:
            report(manifest, "unavailable" if unknown else "none", started, missing=unknown)
            return 2
        if args.preview or args.contact_sheet:
            import PIL  # fail before any image downloads if optional tool is missing
        cache = Path(os.environ.get("XDG_CACHE_HOME", str(Path.home() / ".cache"))) / "tripventory" / "screenshots"
        # No PNG fetch/cache scan when every requested view is reused.
        if views:
            prune_cache(cache)
            images, missing, hits = collect(args.repo, manifest, views, cache, deadline - reserve)
        else:
            images, missing, hits = [], [], 0
        freshness = "initial"
        if METRICS["image_requests"] or reused:
            freshness = "unverified" if missing else confirm(args.repo, manifest, deadline)
        missing.extend(unknown)
        access = ("partial" if images else "unavailable") if missing else "ok"
        if not missing and (manifest.get("previous") or freshness in ("stale", "unverified")):
            access = "triage-only"
        paths = [(v["id"], path) for v, path in images]
        derived_hits = 0
        if images and (args.preview or args.contact_sheet):
            try:
                paths, derived_hits = previews(images, cache, args.contact_sheet)
            except ERRORS as error:
                # Originals remain useful; never silently present them as previews.
                access = "partial"
                paths = [("original:" + name, path) for name, path in paths]
                missing.append(("preview", type(error).__name__))
        report(manifest, access, started, paths, missing, hits, derived_hits, freshness)
        if access == "ok" and reused:
            for view in reused:
                print(f"ALREADY_INSPECTED\t{view['id']}\t{view['sha256']}")
            print("Receipt only avoids rereading originals; not a design verdict.")
        if args.contact_sheet and paths and paths[0][0] == "contact-sheet":
            for view, _ in images:
                print(f"SOURCE\t{view['id']}\t{view['sha256']}")
        return 0 if status == "ready" and access == "ok" else 2
    except ERRORS as error:
        if args.json:
            print(json.dumps({"pr": args.pr, "status": "unavailable", "error": type(error).__name__,
                              "metrics": METRICS}, separators=(",", ":")))
        else:
            report(manifest, "unavailable", started, missing=[("access", type(error).__name__)])
        return 2


if __name__ == "__main__":
    sys.exit(main())
