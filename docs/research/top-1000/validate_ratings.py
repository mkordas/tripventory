#!/usr/bin/env python3
"""Validate rating batch files (rating guide v0.4 worldwide roadmap) and rank only complete coverage.

Read-only: it never edits ratings, seeds, rarity or published rankings.
"""
import argparse
import csv
import json
import re
import sys
from pathlib import Path
from urllib.parse import urlsplit

ROOT = Path(__file__).parent
CURRENT_RUBRIC = "v0.4"
DIMENSIONS = ("wow", "uniqueness", "significance", "atmosphere", "experience")
WEIGHTS = (30, 25, 20, 15, 10)
HEADER = ["place_key", "subject", "rubric", "status", *DIMENSIONS, "total", "compared_with", "source", "note"]
MANIFEST_HEADER = ["batch", "place_key"]
STATUSES = {"RATED", "SEEDED", "UNKNOWN"}
BATCH_PATTERN = re.compile(r"^(attractions|airports|reseed|delta)-\d{2}$")
BATCH_LIMIT = 120
KEY_PATTERNS = {
    # `seed:<seed key>` rows re-score a TV-902 seed (TV-1030-TV-1032); shortlist places use `candidate:<id>`.
    "attraction": re.compile(r"^(?:seed:(?:candidate|sight|unesco|curated)|candidate):[a-z0-9]+(?:[-_][a-z0-9]+)*$"),
    "airport": re.compile(r"^airport:[A-Z0-9]{3}$"),
}
SEED_KEY = re.compile(r"\bseed:(?:sight|unesco|candidate|curated):[a-z0-9]+(?:[-_][a-z0-9]+)*")
NOMINATIONS_FILE = "airport-nominations.tsv"
NOMINATIONS_HEADER = ["iata", "reason_kind", "reason", "source"]
AIRPORT_POOL_HEADER = ["iata", "name", "country", "passengers", "rarity_tier", "aviation_traits", "vaulted"]
NOMINATION_REASON_KINDS = {"APPROACH", "SETTING", "ARCHITECTURE", "HISTORY"}
CROWN_JEWELS_EDITION_ID = "1"
CROWN_JEWELS_FILE = f"crown-jewels-edition-{CROWN_JEWELS_EDITION_ID}.tsv"
CROWN_JEWELS_HEADER = ["iata", "rarity_tier", "wow", "total", "reason_kind", "reason", "source"]
CROWN_JEWELS_TIERS = {"RARE", "EPIC", "LEGENDARY", "MYTHIC"}
CROWN_JEWELS_MAX = 40
CROWN_JEWELS_MIN_WOW = 800
CROWN_JEWELS_MIN_TOTAL = 800  # hundredths; 8.00


class RatingError(ValueError):
    pass


def weighted(values):
    if len(values) != len(WEIGHTS):
        raise RatingError(f"expected {len(WEIGHTS)} dimensions, found {len(values)}")
    return sum(int(value) * weight for value, weight in zip(values, WEIGHTS))


def display_total(values):
    """Weighted mean / 100, rounded half-up to two decimals (rating guide v0.4)."""
    hundredths = (weighted(values) + 50) // 100
    return f"{hundredths // 100}.{hundredths % 100:02d}"


def subject_of(key):
    for subject, pattern in KEY_PATTERNS.items():
        if pattern.match(key):
            return subject
    return None


def read_tsv(path, header):
    with path.open(encoding="utf-8", newline="") as file:
        lines = [line for line in file if not line.startswith("#")]
    reader = csv.reader(lines, delimiter="\t", quoting=csv.QUOTE_NONE)
    rows = list(reader)
    if not rows or rows[0] != header:
        raise RatingError(f"{path.name}: header must be {' '.join(header)}")
    for number, row in enumerate(rows[1:], start=2):
        if len(row) != len(header):
            raise RatingError(f"{path.name}:{number}: expected {len(header)} fields, found {len(row)}")
    return [dict(zip(header, row)) for row in rows[1:]]


