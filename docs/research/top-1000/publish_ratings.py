#!/usr/bin/env python3
"""Publish validated rating guide batches into reviewed catalogue seed rows."""

import argparse
import csv
import sys
from pathlib import Path

import validate_ratings as ratings

ROOT = Path(__file__).parent
SEED_BATCHES = ("reseed-01", "reseed-02", "reseed-03")
AIRPORT_BATCHES = ("airports-01", "airports-02")
AIRPORT_REVIEW = "TV-1096 rating guide v0.4 airports"
SEED_HEADER = [
    "place_key", "preview_id_override", "decision", "wow", "uniqueness", "significance",
    "atmosphere", "experience", "source", "rationale",
]


class PublishError(ValueError):
    pass


def read_seed(path):
    if not path.is_file():
        raise PublishError(f"{path}: seed file does not exist")
    with path.open(encoding="utf-8", newline="") as file:
        reader = csv.reader(file, delimiter="\t")
        header = next(reader, None)
        if header != SEED_HEADER:
            raise PublishError(f"{path.name}: seed header must be {' '.join(SEED_HEADER)}")
        raw_rows = list(reader)
    if any(len(row) != len(SEED_HEADER) for row in raw_rows):
        raise PublishError(f"{path.name}: expected {len(SEED_HEADER)} fields in every seed row")
    rows = [dict(zip(SEED_HEADER, row)) for row in raw_rows]
    return rows


def publish_seed(seed_path, root=ROOT):
    try:
        owner, rows = ratings.validate(root=root, seed_catalogue=seed_path)
        judgements = ratings.load_judgements(root / "ratings", owner).get("en", {})
        for batch in SEED_BATCHES:
            ratings.check_batch_coverage(owner, rows, batch)
    except ratings.RatingError as error:
        raise PublishError(str(error)) from error

    seed_rows = read_seed(seed_path)
    seed_by_key = {row["place_key"]: row for row in seed_rows}
    if len(seed_by_key) != len(seed_rows):
        raise PublishError(f"{seed_path.name}: duplicate seed place_key")
    reseed_rows = [row for row in rows if owner.get(row["place_key"]) in SEED_BATCHES]
    by_seed_key, unknown_seed_keys = {}, set()
    for row in reseed_rows:
        if row["status"] not in {"RATED", "UNKNOWN"}:
            raise PublishError(f'{row["place_key"]}: seed publication supports RATED and UNKNOWN only')
        seed_key = row["place_key"].removeprefix("seed:")
        if row["status"] == "UNKNOWN":
            unknown_seed_keys.add(seed_key)
            continue
        if seed_key not in seed_by_key:
            raise PublishError(f'{row["place_key"]}: no seed row with that key')
        by_seed_key[seed_key] = row
    present_unknown_keys = unknown_seed_keys & set(seed_by_key)
    if set(by_seed_key) | present_unknown_keys != set(seed_by_key):
        missing = sorted(set(seed_by_key) - set(by_seed_key))
        raise PublishError(f"seed re-score incomplete: {len(missing)} seed rows lack a re-score ({missing[0]})")

    published = []
    removed = [f"seed:{key}" for key in sorted(unknown_seed_keys)]
    for row in seed_rows:
        if row["place_key"] in unknown_seed_keys:
            continue
        rating = by_seed_key[row["place_key"]]
        key = rating["place_key"]
        if key not in judgements:
            raise PublishError(f"{key}: missing public English judgement")
        if len(judgements[key].encode("utf-16-le")) > 2 * 800:
            raise PublishError(f"{key}: public judgement exceeds the 800-unit Kotlin seed limit")
        row.update({
            "wow": rating["wow"],
            "uniqueness": rating["uniqueness"],
            "significance": rating["significance"],
            "atmosphere": rating["atmosphere"],
            "experience": rating["experience"],
            "source": rating["source"].split("|", 1)[0],
            "rationale": judgements[key],
        })
        published.append(row)

    with seed_path.open("w", encoding="utf-8", newline="") as file:
        writer = csv.DictWriter(file, fieldnames=SEED_HEADER, delimiter="\t", lineterminator="\n", quoting=csv.QUOTE_NONE, quotechar=None)
        writer.writeheader()
        writer.writerows(published)
    return published, removed


