#!/usr/bin/env python3
"""Read-only score collision audit; does not change ratings or rankings."""
import argparse
from collections import Counter
from decimal import Decimal
from itertools import groupby
import json
from pathlib import Path
import sys

from validate import SCORE_PATTERN, TOTAL_DECIMAL_PLACES, inspect_shortlist, read_rows, total

ROOT = Path(__file__).parent
DEFAULT_NEAR = Decimal("0.0100")
DEFAULT_CUTOFFS = (10, 100, 500, 1000, 5000)


def score_report(scores, cutoffs=DEFAULT_CUTOFFS, near=DEFAULT_NEAR):
    """Inspect exact totals and adjacent near-ties without quadratic pair expansion."""
    if not near.is_finite() or not Decimal(0) <= near <= Decimal(10):
        raise ValueError("Near threshold must be finite and in 0..10")
    scores = list(scores)
    if len({key for key, _ in scores}) != len(scores):
        raise ValueError("Duplicate score ID")
    if any(not value.is_finite() or not Decimal(0) <= value <= Decimal(10)
           for _, value in scores):
        raise ValueError("Total out of range")
    ranked = sorted(scores, key=lambda item: (-item[1], item[0]))
    def fmt(value):
        return f"{value:.{TOTAL_DECIMAL_PLACES}f}"
    exact = []
    for value, items in groupby(ranked, key=lambda item: item[1]):
        ids = [key for key, _ in items]
        if len(ids) > 1:
            exact.append({"score": fmt(value), "ids": ids})
    adjacent = []
    for (left, high), (right, low) in zip(ranked, ranked[1:]):
        gap = high - low
        if gap <= near:
            adjacent.append({"higher": left, "lower": right, "gap": fmt(gap)})
    boundaries = []
    for cutoff in sorted(set(cutoffs)):
        if not 0 < cutoff < len(ranked):
            continue
        left, high = ranked[cutoff - 1]
        right, low = ranked[cutoff]
        gap = high - low
        if gap <= near:
            boundaries.append({"cutoff": cutoff, "included": left,
                               "excluded": right, "gap": fmt(gap),
                               "exact_tie": gap == 0})
    displayed = Counter(f"{value:.2f}" for _, value in ranked)
    return {
        "scored": len(ranked),
        "unique_exact_totals": len({value for _, value in ranked}),
        "exact_tie_groups": exact,
        "display_collision_groups": sum(count > 1 for count in displayed.values()),
        "near_threshold": str(near),
        "adjacent_near_pairs": adjacent,
        "cutoff_review": boundaries,
    }


def shortlist_scores(rows):
    scores = []
    for row in rows:
        values = row[6:11]
        if not any(values):
            continue
        if not all(SCORE_PATTERN.fullmatch(value) for value in values):
            raise ValueError(f"Invalid criterion scores: {row[0]}")
        if row[4] == "nomination:editorial":
            raise ValueError(f"Unsourced scored nomination: {row[0]}")
        scores.append((row[0], total([Decimal(value) for value in values])))
    return scores


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--near", type=Decimal, default=DEFAULT_NEAR,
                        help="Adjacent score gap to review (default 0.0100)")
    args = parser.parse_args()
    try:
        errors, _, _, _, _ = inspect_shortlist(ROOT)
        if errors:
            raise ValueError("; ".join(errors))
        rows = read_rows(ROOT / "shortlist.tsv")
        report = score_report(shortlist_scores(rows.values()), near=args.near)
        report["unscored"] = len(rows) - report["scored"]
        print(json.dumps(report, indent=2))
    except (OSError, ValueError, ArithmeticError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
