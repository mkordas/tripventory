#!/usr/bin/env python3
"""Validate the approved attraction-achievement catalogue (TSV + seven locale property files)."""
import csv
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CATALOGUE = ROOT / "backend/src/main/resources/catalogue"
SLUG = re.compile(r"[a-z0-9]+(?:-[a-z0-9]+)*")
LOCALES = ("en", "pl", "de", "es", "fr", "it", "pt")
TIERS = ("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC")


def parse_properties(text):
    result = {}
    for line in text.splitlines():
        if not line.strip() or line.lstrip()[0] in "#!":
            continue
        key, sep, value = line.partition("=")
        if not sep or not key.strip():
            raise ValueError(f"Invalid properties line: {line!r}")
        if key.strip() in result:
            raise ValueError(f"Duplicate properties key: {key.strip()}")
        result[key.strip()] = value.strip()
    return result


def validate_point(parent, slug, point):
    """Exact map point: both latitude and longitude, or neither (a route, wildlife or the sky has no single point)."""
    if not point or all(not v.strip() for v in point):
        return
    if len(point) != 2 or any(not v.strip() for v in point):
        raise ValueError(f"Latitude and longitude must both be set: {(parent, slug)}")
    try:
        latitude, longitude = float(point[0]), float(point[1])
    except ValueError:
        raise ValueError(f"Non-numeric coordinates: {(parent, slug)}") from None
    if not (-90 <= latitude <= 90 and -180 <= longitude <= 180):
        raise ValueError(f"Coordinates out of range: {(parent, slug)}")


def validate_locales(expected, copy, context):
    problems = []
    for locale in LOCALES:
        pack = copy.get(locale, {})
        missing = {key for key in expected if not pack.get(key, "").strip()}
        extra = set(pack) - expected
        for label, keys in (("missing/blank", missing), ("unexpected", extra)):
            if not keys:
                continue
            shown = ", ".join(sorted(keys)[:8])
            remaining = f" (+{len(keys) - 8} more)" if len(keys) > 8 else ""
            problems.append(f"{locale} {label} ({len(keys)}): {shown}{remaining}")
    if problems:
        raise ValueError(f"{context} locale coverage:\n" + "\n".join(problems))


def validate(rows, parents, copy):
    """rows: [(parent, slug, tier[, latitude, longitude])], parents: known attraction slugs, copy: {locale: {key: text}}."""
    if not rows:
        raise ValueError("Expected a nonempty achievements list")
    seen = set()
    raw_keys = set()
    for parent, slug, tier, *point in rows:
        validate_point(parent, slug, point)
        if tier not in TIERS:
            raise ValueError(f"Invalid tier {tier!r} for {(parent, slug)}")
        if parent not in parents:
            raise ValueError(f"Unknown parent: {parent}")
        if not SLUG.fullmatch(slug):
            raise ValueError(f"Invalid achievement slug: {slug}")
        # Compare canonical keys; retain raw resource keys for translation validation.
        canonical = parents[parent] if isinstance(parents, dict) else parent
        if (canonical, slug) in seen:
            raise ValueError(f"Duplicate achievement for canonical parent: {(parent, slug)}")
        seen.add((canonical, slug))
        raw_keys.add((parent, slug))
    expected = {f"{p}.{s}.{f}" for p, s in raw_keys for f in ("title", "criterion")}
    validate_locales(expected, copy, "Achievement")
    return len(seen)


def validate_successors(rows, parents, achievements):
    published = {(parents[r[0]], r[1]) for r in achievements}
    edges, incoming = {}, set()
    for row in rows:
        if len(row) != 5 or any(not SLUG.fullmatch(v) for v in row[:4]) or row[4] not in {"PUBLISHED", "RETIRED"}:
            raise ValueError(f"Invalid achievement successor: {row}")
        old_parent, old_slug, new_parent, new_slug, state = row
        if old_parent not in parents or new_parent not in parents:
            raise ValueError(f"Unknown achievement successor parent: {row}")
        old, new = (parents[old_parent], old_slug), (parents[new_parent], new_slug)
        if (old == new or old in edges or new in incoming or old in published
                or (new in published) != (state == "PUBLISHED")):
            raise ValueError(f"Invalid achievement succession: {row}")
        edges[old] = new
        incoming.add(new)
    for old in edges:
        visited = set()
        while old in edges:
            if old in visited:
                raise ValueError("Cyclic historical achievement succession")
            visited.add(old)
            old = edges[old]
    return len(edges)


def access_evidence(catalogue):
    from datetime import date

    evidence = {}
    path = catalogue / "attraction-achievements-evidence/access.tsv"
    lines = path.read_text(encoding="utf-8").splitlines()
    if not lines or lines[0] != "parent_slug\tachievement_slug\tannual_visitors\tyear\tvisitors_source\tdisruption_reviewed\tdisruption_source":
        raise ValueError("Invalid access evidence header")
    for line in lines[1:]:
        parent, slug, count, year, source, reviewed, disruption = line.split("\t")
        key = parent, slug
        if key in evidence or not (count or disruption):
            raise ValueError(f"Duplicate or empty evidence for {key}")
        access = 0
        if count or year or source:
            if not (re.fullmatch(r"[1-9][0-9]*", count) and re.fullmatch(r"[12][0-9]{3}", year) and source.startswith("https://")):
                raise ValueError(f"Invalid annual visitor evidence for {key}")
            # Match PlaceRarity.citedBands. Do not extrapolate partial years or count a whole region.
            access = sum(int(count) < limit for limit in (5000, 25000, 100000, 500000, 2000000))
        if reviewed or disruption:
            date.fromisoformat(reviewed)
            if not disruption.startswith("https://"):
                raise ValueError(f"Missing disruption source for {key}")
        evidence[key] = (access, 2 if disruption else 0)
    return evidence