class AnchorValues(dict):
    """Score lookup with canonical identity for validating an alias of an anchor."""

    def __init__(self):
        super().__init__()
        self.identities = {}


def load_anchors(path):
    with path.open(encoding="utf-8") as file:
        rows = list(csv.DictReader((line for line in file if not line.startswith("#")), delimiter="\t"))
    by_key = AnchorValues()
    for row in rows:
        values = tuple(row[d] for d in DIMENSIONS)
        for key in (row["place_key"], f"seed:{row['place_key']}", f"candidate:{row['anchor']}"):
            if key in by_key and by_key.identities[key] != row["anchor"]:
                raise RatingError(f"ambiguous rating anchor identity: {key}")
            by_key[key] = values
            by_key.identities[key] = row["anchor"]
    return {row["anchor"]: row["kind"].lower() for row in rows}, by_key


def load_manifest(path):
    owner, sizes = {}, {}
    for row in read_tsv(path, MANIFEST_HEADER):
        batch, key = row["batch"], row["place_key"]
        if not BATCH_PATTERN.match(batch):
            raise RatingError(f"manifest: invalid batch {batch!r}")
        if subject_of(key) is None:
            raise RatingError(f"manifest: invalid place key {key!r}")
        if key in owner:
            raise RatingError(f"manifest: {key} belongs to {owner[key]} and {batch}")
        owner[key] = batch
        sizes[batch] = sizes.get(batch, 0) + 1
    oversized = [batch for batch, size in sizes.items() if size > BATCH_LIMIT]
    if oversized:
        raise RatingError(f"manifest: batches over {BATCH_LIMIT} rows: {', '.join(sorted(oversized))}")
    return owner


def load_known_seed_aliases(path, owner):
    """Only explicit reviewed identities, never a fuzzy name or wider UNESCO property."""
    aliases = {}
    if not path.is_file():
        return aliases
    with path.open(encoding="utf-8", newline="") as file:
        for seed in csv.DictReader(file, delimiter="\t"):
            key = seed["place_key"]
            target = f"seed:{key}"
            if target not in owner:
                continue
            kind, slug = key.split(":", 1)
            candidates = [seed.get("preview_id_override", "")]
            if kind in {"curated", "candidate"}:
                candidates.append(slug)
            elif kind == "unesco":
                candidates.append(f"unesco-{slug}")
            for candidate in filter(None, candidates):
                alias = f"candidate:{candidate}"
                if alias not in owner:
                    continue
                if alias in aliases and aliases[alias] != target:
                    raise RatingError(f"ambiguous explicit seed alias: {alias}")
                aliases[alias] = target
    return aliases


def check_known_seed_alias(row, aliases):
    target = aliases.get(row["place_key"])
    if target and (row["status"] != "SEEDED" or
                   SEED_KEY.findall(row["note"]) != [target]):
        raise RatingError(f'{row["place_key"]}: exact reviewed identity must be SEEDED as {target}')


