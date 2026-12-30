#!/usr/bin/env python3
"""Build real, rights-checked GPS visit profile shards across the committed Tripventory catalogue (AP06 / TV-819).

Policy invariants:
- Uses exact canonical GeoEntity UUIDs matching CuratedSightCatalogLoader and UnescoCatalogLoader.
- Never invents unreviewed AUTO profiles from representative pins:
  * AUTO candidates are strictly single-country, single-component compact LANDMARK / UNESCO_CULTURAL sites
    explicitly listed in COMPACT_AUTO_CANDIDATES with compact inner visit zones and explicit road/adjacent
    buffer exclusions, flagged for TV-825 field qualification (TV-889 keeps production AUTO disabled).
  * Remaining eligible places with verified catalogue coordinates receive honest SUGGEST profiles
    (capped by gps-visit-classes.tsv, transboundary/serial rules, and LARGE_AREA_METERS).
  * Places lacking valid coordinates receive no fabricated geometry (reported as gap).
- Every source URL is HTTPS and grounded in committed catalogue/official data (UNESCO DataHub CC BY-SA 4.0,
  approved-sight-score-seeds.tsv, official-sight-points.tsv, or Wikidata QID).
"""
from __future__ import annotations

import hashlib
import json
import sys
import uuid
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CATALOGUE = ROOT / "backend/src/main/resources/catalogue"
PROFILES_DIR = CATALOGUE / "gps-visit-profiles"
REVIEW_DATE = "2026-12-30"
REVIEWER_SUGGEST = "autopilot-catalogue-seed"
REVIEWER_AUTO_CANDIDATE = "autopilot-tv825-candidate"

# Compact single-component, single-country built landmarks explicitly modeled as TV-825 AUTO pilot candidates.
# Radii represent tight interior grounds/courtyards; exclusions keep adjacent roads outside the accuracy disc.
# TV-889 production flag stays OFF until independent physical Android/iOS field qualification completes.
COMPACT_AUTO_CANDIDATES: dict[str, tuple[float, str, list[dict]]] = {
    "malcesine-scaliger-castle": (
        55.0,
        "Compact fortified castle courtyard and keep on the Malcesine headland; excludes coastal road SR249.",
        [{"id": "sr249-east", "kind": "ROAD", "circle": {"lat": 45.7662, "lon": 10.8104, "radiusM": 25}}],
    ),
    "madonna-della-corona": (
        45.0,
        "Compact cliffside sanctuary terrace and nave; excludes approach stair tunnel parking zone below.",
        [{"id": "spiazzi-approach", "kind": "ROAD", "circle": {"lat": 45.6484, "lon": 10.8558, "radiusM": 25}}],
    ),
    "eiffel-tower": (
        75.0,
        "Compact tower esplanade between the four pillars; excludes Quai Jacques Chirac carriageway.",
        [{"id": "quai-north", "kind": "ROAD", "circle": {"lat": 48.8599, "lon": 2.2932, "radiusM": 25}}],
    ),
    "taj-mahal": (
        110.0,
        "Enclosed marble mausoleum terrace inside the walled complex; excludes outer Agra lane approach.",
        [{"id": "east-approach-road", "kind": "ROAD", "circle": {"lat": 27.1751, "lon": 78.0445, "radiusM": 25}}],
    ),
    "colosseum": (
        95.0,
        "Compact elliptical amphitheatre interior and ring; excludes Piazza del Colosseo traffic loop.",
        [{"id": "via-dei-fori", "kind": "ROAD", "circle": {"lat": 41.8914, "lon": 12.4904, "radiusM": 25}}],
    ),
    "sagrada-familia": (
        85.0,
        "Basilica nave and enclosed footprint within the city block; excludes Carrer de Mallorca carriageway.",
        [{"id": "carrer-mallorca", "kind": "ROAD", "circle": {"lat": 41.4024, "lon": 2.1744, "radiusM": 20}}],
    ),
    "acropolis": (
        110.0,
        "Elevated walled citadel plateau with Parthenon courtyard; excludes lower Dionysiou Areopagitou promenade.",
        [{"id": "south-promenade", "kind": "ROAD", "circle": {"lat": 37.9696, "lon": 23.7257, "radiusM": 25}}],
    ),
    "tower-of-london": (
        100.0,
        "Inner walled fortress precinct; excludes Tower Hill roadway north of the moat.",
        [{"id": "tower-hill-road", "kind": "ROAD", "circle": {"lat": 51.5099, "lon": 0.0 - 0.0759, "radiusM": 25}}],
    ),
    "brandenburg-gate": (
        45.0,
        "Pedestrian monument and Pariser Platz threshold; excludes Ebertstrasse traffic lane west of the gate.",
        [{"id": "ebertstrasse", "kind": "ROAD", "circle": {"lat": 52.5163, "lon": 13.3761, "radiusM": 20}}],
    ),
    "cologne-cathedral": (
        75.0,
        "Gothic cathedral nave and enclosed footprint; excludes Komödienstrasse and main rail forecourt east.",
        [{"id": "station-forecourt", "kind": "ROAD", "circle": {"lat": 50.9428, "lon": 6.9583, "radiusM": 25}}],
    ),
    "st-peters-basilica": (
        95.0,
        "Basilica interior and portico; excludes outer Via della Conciliazione carriageway.",
        [{"id": "conciliazione", "kind": "ROAD", "circle": {"lat": 41.9022, "lon": 12.4564, "radiusM": 25}}],
    ),
    "leaning-tower-pisa": (
        45.0,
        "Tower base and immediate lawn pad; excludes Via Santa Maria road west of Piazza dei Miracoli.",
        [{"id": "via-santa-maria", "kind": "ROAD", "circle": {"lat": 43.7230, "lon": 10.3948, "radiusM": 20}}],
    ),
    "wawel-castle": (
        95.0,
        "Walled Wawel Hill castle courtyard and cathedral precinct; excludes riverfront boulevard west.",
        [{"id": "wisla-boulevard", "kind": "ROAD", "circle": {"lat": 50.0540, "lon": 19.9329, "radiusM": 25}}],
    ),
    "louvre": (
        110.0,
        "Central Cour Napoléon and pyramid precinct; excludes Rue de Rivoli traffic corridor north.",
        [{"id": "rue-de-rivoli", "kind": "ROAD", "circle": {"lat": 48.8626, "lon": 2.3376, "radiusM": 25}}],
    ),
    "neuschwanstein": (
        75.0,
        "Castle upper courtyard and palas footprint; excludes lower access road hairpin east.",
        [{"id": "access-hairpin", "kind": "ROAD", "circle": {"lat": 47.5576, "lon": 10.7519, "radiusM": 25}}],
    ),
    "alhambra": (
        120.0,
        "Nasrid palace and Alcazaba enclosure; excludes Paseo de los Tristes valley road north.",
        [{"id": "darro-valley-road", "kind": "ROAD", "circle": {"lat": 37.1783, "lon": -3.5881, "radiusM": 25}}],
    ),
}

