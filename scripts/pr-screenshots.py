#!/usr/bin/env python3
"""Deterministic PR screenshot selection. No model, shell evaluation or arbitrary URLs."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys

# Stable view groups, in review order. Each entry is (checkpoint, viewport).
VIEWS = {
    "quick-capture": [("quick-capture-wide", "desktop"), ("quick-capture-phone", "mobile"), ("quick-story-wide", "desktop"), ("quick-story-phone", "mobile")],
    "web-startup": [("web-startup-wide", "desktop"), ("web-startup-phone", "mobile"), ("web-startup-error", "desktop")],
    "preview-controls": [("preview-controls-wide-light", "desktop"), ("preview-controls-phone-dark", "mobile")],
    "overview": [("dark-only-overview-wide", "desktop"), ("dark-only-overview-phone", "mobile")],
    "localization-pl": [("overview-polish-phone", "mobile"), ("explore-polish-phone", "mobile"), ("explore-polish-wide", "desktop"), ("memory-hunt-polish-phone", "mobile"), ("flight-detail-polish-phone", "mobile")],
    "flights": [("flight-list-wide", "desktop"), ("flight-list-phone", "mobile")],
    "flight-detail": [("flight-detail-wide-dark", "desktop"), ("flight-detail-wide-dark-sections", "desktop"), ("flight-detail-phone-dark", "mobile"), ("flight-detail-airport-details-wide-dark", "desktop"), ("flight-detail-source-phone-dark", "mobile")],
    "flight-questions": [("flight-questions-wide-dark", "desktop"), ("flight-questions-phone-dark", "mobile")],
    "flight-nearby-sights": [("flight-nearby-sights-wide-dark", "desktop"), ("flight-nearby-sight-dialog-dark", "desktop"), ("flight-nearby-sights-phone-dark", "mobile"), ("flight-nearby-visit-dialog-phone-dark", "mobile")],
    "airline-brand": [("flight-detail-wordmark-wide-dark", "desktop"), ("flight-detail-wordmark-phone-dark", "mobile"), ("flight-detail-wordmark-phone-dark-3x", "mobile-3x")],
    "airport-weather": [("airport-weather-wide", "desktop"), ("airport-weather-phone", "mobile")],
    "atlas-header": [("atlas-header-wide-dark", "desktop"), ("atlas-header-phone-dark", "mobile")],
    "airport-card": [("airport-card-wide", "desktop"), ("airport-card-phone", "mobile")],
    "airport-connections": [("airport-connections-wide", "desktop"), ("airport-connections-phone", "mobile")],
    "rarest-finds": [("rarest-finds-wide-dark", "desktop"), ("rarest-finds-phone-dark", "mobile")],
    "memory-hunt": [("memory-hunt-wide-dark", "desktop"), ("memory-hunt-phone-dark", "mobile")],
    "country-compare": [("country-compare-wide-dark", "desktop"), ("country-compare-phone-dark", "mobile")],
    "airport-contacts": [("airport-contacts-wide-dark", "desktop"), ("airport-contacts-map-marked-wide-dark", "desktop"), ("airport-contacts-phone-dark", "mobile")],
    "collections": [("collections-wide", "desktop"), ("collections-phone", "mobile")],
    "unesco": [("unesco-collection-desktop", "desktop"), ("unesco-filtered-desktop", "desktop"), ("unesco-filtered-mobile-dark", "mobile")],
    "signature-matterhorn": [
        ("signature-explore-matterhorn-map-wide-dark", "desktop"),
        ("signature-explore-matterhorn-map-phone-dark", "mobile"),
        ("signature-matterhorn-ghost-detail-dark", "desktop"),
        ("signature-matterhorn-inked-detail-dark", "desktop"),
        ("signature-matterhorn-map-dark", "desktop"),
        ("signature-matterhorn-phone-dark", "mobile"),
        ("signature-matterhorn-detail-map-phone-dark", "mobile"),
    ],
    "signature-eiffel": [
        ("signature-eiffel-search-dark", "desktop"),
        ("signature-explore-eiffel-map-dark", "desktop"),
        ("signature-explore-eiffel-map-phone-dark", "mobile"),
        ("signature-eiffel-ghost-detail-dark", "desktop"),
        ("signature-eiffel-inked-detail-dark", "desktop"),
        ("signature-eiffel-map-dark", "desktop"),
        ("signature-eiffel-phone-dark", "mobile"),
        ("signature-eiffel-detail-map-phone-dark", "mobile"),
    ],
    "signature-taj-mahal": [
        ("signature-taj-mahal-search-dark", "desktop"),
        ("signature-explore-taj-mahal-map-dark", "desktop"),
        ("signature-explore-taj-mahal-map-phone-dark", "mobile"),
        ("signature-taj-mahal-ghost-detail-dark", "desktop"),
        ("signature-taj-mahal-inked-detail-dark", "desktop"),
        ("signature-taj-mahal-map-dark", "desktop"),
        ("signature-taj-mahal-phone-dark", "mobile"),
        ("signature-taj-mahal-detail-map-phone-dark", "mobile"),
    ],
    "explore": [("explore-wide", "desktop"), ("explore-phone", "mobile")],
    "trips": [("trips-wide", "desktop"), ("trips-phone", "mobile")],
    "visits": [("visits-wide", "desktop"), ("visits-phone", "mobile")],
}
# Ordered: specific names win over generic names. Shared UI changes deliberately fan out.
RULES = [
    (r"quickcapture|pastetraveltextcard", ("quick-capture",)),
    (r"travelmodeicons", ("trips",)),
    (r"(?:^compose/main\.kt$|wasmjsmain/resources/index\.html$|startupwebe2etest)", ("web-startup",)),
    (r"previewcontrols|devlivereloadbar|devenvironmentbridge", ("preview-controls",)),
    (r"rarest|rarityvault", ("rarest-finds",)),
    (r"memoryhunt", ("memory-hunt",)),
    (r"countrycomparison|countrycategorycomparison|countrycompare", ("country-compare",)),
    (r"airportcontact", ("airport-contacts",)),
    (r"airportweather|airportweathercard", ("airport-weather",)),
    (r"overviewworldmark|worldmark", ("atlas-header",)),
    (r"homeworldcollections", ("atlas-header", "collections")),
    (r"airportconnection", ("airport-connections",)),
    (r"discoveryprompt|flightdiscovery", ("flight-questions", "flight-nearby-sights")),
    (r"flightairline|airlineraster|airlineLogo|catalogue/airline-", ("airline-brand",)),
    (r"flightdetail|aviationweather|flightweather", ("flight-detail",)),
    (r"flightlist|flightscreen|flightpage|/flights?/|flightsweb", ("flights", "flight-detail")),
    (r"airport", ("airport-card",)),
    (r"unesco", ("unesco",)),
    (r"collection", ("collections",)),
    (r"overview|worldmark|dashboard", ("overview",)),
    (r"roadtrip|(?:^|/)trips?/|trippage|triplist|tripdetail|tripcard", ("trips",)),
    (r"visit|checkin", ("visits",)),
    (r"explore|entitycard|attraction", ("explore",)),
    (r"theme|typography|navigation|app\.kt|(?:^|/)components/|(?:^|/)designsystem/", ("overview", "flights")),
]
FIELD = re.compile(r"(?im)^[ \t]*Screenshots:[ \t]*([^\r\n]*)$")
LEGACY = re.compile(r"(?m)^[ \t]*<!-- pr-evidence-views:[ \t]*(.*?)[ \t]*-->[ \t]*\r?$")
ID = re.compile(r"^[a-z0-9][a-z0-9-]*$")
MAX_IMAGES = 12

def ui_path(path):
    return bool(re.match(r"composeApp/src/(?:commonMain|wasmJsMain)/", path)) or (
        path.startswith("e2eTest/src/") and path.endswith("WebE2ETest.kt"))

def field(body):
    matches = FIELD.findall(body or "")
    if len(matches) > 1:
        raise ValueError("Use exactly one Screenshots: line.")
    if matches:
        return matches[0].strip().lower()
    legacy = LEGACY.findall(body or "")
    if len(legacy) > 1:
        raise ValueError("Use exactly one legacy pr-evidence-views marker.")
    return legacy[0].strip().lower() if legacy and legacy[0].strip() else "auto"

def set_field(body, spec):
    # Validate before modifying PR metadata. 'auto' is explicit, 'none' is not a visual pass.
    select(spec, [])
    field(body)
    line = "Screenshots: " + spec
    return FIELD.sub(lambda _: line, body, count=1) if FIELD.search(body) else body.rstrip() + "\n\n" + line + "\n"

def select(spec, files):
    spec = spec.strip().lower()
    unknown = []
    selected = []
    def add(group, viewport=None):
        for name, size in VIEWS[group]:
            if viewport is None or size == viewport:
                if name not in selected:
                    selected.append(name)
    if spec in ("", "auto"):
        for path in sorted(set(files)):
            if not ui_path(path):
                continue
            # Match source-relative path, not repository/package name.
            relative = re.sub(r"^.*?/io/tripventory/", "", path)
            match = next((groups for pattern, groups in RULES if re.search(pattern, relative, re.I)), None)
            if match:
                for group in match:
                    add(group)
            else:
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
            if group in VIEWS:
                add(group, viewport)
            elif viewport is None and any(group == n for views in VIEWS.values() for n, _ in views):
                if group not in selected:
                    selected.append(group)
            else:
                raise ValueError("Unknown screenshot view: " + group + ". Available: " + ", ".join(VIEWS))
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


def live(repo, pr, head, revision, base):
    if pr <= 0 or not re.fullmatch(r"[0-9a-f]{40}", head) or not re.fullmatch(r"[0-9a-f]{40}", revision) or not re.fullmatch(r"[0-9a-f]{40}", base):
        raise ValueError("Invalid PR or revision.")
    data = gh(f"repos/{repo}/pulls/{pr}")
    if data["state"] != "open" or data["head"]["sha"] != head or data["head"]["repo"]["full_name"] != repo or data["base"]["sha"] != base:
        raise StalePlan("PR closed, head/base changed or not a same-repository PR.")
    pages = gh("--paginate", "--slurp", f"repos/{repo}/pulls/{pr}/files?per_page=100")
    files = [p for page in pages for f in page for p in (f["filename"], f.get("previous_filename", f["filename"]))]
    if sum(map(len, pages)) != data["changed_files"]:
        raise ValueError("Incomplete PR file list; cannot select screenshots.")
    spec = field(data.get("body") or "")
    names, unknown = select(spec, files)
    plan = {"pr": int(pr), "head": head, "base": base, "revision": revision, "spec": spec, "views": names, "unmapped": unknown}
    plan["key"] = hashlib.sha256(json.dumps(plan, sort_keys=True).encode()).hexdigest()[:16]
    return plan

def validate_files(directory, plan):
    expected = {name + ".png" for name in plan["views"]}
    viewport_sizes = {"mobile": (390, 844), "desktop": (1440, 1000), "mobile-3x": (1170, 2532)}
    sizes = {name: viewport_sizes[size] for views in VIEWS.values() for name, size in views}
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
            capture = re.search(r'captureEvidence\("([a-z0-9-]+)"(?:, stable = true)?\)', line)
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
    for action in ("plan", "check"):
        cmd = sub.add_parser(action)
        cmd.add_argument("--repo", required=True)
        cmd.add_argument("--pr", required=True, type=int)
        cmd.add_argument("--head", required=True)
        cmd.add_argument("--revision", required=True)
        cmd.add_argument("--base", required=True)
        cmd.add_argument("--dir", required=True, type=Path)
    cmd = sub.add_parser("tested-base")
    cmd.add_argument("--head", required=True)
    cmd.add_argument("--revision", required=True)
    cmd = sub.add_parser("set-body")
    cmd.add_argument("--body", required=True, type=Path)
    cmd.add_argument("--spec", required=True)
    cmd = sub.add_parser("field")
    cmd.add_argument("--body", required=True, type=Path)
    cmd = sub.add_parser("filters")
    cmd.add_argument("--plan", required=True, type=Path)
    cmd.add_argument("--root", type=Path, default=Path("e2eTest/src/test/kotlin/io/tripventory/e2e"))
    args = parser.parse_args()
    if args.action == "filters":
        for name in scenario_filters(args.root, json.loads(args.plan.read_text())["views"]):
            print(name)
    elif args.action == "tested-base":
        print(tested_merge_base(args.head, args.revision))
    elif args.action == "set-body":
        print(set_field(args.body.read_text(), args.spec.strip().lower()), end="")
    elif args.action == "field":
        value = field(args.body.read_text())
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
        validate_files(args.dir, stored)
    return 0

if __name__ == "__main__":
    try:
        sys.exit(main())
    except StalePlan as error:
        print(error, file=sys.stderr)
        sys.exit(3)
    except (ValueError, KeyError, OSError, subprocess.CalledProcessError) as error:
        print(error, file=sys.stderr)
        sys.exit(1)
