#!/usr/bin/env python3
"""Read-only Wikidata P18/Commons photo discovery for explicit verified entity mappings.

Outputs candidates, not an approved image registry. No binary downloads or runtime use.
Run with a small reviewed QID list and a real contact in the User-Agent.
"""
import argparse
import json
import re
from urllib.parse import urlencode
from urllib.request import Request, urlopen

COMMONS = "https://commons.wikimedia.org/w/api.php"
WIKIDATA = "https://www.wikidata.org/w/api.php"
LICENSES = frozenset({"CC0", "Public domain", "CC BY 4.0", "CC BY-SA 4.0",
                      "CC BY 3.0", "CC BY-SA 3.0", "CC BY 2.0", "CC BY-SA 2.0"})

def fetch(url, params, agent):
    request = Request(url + "?" + urlencode({**params, "format": "json"}), headers={"User-Agent": agent})
    with urlopen(request, timeout=20) as response:
        return json.load(response)

def discover(qid, agent):
    if not re.fullmatch(r"Q[1-9][0-9]*", qid):
        raise ValueError("Invalid reviewed Wikidata QID")
    entity = fetch(WIKIDATA, {"action": "wbgetentities", "ids": qid, "props": "claims"}, agent)
    claims = entity.get("entities", {}).get(qid, {}).get("claims", {}).get("P18", [])
    for claim in claims:
        if claim.get("rank") == "deprecated":
            continue
        filename = claim.get("mainsnak", {}).get("datavalue", {}).get("value")
        if not isinstance(filename, str):
            continue
        data = fetch(COMMONS, {"action":"query","titles":"File:" + filename,
                    "prop":"imageinfo","iiprop":"url|mime|sha1|extmetadata","iiurlwidth":768}, agent)
        for page in data.get("query", {}).get("pages", {}).values():
            for image in page.get("imageinfo", []):
                metadata = image.get("extmetadata", {})
                def field(key):
                    return metadata.get(key, {}).get("value", "")
                license_name = field("LicenseShortName")
                if license_name not in LICENSES or image.get("mime") not in {"image/jpeg","image/png","image/webp"}:
                    continue
                if not all([image.get("descriptionurl"), image.get("sha1"), field("Artist"), field("LicenseUrl")]):
                    continue
                yield {"qid": qid, "filename": filename, "source": image["descriptionurl"],
                       "artist_raw_html": field("Artist"), "license": license_name,
                       "license_url": field("LicenseUrl"), "sha1": image["sha1"],
                       "status":"REVIEW_REQUIRED", "thumbnail":image.get("thumburl")}

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--contact", required=True, help="Real contact for provider User-Agent")
    parser.add_argument("qids", nargs="+")
    args = parser.parse_args()
    if len(args.qids) > 25:
        parser.error("Use bounded batches of at most 25 verified QIDs")
    agent = "TripventoryPhotoResearch/0.1 (" + args.contact + ")"
    for qid in dict.fromkeys(args.qids):
        for candidate in discover(qid, agent):
            print(json.dumps(candidate, ensure_ascii=False))

if __name__ == "__main__":
    main()
