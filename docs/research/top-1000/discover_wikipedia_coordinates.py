#!/usr/bin/env python3
"""Read-only batch fallback using Wikipedia primary GeoData coordinates."""
import argparse
import hashlib
import json
import math
from pathlib import Path
import sys
import time
from urllib.parse import urlencode
from urllib.request import Request, urlopen

from audit_coordinates import ROOT, CATALOGUE, load_catalogue, resolve, unique_rows, tsv
from validate import read_rows

API = "https://en.wikipedia.org/w/api.php"


class WikipediaClient:
    def __init__(self, cache, user_agent):
        self.cache = cache
        self.user_agent = user_agent

    def get(self, **params):
        query = urlencode(sorted({**params, "format": "json", "formatversion": 2, "maxlag": 5}.items()))
        path = self.cache / (hashlib.sha256(query.encode()).hexdigest() + ".json")
        if path.exists():
            return json.loads(path.read_text(encoding="utf-8"))
        time.sleep(1)
        request = Request(API + "?" + query, headers={"User-Agent": self.user_agent, "Accept": "application/json"})
        with urlopen(request, timeout=30) as response:
            payload = json.load(response)
        if "error" in payload:
            raise ValueError(f"Wikipedia error: {payload['error']}")
        self.cache.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
        return payload


def page_candidates(rows, payload):
    """Follow API-provided redirects, never invent a mapping to a nearby page."""
    q = payload.get("query", {})
    redirects = {r["from"]: r for r in q.get("normalized", []) + q.get("redirects", [])}
    pages = {p["title"]: p for p in q.get("pages", [])}
    for key, row in rows:
        title = row[1].replace("_", " ")
        seen = set()
        fragment = None
        while title in redirects and title not in seen:
            seen.add(title)
            redirect = redirects[title]
            title = redirect["to"]
            fragment = redirect.get("tofragment") or fragment
        if fragment:
            # Article-primary coordinates and QIDs describe the whole target,
            # not necessarily the section the nominated attraction redirected to.
            yield {"id": key, "name": row[1], "countries": row[2],
                   "title": title, "section": fragment, "qid": None,
                   "coordinates": [], "status": "SECTION_REDIRECT_REVIEW"}
            continue
        p = pages.get(title, {})
        coords = []
        props = p.get("pageprops", {})
        if not p.get("missing") and "disambiguation" not in props and p.get("ns") == 0:
            for c in p.get("coordinates", []):
                lat, lon = c.get("lat"), c.get("lon")
                if c.get("globe") != "earth" or c.get("primary") is not True:
                    continue
                if not isinstance(lat, (float, int)) or not isinstance(lon, (float, int)):
                    continue
                if not (math.isfinite(lat) and math.isfinite(lon) and -90 <= lat <= 90 and -180 <= lon <= 180):
                    continue
                coords.append({"lat": lat, "lon": lon, "country": c.get("country"), "type": c.get("type")})
        yield {"id": key, "name": row[1], "countries": row[2],
               "title": title, "qid": props.get("wikibase_item"),
               "description": p.get("description", ""), "coordinates": coords,
               "source": f"https://en.wikipedia.org/?curid={p['pageid']}" if p.get("pageid", 0) > 0 else None,
               "status": "REVIEW_REQUIRED" if coords else "NO_PRIMARY_POINT"}


def discover(client, rows):
    result = []
    for start in range(0, len(rows), 20):
        chunk = rows[start:start + 20]
        titles = [r[1].replace("_", " ") for _, r in chunk if "|" not in r[1]]
        try:
            payload = client.get(action="query", prop="coordinates|pageprops|description",
                                 titles="|".join(titles), redirects=1, coprimary="primary",
                                 coprop="globe|type|country|region", colimit=50)
        except (OSError, ValueError) as exc:
            print(f"Wikipedia batch {start}: {exc}", file=sys.stderr)
            # Do not keep requesting an overloaded provider.
            for key, row in rows[start:]:
                result.append({"id": key, "name": row[1], "countries": row[2],
                               "coordinates": [], "status": "PROVIDER_UNAVAILABLE"})
            break
        result.extend(page_candidates(chunk, payload))
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--batch", required=True, type=Path)
    parser.add_argument("--cache", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--user-agent", required=True)
    args = parser.parse_args()
    ids = json.loads(args.batch.read_text(encoding="utf-8"))["nomination_ids"]
    if not 1 <= len(ids) <= 200 or len(set(ids)) != len(ids):
        parser.error("Expected up to 200 unique IDs")
    shortlist = read_rows(ROOT / "shortlist.tsv")
    pool = read_rows(ROOT / "candidates.tsv") | read_rows(ROOT / "reserve.tsv")
    if not set(ids) <= shortlist.keys():
        parser.error("Unknown shortlist ID")
    catalogue = load_catalogue(CATALOGUE)
    resolved = resolve(pool, catalogue, unique_rows(ROOT / "coordinate-mappings.tsv", "id"),
                       unique_rows(ROOT / "new-coordinates.tsv", "id"))
    rows = [(key, shortlist[key]) for key in ids if key not in resolved]
    result = discover(WikipediaClient(args.cache, args.user_agent), rows)
    known = {}
    for row in tsv(CATALOGUE / "unesco-sites.tsv"):
        if row["wikidata_id"]:
            known.setdefault(row["wikidata_id"], []).append("unesco:" + row["unesco_ref"])
    for row in result:
        row["existing_refs"] = known.get(row.get("qid"), [])
        if row["existing_refs"]:
            row["coordinates"] = []
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("Wikipedia groups:", len(result))
    for row in result:
        if row["coordinates"] or row["existing_refs"]:
            print("WIKI_CANDIDATE " + json.dumps(row, ensure_ascii=False))


if __name__ == "__main__":
    main()
