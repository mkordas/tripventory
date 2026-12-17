#!/usr/bin/env python3
"""Read-only, multi-signal duplicate review across all nominations and resolved points."""
import argparse
from collections import Counter, defaultdict
from itertools import combinations
import hashlib
import json
from pathlib import Path
import re
import sys
import unicodedata
from urllib.parse import urlsplit, parse_qs, unquote

from audit_coordinates import reviewed_identity_relations
from audit_coordinates import (ROOT, CATALOGUE, load_catalogue, resolve, unique_rows,
                               proximity_pairs, read_approvals, tsv, load_decisions, production_ids)
from validate import inspect_shortlist, read_rows, normalized, experience_keys

RADII = (5000, 10000, 20000)
STOP = set("the of de la le el los las der des du and und in at national park mountain mount island temple cathedral cave waterfall falls lake river beach bay valley museum palace castle ancient old historic city church monastery fort fortress volcano reef natural nature reserve centre center ruins site area viewpoint point scenic world heritage".split())


def tokens(value):
    text = unicodedata.normalize("NFKD", value.casefold())
    text = "".join(c for c in text if not unicodedata.combining(c))
    return frozenset(t for t in re.findall(r"[^\W_]+", text) if len(t) >= 3 and t not in STOP)


def entity_source(value):
    """Only specific entity/page identifiers; broad source URLs are not identity keys."""
    u = urlsplit(value)
    host = u.hostname or ""
    if host in {"www.wikidata.org", "wikidata.org"}:
        match = re.fullmatch(r"/wiki/(Q[0-9]+)/?", u.path, re.I)
        return "wikidata:" + match[1].upper() if match else None
    if host == "wikipedia.org" or host.endswith(".wikipedia.org"):
        curid = parse_qs(u.query).get("curid", [""])[0]
        if curid.isdigit():
            return host + ":curid:" + curid
        if u.path.startswith("/wiki/") and ":" not in u.path[6:]:
            return host + ":" + unquote(u.path[6:]).replace(" ", "_").rstrip("/")
    if host == "whc.unesco.org":
        match = re.fullmatch(r"/(?:[a-z]{2}/)?list/([0-9]+)/?", u.path)
        if match:
            return "unesco-property:" + match[1]
    return None


def runtime_candidates(directory, catalogue, root=ROOT):
    """Include all production records, even without a research nomination.

    Existing identity projections (e.g. a mapped UNESCO property) are not
    independent duplicates. Unpinned milestones still participate in name review.
    """
    base = directory.parent

    def labels(path):
        if not path.exists():
            return {}
        result = {}
        for line in path.read_text(encoding="utf-8").splitlines():
            if line.strip() and not line.lstrip().startswith(("#", "!")):
                key, sep, value = line.partition("=")
                if sep:
                    result[key.strip()] = value.strip()
        return result

    curated_labels = labels(base / "sets-i18n/en.properties")
    curated_labels.update(labels(base / "standalone-sights-i18n/en.properties"))
    achievement_labels = labels(base / "attraction-achievements-i18n/en.properties")
    unesco_labels = labels(directory / "unesco-i18n/en.properties")
    names_file = root / "unesco-component-names.tsv"
    component_labels = (unique_rows(names_file, "component_ref",
                        ("component_ref", "source_component_ref", "name", "source"))
                        if names_file.exists() else {})
    rows, points = {}, {}

    def add(key, label, countries, coordinate=None, source="", context=""):
        record = "runtime:" + key
        rows[record] = (record, label, "|".join(sorted(countries)), "", source, "", context)
        if coordinate is not None:
            points[record] = coordinate

    for key, p in sorted(catalogue.items()):
        kind, code = key.split(":", 1)
        if kind == "curated":
            label = curated_labels.get(code + ".name", code.replace("-", " "))
        elif kind == "achievement":
            parent, slug = code.split("/", 1)
            label = achievement_labels.get(parent + "." + slug + ".title", slug.replace("-", " "))
        elif kind == "unesco":
            label = unesco_labels.get("unesco." + code + ".name", key)
        else:
            # Only reuse a recovered name for the exact pinned component ID.
            label = component_labels.get(code, {}).get("name") or key
        source = component_labels.get(code, {}).get("source", "") if kind == "component" else ""
        if kind == "achievement":
            context = achievement_labels.get(parent + "." + slug + ".criterion", "")
        elif kind == "curated":
            context = curated_labels.get(code + ".description", "")
        elif kind == "unesco":
            context = unesco_labels.get("unesco." + code + ".description", "")
        else:
            context = component_labels.get(code, {}).get("source_component_ref", "")
        add(key, label, p.countries, p, source, context)

    achievement_file = base / "attraction-achievements.tsv"
    if achievement_file.exists():
        for r in tsv(achievement_file):
            parent, slug = r["parent_slug"], r["achievement_slug"]
            key = "achievement:" + parent + "/" + slug
            if "runtime:" + key in rows:
                continue
            p = catalogue.get("curated:" + parent)
            if p is None and parent.startswith("unesco-"):
                p = catalogue.get("unesco:" + parent[7:])
            if p is None:
                raise ValueError(f"Unknown unpinned achievement parent: {parent}")
            add(key, achievement_labels.get(parent + "." + slug + ".title", slug.replace("-", " ")), p.countries,
                context=achievement_labels.get(parent + "." + slug + ".criterion", ""))
    return rows, points


