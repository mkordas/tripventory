#!/usr/bin/env python3
"""Read-only, deterministic discovery queue. A proposal is never a coordinate mapping."""
import argparse
from collections import defaultdict, Counter
import json
from pathlib import Path
import re
import sys
import unicodedata

from audit_coordinates import ROOT, CATALOGUE, load_catalogue, resolve, tsv, unique_rows
from validate import read_rows


def norm(value):
    value = unicodedata.normalize("NFKD", value.casefold())
    value = "".join(c for c in value if not unicodedata.combining(c))
    return " ".join(re.findall(r"[^\W_]+", value, re.UNICODE))


def labels(path, suffix):
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.startswith(("#", "!")) or "=" not in line:
            continue
        key, value = line.split("=", 1)
        if key.endswith(suffix) and value.strip():
            yield key[:-len(suffix)], value.strip()


def build_index(directory, catalogue, repo_root):
    names = defaultdict(set)
    sources = defaultdict(set)
    def add(target, label, provenance):
        if target in catalogue and norm(label):
            names[target].add(norm(label))
            sources[target].add(provenance)
    for folder, suffix, prefix in ((directory.parent / "sets-i18n", ".name", "curated:"),
                                   (directory / "unesco-i18n", ".name", "unesco:"),
                                   (directory.parent / "attraction-achievements-i18n", ".title", "achievement:")):
        for path in sorted(folder.glob("*.properties")):
            for key, label in labels(path, suffix):
                if prefix == "unesco:":
                    if not key.startswith("unesco."):
                        continue
                    key = key[7:]
                elif prefix == "achievement:":
                    key = key.replace(".", "/", 1)
                add(prefix + key, label, path.name + ":" + prefix)
    for target in catalogue:
        if target.startswith("curated:"):
            add(target, target.split(":", 1)[1].replace("-", " "), "canonical slug")
    # Art research supplies named component leads, not an authoritative name catalogue.
    component_file = repo_root / "scripts/serial-component-candidates.json"
    if component_file.exists():
        for row in json.loads(component_file.read_text(encoding="utf-8")).values():
            key = row.get("component_ref", "")
            label = row.get("representative_component", "")
            if key and label:
                add("component:" + key, re.sub(r"\s*\(" + re.escape(key) + r"\)$", "", label),
                    "serial-component art research (review required)")
    reviewed_names = repo_root / "docs/research/top-1000/unesco-component-names.tsv"
    if reviewed_names.exists():
        for row in tsv(reviewed_names, ("component_ref", "source_component_ref", "name", "source")):
            target = "component:" + row["component_ref"]
            if target not in catalogue or not row["name"] or not row["source_component_ref"]:
                raise ValueError(f"Unknown or unnamed reviewed component: {target}")
            add(target, row["name"], row["source"])
    qids = {r["wikidata_id"]: "unesco:" + r["unesco_ref"] for r in tsv(directory / "unesco-sites.tsv")
            if r["wikidata_id"]}
    return names, sources, qids


def propose(pool, shortlist, catalogue, resolved, names, sources, qids):
    exact, tokens = defaultdict(set), defaultdict(set)
    for target, variants in names.items():
        for label in variants:
            exact[label].add(target)
            for token in label.split():
                if len(token) >= 3:
                    tokens[token].add(target)
    result = []
    for key in sorted(set(shortlist) - set(resolved)):
        row = pool[key]
        countries = frozenset(row[2].split("|"))
        variants = {norm(v) for v in [row[1], *row[5].split("|")]} - {""}
        hits = {}
        def offer(target, score, method):
            point = catalogue.get(target)
            if point is None or not (countries == point.countries or
                    (target.startswith("component:") and countries <= point.countries)):
                return
            previous = hits.get(target)
            if previous is None or score > previous[0]:
                hits[target] = (score, method)
        for label in variants:
            for target in exact.get(label, ()):
                offer(target, 100, "exact name or alias")
        m = re.fullmatch(r"https://whc\.unesco\.org/(?:[a-z]+/)?list/(\d+)/?", row[4])
        if m:
            offer("unesco:" + m.group(1), 95, "linked property; verify scope")
        m = re.fullmatch(r"https://www\.wikidata\.org/(?:wiki|entity)/(Q\d+)/?", row[4])
        if m and m.group(1) in qids:
            offer(qids[m.group(1)], 98, "linked Wikidata identity; verify scope")
        for label in variants:
            a = set(label.split())
            candidates = set().union(*(tokens.get(t, set()) for t in a))
            for target in candidates:
                for other in names[target]:
                    z = set(other.split())
                    shared = a & z
                    if not shared or len(shared) < 2:
                        continue
                    score = round(80 * len(shared) / len(a | z))
                    if score >= 40:
                        offer(target, score, "token overlap; verify identity")
        ordered = sorted(hits.items(), key=lambda item: (-item[1][0], item[0]))
        result.append({"id": key, "name": row[1], "countries": row[2],
                       "source": row[4], "candidates": [
                           {"target": t, "score": sc, "method": method,
                            "labels": sorted(names.get(t, ())),
                            "provenance": sorted(sources.get(t, ()))}
                           for t, (sc, method) in ordered[:8]],
                       "external_search_needed": not bool(ordered)})
    return result


def repository_queue(root=ROOT, directory=CATALOGUE):
    candidates, reserve, shortlist = (read_rows(root / n) for n in
                                     ("candidates.tsv", "reserve.tsv", "shortlist.tsv"))
    pool = candidates | reserve
    catalogue = load_catalogue(directory)
    mappings = unique_rows(root / "coordinate-mappings.tsv", "id")
    additions = unique_rows(root / "new-coordinates.tsv", "id")
    resolved = resolve(pool, catalogue, mappings, additions)
    names, sources, qids = build_index(directory, catalogue, root.parents[2])
    queue = propose(pool, shortlist, catalogue, resolved, names, sources, qids)
    counts = Counter("external" if r["external_search_needed"] else "internal_review" for r in queue)
    return {"selected": len(shortlist), "resolved": len(set(shortlist) & set(resolved)),
            "indexed_targets": len(names), "queue_counts": dict(sorted(counts.items())), "queue": queue}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--summary", action="store_true")
    args = parser.parse_args()
    report = repository_queue()
    if args.summary:
        report.pop("queue")
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