def check_row(name, row, owner, anchor_ids, anchors):
    key, status = row["place_key"], row["status"]
    where = f"{name}: {key}"
    subject = subject_of(key)
    if subject is None or row["subject"] != subject:
        raise RatingError(f"{where}: subject must be {subject or 'attraction or airport'} for this key")
    if owner.get(key) != name:
        raise RatingError(f"{where}: the manifest assigns it to {owner.get(key, 'no batch')}")
    if status not in STATUSES:
        raise RatingError(f"{where}: status must be one of {', '.join(sorted(STATUSES))}")
    values = [row[d] for d in DIMENSIONS]
    if status == "UNKNOWN" and key in anchors:
        raise RatingError(f"{where}: an anchor is always RATED with its anchor values")
    if status != "RATED":
        if any(values) or row["total"]:
            raise RatingError(f"{where}: {status} rows leave scores and total empty")
        if not row["note"].strip():
            raise RatingError(f"{where}: {status} rows explain themselves in the note")
        if status == "SEEDED":
            targets = SEED_KEY.findall(row["note"])
            if len(targets) != 1:
                raise RatingError(f"{where}: SEEDED note must name exactly one re-score key, seed:<seed key>")
            target = targets[0]
            if not key.startswith("candidate:") or not owner.get(target, "").startswith("reseed-"):
                raise RatingError(f"{where}: SEEDED must be a shortlist alias of a manifest reseed key")
            if key in anchors and anchors.identities.get(target) != anchors.identities[key]:
                raise RatingError(f"{where}: a SEEDED anchor must point to its exact anchor re-score")
        return
    if not all(re.fullmatch(r"\d{1,4}", value or "") and int(value) <= 1000 for value in values):
        raise RatingError(f"{where}: scores are integers 0-1000")
    if row["total"] != display_total(values):
        raise RatingError(f"{where}: total {row['total']} should be {display_total(values)}")
    compared = row["compared_with"].split("|")
    if not compared or any(item not in anchor_ids for item in compared):
        raise RatingError(f"{where}: compared_with must name rating anchors")
    if any(anchor_ids[item] != subject for item in compared):
        raise RatingError(f"{where}: compared_with must use {subject} anchors only")
    if len(set(compared)) != len(compared):
        raise RatingError(f"{where}: compared_with must not repeat anchors")
    sources = row["source"].split("|")
    if not row["source"] or any(not re.fullmatch(r"https://\S+", source) for source in sources):
        raise RatingError(f"{where}: sources are https URLs separated by |")
    if not row["note"].strip():
        raise RatingError(f"{where}: RATED rows need a note")
    if key in anchors and tuple(values) != anchors[key]:
        raise RatingError(f"{where}: an anchor keeps its anchor values {'/'.join(anchors[key])}")


JUDGEMENT_FILES = {"en": "judgements-en.tsv", "pl": "judgements-pl.tsv"}
JUDGEMENT_HEADER = ["place_key", "judgement"]
JUDGEMENT_MAX_CHARS = 1200
# The five dimensions are written as a slash-delimited vector in research notes.
# Stop those vectors from leaking into public copy, without banning short dates.
_JUDGEMENT_SCORE = r"(?:1000|[0-9]{1,3}(?:[.,][0-9]{1,2})?)"
JUDGEMENT_RAW_VECTOR = re.compile(
    rf"(?<![\w.,/]){_JUDGEMENT_SCORE}(?:\s*/\s*{_JUDGEMENT_SCORE}){{4,}}(?![\w/]|[.,]\d)"
)
JUDGEMENT_FORBIDDEN = re.compile(
    r"https?://|\bv0\.\d+\b|\brecalibrated\s+from\b|\b(?:fixed\s+(?:station\s+)?anchor|anchor\s+parity|"
    r"intrinsic\s+(?:unchanged|values|scores)|anti-inflation|scale\s*:|(?:vibe|visit|wow)\s+\d{3,4}\b)",
    re.IGNORECASE,
)


def batch_files(ratings_dir):
    # TV-1045 supplies screening candidates and TV-1046 supplies nominations, not scored batches; judgement files are optional user copy.
    excluded = {"manifest.tsv", "airport-pool.tsv", NOMINATIONS_FILE, CROWN_JEWELS_FILE, *JUDGEMENT_FILES.values()}
    return sorted(path for path in ratings_dir.glob("*.tsv") if path.name not in excluded)