def record_identity(key, resolved):
    if key in resolved:
        return resolved[key].entity_identity
    return key.removeprefix("runtime:") if key.startswith("runtime:") else "research:" + key


def record_fingerprints(pool, resolved):
    """Pin the identity-relevant evidence, not mutable ranking scores or tags."""
    result = {}
    for key, row in pool.items():
        p = resolved.get(key)
        facts = [key, list(row[1:] if key.startswith("runtime:") else row[1:6]), record_identity(key, resolved),
                 [format(p.latitude + 0.0, ".9f"), format(p.longitude + 0.0, ".9f"),
                  sorted(p.countries), p.source] if p else None]
        if p is not None and p.canonical_identity is not None:
            facts.append(p.identity)
        result[key] = hashlib.sha256(json.dumps(facts, ensure_ascii=False,
                                               separators=(",", ":")).encode("utf-8")).hexdigest()
    return result


def declared_runtime_relations(directory, catalogue, runtime_rows):
    """Authoritative parent/component and geographic associations, never identity merges."""
    relations = {}
    def relate(left, right, reason):
        if left != right:
            relations[tuple(sorted((left, right)))] = reason
    for key in runtime_rows:
        identity = key.removeprefix("runtime:")
        if identity.startswith("achievement:"):
            parent = identity.removeprefix("achievement:").split("/", 1)[0]
            p = catalogue.get("curated:" + parent)
            if p is None and parent.startswith("unesco-"):
                p = catalogue.get("unesco:" + parent[7:])
            if p is not None:
                relate(identity, p.identity, "Published achievement belongs to this parent")
        elif identity.startswith("component:"):
            ref = identity.removeprefix("component:").split("-", 1)[0]
            relate(identity, "unesco:" + ref, "Declared serial-property component")
    related_file = directory / "unesco-curated-related.tsv"
    if related_file.exists():
        for row in tsv(related_file):
            left = catalogue.get("curated:" + row["slug"])
            right = catalogue.get("unesco:" + row["unesco_ref"])
            if left is None or right is None or left.identity == right.identity:
                raise ValueError(f"Invalid non-identity UNESCO association: {row}")
            relate(left.identity, right.identity, "Reviewed geographic UNESCO association, not identity")
    return relations


def reviewed_child_runtime_relations(root, runtime, resolved, relations):
    """Reuse reviewed child links, not a name/proximity inference."""
    pairs = {}
    runtime_rows, runtime_points = runtime
    for row in tsv(root / "subattraction-links.tsv"):
        mode, child, ref = row["resolution"], row["child_id"], row["existing_ref"]
        if mode not in {"REUSE_ACHIEVEMENT", "RELATED_ACHIEVEMENT", "REUSE_UNESCO_COMPONENT"}:
            continue
        target = "runtime:" + ("component:" if mode == "REUSE_UNESCO_COMPONENT" else "achievement:") + ref
        if target not in runtime_rows:
            raise ValueError(f"Unknown reviewed production reference: {target}")
        pairs[tuple(sorted((child, target)))] = row["reason"]
        # A reviewed exact achievement may reuse the pin of an official component.
        # The component is a geometry, not an independently confirmed achievement.
        child_point, target_point = resolved.get(child), runtime_points.get(target)
        if (mode == "REUSE_ACHIEVEMENT" and child_point and target_point
                and child_point.identity.startswith("component:")
                and (child_point.latitude, child_point.longitude) ==
                    (target_point.latitude, target_point.longitude)):
            property_ref = child_point.identity.removeprefix("component:").split("-", 1)[0]
            parent = "unesco:" + property_ref
            if tuple(sorted((target_point.identity, parent))) in relations:
                relations[tuple(sorted((child_point.identity, target_point.identity)))] = row["reason"]
    return pairs


