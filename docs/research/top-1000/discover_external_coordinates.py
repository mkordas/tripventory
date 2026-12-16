#!/usr/bin/env python3
"""Explicit, cached Wikidata candidate discovery; never writes accepted coordinates."""
import argparse
import hashlib
import json
import math
from pathlib import Path
import re
import time
from urllib.parse import urlencode
from urllib.request import Request, urlopen

from discover_coordinates import repository_queue
from audit_coordinates import CATALOGUE, tsv

API = "https://www.wikidata.org/w/api.php"
QID = re.compile(r"Q[1-9][0-9]*")


class Client:
    def __init__(self, cache, user_agent, delay=1.0, offline=False):
        self.cache = Path(cache)
        self.user_agent = user_agent
        self.delay = max(1.0, delay)
        self.offline = offline

    def get(self, **params):
        query = urlencode(sorted({**params, "format": "json", "maxlag": 5}.items()))
        path = self.cache / (hashlib.sha256(query.encode()).hexdigest() + ".json")
        if path.exists():
            return json.loads(path.read_text(encoding="utf-8"))
        if self.offline:
            raise ValueError(f"Uncached Wikidata request: {params}")
        time.sleep(self.delay)
        req = Request(API + "?" + query, headers={"User-Agent": self.user_agent, "Accept": "application/json"})
        with urlopen(req, timeout=30) as response:
            data = json.load(response)
        if "error" in data:
            raise ValueError(f"Wikidata error: {data['error']}")
        self.cache.mkdir(parents=True, exist_ok=True)
        temp = path.with_suffix(".tmp")
        temp.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
        temp.replace(path)
        return data


def values(entity, prop):
    claims = [c for c in entity.get("claims", {}).get(prop, [])
              if c.get("rank") != "deprecated" and c.get("mainsnak", {}).get("snaktype") == "value"]
    preferred = [c for c in claims if c.get("rank") == "preferred"]
    return [c["mainsnak"]["datavalue"]["value"] for c in preferred or claims]


def earth_points(entity):
    points = []
    for value in values(entity, "P625"):
        if not isinstance(value, dict) or value.get("globe", "").rsplit("/", 1)[-1] != "Q2":
            continue
        lat, lon = value.get("latitude"), value.get("longitude")
        if not isinstance(lat, (int, float)) or not isinstance(lon, (int, float)):
            continue
        if not (math.isfinite(lat) and math.isfinite(lon) and -90 <= lat <= 90 and -180 <= lon <= 180):
            continue
        points.append({"latitude": lat, "longitude": lon, "precision": value.get("precision")})
    return points


def entity_ids(entity, prop):
    return sorted({v["id"] for v in values(entity, prop)
                   if isinstance(v, dict) and QID.fullmatch(v.get("id", ""))})


def entities(client, ids):
    result = {}
    ids = sorted(set(ids))
    for start in range(0, len(ids), 50):
        batch = ids[start:start + 50]
        result.update(client.get(action="wbgetentities", ids="|".join(batch),
                                 props="claims|labels|descriptions|aliases",
                                 languages="en|pl|de|es|fr|it|pt").get("entities", {}))
    return result


def discover(client, queue, known_qids):
    hits = {}
    for row in queue:
        search = client.get(action="wbsearchentities", search=row["name"], language="en",
                            uselang="en", type="item", limit=8)
        hits[row["id"]] = [r["id"] for r in search.get("search", [])
                           if QID.fullmatch(r.get("id", ""))]
    objects = entities(client, [q for ids in hits.values() for q in ids])
    country_ids = {q for entity in objects.values() for q in entity_ids(entity, "P17")}
    countries = entities(client, country_ids)
    report = []
    for row in queue:
        candidates = []
        for qid in hits[row["id"]]:
            entity = objects.get(qid, {})
            canonical = entity.get("id", qid)
            if not QID.fullmatch(canonical):
                continue
            country_qids = entity_ids(entity, "P17")
            iso3 = sorted({v for q in country_qids for v in values(countries.get(q, {}), "P298")
                           if isinstance(v, str) and re.fullmatch(r"[A-Z]{3}", v)})
            expected = sorted(row["countries"].split("|"))
            # Country disagreement or absence remains visible, never inferred away.
            candidates.append({"qid": canonical, "source": "https://www.wikidata.org/wiki/" + canonical,
                               "labels": entity.get("labels", {}), "description": entity.get("descriptions", {}),
                               "country_qids": country_qids, "iso3": iso3,
                               "country_match": iso3 == expected, "instance_of": entity_ids(entity, "P31"),
                               "existing_refs": known_qids.get(canonical, []),
                               "points": [] if known_qids.get(canonical) else earth_points(entity),
                               "status": "REVIEW_REQUIRED"})
        report.append({"id": row["id"], "name": row["name"], "countries": row["countries"],
                       "candidates": candidates})
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--user-agent", required=True, help="Identifying application and contact per API etiquette")
    parser.add_argument("--limit", type=int, default=200)
    parser.add_argument("--batch", type=Path, help="Fixed batch manifest of up to 200 shortlist IDs")
    parser.add_argument("--offset", type=int, default=0)
    parser.add_argument("--offline", action="store_true", help="Replay cached requests only")
    args = parser.parse_args()
    if not 1 <= args.limit <= 200 or args.offset < 0:
        parser.error("limit must be 1..200 and offset nonnegative")
    if len(args.user_agent.strip()) < 15:
        parser.error("Supply an identifying user agent with contact information")
    all_unresolved = repository_queue()["queue"]
    if args.batch:
        manifest = json.loads(args.batch.read_text(encoding="utf-8"))
        ids = manifest["nomination_ids"]
        if not isinstance(ids, list) or not 1 <= len(ids) <= 200 or len(set(ids)) != len(ids):
            parser.error("Batch must contain 1..200 unique nomination IDs")
        from validate import read_rows
        from audit_coordinates import ROOT
        shortlist = read_rows(ROOT / "shortlist.tsv")
        if not set(ids) <= shortlist.keys():
            parser.error("Batch contains IDs outside shortlist")
        by_id = {r["id"]: r for r in all_unresolved}
        queue = [by_id[key] for key in ids if key in by_id]
    else:
        queue = [r for r in all_unresolved if r["external_search_needed"]]
    known = {}
    for row in tsv(CATALOGUE / "unesco-sites.tsv"):
        if row["wikidata_id"]:
            known.setdefault(row["wikidata_id"], []).append("unesco:" + row["unesco_ref"])
    client = Client(args.cache, args.user_agent, offline=args.offline)
    result = discover(client, queue[args.offset:args.offset + args.limit], known)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote {len(result)} candidate groups; no mappings or coordinates changed")


if __name__ == "__main__":
    main()
