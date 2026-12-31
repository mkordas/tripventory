#!/usr/bin/env python3
"""Validate the manual catalogue-to-source mapping and legal register."""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CATALOGUE = ROOT / "backend/src/main/resources/catalogue"
ATTRIBUTIONS = (
    ROOT / "composeApp/src/commonMain/composeResources/files/legal/attributions.json"
)
DATA_SOURCES_MD = ROOT / "docs/legal/DATA_SOURCES.md"
HEADER_REFS = CATALOGUE / "data-source-header-refs.tsv"
REQUIRED_SOURCE_KEYS = ("id", "name", "license", "sourceUrl", "attribution", "shownIn")
NAMED_HEADER_SOURCES = {
    "airport-passengers.tsv": ("aci_world", re.compile(r"\bACI World\b", re.IGNORECASE)),
    "country-classifications.properties": ("geonames", re.compile(r"\bGeoNames\b", re.IGNORECASE)),
}


def load_header_refs():
    rows = []
    for line in HEADER_REFS.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        if line.startswith("source_id\t"):
            continue
        source_id, rel_path = line.split("\t", 1)
        rows.append((source_id.strip(), rel_path.strip()))
    return rows


def missing_named_header_refs(catalogue, known_refs):
    for rel_path, (source_id, marker) in NAMED_HEADER_SOURCES.items():
        path = catalogue / rel_path
        if not path.is_file():
            continue
        with path.open(encoding="utf-8") as handle:
            for line in handle:
                if not line.strip():
                    continue
                if not line.lstrip().startswith("#"):
                    break
                if marker.search(line) and (source_id, rel_path) not in known_refs:
                    yield f"catalogue header names `{source_id}` without a reference: {rel_path}"
                    break


def section_present(markdown: str, source_id: str) -> bool:
    pattern = re.compile(rf"^###\s+`{re.escape(source_id)}`\s*$", re.MULTILINE)
    return bool(pattern.search(markdown))


def main() -> int:
    failed = []
    if not ATTRIBUTIONS.is_file():
        failed.append(f"missing register: {ATTRIBUTIONS}")
        print_register_errors(failed)
        return 1
    if not DATA_SOURCES_MD.is_file():
        failed.append(f"missing human register: {DATA_SOURCES_MD}")
        print_register_errors(failed)
        return 1
    if not HEADER_REFS.is_file():
        failed.append(f"missing catalogue header map: {HEADER_REFS}")
        print_register_errors(failed)
        return 1

    register = json.loads(ATTRIBUTIONS.read_text(encoding="utf-8"))
    source_rows = register.get("sources", [])
    sources = {}
    if not source_rows:
        failed.append("attributions.json sources must not be empty")
    for item in source_rows:
        source_id = item.get("id")
        if not isinstance(source_id, str) or not source_id.strip():
            failed.append("attributions.json source missing a valid id")
            continue
        if source_id in sources:
            failed.append(f"duplicate attributions.json source `{source_id}`")
            continue
        sources[source_id] = item
    markdown = DATA_SOURCES_MD.read_text(encoding="utf-8")

    for source_id, item in sources.items():
        for key in REQUIRED_SOURCE_KEYS:
            if key not in item or item[key] in (None, "", []):
                failed.append(f"attributions.json source `{source_id}` missing `{key}`")
        if not section_present(markdown, source_id):
            failed.append(f"DATA_SOURCES.md missing section ### `{source_id}`")

    blockers = register.get("releaseBlockers", [])
    unesco_blocker = [
        b for b in blockers if b.get("dataDoctorCode") == "UNESCO_LICENSE_REVIEW"
    ]
    if len(unesco_blocker) != 1:
        failed.append("attributions.json must contain exactly one UNESCO_LICENSE_REVIEW release blocker")
    elif unesco_blocker[0].get("status") == "OWNER_APPROVED_PENDING_VERIFICATION":
        if (unesco_blocker[0].get("ownerDecisionRef") != "docs/legal/DATA_SOURCES.md#unesco-distribution"
                or "## UNESCO distribution" not in DATA_SOURCES_MD.read_text(encoding="utf-8")):
            failed.append("UNESCO conditional approval needs a documented distribution decision")
        for key in ("unesco_datahub", "unesco_cc"):
            if sources.get(key, {}).get("licenseUrl") != "https://creativecommons.org/licenses/by-sa/4.0/":
                failed.append(f"{key} must link to CC BY-SA 4.0")
    elif unesco_blocker[0].get("status") != "PENDING_OWNER_DECISION":
        failed.append("UNESCO release blocker cannot be cleared without distribution verification")

    header_refs = load_header_refs()
    if not header_refs:
        failed.append("catalogue header map must not be empty")
    seen_refs = set()
    for source_id, rel_path in header_refs:
        if (source_id, rel_path) in seen_refs:
            failed.append(f"duplicate catalogue header reference `{source_id}`: {rel_path}")
            continue
        seen_refs.add((source_id, rel_path))
        catalogue_file = CATALOGUE / rel_path
        if not catalogue_file.is_file():
            failed.append(f"catalogue file missing for `{source_id}`: {rel_path}")
            continue
        if source_id not in sources:
            failed.append(f"catalogue header source `{source_id}` ({rel_path}) not in attributions.json")

    failed.extend(missing_named_header_refs(CATALOGUE, seen_refs))

    if failed:
        print_register_errors(failed)
        return 1
    print(
        f"OK {len(sources)} register rows; "
        f"{len(header_refs)} catalogue header refs; UNESCO blocker documented"
    )
    return 0


def print_register_errors(messages: list[str]) -> None:
    for message in messages:
        print(f"FAILED {message}", file=sys.stderr)


if __name__ == "__main__":
    sys.exit(main())