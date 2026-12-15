#!/usr/bin/env python3
"""Regenerate the bounded, reviewed flight-page icon pack from a pinned local checkout."""
import argparse
import csv
import hashlib
import json
import pathlib
import re
import subprocess
import tempfile
from collections import Counter
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[1]
PIN = "3aba8178fd7da444dd0652a852655c4373efbd0b"
MANIFEST = ROOT / "catalogue-art/airlines/soaring-symbols.tsv"
OUTPUT = ROOT / "catalogue-art/airlines/airline-brand-icons.tsv"
NS = "{http://www.w3.org/2000/svg}"

CATALOGUE = ROOT / "catalogue-art/airlines/soaring-catalogue.tsv"
CATALOGUE_BLOB = "3a9ef12b019161c67fe560755b8e8f04f8e65764"
STAGE = ROOT / "build/airline-brand-review"
CATALOGUE_HEADER = (
    "slug", "name", "iata", "icao", "founded", "ceased", "brand_since",
    "mark_path", "upstream_blob", "bytes", "iata_collision", "icao_collision",
    "rights_status", "brand_guidelines",
)


def git_blob(raw):
    return hashlib.sha1(b"blob " + str(len(raw)).encode() + b"\0" + raw).hexdigest()


def read_catalogue(checkout):
    """Resolve every upstream identity, preserving explicit shared-mark relationships."""
    raw = (checkout / "airlines.json").read_bytes()
    if git_blob(raw) != CATALOGUE_BLOB:
        raise ValueError("Unexpected upstream airline metadata")
    carriers = json.loads(raw)
    by_slug = {a["slug"]: a for a in carriers}
    if len(carriers) != 233 or len(by_slug) != len(carriers):
        raise ValueError("Unexpected or duplicate carrier identities")
    for a in carriers:
        if (not re.fullmatch(r"[a-z0-9-]+", a["slug"])
                or not re.fullmatch(r"[A-Z0-9]{2}", a["iata"])
                or not re.fullmatch(r"[A-Z0-9]{3}", a["icao"])):
            raise ValueError("Invalid upstream identity")
    iata = Counter(a["iata"] for a in carriers)
    icao = Counter(a["icao"] for a in carriers)
    # Inspect the pinned Git tree instead of accepting arbitrary untracked SVG files.
    listing = subprocess.check_output(
        ["git", "-C", str(checkout), "ls-tree", "-r", "-z", PIN, "--", "airlines"],
    )
    tracked = {}
    for entry in listing.split(b"\0"):
        if entry:
            fields, name = entry.split(b"\t", 1)
            mode, kind, sha = fields.decode().split()
            if kind == "blob" and mode == "100644":
                tracked[name.decode()] = sha
    payloads = {}
    rows = ["\t".join(CATALOGUE_HEADER)]
    for a in sorted(carriers, key=lambda a: a["slug"]):
        chosen = None
        for variant in ("icon", "logo"):
            current = a
            seen = set()
            while current is not None and current["slug"] not in seen:
                seen.add(current["slug"])
                path = f'airlines/{current["slug"]}/{variant}.svg'
                if path in tracked:
                    chosen = path
                    break
                if "marks_types" in current and variant not in current["marks_types"]:
                    break
                current = by_slug.get(current.get("marks"))
            if chosen:
                break
        if not chosen:
            raise ValueError(f"No mark for {a['slug']}")
        if chosen not in payloads:
            image = (checkout / chosen).read_bytes()
            if len(image) > 1024 * 1024 or git_blob(image) != tracked[chosen]:
                raise ValueError(f"Unexpected source asset: {chosen}")
            payloads[chosen] = image
        brand = a.get("branding", {})
        row = (
            a["slug"], a["name"], a["iata"], a["icao"],
            a.get("founded", ""), a.get("ceased", ""), brand.get("since", ""),
            chosen, tracked[chosen], len(payloads[chosen]),
            "YES" if iata[a["iata"]] > 1 else "NO",
            "YES" if icao[a["icao"]] > 1 else "NO",
            "REVIEW_REQUIRED", brand.get("guidelines", ""),
        )
        fields = tuple(str(v) for v in row)
        if any(c in value for value in fields for c in "\r\n\t"):
            raise ValueError(f"Invalid catalogue field: {a['slug']}")
        rows.append("\t".join(fields))
    return ("\n".join(rows) + "\n").encode(), payloads


def identity_index(data):
    rows = list(csv.DictReader(data.decode().splitlines(), delimiter="\t"))
    by_slug = {row["slug"]: row for row in rows}
    index = ["slug\tname\tiata\ticao\tfounded\tceased\tbrand_since\tmark_sha"]
    for row in rows:
        owner = row["mark_path"].split("/")[1]
        brand_since = max(int(row["brand_since"] or 0), int(by_slug[owner]["brand_since"] or 0))
        values = [row[key] for key in ("slug", "name", "iata", "icao", "founded", "ceased")]
        index.append("\t".join((*values, str(brand_since or ""), row["upstream_blob"])))
    return ("\n".join(index) + "\n").encode()


