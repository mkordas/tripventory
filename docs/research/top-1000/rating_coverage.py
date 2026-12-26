"""Offline diagnostic projections of the v0.4 validator. Never authorizes publication."""
import json
from collections import Counter, defaultdict

import audit_coordinates as coordinates
import validate_ratings as ratings
from validate import FIELDS


def collisions(groups):
    return {key: sorted(items) for key, items in groups.items() if len(items) > 1}


def diagnostics(root):
    """Preserve actionable keys even when strict validation rejects the input."""
    folder = root / "ratings"
    owners, locations = defaultdict(list), defaultdict(list)
    for row in ratings.read_tsv(folder / "manifest.tsv", ratings.MANIFEST_HEADER):
        owners[row["place_key"]].append(row["batch"])
    invalid = []
    for path in ratings.batch_files(folder):
        for row in ratings.read_tsv(path, ratings.HEADER):
            key = row["place_key"]
            locations[key].append(path.stem)
            if row["status"] == "SEEDED":
                targets = ratings.SEED_KEY.findall(row["note"])
                if len(targets) != 1 or not any(b.startswith("reseed-") for b in owners.get(targets[0], ())):
                    invalid.append(key)
    return dict(duplicate_manifest=collisions(owners), duplicate_rows=collisions(locations),
                invalid_targets=sorted(invalid))


def summarize(records):
    counts = Counter(item["decision"] for item in records)
    return dict(population=len(records), decisions=dict(counts),
                assigned=sum(bool(item["batch"]) for item in records),
                rows=len(records) - counts["MISSING"],
                settled=counts["RATED"] + counts["UNKNOWN"] + counts["SEEDED_RATED"] + counts["SEEDED_UNKNOWN"],
                numeric=counts["RATED"] + counts["SEEDED_RATED"],
                canonical=sum(bool(item["canonical"]) for item in records),
                publication=dict(Counter(item["publication"] for item in records)))


def score(row):
    return tuple(int(row[d]) for d in ratings.DIMENSIONS)


def project(owner, rows, shortlist, preview, points, identities, published, retired, gates, standalone=(), holds=()):
    by_key = {row["place_key"]: row for row in rows}
    keys = set(owner)
    selected = {}
    for slug in shortlist:
        candidate = "candidate:" + slug
        key = "seed:" + candidate if "seed:" + candidate in owner else candidate
        selected[slug] = key
        keys.add(key)

    def subject(key):
        raw = key.removeprefix("seed:")
        namespace, slug = raw.split(":", 1)
        if namespace in ("candidate", "sight"):
            if slug in standalone:
                return identities["curated:" + slug]
            if namespace == "candidate" and not key.startswith("seed:"):
                exact = preview.get(slug, {}).get("canonical_identity")
                if exact:
                    return identities.get(exact, exact)
            return "sight:" + slug
        return identities.get(raw, raw)

    targets = defaultdict(list)
    for key, row in by_key.items():
        if row["status"] == "RATED":
            targets[subject(key)].append(key)
    duplicates = collisions(targets)
    records = {}
    for key in sorted(keys):
        row = by_key.get(key, {})
        decision = row.get("status", "MISSING")
        target = key
        if decision == "SEEDED":
            target = ratings.SEED_KEY.search(row["note"]).group()
            decision = "SEEDED_" + by_key.get(target, {}).get("status", "MISSING")
        raw = target.removeprefix("seed:")
        binding = subject(target)
        candidate = key.removeprefix("seed:").startswith("candidate:")
        slug = key.split(":")[-1]
        canonical = binding if binding.startswith(("curated:", "unesco:")) else ""
        issues = []
        if candidate:
            if slug not in preview:
                issues.append("missing_preview")
            else:
                canonical = canonical or preview[slug]["canonical_identity"]
            if slug not in points:
                issues.append("missing_coordinates")
            if not canonical:
                issues.append("awaiting_identity")
        if candidate and slug in holds:
            issues.append("territory_hold")
        if key in retired:
            issues.append("retired_scope")
        if binding in duplicates:
            issues.append("duplicate_target")
        numeric = decision in ("RATED", "SEEDED_RATED")
        if raw in published:
            if numeric and score(published[raw]) == score(by_key[target]):
                publication = "published"
            else:
                publication = "mismatch"
        elif not numeric:
            publication = "no_score"
        elif any(issue != "awaiting_identity" for issue in issues):
            publication = "blocked"
        elif ratings.subject_of(target) in gates:
            publication = "waiting_for_subject"
        else:
            publication = "ready_for_review"
        records[key] = dict(batch=owner.get(key), decision=decision, target=target,
                            canonical=canonical, issues=issues, publication=publication)
    groups = {"shortlist": list(selected.values()), "manifest": list(owner)}
    for label, prefix in (("seeds", "seed:"), ("airports", "airport:"), ("attractions", "candidate:")):
        groups[label] = [key for key in owner if key.startswith(prefix)]
    groups["delta"] = [key for key, batch in owner.items() if batch.startswith("delta-")]
    return dict(unique_score_targets_by_namespace=dict(Counter(k.split(":")[0] for k in targets)),
                summary={name: summarize([records[k] for k in group]) for name, group in groups.items()},
                shortlist=selected, records=records, retired=retired, duplicate_targets=duplicates,
                missing_batches=sorted(set(owner.values()) - {owner[k] for k in by_key}),
                outside_shortlist=sorted(set(groups["attractions"]) - set(selected.values())),
                subject_gates=gates)


