#!/usr/bin/env python3
"""Stage US airport passenger movements from a complete BTS T-100 Market export.

Use the combined ALL carriers Market table, not Segment or US carriers only.
Input is an official CSV export of all twelve months, all markets and carriers.
A separately reviewed DOT airport-ID/ICAO crosswalk is required for approval.
"""
import argparse
import collections
import csv
import datetime
import hashlib
import io
import json
import pathlib
import re

ROOT = pathlib.Path(__file__).resolve().parents[1]
CAT = ROOT / "backend/src/main/resources/catalogue"
SOURCE = "https://www.transtats.bts.gov/TableInfo.asp?gnoyr_VQ=FMF"
PIN = "fc01f53f6bf92a1082836cc6d0c80d4cb35182c8003555f4e56ec60c90765921"
REQUIRED = set("YEAR MONTH PASSENGERS CLASS DATA_SOURCE ORIGIN_AIRPORT_ID ORIGIN DEST_AIRPORT_ID DEST ORIGIN_COUNTRY DEST_COUNTRY UNIQUE_CARRIER AIRLINE_ID UNIQ_CARRIER_ENTITY DISTANCE_GROUP".split())


def tsv(text):
    return list(csv.DictReader((line for line in text.splitlines() if line and not line.startswith("#")), delimiter="\t"))


def observations(stream, year):
    reader = csv.DictReader(stream)
    if not REQUIRED <= set(reader.fieldnames or []) or len(set(reader.fieldnames or [])) != len(reader.fieldnames or []):
        raise ValueError("unexpected T-100 Market CSV schema")
    if {"DEPARTURES_PERFORMED", "AIRCRAFT_TYPE", "SEATS"} & set(reader.fieldnames):
        raise ValueError("segment rather than market export")
    totals = collections.Counter()
    codes = collections.defaultdict(set)
    ids = collections.defaultdict(set)
    directions = collections.defaultdict(set)
    months, sources, seen = set(), set(), set()
    for r in reader:
        if None in r or any(v is None for v in r.values()):
            raise ValueError("malformed market row")
        if r["YEAR"] != str(year) or not re.fullmatch(r"[0-9]{1,2}", r["MONTH"]):
            raise ValueError("unexpected observation period")
        month = int(r["MONTH"])
        if not 1 <= month <= 12 or r["DATA_SOURCE"] not in ("D", "I"):
            raise ValueError("invalid month or source")
        months.add(month)
        sources.add((month, r["DATA_SOURCE"]))
        # Capture code reuse even in rows outside passenger service classes.
        for prefix, code_column in (("ORIGIN", "ORIGIN"), ("DEST", "DEST")):
            if r[prefix + "_COUNTRY"] != "US":
                continue
            code, aid = r[code_column], r[prefix + "_AIRPORT_ID"]
            if not re.fullmatch(r"[A-Z0-9]{3}", code) or not re.fullmatch(r"[1-9][0-9]*", aid):
                raise ValueError("invalid US airport identity")
            codes[aid].add(code)
            ids[code].add(aid)
        # F = scheduled passenger/cargo; L = nonscheduled passenger/cargo.
        if r["CLASS"] not in ("F", "L"):
            continue
        key = tuple(r[name] for name in sorted(REQUIRED - {"PASSENGERS"}))
        if key in seen:
            raise ValueError("duplicate market key; export may contain repeated rows or extra dimensions")
        seen.add(key)
        if not re.fullmatch(r"[0-9]+(?:\.0+)?", r["PASSENGERS"]):
            raise ValueError("missing or nonintegral passenger observation")
        pax = int(r["PASSENGERS"].split(".")[0])
        for prefix, direction in (("ORIGIN", "departure"), ("DEST", "arrival")):
            if r[prefix + "_COUNTRY"] == "US":
                aid = r[prefix + "_AIRPORT_ID"]
                totals[aid] += pax
                if pax:
                    directions[aid].add(direction)
    if months != set(range(1, 13)) or sources != {(m, s) for m in months for s in ("D", "I")} or not seen:
        raise ValueError("full calendar year with domestic and international records required")
    return totals, codes, ids, directions