def audit(pool, shortlist, resolved, approvals, aliases, children, decisions, runtime=None, runtime_relations=None,
          reviewed_runtime_pairs=None, reviewed_identities=None):
    selected = set(shortlist)
    pool_size, resolved_pool = len(pool), len(resolved)
    runtime_rows, runtime_points = runtime or ({}, {})
    if pool.keys() & runtime_rows.keys():
        raise ValueError("Runtime IDs collide with nomination IDs")
    runtime_ids = set(runtime_rows)
    pool = pool | runtime_rows
    resolved = resolved | runtime_points
    runtime_relations = runtime_relations or {}
    reviewed_runtime_pairs = reviewed_runtime_pairs or {}
    identities = {key: record_identity(key, resolved) for key in pool}
    fingerprints = record_fingerprints(pool, resolved)
    # Reuse an explicit production decision for a direct canonical nomination
    # mirror (not arbitrary nearby names or representative component anchors).
    mirrored_records = {}
    for key in pool.keys() - runtime_ids:
        target = ("runtime:" + reviewed_identities[key] if reviewed_identities and key in reviewed_identities
                  else "runtime:curated:" + key)
        if target not in runtime_ids and re.fullmatch(r"unesco-[0-9]+", key):
            target = "runtime:unesco:" + key[7:]
        if target in runtime_ids and identities[key] == identities[target]:
            mirrored_records[key] = target
    signals = defaultdict(set)
    distances = {}
    groups = defaultdict(set)
    name_tokens = defaultdict(set)
    for key, row in pool.items():
        labels = [row[1], *row[5].split("|")]
        if key.startswith("runtime:component:") and row[1] == key.removeprefix("runtime:"):
            labels = []
        for label in labels:
            if normalized(label):
                groups[("exact_name", normalized(label))].add(key)
            words = tokens(label)
            if words:
                groups[("same_name_tokens", tuple(sorted(words)))].add(key)
                name_tokens[key].add(words)
        for source in (row[4], resolved[key].source if key in resolved else ""):
            entity = entity_source(source)
            if entity:
                groups[("shared_property_source" if entity.startswith("unesco-property:")
                        else "shared_entity_source", entity)].add(key)
        if key in resolved:
            groups[("same_catalogue_identity", identities[key])].add(key)
            groups[("shared_coordinate_anchor", resolved[key].identity)].add(key)
    for (signal, _), ids in groups.items():
        for left, right in combinations(sorted(ids), 2):
            # Name homonyms anywhere are useful in the selected list, but avoid
            # flooding the reserve-only queue with unrelated global names.
            overlap = set(pool[left][2].split("|")) & set(pool[right][2].split("|"))
            if signal.startswith(("exact_name", "same_name")) and not overlap and not (
                    left in selected and right in selected):
                continue
            signals[left, right].add(signal)
    for left, right, metres in proximity_pairs(resolved, RADII[-1]):
        pair = left, right
        distances[pair] = metres
        signals[pair].add("within_20km")
        if metres <= RADII[1]:
            signals[pair].add("within_10km")
        if metres <= RADII[0]:
            signals[pair].add("within_5km")
        if metres <= 100:
            signals[pair].add("within_100m")
        left_words = name_tokens[left]
        right_words = name_tokens[right]
        if any(len(a & b) >= 1 and len(a & b) / len(a | b) >= .5
               for a in left_words for b in right_words):
            signals[pair].add("similar_name")
    # An explicit existing runtime milestone or UNESCO component is a scope-review
    # signal even outside 20 km. It is not proof of equal physical identity.
    by_identity = defaultdict(set)
    for key, p in resolved.items():
        by_identity[p.identity].add(key)
    for key, p in resolved.items():
        parent_ids = set()
        if p.identity.startswith("achievement:"):
            parent = p.identity.removeprefix("achievement:").split("/", 1)[0]
            if parent in pool:
                parent_ids.add(parent)
            parent_ids.update(by_identity.get("curated:" + parent, ()))
            runtime_parent = "runtime:curated:" + parent
            if runtime_parent in runtime_ids:
                parent_ids.add(runtime_parent)
            if parent.startswith("unesco-"):
                parent_ids.update(by_identity.get("unesco:" + parent[7:], ()))
            signal = "runtime_parent_candidate"
        elif p.identity.startswith("component:"):
            ref = p.identity.removeprefix("component:").split("-", 1)[0]
            parent = "unesco-" + ref
            if parent in pool:
                parent_ids.add(parent)
            parent_ids.update(by_identity.get("unesco:" + ref, ()))
            signal = "property_component"
        else:
            continue
        for parent in parent_ids - {key}:
            signals[tuple(sorted((key, parent)))].add(signal)
    # Unpinned production milestones still have an explicit parent relationship.
    for key in runtime_ids - runtime_points.keys():
        if key.startswith("runtime:achievement:"):
            parent = key.removeprefix("runtime:achievement:").split("/", 1)[0]
            parent_key = ("runtime:unesco:" + parent[7:] if parent.startswith("unesco-")
                          else "runtime:curated:" + parent)
            if parent_key in runtime_ids:
                signals[tuple(sorted((key, parent_key)))].add("runtime_parent_candidate")
    for pair in set(approvals) | set(children) | set(decisions) | set(reviewed_runtime_pairs):
        signals[pair]  # retain prior decisions even outside the radius
    # Apply reviewed production decisions even to distant direct nomination mirrors.
    mirrors = defaultdict(set)
    for nomination, target in mirrored_records.items():
        mirrors[target].add(nomination)
    for left, right in decisions:
        if left in runtime_ids and right in runtime_ids:
            for a in mirrors[left] | {left}:
                for b in mirrors[right] | {right}:
                    signals[tuple(sorted((a, b)))].add("reviewed_production_pair")
    alias_groups = defaultdict(list)
    for key, canonical in aliases.items():
        alias_groups[canonical].append(key)
    for ids in alias_groups.values():
        for pair in combinations(sorted(ids), 2):
            signals[pair].add("reviewed_alias_group")
    results = []
    radius_counts = {str(r // 1000): Counter() for r in RADII}
    runtime_radius_counts = {scope: {str(r // 1000): Counter() for r in RADII}
                             for scope in ("runtime", "runtime_research")}
    for (left, right), evidence in sorted(signals.items()):
        pair = left, right
        both = left in selected and right in selected
        runtime_count = int(left in runtime_ids) + int(right in runtime_ids)
        if runtime_count and identities[left] == identities[right]:
            # Known research-to-runtime or curated-to-UNESCO identity projection,
            # not a second canonical record. Contradictory decisions still fail.
            if pair in decisions:
                raise ValueError(f"Decision targets a canonical identity mirror: {pair}")
            continue
        scope = ("runtime" if runtime_count == 2 else "runtime_research" if runtime_count else
                 "shortlist" if both else "shortlist_pool" if left in selected or right in selected else "pool")
        same_experience = aliases.get(left, left) == aliases.get(right, right)
        direct_pair = tuple(sorted((mirrored_records.get(left, left), mirrored_records.get(right, right))))
        inherited = (decisions.get(direct_pair) if direct_pair != pair
                     and set(direct_pair) <= runtime_ids else None)
        explicit = decisions.get(pair, ("", ""))[0]
        structural = (reviewed_runtime_pairs.get(pair)
                      or runtime_relations.get(tuple(sorted((identities[left], identities[right]))))) if runtime_count else None
        if explicit == "DISTINCT" and (pair in children or same_experience
                                       or "same_catalogue_identity" in evidence
                                        or inherited and inherited[0] in {"DUPLICATE", "SCOPE_OVERLAP"}):
            raise ValueError(f"Contradictory distinct and duplicate/child decisions: {pair}")
        # A legacy geographic APPROVED_DISTINCT can coexist with a child link:
        # separate footprints are not the same as independent ranking slots.
        # The explicit duplicate-review ledger, however, must not contradict itself.
        if pair in children:
            decision, reason = "SUBATTRACTION", children[pair]
        elif pair in decisions:
            decision, reason = decisions[pair]
        elif same_experience:
            decision, reason = "SAME_EXPERIENCE", "Existing provisional identity group"
        elif inherited:
            decision, reason = inherited[0], "Reviewed production pair: " + inherited[1]
        elif pair in approvals:
            decision, reason = "DISTINCT", approvals[pair]
        elif structural:
            decision, reason = "RELATED", structural
        else:
            decision, reason = "PENDING", ""
        if both and decision in {"SUBATTRACTION", "SAME_EXPERIENCE", "DUPLICATE", "SCOPE_OVERLAP"}:
            raise ValueError(f"Resolved duplicate or child still occupies two shortlist slots: {pair}")
        metres = distances.get(pair)
        if both and metres is not None:
            for radius in RADII:
                if metres <= radius:
                    radius_counts[str(radius // 1000)]["total"] += 1
                    radius_counts[str(radius // 1000)]["pending" if decision == "PENDING" else "reviewed"] += 1
        if scope in runtime_radius_counts and metres is not None:
            for radius in RADII:
                if metres <= radius:
                    counts = runtime_radius_counts[scope][str(radius // 1000)]
                    counts["total"] += 1
                    counts["pending" if decision == "PENDING" else "reviewed"] += 1
        strong = {"same_catalogue_identity", "exact_name", "shared_entity_source"} & evidence
        moderate = {"same_name_tokens", "similar_name", "shared_property_source", "within_100m",
                    "runtime_parent_candidate", "property_component", "shared_coordinate_anchor"} & evidence
        priority = "HIGH" if strong else "MEDIUM" if moderate else "LOW"
        results.append({"left_id": left, "right_id": right, "left_name": pool[left][1],
                        "right_name": pool[right][1], "scope": scope,
                        "distance_m": round(metres, 2) if metres is not None else None,
                        "signals": sorted(evidence), "priority": priority,
                        "decision": decision, "reason": reason,
                        "left_fingerprint": fingerprints[left], "right_fingerprint": fingerprints[right],
                        "touches_shortlist": left in selected or right in selected})
    order = {"HIGH": 0, "MEDIUM": 1, "LOW": 2}
    scopes = {"shortlist": 0, "shortlist_pool": 1, "runtime": 2, "runtime_research": 3, "pool": 4}
    results.sort(key=lambda r: (r["decision"] != "PENDING", scopes[r["scope"]],
                                order[r["priority"]], r["distance_m"] is None,
                                r["distance_m"] or 0, r["left_id"], r["right_id"]))
    return {"pool_size": pool_size, "shortlist_size": len(selected),
            "resolved_pool": resolved_pool, "resolved_shortlist": len(selected & resolved.keys()),
            "runtime_size": len(runtime_ids), "runtime_resolved": len(runtime_points),
            "runtime_radius_counts": {scope: {r: dict(c) for r, c in counts.items()}
                                      for scope, counts in runtime_radius_counts.items()},
            "shortlist_radius_counts": {r: dict(c) for r, c in radius_counts.items()},
            "reviewed_scope_overlaps": sum(r["decision"] == "SCOPE_OVERLAP" for r in results),
            "pending_by_scope_priority": dict(sorted(Counter(
                r["scope"] + ":" + r["priority"] for r in results if r["decision"] == "PENDING").items())),
            "pairs": results}


def repository_audit(root=ROOT, catalogue_dir=CATALOGUE):
    errors, _, _, _, _ = inspect_shortlist(root)
    if errors:
        raise ValueError("; ".join(errors))
    pool = read_rows(root / "candidates.tsv") | read_rows(root / "reserve.tsv")
    shortlist = read_rows(root / "shortlist.tsv")
    catalogue = load_catalogue(catalogue_dir)
    mappings = unique_rows(root / "coordinate-mappings.tsv", "id")
    reviewed_identities = reviewed_identity_relations(root, mappings, catalogue)
    resolved = resolve(pool, catalogue, mappings, unique_rows(root / "new-coordinates.tsv", "id"),
                       reviewed_identities)
    aliases = experience_keys(pool, json.loads((root / "same-experience-review.json").read_text(encoding="utf-8")))
    children = {tuple(sorted((r["parent_id"], r["child_id"]))): r["reason"]
                for r in tsv(root / "subattraction-links.tsv")}
    runtime = runtime_candidates(catalogue_dir, catalogue, root)
    runtime_ids = production_ids(catalogue_dir, catalogue)
    if set(runtime[0]) != runtime_ids:
        raise ValueError("Production audit roster mismatch")
    fingerprints = record_fingerprints(pool | runtime[0], resolved | runtime[1])
    decisions = load_decisions(root / "duplicate-decisions.tsv", pool, runtime_ids, fingerprints)
    relations = declared_runtime_relations(catalogue_dir, catalogue, runtime[0])
    reviewed_pairs = reviewed_child_runtime_relations(root, runtime, resolved, relations)
    return audit(pool, shortlist, resolved, read_approvals(root / "approved-proximity-pairs.tsv", pool),
                 aliases, children, decisions, runtime, relations, reviewed_pairs, reviewed_identities)


def publication_conflict(r):
    return (((r["decision"] == "PENDING" and r["priority"] == "HIGH")
             or (r["decision"] == "DUPLICATE" and r["scope"] in {"runtime", "runtime_research"}))
            and (r["scope"] in {"shortlist", "shortlist_pool", "runtime"} or
                 r["scope"] == "runtime_research" and r["touches_shortlist"]))


def require_no_high_priority(report):
    pending = [r for r in report["pairs"] if publication_conflict(r)]
    if pending:
        raise ValueError(f"{len(pending)} high-priority publication duplicate candidates need review")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--summary", action="store_true", help="Omit pair details")
    parser.add_argument("--require-no-high-priority", action="store_true", help="Reject unresolved publication conflicts")
    parser.add_argument("--pending-only", action="store_true", help="Include only unresolved pairs")
    parser.add_argument("--scope", choices=("shortlist", "shortlist_pool", "pool", "runtime", "runtime_research"))
    parser.add_argument("--min-priority", choices=("HIGH", "MEDIUM", "LOW"), default="MEDIUM")
    parser.add_argument("--publication-only", action="store_true", help="Only publication blockers")
    parser.add_argument("--baseline", type=Path, help="Compare against a saved full report")
    args = parser.parse_args()
    try:
        report = repository_audit()
        if args.require_no_high_priority:
            require_no_high_priority(report)
        report["publication_blockers"] = sum(publication_conflict(r) for r in report["pairs"])
        report["pair_report_complete"] = not (args.summary or args.pending_only or args.publication_only
                                              or args.scope or args.baseline or args.min_priority != "LOW")
        report["pair_count"] = len(report["pairs"])
        if args.baseline:
            previous = json.loads(args.baseline.read_text(encoding="utf-8"))
            if (previous.get("pair_report_complete") is not True
                    or not isinstance(previous.get("pairs"), list)
                    or previous.get("pair_count") != len(previous["pairs"])):
                raise ValueError("Baseline must be a complete report; use --min-priority LOW without filters")
            old = {(r["left_id"], r["right_id"]): r for r in previous["pairs"]}
            current = {(r["left_id"], r["right_id"]): r for r in report["pairs"]}
            report["delta"] = {"added": len(current.keys() - old.keys()),
                               "removed": len(old.keys() - current.keys()),
                               "changed": sum(current[k] != old[k] for k in current.keys() & old.keys())}
            report["removed_pairs"] = [{"left_id": k[0], "right_id": k[1], "previous_decision": old[k]["decision"]}
                                       for k in sorted(old.keys() - current.keys())]
            report["pairs"] = [r for k, r in current.items() if old.get(k) != r]
        if args.summary:
            del report["pairs"]
        else:
            rank = {"HIGH": 0, "MEDIUM": 1, "LOW": 2}
            report["pairs"] = [r for r in report["pairs"]
                               if (not args.pending_only or r["decision"] == "PENDING")
                               and (not args.publication_only or publication_conflict(r))
                                and (not args.scope or r["scope"] == args.scope)
                               and (args.publication_only or rank[r["priority"]] <= rank[args.min_priority])]
        print(json.dumps(report, ensure_ascii=False, indent=2))
    except (OSError, ValueError, KeyError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