def published_rows(rows, successors, evidence=None):
    """Stable resource keys own copy and artwork. Published versions own confirmations."""
    remaining = dict(evidence or {})
    published = []
    edges = {tuple(edge) for edge in successors}
    for row in rows:
        if len(row) != 9 or any(value not in "012345" or len(value) != 1 for value in row[5:8]):
            raise ValueError(f"Expected nine fields and three ratings from 0 to 5: {row}")
        parent, slug, tier, lat, lon, access, effort, constraints, version = row
        reach, logistics = remaining.pop((parent, slug), (0, 0))
        score = 9 * max(int(access), reach) + 7 * int(effort) + 4 * max(int(constraints), logistics)
        expected = TIERS[sum(score >= threshold for threshold in (16, 32, 49, 68, 88))]
        if tier != expected:
            raise ValueError(f"{parent}/{slug}: {score} requires {expected}, found {tier}")
        if not re.fullmatch(r"[1-9][0-9]*", version) or int(version) > 2147483647:
            raise ValueError(f"Invalid publication version for {parent}/{slug}")
        key = slug
        if version != "1":
            key = f"{slug}-v{version}"
            previous = slug if version == "2" else f"{slug}-v{int(version) - 1}"
            if (parent, previous, parent, key, "PUBLISHED") not in edges:
                raise ValueError(f"Missing successor for {parent}/{key}")
        published.append((parent, key, tier, lat, lon))
    if remaining:
        raise ValueError(f"Orphan access evidence: {list(remaining)}")
    return published


def main():
    parents = {}
    manifest = json.loads((CATALOGUE / "sets/manifest.json").read_text(encoding="utf-8"))
    for entry in manifest["sets"]:
        path = CATALOGUE / entry["file"]
        lines = path.read_text(encoding="utf-8").splitlines()
        if not lines or lines[0].split("\t")[0] != "slug":
            raise ValueError(f"Invalid curated set: {path}")
        for line in lines[1:]:
            if line.strip():
                slug = line.split("\t")[0]
                parents[slug] = slug
    standalone = (CATALOGUE / "standalone-sights.tsv").read_text(encoding="utf-8").splitlines()
    standalone_rows = [line.split("\t") for line in standalone[1:] if line]
    if standalone[0] != "slug\trank\tcategory\tcountries\tlatitude\tlongitude\televation_m\tillustration_key":
        raise ValueError("Unexpected standalone-sights.tsv header")
    standalone_slugs = set()
    for rank, row in enumerate(standalone_rows, 1):
        if (len(row) != 8 or any(field != field.strip() for field in row)
                or not SLUG.fullmatch(row[0]) or row[0] in parents
                or row[0] in standalone_slugs or re.fullmatch(r"unesco-[0-9]+", row[0])
                or row[1] != str(rank) or not all(row[4:6])):
            raise ValueError(f"Invalid standalone sight: {row}")
        validate_point(row[0], row[0], row[4:6])
        standalone_slugs.add(row[0])
    expected = {f"{slug}.{field}" for slug in standalone_slugs for field in ("name", "description")}
    standalone_copy = {
        locale: parse_properties((CATALOGUE / "standalone-sights-i18n" / f"{locale}.properties").read_text(encoding="utf-8"))
        for locale in LOCALES
    }
    validate_locales(expected, standalone_copy, "Standalone sight")
    parents.update({slug: slug for slug in standalone_slugs})
    unesco = [line for line in (CATALOGUE / "sets/unesco-sites.tsv").read_text(encoding="utf-8").splitlines()
              if line.strip() and not line.startswith("#")]
    for line in unesco[1:]:
        key = "unesco-" + line.split("\t")[0]
        parents[key] = key
    with (CATALOGUE / "sets/unesco-curated-map.tsv").open(encoding="utf-8", newline="") as stream:
        links = csv.DictReader((line for line in stream if not line.startswith("#")), delimiter="\t")
        for link in links:
            key, slug = "unesco-" + link["unesco_ref"], link["slug"]
            if key not in parents or slug not in parents or slug in standalone_slugs or parents[key] != key:
                raise ValueError(f"Invalid canonical UNESCO parent link: {link}")
            parents[key] = parents[slug]
    lines = (CATALOGUE / "attraction-achievements.tsv").read_text(encoding="utf-8").splitlines()
    if lines[0] != "parent_slug\tachievement_slug\ttier\tlatitude\tlongitude\taccess\teffort\tconstraints\tversion":
        raise ValueError("Unexpected achievements.tsv header")
    rows = [tuple(line.split("\t")) for line in lines[1:] if line.strip()]
    if any(len(r) != 9 for r in rows):
        raise ValueError("Every achievements.tsv row needs 9 tab-separated columns")
    copy = {lang: parse_properties((CATALOGUE / "attraction-achievements-i18n" / f"{lang}.properties").read_text(encoding="utf-8"))
            for lang in LOCALES}
    count = validate([row[:5] for row in rows], parents, copy)
    successors = (CATALOGUE / "attraction-achievement-successors.tsv").read_text(encoding="utf-8").splitlines()
    if successors[0] != "previous_parent_slug\tprevious_slug\tsuccessor_parent_slug\tsuccessor_slug\tsuccessor_state":
        raise ValueError("Unexpected achievement successors header")
    edges = [line.split("\t") for line in successors[1:] if line.strip()]
    replacement_count = validate_successors(edges, parents, published_rows(rows, edges, access_evidence(CATALOGUE)))
    print(f"Validated {count} approved achievements in {len(LOCALES)} locales; {replacement_count} reviewed successors")


if __name__ == "__main__":
    main()