def report(root, owner, rows):
    cat = root.parents[2] / "backend/src/main/resources/catalogue"
    seeds = cat / "approved-sight-score-seeds.tsv"
    files = [seeds, cat / "standalone-score-anchors.tsv", cat / "approved-airport-score-seeds.tsv",
             *sorted((cat / "sight-score-seeds").glob("*.tsv"))]
    published = {}
    for path in files:
        for entry in coordinates.tsv(path):
            key = entry["place_key"]
            if key in published:
                raise ValueError(f"duplicate publication key {key}")
            published[key] = entry
    discovery, reserve, shortlist = (coordinates.unique_rows(root / (name + ".tsv"), "id", FIELDS)
                                     for name in ("candidates", "reserve", "shortlist"))
    catalogue = coordinates.load_catalogue(cat / "sets")
    identities = {k: p.identity for k, p in catalogue.items() if k.startswith(("curated:", "unesco:"))}
    mappings = coordinates.unique_rows(root / "coordinate-mappings.tsv", "id")
    pool = {k: tuple(row.values()) for k, row in (discovery | reserve).items()}
    points = coordinates.resolve(pool, catalogue, mappings,
                                 coordinates.unique_rows(root / "new-coordinates.tsv", "id"),
                                 coordinates.reviewed_identity_relations(root, mappings, catalogue))
    preview = coordinates.unique_rows(cat / "candidate-preview.tsv", "id")
    retired = dict(ratings.rated_retired_scopes(rows, cat / "official-sight-scope-audit.tsv"))
    gates = {}
    for subject in ratings.KEY_PATTERNS:
        try:
            ratings.ranking(rows, owner, subject)
        except ratings.RatingError as error:
            gates[subject] = str(error)
    standalone = coordinates.unique_rows(cat / "standalone-sights.tsv", "slug")
    territory = json.loads((root / "territory-review.json").read_text(encoding="utf-8"))
    holds = {key for key, review in territory.items() if review["status"] == "PENDING"}
    result = project(owner, rows, shortlist, preview, points, identities, published, retired, gates,
                     standalone, holds)
    result["preview_identities"] = sum(bool(preview[k]["canonical_identity"]) for k in shortlist if k in preview)
    result["pools"] = {name: dict(population=len(pool), selected=len(pool.keys() & shortlist.keys()))
                       for name, pool in (("discovery", discovery), ("reserve", reserve))}
    result["published_keys"] = sorted(published)
    result["publication_without_manifest"] = sorted(k for k in published if k not in owner and "seed:" + k not in owner)
    active = set(identities.values())
    bound = {identities.get(key, key) for key in published} & active
    bound.update(identities["curated:" + key.split(":")[1]] for key in published
                 if key.startswith(("candidate:", "sight:")) and key.split(":")[1] in standalone)
    result["active_catalogue"] = dict(population=len(active), published=len(bound),
                                      without_bound_score=sorted(active - bound))
    return result