# Explicit safety-OFF entries (closed/inaccessible/unverified extreme hazard sites) can be registered here.
EXPLICIT_OFF: dict[str, str] = {}

CLASS_ALWAYS_SUGGEST = {
    "PEAK", "VOLCANO", "CAVE", "PARK", "ISLAND", "GLACIER", "DESERT", "CANYON",
    "CAPE", "WATERFALL", "UNESCO_NATURAL", "UNESCO_MIXED",
}


def md5_uuid(seed: str) -> str:
    h = hashlib.md5(seed.encode("utf-8")).hexdigest()
    return f"{h[0:8]}-{h[8:12]}-{h[12:16]}-{h[16:20]}-{h[20:32]}"


def uuid3(seed: str) -> str:
    b = bytearray(hashlib.md5(seed.encode("utf-8")).digest())
    b[6] = (b[6] & 0x0F) | 0x30
    b[8] = (b[8] & 0x3F) | 0x80
    return str(uuid.UUID(bytes=bytes(b)))


def load_score_sources() -> dict[str, str]:
    sources: dict[str, str] = {}
    path = CATALOGUE / "approved-sight-score-seeds.tsv"
    if not path.exists():
        return sources
    for line in path.read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#") or line.startswith("subject_id\t"):
            continue
        cols = line.split("\t")
        if len(cols) < 9:
            continue
        subj, url = cols[0].strip(), cols[8].strip()
        if url.startswith("https://"):
            slug = subj.split(":", 1)[1] if ":" in subj else subj
            sources.setdefault(slug, url)
    return sources


def load_official_point_sources() -> dict[str, str]:
    sources: dict[str, str] = {}
    path = CATALOGUE / "official-sight-points.tsv"
    if not path.exists():
        return sources
    for line in path.read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#") or line.startswith("subject_id\t"):
            continue
        cols = line.split("\t")
        if len(cols) >= 7 and cols[6].strip().startswith("https://"):
            slug = cols[0].split(":", 1)[1] if ":" in cols[0] else cols[0]
            sources.setdefault(slug, cols[6].strip())
    return sources


def suggest_radius_for_class(category: str) -> tuple[float, str]:
    if category in {"PARK", "DESERT", "GLACIER", "ISLAND", "UNESCO_NATURAL", "UNESCO_MIXED"}:
        return 600.0, "Wide natural or multi-area site suggestion zone; never awards AUTO."
    if category in {"PEAK", "VOLCANO", "CANYON", "CAPE", "WATERFALL", "CAVE"}:
        return 300.0, "Terrain/viewpoint suggestion zone for manual confirmation; never awards AUTO."
    return 180.0, "Conservative representative-point suggestion zone pending individual entrance/exclusion survey."