def plan(stream, year, crosswalk, airports, catalogue, history):
    totals, codes, ids, directions = observations(stream, year)
    mappings = tsv(crosswalk)
    for field in ("dot_airport_id", "iata", "icao"):
        if len({r[field] for r in mappings}) != len(mappings):
            raise ValueError("duplicate crosswalk " + field)
    mapped = {r["dot_airport_id"]: r for r in mappings}
    by_iata, by_icao = collections.defaultdict(list), collections.defaultdict(list)
    for r in csv.DictReader(io.StringIO(airports)):
        if r["type"] != "closed":
            by_iata[r["iata_code"]].append(r)
            by_icao[r["gps_code"]].append(r)
    old = {r["iata"]: r for r in tsv(catalogue)}
    if len(old) != len(tsv(catalogue)):
        raise ValueError("duplicate catalogue IATA")
    historical = {r["iata"] for r in tsv(history)}
    candidates, review = [], []
    for aid, pax in sorted(totals.items()):
        reason = None
        m = mapped.get(aid)
        if len(codes[aid]) != 1:
            reason = "dot_id_has_multiple_codes"
        elif not m:
            reason = "unreviewed_dot_identity"
        else:
            iata, icao = m["iata"], m["icao"]
            matches = by_icao[icao]
            if (not re.fullmatch(r"https://[^\s]+", m["identity_source"]) or codes[aid] != {iata}
                    or len(ids[iata]) != 1 or len(matches) != 1 or len(by_iata[iata]) != 1
                    or matches[0] != by_iata[iata][0] or matches[0]["ident"] != icao
                    or matches[0]["iso_country"] != "US"):
                reason = "ambiguous_identity"
            elif iata in historical:
                reason = "historical_identity"
            elif iata not in old:
                reason = "no_existing_catalogue_row"
            elif pax <= 0 or directions[aid] != {"departure", "arrival"}:
                reason = "zero_or_missing_direction"
            elif not re.fullmatch(r"wikidata-p3872-\d{4}-\d{2}-\d{2}", old[iata]["source"]):
                reason = "preserve_reviewed_source"
            elif int(old[iata]["year"]) > year:
                reason = "preserve_newer_observation"
        if reason:
            review.append({"dot_airport_id": aid, "observed_codes": sorted(codes[aid]), "reason": reason, "passengers": pax})
        else:
            candidates.append({"dot_airport_id": aid, "iata": iata, "icao": icao, "identity_source": m["identity_source"],
                               "passengers": pax, "year": year, "source": SOURCE, "metric": "ON_FLIGHT_MARKET_ENPLANED_DEPLANED",
                               "previous_passengers": int(old[iata]["passengers"]), "previous_year": int(old[iata]["year"])})
    return sorted(candidates, key=lambda r: r["iata"]), review


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--csv", type=pathlib.Path, required=True)
    parser.add_argument("--crosswalk", type=pathlib.Path, required=True)
    parser.add_argument("--airports", type=pathlib.Path, required=True)
    parser.add_argument("--year", type=int, required=True)
    parser.add_argument("--retrieved-on", type=datetime.date.fromisoformat, required=True)
    parser.add_argument("--out", type=pathlib.Path, required=True)
    args = parser.parse_args()
    if not 1990 <= args.year <= 2100 or args.retrieved_on.year <= args.year:
        parser.error("require a completed reference year and original export access date")
    airport_bytes = args.airports.read_bytes()
    if hashlib.sha256(airport_bytes).hexdigest() != PIN:
        raise ValueError("OurAirports checksum mismatch")
    catalogue = (CAT / "airport-passengers.tsv").read_text(encoding="utf-8")
    history = (CAT / "airport-historical-codes.tsv").read_text(encoding="utf-8")
    with args.csv.open(encoding="utf-8-sig", newline="") as stream:
        candidates, review = plan(stream, args.year, args.crosswalk.read_text(encoding="utf-8"),
                                  airport_bytes.decode("utf-8-sig"), catalogue, history)
    out = args.out.resolve()
    if out == CAT or CAT in out.parents:
        raise ValueError("output must not be in runtime catalogue")
    out.mkdir(parents=True, exist_ok=False)
    report = {"source": SOURCE, "year": args.year, "retrieved_on": args.retrieved_on.isoformat(),
              "metric": "ON_FLIGHT_MARKET_ENPLANED_DEPLANED", "snapshot_sha256": sha256(args.csv),
              "crosswalk_sha256": sha256(args.crosswalk), "airport_snapshot_sha256": PIN,
              "base_catalogue_sha256": hashlib.sha256(catalogue.encode()).hexdigest(),
              "candidate_count": len(candidates), "review_counts": dict(collections.Counter(r["reason"] for r in review)),
              "candidates": candidates, "review": review}
    (out / "report.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({k: v for k, v in report.items() if k not in ("candidates", "review")}, indent=2))


if __name__ == "__main__":
    main()
