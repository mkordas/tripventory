#!/usr/bin/env python3
"""Publish validated rating guide batches into reviewed catalogue seed rows."""

import argparse
import csv
import re
import sys
from pathlib import Path

import validate_ratings as ratings

ROOT = Path(__file__).parent
SEED_BATCHES = ("reseed-01", "reseed-02", "reseed-03")
SEED_HEADER = [
    "place_key", "preview_id_override", "decision", "wow", "uniqueness", "significance",
    "atmosphere", "experience", "source", "rationale",
]
V03_PREFIX = re.compile(r"^v0\.3 (?:1000|[0-9]{1,3})(?:/(?:1000|[0-9]{1,3})){4}\. ")
APPROVED_PREFIX = re.compile(r"^Approved intrinsic values retained; ")
SCALE_SUFFIX = re.compile(r" Scale: .+$")
EXCLUDE_SENTENCE = re.compile(r"(?:^|(?<=[.!?]) )Exclude [^.]*\.")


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


def anchor_notes(path):
    with path.open(encoding="utf-8", newline="") as file:
        return {
            row["place_key"]: row["note"]
            for row in csv.DictReader((line for line in file if not line.startswith("#")), delimiter="\t")
        }


def public_rationale(note, seed_key, anchors):
    if note.startswith("Anchor parity"):
        try:
            return anchors[seed_key]
        except KeyError as error:
            raise PublishError(f"seed:{seed_key}: anchor parity has no matching anchor note") from error
    rationale = V03_PREFIX.sub("", note)
    rationale = SCALE_SUFFIX.sub("", rationale)
    rationale = APPROVED_PREFIX.sub("", rationale)
    rationale = EXCLUDE_SENTENCE.sub("", rationale).strip()
    if not rationale:
        raise PublishError(f"seed:{seed_key}: rating note has no public rationale")
    return rationale


def publish_seed(seed_path, root=ROOT):
    try:
        owner, rows = ratings.validate(root=root, seed_catalogue=seed_path)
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

    anchors = anchor_notes(root / "rating-anchors-v04.tsv")
    published, removed = [], []
    for row in seed_rows:
        if row["place_key"] in unknown_seed_keys:
            removed.append(f"seed:{row['place_key']}")
            continue
        rating = by_seed_key[row["place_key"]]
        row.update({
            "wow": rating["wow"],
            "uniqueness": rating["uniqueness"],
            "significance": rating["significance"],
            "atmosphere": rating["atmosphere"],
            "experience": rating["experience"],
            "source": rating["source"].split("|", 1)[0],
            "rationale": public_rationale(rating["note"], row["place_key"], anchors),
        })
        published.append(row)

    with seed_path.open("w", encoding="utf-8", newline="") as file:
        writer = csv.DictWriter(file, fieldnames=SEED_HEADER, delimiter="\t", lineterminator="\n")
        writer.writeheader()
        writer.writerows(published)
    return published, removed


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--subject", choices=("seed",), required=True)
    parser.add_argument("--seeds", type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        _, removed = publish_seed(args.seeds)
    except PublishError as error:
        print(f"error: {error}", file=sys.stderr)
        return 1
    print(f"published seed rows: {args.seeds}")
    if removed:
        print("removed UNKNOWN rows:")
        print("\n".join(removed))
    return 0


if __name__ == "__main__":
    sys.exit(main())