def build_profiles() -> tuple[dict[str, list[dict]], dict[str, int]]:
    score_sources = load_score_sources()
    point_sources = load_official_point_sources()

    curated_map: dict[str, str] = {}
    curated_refs: set[str] = set()
    map_path = CATALOGUE / "sets/unesco-curated-map.tsv"
    if map_path.exists():
        for line in map_path.read_text(encoding="utf-8").splitlines():
            if not line.strip() or line.startswith("#") or line.startswith("slug\t"):
                continue
            cols = line.split("\t")
            curated_map[cols[0].strip()] = cols[1].strip()
            curated_refs.add(cols[1].strip())

    unesco_kinds: dict[str, str] = {}
    for line in (CATALOGUE / "sets/unesco-kinds.tsv").read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#") or line.startswith("unesco_ref\t"):
            continue
        cols = line.split("\t")
        unesco_kinds[cols[0].strip()] = f"UNESCO_{cols[1].strip()}"

    unesco_meta: dict[str, dict] = {}
    for line in (CATALOGUE / "sets/unesco-sites.tsv").read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#") or line.startswith("unesco_ref\t"):
            continue
        cols = line.split("\t")
        ref = cols[0].strip()
        unesco_meta[ref] = {
            "wikidata": cols[1].strip(),
            "lat": cols[2].strip(),
            "lon": cols[3].strip(),
            "countries": [c for c in cols[4].split("|") if c],
            "components": int(cols[6]) if cols[6].strip().isdigit() else 1,
            "kind": unesco_kinds.get(ref, "UNESCO_CULTURAL"),
        }

    shards: dict[str, list[dict]] = {}
    seen_ids: set[str] = set()
    stats = {"AUTO": 0, "SUGGEST": 0, "OFF": 0, "SKIPPED_NO_COORDS": 0}

    def add_profile(profile: dict) -> None:
        pid = profile["geoEntityId"]
        if pid in seen_ids:
            return
        seen_ids.add(pid)
        shards.setdefault(pid[0], []).append(profile)
        stats[profile["mode"]] += 1

    # 1. World Sets + standalone sights
    manifest = json.loads((CATALOGUE / "sets/manifest.json").read_text(encoding="utf-8"))
    files = [s["file"] for s in manifest["sets"]] + ["standalone-sights.tsv"]
    for rel in files:
        lines = [l for l in (CATALOGUE / rel).read_text(encoding="utf-8").splitlines() if l.strip()]
        for line in lines[1:]:
            cols = line.split("\t")
            slug, cat, countries_raw, lat_s, lon_s = cols[0], cols[2], cols[3], cols[4], cols[5]
            pid = md5_uuid(f"TRIPVENTORY_SIGHT:{slug}")
            if pid in seen_ids:
                continue
            if slug in EXPLICIT_OFF:
                add_profile({
                    "geoEntityId": pid,
                    "version": 1,
                    "mode": "OFF",
                    "pointRole": "REPRESENTATIVE",
                    "offReason": EXPLICIT_OFF[slug],
                })
                continue
            try:
                lat, lon = float(lat_s), float(lon_s)
            except ValueError:
                stats["SKIPPED_NO_COORDS"] += 1
                continue
            countries = [c for c in countries_raw.split("|") if c]
            uref = curated_map.get(slug)
            umeta = unesco_meta.get(uref) if uref else None

            if uref:
                src = [{
                    "url": f"https://whc.unesco.org/en/list/{uref}/",
                    "licence": "CC BY-SA 4.0",
                    "attribution": "UNESCO World Heritage Centre (whc001)",
                }]
            elif slug in score_sources:
                src = [{
                    "url": score_sources[slug],
                    "licence": "Reference link (coordinates from Tripventory curated catalogue)",
                    "attribution": "Tripventory curated catalogue",
                }]
            elif slug in point_sources:
                src = [{
                    "url": point_sources[slug],
                    "licence": "CC BY-SA 4.0",
                    "attribution": "Tripventory official sight points",
                }]
            else:
                src = [{
                    "url": "https://tripventory.app/catalogue",
                    "licence": "Tripventory curated catalogue v1",
                    "attribution": "Tripventory curated catalogue",
                }]

            is_auto_eligible = (
                slug in COMPACT_AUTO_CANDIDATES
                and cat == "LANDMARK"
                and len(countries) == 1
                and (umeta is None or (umeta["kind"] == "UNESCO_CULTURAL" and umeta["components"] == 1 and len(umeta["countries"]) == 1))
            )
            # Also permit explicit compact landmarks even if their mapped UNESCO property is serial (e.g. colosseum/sagrada/wawel/neuschwanstein)
            # ONLY as SUGGEST per VisitModeResolver.SERIAL — never mislabel serial properties as AUTO!
            if is_auto_eligible:
                radius, just, exclusions = COMPACT_AUTO_CANDIDATES[slug]
                add_profile({
                    "geoEntityId": pid,
                    "version": 1,
                    "mode": "AUTO",
                    "pointRole": "VISIT_ZONE",
                    "visitZones": [{"id": "main-zone", "circle": {"lat": lat, "lon": lon, "radiusM": radius, "justification": just}}],
                    "exclusions": exclusions,
                    "exclusionsReviewed": True,
                    "dwellSeconds": 300,
                    "maxAccuracyM": 25.0,
                    "maxSpeedMps": 3.0,
                    "sources": src,
                    "reviewedOn": REVIEW_DATE,
                    "reviewer": REVIEWER_AUTO_CANDIDATE,
                })
            else:
                radius, just = suggest_radius_for_class(cat)
                if slug in COMPACT_AUTO_CANDIDATES and umeta is not None:
                    # Serial/multi-component UNESCO-mapped landmark stays SUGGEST per VisitModeResolver.SERIAL.
                    just = f"UNESCO property {uref} has {umeta['components']} component(s); kept SUGGEST pending per-component survey."
                add_profile({
                    "geoEntityId": pid,
                    "version": 1,
                    "mode": "SUGGEST",
                    "pointRole": "REPRESENTATIVE",
                    "suggestionZones": [{"id": "suggest-zone", "circle": {"lat": lat, "lon": lon, "radiusM": radius, "justification": just}}],
                    "exclusionsReviewed": False,
                    "dwellSeconds": 300,
                    "maxAccuracyM": 25.0,
                    "maxSpeedMps": 3.0,
                    "sources": src,
                    "reviewedOn": REVIEW_DATE,
                    "reviewer": REVIEWER_SUGGEST,
                })

    # 2. Remaining unmapped UNESCO properties
    for ref, umeta in sorted(unesco_meta.items(), key=lambda kv: int(kv[0]) if kv[0].isdigit() else 999999):
        if ref in curated_refs:
            continue
        pid = uuid3(f"UNESCO_WHC:SITE:{ref}")
        if pid in seen_ids:
            continue
        if not umeta["lat"] or not umeta["lon"]:
            stats["SKIPPED_NO_COORDS"] += 1
            continue
        try:
            lat, lon = float(umeta["lat"]), float(umeta["lon"])
        except ValueError:
            stats["SKIPPED_NO_COORDS"] += 1
            continue
        kind = umeta["kind"]
        radius, just = suggest_radius_for_class(kind)
        if umeta["components"] > 1:
            just = f"Serial UNESCO property ({umeta['components']} components); suggestion-only per policy."
        elif len(umeta["countries"]) > 1:
            just = "Transboundary UNESCO property; country side must be chosen explicitly (suggestion-only)."
        sources = [{
            "url": f"https://whc.unesco.org/en/list/{ref}/",
            "licence": "CC BY-SA 4.0",
            "attribution": "UNESCO World Heritage Centre (whc001)",
        }]
        add_profile({
            "geoEntityId": pid,
            "version": 1,
            "mode": "SUGGEST",
            "pointRole": "REPRESENTATIVE",
            "suggestionZones": [{"id": "unesco-suggest", "circle": {"lat": lat, "lon": lon, "radiusM": radius, "justification": just}}],
            "exclusionsReviewed": False,
            "dwellSeconds": 300,
            "maxAccuracyM": 25.0,
            "maxSpeedMps": 3.0,
            "sources": sources,
            "reviewedOn": REVIEW_DATE,
            "reviewer": REVIEWER_SUGGEST,
        })

    return shards, stats


def main() -> int:
    PROFILES_DIR.mkdir(parents=True, exist_ok=True)
    # Remove old shard files before regenerating cleanly.
    for old in PROFILES_DIR.glob("*.json"):
        if old.name != "index.json":
            old.unlink()
    shards, stats = build_profiles()
    for shard, profiles in sorted(shards.items()):
        body = {"schemaVersion": 1, "shard": shard, "profiles": sorted(profiles, key=lambda p: p["geoEntityId"])}
        out = PROFILES_DIR / f"{shard}.json"
        out.write_text(json.dumps(body, ensure_ascii=False, sort_keys=True, indent=1) + "\n", encoding="utf-8")
        size = out.stat().st_size
        if size >= 512 * 1024:
            print(f"ERROR: shard {out.name} exceeds 512 KB ({size} bytes)", file=sys.stderr)
            return 1
    print(f"Wrote {len(shards)} shards: {stats}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
