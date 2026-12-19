#!/usr/bin/env python3
"""Read one TV-890 batch from local Git state; do not approve art or run any gates."""
import argparse
import csv
import json
from pathlib import Path
import re
import runpy
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
GUIDE = "docs/explore-art/GOLDEN_SET_EXECUTION.md"
BACKLOG = "docs/implementation/NEXT_BACKLOG.md"
DRAFT = "docs/explore-art/golden-drafts/pilot/golden"
LOCAL_DRAFT = "build/place-art/golden-drafts/pilot/golden"
APPROVALS = "catalogue-art/places/production/owner-approved.json"
PILOT_REVIEW = "catalogue-art/pilot/COMPARISON.md"
POLICY = (
    "AGENTS.md", GUIDE, "catalogue-art/REVIEW.md", "docs/explore-art/SHARD_PLAN.md",
    "docs/architecture/EXPLORE_ARCHITECTURE.md", "docs/architecture/OWNER_DECISIONS.md",
    "scripts/generate-art-registry.py", "scripts/golden-icon-compositions.json", APPROVALS, PILOT_REVIEW,
)
MAX_BATCH = 6


def git(*args):
    return subprocess.check_output(["git", "-C", str(ROOT), *args],
                                   stderr=subprocess.DEVNULL, text=True, timeout=10).strip()


def base_file(commit, path):
    return git("show", f"{commit}:{path}")


def tsv(content):
    return csv.DictReader((line for line in content.splitlines() if not line.startswith("#")), delimiter="\t")


def ticket_section(content):
    lines = content.splitlines()
    start = next((i for i, line in enumerate(lines) if line.startswith("### TV-890 ")), None)
    if start is None:
        raise ValueError("TV-890 backlog entry is missing")
    end = next((i for i in range(start + 1, len(lines)) if lines[i].startswith("## ")), len(lines))
    end = next((i for i in range(start + 1, end) if lines[i].startswith("### ")), end)
    return lines[start:end]


def reference_library(base):
    production = [
        ("PRODUCTION", row["canonicalKey"], f"catalogue-art/places/production/{row['packKey']}.svg", row["svgGitBlob"])
        for row in json.loads(base_file(base, APPROVALS))["artwork"]
    ]
    review = base_file(base, PILOT_REVIEW).split("## Owner acceptance of pilot designs\n", 1)
    if len(review) != 2:
        raise ValueError("the owner acceptance table is missing")
    table = review[1].split("\n## ", 1)[0]
    pilot = [
        ("ACCEPTED PILOT DESIGN", label.strip(), "catalogue-art/pilot/" + path, sha)
        for label, path, sha in re.findall(
            r"(?m)^\| ([^|\n]+) \| \[`[a-z0-9-]+`\]\((concept-3/[a-z0-9-]+\.svg)\) \| `([a-f0-9]{40})` \|$",
            table,
        )
    ]
    refs = production + pilot
    if not production or not pilot or len({item[2] for item in refs}) != len(refs):
        raise ValueError("the merged reference library is incomplete or ambiguous")
    paths = [item[2] for item in refs]
    if any(not re.fullmatch(r"catalogue-art/(?:places/production|pilot/concept-3)/[a-z0-9-]+\.svg", path)
           for path in paths):
        raise ValueError("unexpected approved reference path")
    objects = {}
    for entry in git("ls-tree", "-r", "--full-tree", base, "--", *paths).splitlines():
        meta, path = entry.split("\t", 1)
        mode, kind, sha = meta.split()
        if mode == "100644" and kind == "blob":
            objects[path] = sha
    if any(objects.get(path) != sha for _, _, path, sha in refs):
        raise ValueError("merged SVG does not match the recorded owner-approved blob")
    return refs