def check_or_stage_catalogue(checkout, stage):
    data, payloads = read_catalogue(checkout)
    if CATALOGUE.read_bytes() != data:
        raise ValueError("Full catalogue differs from the pinned upstream inventory")
    identity = ROOT / "composeApp/src/commonMain/composeResources/files/catalogue/airline-brand-identities.tsv"
    if identity.read_bytes() != identity_index(data):
        raise ValueError("Runtime airline identity index differs from the catalogue")
    if stage:
        # Keep unresolved artwork out of Git and production resources.
        if STAGE.exists():
            raise ValueError(f"Remove existing review directory first: {STAGE}")
        STAGE.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=STAGE.parent) as tmp:
            directory = pathlib.Path(tmp) / "review"
            directory.mkdir()
            (directory / "catalogue.tsv").write_bytes(data)
            for relative, image in payloads.items():
                target = directory / relative
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(image)
            directory.rename(STAGE)
    print(f"Verified 233 carriers, {len(payloads)} unique SVGs, {sum(map(len, payloads.values()))} bytes")



def generate(checkout):
    revision = subprocess.check_output(
        ["git", "-C", str(checkout), "rev-parse", "HEAD"], text=True
    ).strip()
    if revision != PIN:
        raise ValueError(f"Expected Soaring Symbols {PIN}; got {revision}")
    result = ["slug\tfirst_year\tviewport\tfill\tfill_rule\tpath"]
    seen = set()
    seen_slugs = set()
    with MANIFEST.open(encoding="utf-8", newline="") as stream:
        for entry in csv.DictReader(stream, delimiter="\t"):
            code, slug, asset = entry["code"], entry["slug"], entry["asset"]
            year = int(entry["first_year"])
            if (not re.fullmatch(r"[A-Z0-9]{2}", code) or code in seen
                    or not re.fullmatch(r"[a-z0-9-]+", slug) or slug in seen_slugs
                    or asset not in {"icon.svg", "logo.svg"}
                    or not 1900 <= year <= 2200
                    or not entry["rights_evidence"].startswith("https://")):
                raise ValueError(f"Invalid manifest entry {code}")
            seen.add(code)
            seen_slugs.add(slug)
            raw = (checkout / "airlines" / slug / asset).read_bytes()
            blob = hashlib.sha1(b"blob " + str(len(raw)).encode() + b"\0" + raw).hexdigest()
            if blob != entry["upstream_blob"] or len(raw) > 65536 or b"<!" in raw:
                raise ValueError(f"Unexpected source asset for {code}")
            svg = ET.fromstring(raw)
            if (svg.tag != NS + "svg" or svg.get("viewBox") not in {"0 0 24 24", "0 0 64 64"}
                    or set(svg.attrib) - {"role", "viewBox", "fill"}):
                raise ValueError(f"Unsupported SVG root for {code}")
            viewport = svg.get("viewBox").split()[2]
            count = 0
            for element in svg:
                if element.tag == NS + "title" and not element.attrib and not len(element):
                    continue
                if (element.tag != NS + "path" or len(element)
                        or set(element.attrib) - {"d", "fill", "fill-rule"}):
                    raise ValueError(f"Unsupported SVG element for {code}")
                fill = element.get("fill", svg.get("fill", "")).lower()
                rule = element.get("fill-rule", "nonzero")
                path = element.get("d", "")
                if (not re.fullmatch(r"#[0-9a-f]{6}", fill)
                        or rule not in {"nonzero", "evenodd"}
                        or not 0 < len(path) <= 32000
                        or not re.fullmatch(r"[MmZzLlHhVvCcSsQqTtAa0-9eE+., \-]+", path)):
                    raise ValueError(f"Unsupported vector path for {code}")
                result.append(f"{slug}\t{year}\t{viewport}\t{fill}\t{rule}\t{path}")
                count += 1
            if count == 0:
                raise ValueError(f"No paths for {code}")
    data = ("\n".join(result) + "\n").encode()
    if len(data) > 512 * 1024:
        raise ValueError("Pack exceeds static data budget")
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checkout", type=pathlib.Path)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--check", action="store_true")
    mode.add_argument("--stage-all", action="store_true")
    mode.add_argument("--check-catalogue", action="store_true")
    args = parser.parse_args()
    if args.stage_all or args.check_catalogue:
        revision = subprocess.check_output(
            ["git", "-C", str(args.checkout), "rev-parse", "HEAD"], text=True
        ).strip()
        if revision != PIN:
            raise ValueError(f"Expected Soaring Symbols {PIN}; got {revision}")
        check_or_stage_catalogue(args.checkout, args.stage_all)
        return
    data = generate(args.checkout)
    if args.check:
        if OUTPUT.read_bytes() != data:
            raise SystemExit("Generated pack differs; review manifest and regenerate")
    else:
        OUTPUT.write_bytes(data)


if __name__ == "__main__":
    main()
