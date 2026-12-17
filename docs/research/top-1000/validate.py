#!/usr/bin/env python3
"""Read-only checks for the editorial candidate pool. Python standard library only."""
import argparse
import csv
import json
from collections import defaultdict
from decimal import Decimal
from pathlib import Path
import re
import sys
import unicodedata
from urllib.parse import urlsplit

FIELDS = "id name countries category source aliases wow unique significance appeal iconic tags".split()
MAX_SHORTLIST_SIZE = 5000
CATEGORIES = frozenset({"CANYON", "CAVE", "DESERT", "ISLAND", "LANDMARK", "MIXED_SITE",
                        "NATURAL_SITE", "PARK", "PEAK", "VOLCANO", "WATERFALL"})
WEIGHTS = (30, 25, 20, 15, 10)
SCORE_PATTERN = re.compile(r"(?:[0-9]\.[0-9]{2}|10\.00)")
TOTAL_DECIMAL_PLACES = 4
SLUG = re.compile(r"[a-z0-9]+(?:-[a-z0-9]+)*")
TAG_DEFINITIONS = json.loads(Path(__file__).with_name("tags.json").read_text(encoding="utf-8"))

def build_tag_ancestors(definitions, parents):
    """Validate a DAG and compute inclusive transitive ancestry for each tag."""
    if not isinstance(parents, dict):
        raise ValueError("Tag parents must be an object")
    for child, direct in parents.items():
        if child not in definitions:
            raise ValueError(f"Unknown child tag: {child}")
        if (not isinstance(direct, list) or not direct
                or any(not isinstance(parent, str) or parent not in definitions for parent in direct)
                or len(set(direct)) != len(direct)):
            raise ValueError(f"Invalid parents for tag: {child}")
    ancestors = {}
    visiting = set()

    def visit(tag):
        if tag in visiting:
            raise ValueError(f"Cycle in tag hierarchy: {tag}")
        if tag not in ancestors:
            visiting.add(tag)
            expanded = {tag}
            for parent in parents.get(tag, []):
                expanded.update(visit(parent))
            visiting.remove(tag)
            ancestors[tag] = frozenset(expanded)
        return ancestors[tag]

    for tag in definitions:
        visit(tag)
    return ancestors


TAG_ANCESTORS = build_tag_ancestors(
    TAG_DEFINITIONS,
    json.loads(Path(__file__).with_name("tag-parents.json").read_text(encoding="utf-8")),
)


def expand_tags(value):
    """Return explicit tags and all inherited parents; blank and '-' are empty."""
    if value in ("", "-"):
        return frozenset()
    return frozenset(parent for tag in value.split("|") for parent in TAG_ANCESTORS[tag])




def normalized(value):
    decomposed = unicodedata.normalize("NFKD", value.casefold())
    return "".join(c for c in decomposed if c.isalnum())


def total(values):
    return sum(value * weight for value, weight in zip(values, WEIGHTS)) / 100


def experience_keys(pool, groups):
    """Conservative grouping for coverage only; never merge or rename a nomination."""
    if not isinstance(groups, list):
        raise ValueError("Same-experience review must be a list")
    result = {}
    for group in groups:
        if (not isinstance(group, dict)
                or set(group) != {"canonical_id", "alternate_ids", "status"}
                or group["status"] != "provisional-same-experience-review"
                or not isinstance(group["canonical_id"], str)
                or not isinstance(group["alternate_ids"], list)
                or not group["alternate_ids"]
                or any(not isinstance(key, str) for key in group["alternate_ids"])):
            raise ValueError("Invalid same-experience review group")
        canonical = group["canonical_id"]
        members = [canonical, *group["alternate_ids"]]
        if len(set(members)) != len(members) or any(
                key not in pool or key in result for key in members):
            raise ValueError(f"Unknown, repeated or overlapping experience ID: {canonical}")
        for key in members:
            result[key] = canonical
    return result

def experience_collisions(selected, aliases):
    """Return canonical IDs whose provisional experience occupies multiple slots."""
    counts = defaultdict(int)
    for key in selected:
        counts[aliases.get(key, key)] += 1
    return sorted(key for key, count in counts.items() if count > 1)