def print_references(base, refs, with_svg):
    print("REFERENCE LIBRARY (merged, exact approved blobs; pilot design is not production evidence):")
    for tier, label, path, sha in refs:
        print(f"{tier} | {label} | {path} | {sha[:12]}")
    if with_svg:
        print("REFERENCE SVG CONTENTS (read once per authoring session):")
        for _, _, path, _ in refs:
            print(f"--- {path} ---")
            print(base_file(base, path))



def packet(opts):
    # This is the generator's fixed set, not a second list of approved keys.
    generator = runpy.run_path(str(ROOT / "scripts/generate-art-registry.py"))
    golden = generator["GOLDEN_ART_KEYS"]
    if len(set(opts.keys)) != len(opts.keys) or not set(opts.keys) <= set(golden):
        raise ValueError("use distinct canonical Golden Art keys from the manifest")
    chosen = set(opts.keys)
    head = git("rev-parse", "HEAD")
    base = git("rev-parse", "--verify", "--end-of-options", opts.base + "^{commit}")
    if opts.references_only:
        print_references(base, reference_library(base), opts.with_reference_svg)
        return 0
    fork = git("merge-base", head, base)
    print(f"TV-890 packet: {len(chosen)}/{len(golden)} keys · HEAD {head[:8]} · cached base {base[:8]}")
    if opts.planned_workflow_change or git("diff", "--name-only", fork, head, "--", ".github/workflows") or git(
        "status", "--porcelain=v1", "--untracked-files=all", "--", ".github/workflows"
    ):
        print("PUBLISH PREREQUISITE: workflow-file changes require authorized workflow-write access. "
              "Confirm with your publisher before work; no credentials inspected.")
    # Check the decision-bearing files only; unrelated main changes need not stop sketches.
    changed = git("diff", "--name-only", fork, base, "--", *POLICY).splitlines()
    if fork != base and ticket_section(base_file(fork, BACKLOG)) != ticket_section(base_file(base, BACKLOG)):
        changed.append(BACKLOG)
    if changed:
        print(f"BLOCKED: {len(changed)} Golden Art policy inputs changed on the cached base.")
        print(f"NEXT: sync the reviewed base, then read {GUIDE} before research or drawing.")
        return 2

    # Validate the approved library before advertising any row as approved.
    refs = reference_library(base)
    approved_paths = {path for _, _, path, _ in refs}
    guide = base_file(base, GUIDE)
    # A guide-only design is reusable for sketching but not explicitly owner-pinned.
    references = {
        Path(path).stem: path for path in re.findall(
            r"\(\.\./\.\./(catalogue-art/pilot/concept-3/[a-z0-9-]+\.svg)\)", guide
        )
    }
    manifest = json.loads(base_file(base, "catalogue-art/manifest.json"))
    if tuple(manifest["goldenArtKeys"]) != tuple(golden):
        raise ValueError("cached base manifest does not match the canonical Golden Art keys")
    shards = {row["art_key"]: row["shard"] for row in tsv(base_file(base, "catalogue-art/assignments.tsv"))
              if row["art_key"] in chosen}
    if set(shards) != chosen or not set(shards.values()) <= {s["shard"] for s in manifest["shards"]}:
        raise ValueError("selected Golden Art keys are missing a valid merged shard assignment")
    protected = {row["canonicalKey"] for row in json.loads(base_file(base, APPROVALS))["artwork"]}
    briefs_by_path = {}
    counts = dict(sketch=0, reuse=0, reference=0, merged_reference=0, evidence=0, missing=0, factual=0, artwork=0)
    for key in golden:
        if key not in chosen:
            continue
        shard = shards[key]
        brief_path = "catalogue-art/briefs/" + generator["shard_filename"](shard)
        if brief_path not in briefs_by_path:
            briefs_by_path[brief_path] = list(tsv(base_file(base, brief_path)))
        briefs = [r for r in briefs_by_path[brief_path] if r["art_key"] == key]
        status = briefs[0].get("brief_review_status") if len(briefs) == 1 else None
        has_svg = any((ROOT / path / (key + ".svg")).is_file() for path in
                      (DRAFT, LOCAL_DRAFT, f"catalogue-art/places/{shard}"))
        counts["factual"] += (ROOT / f"catalogue-art/reviews/{shard}/{key}.json").is_file()
        counts["artwork"] += (ROOT / f"catalogue-art/artwork-reviews/{shard}/{key}.json").is_file()
        if key in protected:
            disposition = "reuse"
        elif status not in {"DRAFT", "READY"}:
            disposition = "missing"
        elif opts.intent == "sketch" and not has_svg and key in references:
            git("cat-file", "-e", f"{base}:{references[key]}")
            disposition = "reference" if references[key] in approved_paths else "merged_reference"
        elif opts.intent == "sketch" and not has_svg:
            disposition = "sketch"
        else:
            disposition = "evidence"
        counts[disposition] += 1
        marker = {"reuse": "REUSE_APPROVED_CONTROL", "missing": "NO_MERGED_BRIEF",
                  "sketch": "SKETCH_DRAFT_ONLY", "evidence": "EVIDENCE_ONLY",
                  "reference": "REUSE_ACCEPTED_DESIGN", "merged_reference": "USE_MERGED_DESIGN_REFERENCE"}[disposition]
        reference = f" | {references[key]}" if disposition in {"reference", "merged_reference"} else ""
        print(f"{key} | {marker} | {brief_path}{reference}")

    print("BATCH: " + " ".join(f"{key}={value}" for key, value in counts.items()) +
          " (evidence counts files only, not approvals).")
    print("PROMOTION NOT AUTHORIZED BY THIS PACKET: exact owner/factual acceptance, current G1–G4 "
          f"and existing release gates still apply. See {GUIDE}.")
    if opts.intent == "promote":
        print("NEXT: verify owner and G1–G4 evidence, then run the existing golden readiness/renderer gates; "
              "this preflight cannot certify production promotion.")
        return 2
    if counts["missing"]:
        print("NEXT: establish the merged brief for missing keys before drawing them.")
        return 2
    if counts["sketch"] or counts["reference"] or counts["merged_reference"]:
        print(f"NEXT: keep the merged design references; sketch only new originals in {LOCAL_DRAFT}. "
              "Read only the selected rows. No production writes.")
    else:
        print("NEXT: reuse exact controls; open only selected draft/review files for outstanding evidence.")
    print_references(base, refs, opts.with_reference_svg)
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("keys", metavar="ART_KEY", nargs="*", help="one to six exact canonical Golden Art keys")
    parser.add_argument("--base", default="origin/main", help="locally cached reviewed base ref (no fetch)")
    parser.add_argument("--intent", choices=("sketch", "evidence", "promote"), default="sketch")
    parser.add_argument("--planned-workflow-change", action="store_true", help="surface publish prerequisite before editing")
    parser.add_argument("--references-only", action="store_true", help="List all merged owner-approved references")
    parser.add_argument("--with-reference-svg", action="store_true", help="Include exact SVG source once for authoring")
    opts = parser.parse_args()
    if opts.references_only and (opts.keys or opts.intent != "sketch" or opts.planned_workflow_change):
        parser.error("--references-only does not take a batch or workflow intent")
    if not opts.references_only and not opts.keys:
        parser.error("select an authoring batch or use --references-only")
    if len(opts.keys) > MAX_BATCH:
        parser.error(f"select at most {MAX_BATCH} keys per packet")
    try:
        return packet(opts)
    except subprocess.SubprocessError:
        print("BLOCKED: cannot compare cached base or read merged Golden Art inputs.")
        print("NEXT: verify the cached reviewed base/history and retry once; no network was used.")
        return 2
    except (OSError, KeyError, TypeError, ValueError):
        print(f"BLOCKED: Golden Art keys or cached inputs are incomplete or inconsistent; see {GUIDE}.")
        return 2


if __name__ == "__main__":
    sys.exit(main())
