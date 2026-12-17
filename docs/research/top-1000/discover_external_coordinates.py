#!/usr/bin/env python3
"""Explicit, cached Wikidata candidate discovery; never writes accepted coordinates."""
import argparse
import hashlib
import json
import math
import unicodedata
from pathlib import Path
import re
import sys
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


def normalized(value):
    return "".join(c for c in unicodedata.normalize("NFKD", value.casefold())
                   if c.isalnum() and not unicodedata.combining(c))


def title_candidates(client, queue):
    """Use batched direct enwiki title lookup before expensive CirrusSearch."""
    hits = {row["id"]: [] for row in queue}
    objects = {}
    errors = []
    for start in range(0, len(queue), 40):
        chunk = queue[start:start + 40]
        titles = [row["name"] for row in chunk if "|" not in row["name"]]
        if not titles:
            continue
        try:
            payload = client.get(action="wbgetentities", sites="enwiki", titles="|".join(titles),
                                 redirects="yes", props="claims|labels|descriptions|aliases|sitelinks",
                                 sitefilter="enwiki", languages="en|pl|de|es|fr|it|pt")
        except (OSError, ValueError) as exc:
            errors.append(f"Direct title batch {start}: {exc}")
            continue
        for key, entity in payload.get("entities", {}).items():
            qid = entity.get("id", key)
            if not QID.fullmatch(qid):
                continue
            objects[qid] = entity
            variants = [entity.get("sitelinks", {}).get("enwiki", {}).get("title", ""),
                        *[v.get("value", "") for v in entity.get("labels", {}).values()],
                        *[v.get("value", "") for values_ in entity.get("aliases", {}).values() for v in values_]]
            keys = {normalized(v) for v in variants if v}
            for row in chunk:
                if normalized(row["name"]) in keys:
                    hits[row["id"]].append(qid)
    return hits, objects, errors


def discover(client, queue, known_qids, bulk=False):
    hits, objects, errors = title_candidates(client, queue) if bulk else ({}, {}, [])
    search_available = True
    for row in queue:
        if hits.get(row["id"]):
            continue
        if not search_available:
            hits[row["id"]] = []
            continue
        try:
            search = client.get(action="wbsearchentities", search=row["name"], language="en",
                                uselang="en", type="item", limit=8)
        except (OSError, ValueError) as exc:
            if not bulk:
                raise
            errors.append(f"Search stopped at {row['id']}: {exc}")
            hits[row["id"]] = []
            search_available = False
            continue
        hits[row["id"]] = [r["id"] for r in search.get("search", [])
                           if QID.fullmatch(r.get("id", ""))]
    missing = sorted({q for ids in hits.values() for q in ids} - objects.keys())
    if bulk:
        for start in range(0, len(missing), 50):
            try:
                objects.update(entities(client, missing[start:start + 50]))
            except (OSError, ValueError) as exc:
                errors.append(f"Entity enrichment batch {start}: {exc}")
                break
    else:
        objects.update(entities(client, missing))
    country_ids = {q for entity in objects.values() for q in entity_ids(entity, "P17")}
    try:
        countries = entities(client, country_ids)
    except (OSError, ValueError) as exc:
        if not bulk:
            raise
        errors.append(f"Country enrichment: {exc}")
        countries = {}
    report = []
    for row in queue:
        candidates = []
        for qid in hits[row["id"]]:
            entity = objects.get(qid, {})
            if not entity:
                continue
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
    for error in errors:
        print(error, file=sys.stderr)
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
    result = discover(client, queue[args.offset:args.offset + args.limit], known, bulk=bool(args.batch))
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote {len(result)} candidate groups; no mappings or coordinates changed")


if __name__ == "__main__":
    main()