def load_judgements(ratings_dir, owner):
    """Validate optional EN/PL user-facing judgement companion files (aligned with public-rationale-i18n)."""
    loaded = {}
    for locale, filename in JUDGEMENT_FILES.items():
        path = ratings_dir / filename
        if not path.exists():
            continue
        entries = {}
        for row in read_tsv(path, JUDGEMENT_HEADER):
            key = row["place_key"]
            text = row["judgement"].strip()
            if key in entries:
                raise RatingError(f"{filename}: duplicate place_key {key}")
            if subject_of(key) is None:
                raise RatingError(f"{filename}: invalid place_key {key}")
            if key not in owner:
                raise RatingError(f"{filename}: {key} is not in manifest.tsv")
            if not text:
                raise RatingError(f"{filename}: {key} has empty judgement")
            if len(text) > JUDGEMENT_MAX_CHARS:
                raise RatingError(f"{filename}: {key} exceeds {JUDGEMENT_MAX_CHARS} characters ({len(text)})")
            if JUDGEMENT_RAW_VECTOR.search(text):
                raise RatingError(f"{filename}: {key} must not contain a raw score vector")
            if JUDGEMENT_FORBIDDEN.search(text):
                raise RatingError(f"{filename}: {key} must not contain URLs or calibration deltas")
            entries[key] = text
        loaded[locale] = entries
    pl_only = set(loaded.get("pl", ())) - set(loaded.get("en", ()))
    if pl_only:
        sample = ", ".join(sorted(pl_only)[:5])
        raise RatingError(f"{JUDGEMENT_FILES['pl']}: keys missing from {JUDGEMENT_FILES['en']} ({sample})")
    return loaded


def load_batches(ratings_dir, owner, anchor_ids, anchors):
    rows, rubrics, seen = [], set(), {}
    for path in batch_files(ratings_dir):
        name = path.stem
        if name not in set(owner.values()):
            raise RatingError(f"{path.name}: no manifest batch of that name")
        for row in read_tsv(path, HEADER):
            if row["place_key"] in seen:
                raise RatingError(f"{name}: {row['place_key']} is already in {seen[row['place_key']]}")
            seen[row["place_key"]] = name
            rubrics.add(row["rubric"])
            check_row(name, row, owner, anchor_ids, anchors)
            rows.append(row)
    if len(rubrics) > 1:
        raise RatingError(f"mixed rubric versions {', '.join(sorted(rubrics))}: re-score every file first")
    if rubrics and rubrics != {CURRENT_RUBRIC}:
        raise RatingError(f"rubric must be {CURRENT_RUBRIC}")
    return rows


def ranking(rows, owner, subject):
    """Rank one subject; refuse while any manifest place lacks a row or a seed lacks its re-score.

    Only RATED rows are ranked or published. A SEEDED alias is settled once its seed has a RATED or a
    documented UNKNOWN re-score; neither the alias nor an UNKNOWN row is ever ranked.
    """
    by_key = {row["place_key"]: row for row in rows}
    missing = sorted(key for key, batch in owner.items() if subject_of(key) == subject and key not in by_key)
    rated = {key: row for key, row in by_key.items() if row["subject"] == subject and row["status"] == "RATED"}
    settled = {key for key, row in by_key.items() if row["subject"] == subject and row["status"] in ("RATED", "UNKNOWN")}
    unresolved = sorted(row["place_key"] for row in by_key.values() if row["subject"] == subject
                        and row["status"] == "SEEDED" and SEED_KEY.search(row["note"]).group(0) not in settled)
    if missing or unresolved:
        raise RatingError(f"{subject} coverage incomplete: {len(missing)} without a row, "
                          f"{len(unresolved)} seeds without a re-score; no ranking")
    ordered = sorted(rated.values(), key=lambda row: (-weighted([row[d] for d in DIMENSIONS]), row["place_key"]))
    result, previous, rank = [], None, 0
    for index, row in enumerate(ordered, start=1):
        score = weighted([row[d] for d in DIMENSIONS])
        if score != previous:
            rank, previous = index, score
        result.append((rank, row["place_key"], row["total"]))
    return result


