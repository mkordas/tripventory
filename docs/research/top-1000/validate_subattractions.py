#!/usr/bin/env python3
"""Validate parent/child links and ensure published subattraction pins match the research evidence."""
import csv
from pathlib import Path
import sys

from audit_coordinates import load_catalogue, resolve, unique_rows
from validate import read_rows

ROOT = Path(__file__).parent
CAT = ROOT.parents[2] / "backend/src/main/resources/catalogue"

def rows(path):
    with path.open(encoding="utf-8", newline="") as stream:
        return list(csv.DictReader((line for line in stream if not line.startswith("#")), delimiter="\t"))

def validate_link_points(child, ref, research_point, runtime_point):
    """Exact reuse means both representations agree, not a copied parent centroid."""
    if research_point is None and runtime_point is None:
        return
    if research_point is None or runtime_point is None or (
            research_point.latitude, research_point.longitude) != (
            runtime_point.latitude, runtime_point.longitude):
        raise ValueError(f"Subattraction pin mismatch: {child} / {ref}")


def pending_children(root=ROOT):
    return sorted(r["child_id"] for r in rows(root / "subattraction-links.tsv")
                  if r["resolution"] == "PENDING_COMPONENT_REVIEW")


def require_published_children(root=ROOT):
    pending = pending_children(root)
    if pending:
        raise ValueError("Subattractions without a published parent/reference: " + ", ".join(sorted(pending)))


def validate(root=ROOT, catalogue=CAT):
    pool = {r["id"]: r for name in ("candidates.tsv", "reserve.tsv") for r in rows(root / name)}
    selected = {r["id"] for r in rows(root / "shortlist.tsv")}
    achievements = {r["parent_slug"] + "/" + r["achievement_slug"] for r in rows(catalogue / "attraction-achievements.tsv")}
    components = {r["component_ref"]: r["unesco_ref"] for r in rows(catalogue / "sets/unesco-components.tsv")}
    curated_unesco = {r["slug"]: r["unesco_ref"] for r in rows(catalogue / "sets/unesco-curated-map.tsv")}
    mappings = {r["id"]: r["target"] for r in rows(root / "coordinate-mappings.tsv")}
    catalogue_points = load_catalogue(catalogue / "sets")
    resolved = resolve(read_rows(root / "candidates.tsv") | read_rows(root / "reserve.tsv"),
                       catalogue_points, unique_rows(root / "coordinate-mappings.tsv", "id"),
                       unique_rows(root / "new-coordinates.tsv", "id"))
    seen = set()
    exact_refs = set()
    for r in rows(root / "subattraction-links.tsv"):
        parent, child, mode, ref = (r[k] for k in ("parent_id", "child_id", "resolution", "existing_ref"))
        if parent == child or parent not in selected or child not in pool or child in selected or child in seen:
            raise ValueError(f"Invalid shortlist parent/child relation: {parent}/{child}")
        if not set(pool[child]["countries"].split("|")) <= set(pool[parent]["countries"].split("|")):
            raise ValueError(f"Child territory exceeds parent: {child}")
        if not r["reason"].strip():
            raise ValueError(f"Missing rationale: {child}")
        if mode in {"REUSE_ACHIEVEMENT", "RELATED_ACHIEVEMENT"}:
            parent_ref = parent.removeprefix("unesco-") if parent.startswith("unesco-") else curated_unesco.get(parent)
            if not parent_ref and mappings.get(parent, "").startswith("unesco:"):
                parent_ref = mappings[parent].split(":", 1)[1]
            allowed_parents = {parent}
            if parent_ref:
                allowed_parents.add("unesco-" + parent_ref)
            if ref not in achievements or ref.split("/")[0] not in allowed_parents:
                raise ValueError(f"Unknown or unrelated achievement: {ref}")
            if mode == "REUSE_ACHIEVEMENT":
                if ref in exact_refs:
                    raise ValueError(f"Runtime achievement reused by two exact child links: {ref}")
                exact_refs.add(ref)
                validate_link_points(child, ref, resolved.get(child),
                                     catalogue_points.get("achievement:" + ref))
        elif mode == "REUSE_UNESCO_COMPONENT":
            parent_ref = parent.removeprefix("unesco-") if parent.startswith("unesco-") else curated_unesco.get(parent)
            if not parent_ref and mappings.get(parent, "").startswith("unesco:"):
                parent_ref = mappings[parent].split(":", 1)[1]
            if not parent_ref or components.get(ref) != parent_ref:
                raise ValueError(f"Unknown or unrelated UNESCO component: {ref}")
        elif mode == "PENDING_COMPONENT_REVIEW":
            if ref:
                raise ValueError(f"Pending child must not claim an existing reference: {child}")
        else:
            raise ValueError(f"Unknown child resolution: {mode}")
        seen.add(child)
    return len(seen)

if __name__ == "__main__":
    try:
        print(f"Validated {validate()} research subattraction links")
    except (OSError, ValueError, KeyError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        sys.exit(1)
