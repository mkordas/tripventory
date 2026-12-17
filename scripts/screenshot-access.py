#!/usr/bin/env python3
"""Read CI evidence, never render or mutate a PR. Output metadata/paths, not images."""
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
VIEW = re.compile(r"[a-z0-9][a-z0-9-]*")
SIZES = {"mobile": (390, 844), "desktop": (1440, 1000), "mobile-3x": (1170, 2532)}
LIMIT = 20 * 1024 * 1024
ROOT = Path(__file__).resolve().parent


def selector(body):
    fields = re.findall(r"(?im)^[ \t]*Screenshots:[ \t]*([^\r\n]*)$", body or "")
    if not fields:
        fields = re.findall(r"(?m)^[ \t]*<!-- pr-evidence-views:[ \t]*(.*?)[ \t]*-->[ \t]*\r?$", body or "")
    if len(fields) > 1:
        raise ValueError("Ambiguous screenshot selector")
    return (fields[0].strip().lower() if fields else "") or "auto"


def evidence(snapshot, comments, repo, pr):
    head = snapshot["head"]["sha"]
    result = {"pr": pr, "head": head, "status": "unavailable"}
    if (snapshot["state"] != "open" or (snapshot["head"].get("repo") or {}).get("full_name") != repo
            or snapshot["base"]["ref"] != "main" or not SHA.fullmatch(head)):
        return result
    comment = next((c for c in comments if c.get("user", {}).get("login") == "github-actions[bot]"
                    and c.get("body", "").startswith("<!-- pr-evidence -->\n")), None)
    if not comment:
        return result
    body = comment["body"]
    if f"### UI evidence · PR #{pr} · {head}" not in body.splitlines():
        return dict(result, status="stale")
    # The latest request status wins over retained images from an earlier refresh.
    if any(line.startswith("**Status: Pending**") for line in body.splitlines()):
        return dict(result, status="pending")
    if any(line.startswith("**Status: Failed**") for line in body.splitlines()):
        return dict(result, status="failed")
    lines = [line for line in body.splitlines() if line.startswith(MARKER) and line.endswith(" -->")]
    if len(lines) != 1:
        return dict(result, status="legacy")
    m = json.loads(lines[0][len(MARKER):-4])
    if (m["schema"] != 1 or m["pr"] != pr or m["head"] != head or m["spec"] != selector(snapshot.get("body"))
            or m["selection"] not in re.findall(r"(?m)^<!-- pr-screenshot-selection: ([0-9a-f]{64}) -->$", body)
            or m["key"] not in re.findall(r"(?m)^<!-- pr-screenshot-target: ([0-9a-f]{16}) -->$", body)
            or not SHA.fullmatch(m["revision"])
            or m["source"] not in ("head", "merge") or (m["source"] == "head" and m["revision"] != head)):
        return dict(result, status="stale")
    if type(m["unmapped"]) is not int or m["unmapped"] < 0 or len(m["views"]) > 12:
        raise ValueError("Invalid screenshot manifest")
    seen = set()
    for v in m["views"]:
        if (not VIEW.fullmatch(v["id"]) or v["id"] in seen or v["viewport"] not in SIZES
                or not HASH.fullmatch(v["sha256"])):
            raise ValueError("Invalid screenshot view")
        seen.add(v["id"])
    if seen:
        if "**Status: Published**" not in body.splitlines() or not SHA.fullmatch(m["commit"]):
            raise ValueError("Unpublished screenshot manifest")
    elif not any(line.startswith("**Status: No screenshots**") for line in body.splitlines()) or m["commit"] is not None:
        raise ValueError("Invalid empty screenshot manifest")
    return dict(m, status="incomplete" if m["unmapped"] else ("ready" if seen else "none"))


def gh(repo, deadline, endpoint, output=None, raw=False):
    remaining = min(8, deadline - time.monotonic())
    if remaining <= 0:
        raise TimeoutError("Screenshot access budget exhausted")
    args = ["gh", "api", "--hostname", "github.com", f"repos/{repo}/{endpoint}"]
    if raw:
        args += ["-H", "Accept: application/vnd.github.raw+json"]
    env = dict(os.environ, GH_PROMPT_DISABLED="1", GH_NO_UPDATE_NOTIFIER="1", GH_PAGER="cat")
    return subprocess.run(args, stdout=output if output is not None else subprocess.PIPE,
                          stderr=subprocess.DEVNULL, env=env, timeout=remaining, check=True).stdout


def lookup(repo, pr, deadline):
    snapshot = json.loads(gh(repo, deadline, f"pulls/{pr}"))
    for page in range(1, 4):
        comments = json.loads(gh(repo, deadline, f"issues/{pr}/comments?per_page=100&page={page}"))
        result = evidence(snapshot, comments, repo, pr)
        if result["status"] != "unavailable" or len(comments) < 100:
            return result
    return result


def valid(path, view):
    try:
        if not 24 <= path.stat().st_size <= LIMIT:
            return False
        data = path.read_bytes()
        return (data[:16] == b"\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR"
                and struct.unpack(">II", data[16:24]) == SIZES[view["viewport"]]
                and hashlib.sha256(data).hexdigest() == view["sha256"])
    except OSError:
        return False