def inspect(path):
    errors, warnings, ranked = [], [], []
    ids, labels, country_counts = {}, defaultdict(list), defaultdict(int)
    count = 0
    with path.open(encoding="utf-8", newline="") as stream:
        reader = csv.reader(stream, delimiter="\t", quoting=csv.QUOTE_NONE)
        if next(reader, None) != FIELDS:
            return ["Invalid TSV header"], [], [], 0, {}
        previous = ""
        for line, row in enumerate(reader, 2):
            count += 1
            if len(row) != len(FIELDS):
                errors.append(f"line {line}: expected {len(FIELDS)} fields, got {len(row)}")
                continue
            key, name, countries, category, source, aliases, *scores, tags = row
            if tags and tags != "-":
                values = tags.split("|")
                if values != sorted(set(values)) or any(t not in TAG_DEFINITIONS for t in values):
                    errors.append(f"line {line}: unknown, duplicate or unsorted tags")
            if any(value != value.strip() for value in row):
                errors.append(f"line {line}: surrounding whitespace")
            if not SLUG.fullmatch(key):
                errors.append(f"line {line}: invalid ID {key!r}")
            if key in ids:
                errors.append(f"line {line}: duplicate ID {key} (line {ids[key]})")
            ids[key] = line
            if previous > key:
                errors.append(f"line {line}: IDs must be sorted")
            previous = key
            if not normalized(name):
                errors.append(f"line {line}: missing name")
            sides = countries.split("|")
            if sides != sorted(set(sides)) or not all(re.fullmatch(r"[A-Z]{3}", c) for c in sides):
                errors.append(f"line {line}: invalid or unsorted territory codes")
            for country in set(sides):
                country_counts[country] += 1
            if category not in CATEGORIES:
                errors.append(f"line {line}: invalid category code")
            if source == "nomination:editorial":
                if any(scores):
                    errors.append(f"line {line}: verify nomination source before scoring")
            elif source.startswith("catalogue:"):
                if source != f"catalogue:{key}":
                    errors.append(f"line {line}: reuse canonical catalogue slug")
            else:
                try:
                    url = urlsplit(source)
                    valid_url = url.scheme == "https" and bool(url.hostname) and not any(c.isspace() for c in source)
                except ValueError:
                    valid_url = False
                if not valid_url:
                    errors.append(f"line {line}: source must be catalogue:ID, HTTPS URL or nomination:editorial")
            names = [name] + (aliases.split("|") if aliases else [])
            for label in names:
                norm = normalized(label)
                if not norm:
                    errors.append(f"line {line}: empty alias")
                    continue
                labels[norm].append((key, frozenset(sides)))
            if any(scores):
                if not all(SCORE_PATTERN.fullmatch(score) for score in scores):
                    errors.append(f"line {line}: all five scores must be 0.00..10.00 in hundredths (exactly two decimal places)")
                    continue
                values = [Decimal(score) for score in scores]
                ranked.append((total(values), key, name))
    pairs = set()
    for entries in labels.values():
        for i, (left, left_sides) in enumerate(entries):
            for right, right_sides in entries[i + 1:]:
                if left != right:
                    pair = tuple(sorted((left, right)))
                    if pair not in pairs:
                        pairs.add(pair)
                        scope = "overlapping territories" if left_sides & right_sides else "different territories"
                        warnings.append(f"possible duplicate/name collision ({scope}): {pair[0]} / {pair[1]}")
    return errors, sorted(warnings), sorted(ranked, key=lambda x: (-x[0], x[1])), count, country_counts


def read_rows(path):
    with path.open(encoding="utf-8", newline="") as stream:
        reader = csv.reader(stream, delimiter="\t", quoting=csv.QUOTE_NONE)
        next(reader, None)
        return {row[0]: tuple(row) for row in reader if len(row) == len(FIELDS)}


def inspect_shortlist(directory, require_sources=False):
    """Validate all staging files and enforce the shortlist selection contract."""
    paths = [directory / name for name in ("candidates.tsv", "reserve.tsv", "shortlist.tsv")]
    errors, warnings = [], []
    results = []
    for path in paths:
        result = inspect(path)
        results.append(result)
        errors.extend(f"{path.name}: {message}" for message in result[0])
        if path.name == "shortlist.tsv":
            errors.extend(f"{path.name}: {message}" for message in result[1])
        else:
            warnings.extend(f"{path.name}: {message}" for message in result[1])
    candidates, reserve, shortlist = map(read_rows, paths)
    for key in sorted(candidates.keys() & reserve.keys()):
        errors.append(f"nomination pools share ID: {key}")
    pool = candidates | reserve
    if not 1 <= len(shortlist) <= MAX_SHORTLIST_SIZE or results[2][3] != len(shortlist):
        errors.append(f"shortlist must contain 1..{MAX_SHORTLIST_SIZE} unique rows, got {len(shortlist)} IDs / {results[2][3]} rows")
    for key, row in shortlist.items():
        if pool.get(key) != row:
            errors.append(f"shortlist row missing or differs from nomination: {key}")
    pending = sum(row[4] == "nomination:editorial" for row in shortlist.values())
    if require_sources and pending:
        errors.append(f"{pending} shortlist rows lack source references")
    if pending:
        warnings.append(f"{pending} shortlist rows lack source references; URL syntax is not evidence verification")
    return errors, warnings, results[2][2], results[2][3], results[2][4]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    selection = parser.add_mutually_exclusive_group()
    selection.add_argument("--file", type=Path, default=Path(__file__).with_name("candidates.tsv"))
    selection.add_argument("--shortlist", action="store_true", help="enforce shortlist and nomination-pool consistency")
    parser.add_argument("--require-sources", action="store_true", help="reject editorial-only shortlist nominations")
    parser.add_argument("--rank", action="store_true", help="print provisional scored rows only")
    parser.add_argument("--coverage", action="store_true", help="print territory counts")
    args = parser.parse_args()
    if args.require_sources and not args.shortlist:
        parser.error('--require-sources requires --shortlist')
    try:
        if args.shortlist:
            errors, warnings, ranked, count, countries = inspect_shortlist(Path(__file__).parent, args.require_sources)
        else:
            errors, warnings, ranked, count, countries = inspect(args.file)
    except (OSError, UnicodeError, csv.Error) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    for message in errors:
        print(f"ERROR: {message}", file=sys.stderr)
    for message in warnings:
        print(f"REVIEW: {message}", file=sys.stderr)
    print(f"{count} candidates; {len(ranked)} scored; {len(countries)} territories; "
          f"{len(errors)} errors; {len(warnings)} review messages", file=sys.stderr)
    if errors:
        return 1
    if args.coverage:
        for country, amount in sorted(countries.items()):
            print(f"{country}\t{amount}")
    if args.rank:
        for score, key, name in ranked:
            print(f"{score:.{TOTAL_DECIMAL_PLACES}f}\t{key}\t{name}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