def publish_airports(seed_path, root=ROOT):
    try:
        owner, rows = ratings.validate(root=root, seed_catalogue=seed_path)
        ratings.ranking(rows, owner, "airport")
        judgements = ratings.load_judgements(root / "ratings", owner).get("en", {})
        for batch in AIRPORT_BATCHES:
            ratings.check_batch_coverage(owner, rows, batch)
    except ratings.RatingError as error:
        raise PublishError(str(error)) from error

    airport_rows = [row for row in rows if row["subject"] == "airport"]
    if any(owner.get(row["place_key"]) not in AIRPORT_BATCHES for row in airport_rows):
        raise PublishError("airport publication requires ratings from airports-01 and airports-02 only")
    by_key = {}
    for row in airport_rows:
        if row["status"] not in {"RATED", "UNKNOWN"}:
            raise PublishError(f'{row["place_key"]}: airport publication supports RATED and UNKNOWN only')
        by_key[row["place_key"]] = row

    seed_rows = read_seed(seed_path)
    seed_by_key = {row["place_key"]: row for row in seed_rows}
    if len(seed_by_key) != len(seed_rows):
        raise PublishError(f"{seed_path.name}: duplicate seed place_key")
    unknown_keys = {key for key, row in by_key.items() if row["status"] == "UNKNOWN"}
    rated_keys = {key for key, row in by_key.items() if row["status"] == "RATED"}
    anchor_key = "airport:SIN"
    if anchor_key not in seed_by_key or anchor_key not in rated_keys:
        raise PublishError("airport:SIN: existing rated Changi anchor is required")
    if any(seed_by_key[anchor_key][dimension] != by_key[anchor_key][dimension] for dimension in ratings.DIMENSIONS):
        raise PublishError("airport:SIN: rating differs from the preserved Changi anchor")
    if not set(seed_by_key) <= rated_keys | unknown_keys:
        stale = sorted(set(seed_by_key) - rated_keys - unknown_keys)
        raise PublishError(f"{seed_path.name}: seed key is not in the airport manifest ({stale[0]})")

    published = []
    for key in sorted(rated_keys):
        rating = by_key[key]
        if key == anchor_key:
            published.append(seed_by_key[key])
            continue
        if key not in judgements:
            raise PublishError(f"{key}: missing public English judgement")
        judgement = judgements[key]
        if len(judgement.encode("utf-16-le")) > 2 * 800:
            raise PublishError(f"{key}: public judgement exceeds the 800-unit Kotlin seed limit")
        published.append({
            "place_key": key,
            "preview_id_override": "",
            "decision": AIRPORT_REVIEW,
            "wow": rating["wow"],
            "uniqueness": rating["uniqueness"],
            "significance": rating["significance"],
            "atmosphere": rating["atmosphere"],
            "experience": rating["experience"],
            "source": rating["source"].split("|", 1)[0],
            "rationale": judgement,
        })

    with seed_path.open("w", encoding="utf-8", newline="") as file:
        writer = csv.DictWriter(file, fieldnames=SEED_HEADER, delimiter="\t", lineterminator="\n",
                                quoting=csv.QUOTE_NONE, quotechar=None)
        writer.writeheader()
        writer.writerows(published)
    return published, sorted(unknown_keys)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--subject", choices=("seed", "airport"), required=True)
    parser.add_argument("--seeds", type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        if args.subject == "seed":
            _, removed = publish_seed(args.seeds)
        else:
            _, removed = publish_airports(args.seeds)
    except PublishError as error:
        print(f"error: {error}", file=sys.stderr)
        return 1
    print(f"published {args.subject} rows: {args.seeds}")
    if removed:
        print("removed UNKNOWN rows:")
        print("\n".join(removed))
    return 0


if __name__ == "__main__":
    sys.exit(main())
