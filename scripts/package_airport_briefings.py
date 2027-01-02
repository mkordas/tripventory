#!/usr/bin/env python3
"""Deterministically package validated Airport Briefing v1 records into backend shards (<512 KB)."""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parent.parent
RESEARCH_DIR = REPO_ROOT / "docs/research/airport-knowledge/v1"
WITHHELD_TSV = REPO_ROOT / "docs/research/airport-knowledge/withheld-identities.tsv"
OUTPUT_DIR = REPO_ROOT / "backend/src/main/resources/catalogue/airport-briefing"
MAX_SHARD_BYTES = 480 * 1024  # Safe margin below the 512 KB repository limit.
NON_RECORD_JSON_NAMES = {"pilot-scenarios.json", "scope-manifest.json"}


def load_withheld(path: Path = WITHHELD_TSV) -> set[str]:
    result: set[str] = set()
    for line in path.read_text(encoding="utf-8").splitlines()[1:]:
        if line.strip():
            result.add(line.split("\t")[0])
    return result


def package(research_dir: Path = RESEARCH_DIR, output_dir: Path = OUTPUT_DIR) -> dict[str, Any]:
    withheld = load_withheld()
    output_dir.mkdir(parents=True, exist_ok=True)
    for old in output_dir.glob("*.json"):
        old.unlink()

    records: dict[str, dict[str, Any]] = {}
    for p in sorted(research_dir.rglob("*.json")):
        if p.name in NON_RECORD_JSON_NAMES:
            continue
        doc = json.loads(p.read_text(encoding="utf-8"))
        iata = doc.get("iata")
        if not iata or iata in withheld:
            continue
        records[iata] = doc

    shards: list[dict[str, Any]] = []
    airport_index: dict[str, dict[str, str]] = {}
    current_chunk: dict[str, dict[str, Any]] = {}
    current_bytes = 2
    shard_idx = 1

    def flush_chunk() -> None:
        nonlocal shard_idx, current_chunk, current_bytes
        if not current_chunk:
            return
        shard_name = f"briefings-{shard_idx:03d}.json"
        payload = json.dumps({"schemaVersion": "1", "airports": current_chunk}, separators=(",", ":"), sort_keys=True, ensure_ascii=False)
        raw = payload.encode("utf-8")
        if len(raw) > 512 * 1024:
            raise ValueError(f"Shard {shard_name} exceeds 512 KB ({len(raw)} bytes)")
        (output_dir / shard_name).write_bytes(raw)
        sha256 = hashlib.sha256(raw).hexdigest()
        shards.append({
            "file": shard_name,
            "sizeBytes": len(raw),
            "sha256": sha256,
            "count": len(current_chunk),
        })
        for iata, rec in current_chunk.items():
            airport_index[iata] = {"shard": shard_name, "airportId": rec["airportId"]}
        shard_idx += 1
        current_chunk = {}
        current_bytes = 2

    for iata in sorted(records):
        rec = records[iata]
        entry_raw = json.dumps({iata: rec}, separators=(",", ":"), sort_keys=True, ensure_ascii=False).encode("utf-8")
        entry_len = len(entry_raw) + 1
        if current_chunk and current_bytes + entry_len > MAX_SHARD_BYTES:
            flush_chunk()
        current_chunk[iata] = rec
        current_bytes += entry_len
    flush_chunk()

    version_hash = hashlib.sha256(
        "|".join(f"{s['file']}:{s['sha256']}" for s in shards).encode("utf-8")
    ).hexdigest()[:16]

    manifest = {
        "schemaVersion": "1",
        "catalogueVersion": f"v1-{version_hash}",
        "totalAirports": len(airport_index),
        "shards": shards,
        "airports": dict(sorted(airport_index.items())),
    }
    manifest_bytes = json.dumps(manifest, separators=(",", ":"), sort_keys=True, ensure_ascii=False).encode("utf-8")
    if len(manifest_bytes) > 512 * 1024:
        raise ValueError(f"manifest.json exceeds 512 KB ({len(manifest_bytes)} bytes)")
    (output_dir / "manifest.json").write_bytes(manifest_bytes)
    return manifest


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--research-dir", type=Path, default=RESEARCH_DIR)
    parser.add_argument("--output-dir", type=Path, default=OUTPUT_DIR)
    args = parser.parse_args()
    manifest = package(args.research_dir, args.output_dir)
    print(f"Packaged {manifest['totalAirports']} airports into {len(manifest['shards'])} shard(s), version={manifest['catalogueVersion']}")
    for s in manifest["shards"]:
        print(f"  - {s['file']}: {s['count']} airports, {s['sizeBytes']} bytes")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