def load_airport_nominations(ratings_dir, owner):
    """Validate optional TV-1046 Crown Jewels airport nominations against pool and manifest."""
    path = ratings_dir / NOMINATIONS_FILE
    expected = {key for key, batch in owner.items() if batch == "airports-02"}
    if not path.exists():
        if expected:
            raise RatingError(f"{NOMINATIONS_FILE}: missing nominations for airports-02")
        return []
    pool_path = ratings_dir / "airport-pool.tsv"
    if not pool_path.is_file():
        raise RatingError(f"{NOMINATIONS_FILE}: missing airport-pool.tsv")
    pool = set()
    for row in read_tsv(pool_path, AIRPORT_POOL_HEADER):
        code = row["iata"]
        if not KEY_PATTERNS["airport"].fullmatch(f"airport:{code}") or code in pool:
            raise RatingError(f"airport-pool.tsv: invalid or duplicate IATA {code!r}")
        pool.add(code)
    if not pool:
        raise RatingError("airport-pool.tsv: empty airport pool")
    seen = set()
    entries = []
    for row in read_tsv(path, NOMINATIONS_HEADER):
        iata = row["iata"]
        kind = row["reason_kind"].strip()
        reason = row["reason"].strip()
        source = row["source"]
        if not KEY_PATTERNS["airport"].fullmatch(f"airport:{iata}"):
            raise RatingError(f"{NOMINATIONS_FILE}: invalid iata {iata!r}")
        if iata in seen:
            raise RatingError(f"{NOMINATIONS_FILE}: duplicate iata {iata}")
        seen.add(iata)
        if iata not in pool:
            raise RatingError(f"{NOMINATIONS_FILE}: {iata} is not in airport-pool.tsv")
        if kind not in NOMINATION_REASON_KINDS:
            raise RatingError(f"{NOMINATIONS_FILE}: {iata} has invalid reason_kind {kind!r}")
        if not reason:
            raise RatingError(f"{NOMINATIONS_FILE}: {iata} has empty reason")
        try:
            url = urlsplit(source)
            valid_url = (url.scheme == "https" and bool(url.hostname) and url.username is None and
                         url.password is None and not any(c.isspace() or ord(c) < 32 or ord(c) == 127 for c in source))
        except ValueError:
            valid_url = False
        if not valid_url:
            raise RatingError(f"{NOMINATIONS_FILE}: {iata} source must use a valid https:// URL")
        key = f"airport:{iata}"
        if owner.get(key) != "airports-02":
            raise RatingError(f"{NOMINATIONS_FILE}: {key} must be assigned to airports-02 in manifest.tsv")
        entries.append(row)
    if {f"airport:{iata}" for iata in seen} != expected:
        raise RatingError(f"{NOMINATIONS_FILE}: nominations must exactly cover airports-02")
    if len(entries) > BATCH_LIMIT:
        raise RatingError(f"{NOMINATIONS_FILE}: exceeds {BATCH_LIMIT} nominations")
    return entries


def valid_https_url(source):
    try:
        url = urlsplit(source)
        return (url.scheme == "https" and bool(url.hostname) and url.username is None and
                url.password is None and not any(c.isspace() or ord(c) < 32 or ord(c) == 127 for c in source))
    except ValueError:
        return False


def total_hundredths(value):
    if not re.fullmatch(r"\d+\.\d{2}", value):
        raise RatingError(f"total must use two decimals, found {value!r}")
    whole, frac = value.split(".")
    return int(whole) * 100 + int(frac)


def load_airport_pool(ratings_dir):
    path = ratings_dir / "airport-pool.tsv"
    if not path.is_file():
        raise RatingError(f"{CROWN_JEWELS_FILE}: missing airport-pool.tsv")
    pool = {}
    for row in read_tsv(path, AIRPORT_POOL_HEADER):
        code = row["iata"]
        if not KEY_PATTERNS["airport"].fullmatch(f"airport:{code}") or code in pool:
            raise RatingError(f"airport-pool.tsv: invalid or duplicate IATA {code!r}")
        pool[code] = row
    if not pool:
        raise RatingError("airport-pool.tsv: empty airport pool")
    return pool


