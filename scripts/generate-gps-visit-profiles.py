#!/usr/bin/env python3
"""Validate and index the reviewed automatic-visit profiles (TV-819).

Sources (backend/src/main/resources/catalogue):
  gps-visit-classes.tsv            class defaults and the strongest mode a class may ever reach
  gps-visit-profiles/<x>.json      shards keyed by the first hex digit of the canonical GeoEntity UUID
  gps-visit-profiles/index.json    generated: bundle version, shard list, per-profile version + content hash

--write normalises shards and regenerates the index. A changed profile must bump its `version`.
--check validates everything and fails when the index is stale. The rules mirror
shared/.../explore/autovisit/VisitProfile.kt; the Kotlin loader re-validates at runtime.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CATALOGUE = ROOT / "backend/src/main/resources/catalogue"
CLASSES = "gps-visit-classes.tsv"
PROFILES = "gps-visit-profiles"
CATEGORY_MIGRATION = ROOT / "backend/src/main/resources/db/migration/V230__place_detail_and_multi_geometry.sql"
CLASS_HEADER = ["class_key", "max_mode", "dwell_seconds", "max_accuracy_m", "max_speed_mps", "rationale"]
MODES = {"AUTO", "SUGGEST", "OFF"}
ROLES = {"VISIT_ZONE", "ENTRANCE", "REPRESENTATIVE"}
OFF_REASONS = {"UNSAFE", "CLOSED", "INACCESSIBLE"}
EXCLUSION_KINDS = {"ROAD", "HOTEL", "BUILDING", "INACCESSIBLE", "OTHER"}
ALWAYS_SUGGEST = {"PEAK", "VOLCANO", "CAVE", "PARK", "ISLAND", "GLACIER", "DESERT", "CANYON", "UNESCO_NATURAL", "UNESCO_MIXED"}
UNESCO_CLASSES = {"UNESCO_CULTURAL", "UNESCO_NATURAL", "UNESCO_MIXED"}
UUID = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
DATE = re.compile(r"^\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])$")
PROFILE_KEYS = {
    "geoEntityId", "version", "mode", "pointRole", "offReason", "visitZones", "suggestionZones", "exclusions",
    "exclusionsReviewed", "dwellSeconds", "maxAccuracyM", "maxSpeedMps", "compatibleWith", "sources",
    "reviewedOn", "reviewer",
}
MAX_POSITIONS = 2000


class ProfileError(ValueError):
    pass


def category_codes(migration: Path = CATEGORY_MIGRATION) -> set[str]:
    text = migration.read_text(encoding="utf-8")
    match = re.search(r"ck_place_detail_category CHECK \(category_code IN \((.*?)\)\)", text, re.S)
    if not match:
        raise ProfileError(f"category constraint not found in {migration.name}")
    return set(re.findall(r"'([A-Z_]+)'", match.group(1)))


def parse_classes(text: str, categories: set[str]) -> dict[str, dict]:
    rows = [line.split("\t") for line in text.splitlines() if line.strip()]
    if not rows or rows[0] != CLASS_HEADER:
        raise ProfileError(f"{CLASSES}: header must be {CLASS_HEADER}")
    classes: dict[str, dict] = {}
    for cols in rows[1:]:
        if len(cols) != len(CLASS_HEADER) or not cols[5].strip():
            raise ProfileError(f"{CLASSES}: malformed row {cols[:1]}")
        key, mode = cols[0], cols[1]
        if key in classes:
            raise ProfileError(f"{CLASSES}: duplicate {key}")
        if mode not in MODES:
            raise ProfileError(f"{CLASSES}: {key} has unknown mode {mode}")
        if key in ALWAYS_SUGGEST and mode == "AUTO":
            raise ProfileError(f"{CLASSES}: {key} is suggestion-only by contract")
        dwell, accuracy, speed = int(cols[2]), float(cols[3]), float(cols[4])
        if not (60 <= dwell <= 3600 and 5 <= accuracy <= 25 and 0.5 <= speed <= 3):
            raise ProfileError(f"{CLASSES}: {key} thresholds out of range")
        classes[key] = {"mode": mode}
    expected = categories | UNESCO_CLASSES
    if set(classes) != expected:
        raise ProfileError(f"{CLASSES}: classes must be exactly {sorted(expected)}; got {sorted(classes)}")
    return classes


def _finite(value) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(value)


def _segments_intersect(a, b, c, d) -> bool:
    def orient(p, q, r):
        return (q[0] - p[0]) * (r[1] - p[1]) - (q[1] - p[1]) * (r[0] - p[0])
    if any(max(a[i], b[i]) < min(c[i], d[i]) or max(c[i], d[i]) < min(a[i], b[i]) for i in (0, 1)):
        return False
    o1, o2, o3, o4 = orient(a, b, c), orient(a, b, d), orient(c, d, a), orient(c, d, b)
    return o1 * o2 <= 0 and o3 * o4 <= 0


def _boundaries_intersect(a, b) -> bool:
    return any(_segments_intersect(p, q, r, s) for p, q in zip(a, a[1:]) for r, s in zip(b, b[1:]))


def _in_ring(ring, lon, lat) -> bool:
    inside = False
    for a, b in zip(ring, ring[1:]):
        if (a[1] > lat) != (b[1] > lat):
            x = a[0] + (lat - a[1]) * (b[0] - a[0]) / (b[1] - a[1])
            if x > lon:
                inside = not inside
    return inside


def geometry_problem(zone: dict) -> str | None:
    circle, rings = zone.get("circle"), zone.get("rings")
    if (circle is None) == (rings is None):
        return "exactly one of circle or rings is required"
    if circle is not None:
        if not (_finite(circle.get("lat")) and abs(circle["lat"]) <= 85):
            return "circle latitude out of range"
        if not (_finite(circle.get("lon")) and -180 <= circle["lon"] <= 180):
            return "circle longitude out of range"
        if not (_finite(circle.get("radiusM")) and 10 <= circle["radiusM"] <= 50000):
            return "circle radius out of range"
        return None
    if not isinstance(rings, list) or not rings:
        return "polygon needs an outer ring"
    if sum(len(r) for r in rings) > MAX_POSITIONS:
        return "polygon has too many positions"
    for ring in rings:
        if not isinstance(ring, list) or len(ring) < 4:
            return "ring needs at least four positions"
        if any(not isinstance(p, list) or len(p) != 2 or not all(_finite(v) for v in p) for p in ring):
            return "positions must be [lon, lat]"
        if ring[0] != ring[-1]:
            return "ring must be closed"
        if any(abs(p[1]) > 85 or abs(p[0]) > 360 for p in ring):
            return "ring coordinate out of range"
        if any(abs(b[0] - a[0]) >= 180 for a, b in zip(ring, ring[1:])):
            return "ring longitudes must be continuous"
    flat = [p for r in rings for p in r]
    if max(p[0] for p in flat) - min(p[0] for p in flat) >= 90 or max(p[1] for p in flat) - min(p[1] for p in flat) >= 90:
        return "polygon spans too far"
    ref = rings[0][0][0]
    if any(abs(p[0] - ref) >= 180 for p in flat):
        return "ring longitudes must share one frame"
    for ring in rings:
        area = sum(a[0] * b[1] - b[0] * a[1] for a, b in zip(ring, ring[1:])) / 2
        if abs(area) < 1e-12:
            return "ring has no area"
        n = len(ring) - 1
        for i in range(n):
            for j in range(i + 1, n):
                if j == i + 1 or (i == 0 and j == n - 1):
                    continue
                if _segments_intersect(ring[i], ring[i + 1], ring[j], ring[j + 1]):
                    return "ring self-intersects"
    outer = rings[0]
    for i, hole in enumerate(rings[1:], 1):
        if any(not _in_ring(outer, *p) for p in hole) or _boundaries_intersect(outer, hole):
            return "hole outside outer ring"
        for other in rings[1:i]:
            if (_boundaries_intersect(hole, other) or _in_ring(hole, *other[0])
                    or _in_ring(other, *hole[0])):
                return "holes overlap or touch"
    return None


def profile_problems(p: dict) -> list[str]:
    out: list[str] = []
    unknown = set(p) - PROFILE_KEYS
    if unknown:
        out.append(f"unknown keys {sorted(unknown)}")
    pid, mode = p.get("geoEntityId", ""), p.get("mode")
    if not isinstance(pid, str) or not UUID.match(pid):
        out.append("geoEntityId is not a canonical UUID")
    if not isinstance(p.get("version"), int) or p["version"] < 1:
        out.append("version must be >= 1")
    if mode not in MODES:
        out.append("mode must be AUTO, SUGGEST or OFF")
    if p.get("pointRole") not in ROLES:
        out.append("pointRole is required")
    visit, suggest, exclusions = p.get("visitZones", []), p.get("suggestionZones", []), p.get("exclusions", [])
    if mode == "OFF":
        if p.get("offReason") is not None and p["offReason"] not in OFF_REASONS:
            out.append("unknown offReason")
        if visit or suggest:
            out.append("OFF profile must not carry zones")
    elif mode in MODES:
        if p.get("offReason") is not None:
            out.append("offReason is only valid for OFF")
        if not isinstance(p.get("reviewedOn"), str) or not DATE.match(p["reviewedOn"]):
            out.append("reviewedOn must be an ISO date")
        if not str(p.get("reviewer") or "").strip():
            out.append("reviewer is required")
        sources = p.get("sources") or []
        if not sources:
            out.append("at least one rights-checked source is required")
        for s in sources:
            if not str(s.get("url", "")).startswith("https://"):
                out.append("source url must be https")
            if not str(s.get("licence", "")).strip() or not str(s.get("attribution", "")).strip():
                out.append("source licence and attribution are required")
    if mode == "AUTO" and not visit:
        out.append("AUTO requires a reviewed visit zone")
    if mode == "SUGGEST" and not visit and not suggest:
        out.append("SUGGEST requires a reviewed suggestion or visit zone")
    ids = [z.get("id", "") for z in visit + suggest + exclusions]
    if any(not str(i).strip() for i in ids) or len(set(ids)) != len(ids):
        out.append("zone ids must be unique and non-blank")
    for z in visit + suggest:
        problem = geometry_problem(z)
        if problem:
            out.append(f"zone {z.get('id')}: {problem}")
        if z.get("circle") is not None and not str(z["circle"].get("justification") or "").strip():
            out.append(f"zone {z.get('id')}: circle needs justification")
    for e in exclusions:
        if e.get("kind") not in EXCLUSION_KINDS:
            out.append(f"exclusion {e.get('id')}: unknown kind")
        problem = geometry_problem(e)
        if problem:
            out.append(f"exclusion {e.get('id')}: {problem}")
    if not (60 <= p.get("dwellSeconds", 300) <= 3600):
        out.append("dwellSeconds out of range")
    if not (5 <= p.get("maxAccuracyM", 25.0) <= 50):
        out.append("maxAccuracyM out of range")
    if not (0.5 <= p.get("maxSpeedMps", 3.0) <= 5):
        out.append("maxSpeedMps out of range")
    compat = p.get("compatibleWith", [])
    if any(not UUID.match(c) or c == pid for c in compat) or len(set(compat)) != len(compat):
        out.append("compatibleWith must list distinct other canonical ids")
    return out


def canonical(obj) -> str:
    return json.dumps(obj, ensure_ascii=False, sort_keys=True, separators=(",", ":"))


def shard_text(shard: str, profiles: list[dict]) -> str:
    body = {"schemaVersion": 1, "shard": shard, "profiles": sorted(profiles, key=lambda p: p["geoEntityId"])}
    return json.dumps(body, ensure_ascii=False, sort_keys=True, indent=1) + "\n"


def bundle_version(classes: bytes, shards: list[tuple[str, bytes]]) -> str:
    digest = hashlib.sha256()
    for name, body in [(CLASSES, classes)] + [(f"{PROFILES}/{s}.json", b) for s, b in shards]:
        digest.update(name.encode() + b"\0" + body + b"\0")
    return digest.hexdigest()[:16]


def load(catalogue: Path, categories: set[str]):
    classes_bytes = (catalogue / CLASSES).read_bytes()
    parse_classes(classes_bytes.decode("utf-8"), categories)
    shards: dict[str, list[dict]] = {}
    for path in sorted((catalogue / PROFILES).glob("*.json")):
        if path.name == "index.json":
            continue
        if not re.fullmatch(r"[0-9a-f]\.json", path.name):
            raise ProfileError(f"unexpected shard file {path.name}")
        data = json.loads(path.read_text(encoding="utf-8"))
        if data.get("schemaVersion") != 1 or data.get("shard") != path.stem or not isinstance(data.get("profiles"), list):
            raise ProfileError(f"{path.name}: expected schemaVersion 1, shard {path.stem} and a profiles list")
        shards[path.stem] = data["profiles"]
    by_id: dict[str, dict] = {}
    errors: list[str] = []
    for shard, profiles in shards.items():
        for p in profiles:
            pid = p.get("geoEntityId", "?")
            if not str(pid).startswith(shard):
                errors.append(f"{pid}: belongs outside shard {shard}")
            if pid in by_id:
                errors.append(f"{pid}: duplicate profile")
            by_id[pid] = p
            errors += [f"{pid}: {e}" for e in profile_problems(p)]
    for pid, p in by_id.items():
        for other in p.get("compatibleWith", []):
            if pid not in by_id.get(other, {}).get("compatibleWith", []):
                errors.append(f"{pid}: compatibility with {other} must be declared on both profiles")
    if errors:
        raise ProfileError("\n".join(errors))
    return classes_bytes, shards, by_id


def build_index(classes_bytes: bytes, shards: dict[str, list[dict]], by_id: dict[str, dict]) -> tuple[dict, dict[str, str]]:
    texts = {s: shard_text(s, ps) for s, ps in sorted(shards.items()) if ps}
    index = {
        "schemaVersion": 1,
        "bundleVersion": bundle_version(classes_bytes, [(s, t.encode()) for s, t in texts.items()]),
        "shards": sorted(texts),
        "profiles": {
            pid: {"version": p["version"], "sha256": hashlib.sha256(canonical(p).encode()).hexdigest()}
            for pid, p in sorted(by_id.items())
        },
    }
    return index, texts


def guard_versions(previous: dict, index: dict) -> list[str]:
    errors = []
    for pid, entry in index["profiles"].items():
        old = previous.get("profiles", {}).get(pid)
        if old and old["sha256"] != entry["sha256"] and old["version"] >= entry["version"]:
            errors.append(f"{pid}: content changed; bump version above {old['version']}")
    return errors


def report_coverage(catalogue: Path, by_id: dict[str, dict], index: dict) -> str:
    """Print deterministic coverage counts and percentages against the committed catalogue."""
    import hashlib as _hl
    import uuid as _uuid

    def md5_uuid(seed: str) -> str:
        h = _hl.md5(seed.encode("utf-8")).hexdigest()
        return f"{h[0:8]}-{h[8:12]}-{h[12:16]}-{h[16:20]}-{h[20:32]}"

    def uuid3(seed: str) -> str:
        b = bytearray(_hl.md5(seed.encode("utf-8")).digest())
        b[6] = (b[6] & 0x0F) | 0x30
        b[8] = (b[8] & 0x3F) | 0x80
        return str(_uuid.UUID(bytes=bytes(b)))

    entities: dict[str, dict] = {}
    manifest = json.loads((catalogue / "sets/manifest.json").read_text(encoding="utf-8"))
    for s in manifest["sets"]:
        lines = [l for l in (catalogue / s["file"]).read_text(encoding="utf-8").splitlines() if l.strip()]
        for line in lines[1:]:
            cols = line.split("\t")
            slug, cat, countries = cols[0], cols[2], cols[3].split("|")
            eid = md5_uuid(f"TRIPVENTORY_SIGHT:{slug}")
            entry = entities.setdefault(eid, {"id": eid, "class": cat, "countries": countries, "sets": []})
            entry["sets"].append(s["code"])

    standalone = catalogue / "standalone-sights.tsv"
    if standalone.exists():
        lines = [l for l in standalone.read_text(encoding="utf-8").splitlines() if l.strip()]
        for line in lines[1:]:
            cols = line.split("\t")
            slug, cat, countries = cols[0], cols[2], cols[3].split("|")
            eid = md5_uuid(f"TRIPVENTORY_SIGHT:{slug}")
            entry = entities.setdefault(eid, {"id": eid, "class": cat, "countries": countries, "sets": []})
            entry["sets"].append("STANDALONE")

    curated_refs: set[str] = set()
    curated_map = catalogue / "sets/unesco-curated-map.tsv"
    if curated_map.exists():
        for line in curated_map.read_text(encoding="utf-8").splitlines():
            if not line.strip() or line.startswith("#") or line.startswith("slug\t"):
                continue
            curated_refs.add(line.split("\t")[1].strip())

    unesco_kinds: dict[str, str] = {}
    kinds_path = catalogue / "sets/unesco-kinds.tsv"
    if kinds_path.exists():
        for line in kinds_path.read_text(encoding="utf-8").splitlines():
            if not line.strip() or line.startswith("#") or line.startswith("unesco_ref\t"):
                continue
            cols = line.split("\t")
            unesco_kinds[cols[0].strip()] = f"UNESCO_{cols[1].strip()}"

    unesco_path = catalogue / "sets/unesco-sites.tsv"
    if unesco_path.exists():
        for line in unesco_path.read_text(encoding="utf-8").splitlines():
            if not line.strip() or line.startswith("#") or line.startswith("unesco_ref\t"):
                continue
            cols = line.split("\t")
            ref = cols[0].strip()
            if ref in curated_refs:
                continue
            countries = [c for c in cols[4].split("|") if c]
            eid = uuid3(f"UNESCO_WHC:SITE:{ref}")
            entities.setdefault(eid, {"id": eid, "class": unesco_kinds.get(ref, "UNESCO_CULTURAL"), "countries": countries, "sets": ["UNESCO"]})

    total = len(entities)
    mode_counts = {"AUTO": 0, "SUGGEST": 0, "OFF": 0, "MISSING": 0}
    by_class: dict[str, dict[str, int]] = {}
    by_set: dict[str, dict[str, int]] = {}
    by_country: dict[str, dict[str, int]] = {}
    exclusions: dict[str, int] = {}

    for eid, meta in entities.items():
        prof = by_id.get(eid)
        m = prof["mode"] if prof else "MISSING"
        mode_counts[m] += 1
        cls = by_class.setdefault(meta["class"], {"AUTO": 0, "SUGGEST": 0, "OFF": 0, "MISSING": 0})
        cls[m] += 1
        for st in meta["sets"]:
            sc = by_set.setdefault(st, {"AUTO": 0, "SUGGEST": 0, "OFF": 0, "MISSING": 0})
            sc[m] += 1
        for cc in meta["countries"]:
            cn = by_country.setdefault(cc, {"AUTO": 0, "SUGGEST": 0, "OFF": 0, "MISSING": 0})
            cn[m] += 1
        if prof is None:
            exclusions["no_reviewed_profile"] = exclusions.get("no_reviewed_profile", 0) + 1
        elif m == "OFF":
            r = prof.get("offReason") or "unspecified_off"
            exclusions[f"off:{r}"] = exclusions.get(f"off:{r}", 0) + 1

    covered = mode_counts["AUTO"] + mode_counts["SUGGEST"] + mode_counts["OFF"]
    def pct(n: int, d: int) -> str:
        return f"{(100.0 * n / d):.1f}%" if d else "n/a"

    lines = [
        f"GPS visit profile coverage report (bundle {index['bundleVersion']})",
        f"Denominator (eligible active catalogue places): {total}",
        f"Covered: {covered}/{total} ({pct(covered, total)}) | AUTO={mode_counts['AUTO']} ({pct(mode_counts['AUTO'], total)}) | SUGGEST={mode_counts['SUGGEST']} ({pct(mode_counts['SUGGEST'], total)}) | OFF={mode_counts['OFF']} ({pct(mode_counts['OFF'], total)}) | MISSING={mode_counts['MISSING']} ({pct(mode_counts['MISSING'], total)})",
        f"Countries represented: {len(by_country)}",
        "",
        "By set:",
    ]
    for st in sorted(by_set):
        c = by_set[st]
        d = sum(c.values())
        lines.append(f"  {st}: total={d} AUTO={c['AUTO']} SUGGEST={c['SUGGEST']} OFF={c['OFF']} MISSING={c['MISSING']}")
    lines.append("")
    lines.append("By class:")
    for cls in sorted(by_class):
        c = by_class[cls]
        d = sum(c.values())
        lines.append(f"  {cls}: total={d} AUTO={c['AUTO']} SUGGEST={c['SUGGEST']} OFF={c['OFF']} MISSING={c['MISSING']}")
    if exclusions:
        lines.append("")
        lines.append("Exclusions / gaps:")
        for reason, cnt in sorted(exclusions.items()):
            lines.append(f"  {reason}: {cnt}")
    return "\n".join(lines)


def run(catalogue: Path, write: bool, categories: set[str], report: bool = False) -> int:
    classes_bytes, shards, by_id = load(catalogue, categories)
    index, texts = build_index(classes_bytes, shards, by_id)
    index_path = catalogue / PROFILES / "index.json"
    previous = json.loads(index_path.read_text(encoding="utf-8")) if index_path.exists() else {}
    errors = guard_versions(previous, index)
    if errors:
        raise ProfileError("\n".join(errors))
    index_text = json.dumps(index, sort_keys=True, indent=1) + "\n"
    if write:
        for shard, text in texts.items():
            (catalogue / PROFILES / f"{shard}.json").write_text(text, encoding="utf-8")
        for stale in set(shards) - set(texts):
            (catalogue / PROFILES / f"{stale}.json").unlink()
        index_path.write_text(index_text, encoding="utf-8")
        return 0
    stale = [s for s, t in texts.items() if (catalogue / PROFILES / f"{s}.json").read_text(encoding="utf-8") != t]
    stale += [s for s in shards if s not in texts]
    if stale or not index_path.exists() or index_path.read_text(encoding="utf-8") != index_text:
        print(f"{PROFILES} is not normalised/indexed ({sorted(stale) or 'index'}): run {Path(__file__).name} --write", file=sys.stderr)
        return 1
    if report:
        print(report_coverage(catalogue, by_id, index))
        return 0
    modes = {}
    for p in by_id.values():
        modes[p["mode"]] = modes.get(p["mode"], 0) + 1
    print(f"gps visit profiles OK: version {index['bundleVersion']}, {len(by_id)} profiles {dict(sorted(modes.items()))}")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--check", action="store_true")
    mode.add_argument("--write", action="store_true")
    mode.add_argument("--report", action="store_true")
    parser.add_argument("--catalogue", type=Path, default=CATALOGUE)
    args = parser.parse_args(argv)
    try:
        return run(args.catalogue, args.write, category_codes(), report=args.report)
    except (ProfileError, json.JSONDecodeError) as error:
        print(f"gps visit profiles invalid:\n{error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
