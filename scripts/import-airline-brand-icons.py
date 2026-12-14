#!/usr/bin/env python3
"""Regenerate the bounded, reviewed flight-page icon pack from a pinned local checkout."""
import argparse
import csv
import hashlib
import pathlib
import re
import subprocess
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[1]
PIN = "3aba8178fd7da444dd0652a852655c4373efbd0b"
MANIFEST = ROOT / "catalogue-art/airlines/soaring-symbols.tsv"
OUTPUT = ROOT / "composeApp/src/commonMain/composeResources/files/catalogue/airline-brand-icons.tsv"
NS = "{http://www.w3.org/2000/svg}"


def generate(checkout):
    revision = subprocess.check_output(
        ["git", "-C", str(checkout), "rev-parse", "HEAD"], text=True
    ).strip()
    if revision != PIN:
        raise ValueError(f"Expected Soaring Symbols {PIN}; got {revision}")
    result = ["code\tfirst_year\tviewport\tfill\tfill_rule\tpath"]
    seen = set()
    with MANIFEST.open(encoding="utf-8", newline="") as stream:
        for entry in csv.DictReader(stream, delimiter="\t"):
            code, slug, asset = entry["code"], entry["slug"], entry["asset"]
            year = int(entry["first_year"])
            if (not re.fullmatch(r"[A-Z0-9]{2}", code) or code in seen
                    or not re.fullmatch(r"[a-z0-9-]+", slug)
                    or asset not in {"icon.svg", "logo.svg"}
                    or not 1900 <= year <= 2200
                    or not entry["rights_evidence"].startswith("https://")):
                raise ValueError(f"Invalid manifest entry {code}")
            seen.add(code)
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
                result.append(f"{code}\t{year}\t{viewport}\t{fill}\t{rule}\t{path}")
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
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    data = generate(args.checkout)
    if args.check:
        if OUTPUT.read_bytes() != data:
            raise SystemExit("Generated pack differs; review manifest and regenerate")
    else:
        OUTPUT.write_bytes(data)


if __name__ == "__main__":
    main()