def load_crown_jewels(root, rows):
    """Re-check Crown Jewels edition 1 against the frozen pool and airport ratings."""
    ratings_dir = root / "ratings"
    extra = sorted(path.name for path in ratings_dir.glob("crown-jewels-edition-*.tsv")
                   if path.name != CROWN_JEWELS_FILE)
    if extra:
        raise RatingError(f"edition ID is immutable; unexpected files {', '.join(extra)}")
    path = ratings_dir / CROWN_JEWELS_FILE
    if not path.is_file():
        raise RatingError(f"{CROWN_JEWELS_FILE}: missing edition file")
    pool = load_airport_pool(ratings_dir)
    rated = {}
    for row in rows:
        if row["subject"] != "airport":
            continue
        iata = row["place_key"].split(":", 1)[1]
        if iata in rated:
            raise RatingError(f"{CROWN_JEWELS_FILE}: duplicate rating for {iata}")
        rated[iata] = row
    members = []
    seen = set()
    for row in read_tsv(path, CROWN_JEWELS_HEADER):
        iata = row["iata"]
        if not KEY_PATTERNS["airport"].fullmatch(f"airport:{iata}"):
            raise RatingError(f"{CROWN_JEWELS_FILE}: invalid iata {iata!r}")
        if iata in seen:
            raise RatingError(f"{CROWN_JEWELS_FILE}: duplicate iata {iata}")
        seen.add(iata)
        pool_row = pool.get(iata)
        if pool_row is None:
            raise RatingError(f"{CROWN_JEWELS_FILE}: {iata} is not in the rarity pool")
        if pool_row["vaulted"] != "0":
            raise RatingError(f"{CROWN_JEWELS_FILE}: {iata} is vaulted")
        if pool_row["rarity_tier"] not in CROWN_JEWELS_TIERS:
            raise RatingError(f"{CROWN_JEWELS_FILE}: {iata} rarity {pool_row['rarity_tier']} is below RARE")
        if row["rarity_tier"] != pool_row["rarity_tier"]:
            raise RatingError(f"{CROWN_JEWELS_FILE}: {iata} rarity_tier does not match the pool")
        rating = rated.get(iata)
        if rating is None or rating["status"] != "RATED":
            raise RatingError(f"{CROWN_JEWELS_FILE}: {iata} has no RATED airport row")
        if row["wow"] != rating["wow"] or row["total"] != rating["total"]:
            raise RatingError(f"{CROWN_JEWELS_FILE}: {iata} wow/total does not match the rating row")
        if int(rating["wow"]) < CROWN_JEWELS_MIN_WOW:
            raise RatingError(f"{CROWN_JEWELS_FILE}: {iata} wow {rating['wow']} is below {CROWN_JEWELS_MIN_WOW}")
        if total_hundredths(rating["total"]) < CROWN_JEWELS_MIN_TOTAL:
            raise RatingError(f"{CROWN_JEWELS_FILE}: {iata} total {rating['total']} is below 8.00")
        kind = row["reason_kind"].strip()
        reason = row["reason"].strip()
        if kind not in NOMINATION_REASON_KINDS:
            raise RatingError(f"{CROWN_JEWELS_FILE}: {iata} has invalid reason_kind {kind!r}")
        if not reason:
            raise RatingError(f"{CROWN_JEWELS_FILE}: {iata} has empty reason")
        if not valid_https_url(row["source"]):
            raise RatingError(f"{CROWN_JEWELS_FILE}: {iata} source must use a valid https:// URL")
        members.append(row)
    if len(members) > CROWN_JEWELS_MAX:
        raise RatingError(f"{CROWN_JEWELS_FILE}: exceeds {CROWN_JEWELS_MAX} members")
    return members