def download(repo, manifest, view, cache, deadline):
    path = cache / view["sha256"] / "image.png"
    if valid(path, view):
        return path, True
    path.parent.mkdir(parents=True, exist_ok=True)
    prefix = f"PR-{manifest['pr']}/{manifest['head']}/{manifest['key']}"
    endpoint = f"contents/{prefix}/{view['id']}.png?ref={manifest['commit']}"
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as out:
        temp = Path(out.name)
        try:
            gh(repo, deadline, endpoint, output=out, raw=True)
            out.close()
            if not valid(temp, view):
                raise ValueError("Screenshot digest or viewport mismatch")
            temp.replace(path)
        finally:
            temp.unlink(missing_ok=True)
    return path, False


def registry(query):
    for path in sorted((ROOT / "screenshot-views").glob("*.json")):
        entries = json.loads(path.read_text())["checkpoints"]
        for name, viewport in entries:
            if query in f"{path.stem} {name} {viewport}":
                print(f"{path.stem}\t{name}\t{viewport}")


def previews(images, cache, sheet):
    # Optional local optimization; do not install dependencies or alter originals.
    from PIL import Image, ImageDraw
    key = hashlib.sha256(json.dumps([sheet, [(v["id"], v["sha256"]) for v, _ in images]]).encode()).hexdigest()
    directory = cache / "previews-v1" / key
    directory.mkdir(parents=True, exist_ok=True)
    thumbs = []
    for view, path in images:
        with Image.open(path) as original:
            thumb = original.convert("RGB")
        thumb.thumbnail((480, 520) if sheet else (960, 960))
        thumbs.append((view["id"], thumb))
    def save(image, target):
        with tempfile.NamedTemporaryFile(dir=directory, suffix=".png", delete=False) as out:
            temp = Path(out.name)
        try:
            image.save(temp, format="PNG")
            temp.replace(target)
        finally:
            temp.unlink(missing_ok=True)
    if sheet:
        columns = min(3, len(thumbs))
        canvas = Image.new("RGB", (columns * 500, ((len(thumbs) + columns - 1) // columns) * 550), "#222222")
        draw = ImageDraw.Draw(canvas)
        for index, (name, thumb) in enumerate(thumbs):
            x, y = index % columns * 500, index // columns * 550
            draw.text((x + 8, y + 5), name, fill="white")
            canvas.paste(thumb, (x + 8, y + 24))
        target = directory / "sheet.png"
        save(canvas, target)
        print(f"contact-sheet\t{target}")
    else:
        for name, thumb in thumbs:
            target = directory / f"{name}.png"
            save(thumb, target)
            print(f"preview\t{name}\t{target}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pr", type=int, nargs="?")
    parser.add_argument("--repo", default="mkordas/tripventory")
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--registry", nargs="?", const="", metavar="FILTER")
    modes.add_argument("--status", "--list", action="store_true")
    modes.add_argument("--json", action="store_true")
    modes.add_argument("--preview", action="store_true")
    modes.add_argument("--contact-sheet", action="store_true")
    parser.add_argument("--view", action="append", default=[])
    args = parser.parse_args()
    if args.registry is not None:
        registry(args.registry.lower())
        return 0
    if not args.pr or args.pr < 1 or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.-]*/[A-Za-z0-9][A-Za-z0-9_.-]*", args.repo):
        parser.error("Supply a positive PR number and valid owner/repository")
    deadline = time.monotonic() + 40
    started = time.monotonic()
    try:
        m = lookup(args.repo, args.pr, deadline)
        status = m["status"]
        if args.json:
            print(json.dumps(m, separators=(",", ":")))
        else:
            print(f"{status.upper()} PR #{args.pr} HEAD {m['head']}" +
                  (f" source={m['source']} revision={m['revision']} unmapped={m['unmapped']}" if "source" in m else ""))
        if status not in ("ready", "incomplete") or not m.get("views") or args.json or args.status:
            if args.status:
                for v in m.get("views", []):
                    print(f"{v['id']}\t{v['viewport']}\t{v['sha256']}")
            return 0 if status in ("ready", "none") else 2
        views = [v for v in m["views"] if not args.view or v["id"] in args.view]
        if not views or set(args.view) - {v["id"] for v in views}:
            print("VIEW_NOT_FOUND: use --list or --registry FILTER", file=sys.stderr)
            return 2
        if args.preview or args.contact_sheet:
            import PIL  # fail before any image downloads if optional tool is missing
        cache = Path(os.environ.get("XDG_CACHE_HOME", str(Path.home() / ".cache"))) / "tripventory" / "screenshots"
        images = []
        hits = 0
        for view in views:
            path, hit = download(args.repo, m, view, cache, deadline)
            images.append((view, path))
            hits += hit
        for view, path in images:
            print(f"{view['id']}\t{view['sha256']}\t{path}")
        if args.preview or args.contact_sheet:
            previews(images, cache, args.contact_sheet)
        print(f"cache={hits}/{len(images)} elapsed={time.monotonic() - started:.1f}s")
        return 0 if status == "ready" else 2
    except (OSError, ValueError, KeyError, TypeError, ImportError, subprocess.SubprocessError) as error:
        if args.json:
            print(json.dumps({"pr": args.pr, "status": "unavailable", "error": type(error).__name__}))
        else:
            print(f"UNAVAILABLE: {type(error).__name__}; no automatic retry", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