def validate(root=ROOT, seed_catalogue=None):
    anchor_ids, anchors = load_anchors(root / "rating-anchors-v04.tsv")
    owner = load_manifest(root / "ratings" / "manifest.tsv")
    rows = load_batches(root / "ratings", owner, anchor_ids, anchors)
    if seed_catalogue is None and root == ROOT:
        seed_catalogue = ROOT.parents[2] / "backend/src/main/resources/catalogue/approved-sight-score-seeds.tsv"
    if seed_catalogue is not None:
        aliases = load_known_seed_aliases(seed_catalogue, owner)
        for row in rows:
            check_known_seed_alias(row, aliases)
    load_judgements(root / "ratings", owner)
    load_airport_nominations(root / "ratings", owner)
    return owner, rows


def check_batch_coverage(owner, rows, batch):
    expected = {key for key, name in owner.items() if name == batch}
    if not expected:
        raise RatingError(f"{batch}: no manifest batch of that name")
    missing = expected - {row["place_key"] for row in rows}
    if missing:
        sample = ", ".join(sorted(missing)[:5])
        raise RatingError(f"{batch}: {len(missing)} missing manifest rows ({sample})")


def rated_retired_scopes(rows, audit_path):
    """Report already-retired broad keys for human review, never infer an alias."""
    scope_header = ["previous_research_id", "subject_id", "previous_binding"]
    retired = {}
    for entry in read_tsv(audit_path, scope_header):
        key = "candidate:" + entry["previous_research_id"]
        if key in retired:
            raise RatingError(f"{audit_path.name}: duplicate previous research key {key}")
        retired[key] = entry["subject_id"]
    return sorted(
        (row["place_key"], retired[row["place_key"]])
        for row in rows
        if row["status"] == "RATED" and row["place_key"] in retired
    )


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--coverage", action="store_true", help="emit offline coverage and publication diagnostics as JSON")
    mode.add_argument("--rank", choices=sorted(KEY_PATTERNS), help="print the ranking of one subject")
    mode.add_argument("--scope-audit", type=Path, help="list rated retired keys from the official sight scope audit TSV")
    mode.add_argument("--crown-jewels", action="store_true",
                      help="re-check Crown Jewels edition 1 against the pool and airport ratings")
    parser.add_argument("--batch", help="require complete coverage of one delivered manifest batch")
    args = parser.parse_args(argv)
    try:
        owner, rows = validate()
        if args.batch:
            check_batch_coverage(owner, rows, args.batch)
        if args.coverage:
            import rating_coverage
            print(json.dumps(rating_coverage.report(ROOT, owner, rows), sort_keys=True, indent=2))
            return 0
        if args.scope_audit:
            matches = rated_retired_scopes(rows, args.scope_audit)
            print("rated_previous_key\tscoped_subject_for_review")
            for key, subject in matches:
                print(f"{key}\t{subject}")
            return 0
        if args.rank:
            for rank, key, total in ranking(rows, owner, args.rank):
                print(f"{rank}\t{key}\t{total}")
            return 0
        if args.crown_jewels:
            members = load_crown_jewels(ROOT, rows)
            print(f"crown jewels edition {CROWN_JEWELS_EDITION_ID}: {len(members)} members")
            return 0
    except ValueError as error:
        if args.coverage:
            import rating_coverage
            details = {"error": str(error)}
            try:
                details.update(rating_coverage.diagnostics(ROOT))
            except ValueError:
                pass  # The original structural error takes precedence.
            print(json.dumps(details, sort_keys=True))
        print(f"error: {error}", file=sys.stderr)
        return 1
    batches = sorted(set(owner.values()))
    done = {row["place_key"] for row in rows}
    print(f"ratings: {len(rows)} rows in files; {len(owner) - len(done & owner.keys())} of {len(owner)} "
          f"manifest places still unrated across {len(batches)} batches")
    return 0


if __name__ == "__main__":
    sys.exit(main())
