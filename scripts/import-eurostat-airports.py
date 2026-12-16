#!/usr/bin/env python3
"""Build a reviewable airport passenger patch from a pinned Eurostat annual snapshot."""
import argparse
import collections
import csv
import datetime
import hashlib
import io
import json
import pathlib
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[1]
CAT = ROOT / "backend/src/main/resources/catalogue"
API = "https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/avia_paoa"
FILTERS = {"freq": "A", "unit": "PAS", "schedule": "TOTAL",
           "tra_meas": "PAS_CRD", "tra_cov": "TOTAL"}
# Eurostat commercial reuse scope: EU, EFTA and official candidate countries (reviewed 2026-12-15).
# Do not include potential candidates (XK), the UK or third-party observations.
COUNTRIES = set("AT BE BG HR CY CZ DK EE FI FR DE GR HU IE IT LV LT LU MT NL PL PT RO SK SI ES SE IS LI NO CH AL BA GE MD ME MK RS TR UA".split())
ALIASES = {"EL": "GR"}
# Shared physical airport and disputed/multiple reporting identities need manual review.
BLOCKED = {"BSL", "MLH", "EAP", "LUG"}
PIN = "fc01f53f6bf92a1082836cc6d0c80d4cb35182c8003555f4e56ec60c90765921"


def url(year, airport=None):
    query = {"lang": "EN", **FILTERS, "time": str(year)}
    if airport:
        query["rep_airp"] = airport
    return API + "?" + urllib.parse.urlencode(query)


def fetch_live(year):
    """Retry transient HTTP and timeout failures only; never substitute stale data."""
    for attempt in range(3):
        try:
            with urllib.request.urlopen(url(year), timeout=60) as response:
                return response.read(20_000_001)
        except urllib.error.HTTPError as error:
            status = error.code
            error.close()
            if status not in {429, 500, 502, 503, 504} or attempt == 2:
                raise
            # Respect a numeric Retry-After within the bounded retry budget.
            retry_after = error.headers.get("Retry-After", "") if error.headers else ""
            delay = min(30, int(retry_after)) if re.fullmatch(r"[0-9]{1,6}", retry_after) else 2 ** (attempt + 1)
            reason = f"HTTP {status}"
        except (urllib.error.URLError, TimeoutError) as error:
            if isinstance(error, urllib.error.URLError) and not isinstance(error.reason, TimeoutError):
                raise
            if attempt == 2:
                raise
            delay = 2 ** (attempt + 1)
            reason = "timeout"
        print(f"Eurostat transient {reason}; retry {attempt + 2}/3 in {delay}s", file=sys.stderr)
        time.sleep(delay)
    raise AssertionError("unreachable retry loop")


def observations(doc, year):
    """Decode a single annual slice, rejecting unexpected or extra dimensions."""
    expected = {**FILTERS, "time": str(year)}
    if doc.get("source") != "ESTAT" or doc.get("extension", {}).get("id", "").upper() != "AVIA_PAOA":
        raise ValueError("unexpected dataset or provider")
    ids = doc["id"]
    sizes = doc["size"]
    if (doc.get("class") != "dataset" or len(ids) != len(sizes)
            or len(ids) != len(set(ids)) or set(ids) != set(expected) | {"rep_airp"}):
        raise ValueError("unexpected Eurostat cube dimensions")
    categories = {}
    for dim, size in zip(ids, sizes):
        idx = doc["dimension"][dim]["category"]["index"]
        if isinstance(idx, list):
            codes = idx
        elif isinstance(idx, dict):
            if sorted(idx.values()) != list(range(size)):
                raise ValueError("non-contiguous category positions")
            codes = sorted(idx, key=idx.get)
        else:
            raise ValueError("invalid category index")
        if len(codes) != size or len(set(codes)) != size:
            raise ValueError("invalid category cardinality")
        if dim != "rep_airp" and codes != [expected[dim]]:
            raise ValueError("unexpected filter for " + dim)
        categories[dim] = codes
    airports = categories["rep_airp"]
    if not airports:
        raise ValueError("empty Eurostat airport dimension")

    def sparse(field):
        raw = doc.get(field, {})
        if isinstance(raw, list):
            if len(raw) != len(airports):
                raise ValueError("incorrect dense array length")
            return dict(enumerate(raw))
        if not isinstance(raw, dict):
            raise ValueError("invalid sparse array")
        if any(not re.fullmatch(r"0|[1-9][0-9]*", k) for k in raw):
            raise ValueError("invalid sparse index")
        result = {int(k): v for k, v in raw.items()}
        if any(k >= len(airports) for k in result):
            raise ValueError("sparse index out of bounds")
        return result

    # All other dimensions are singleton; the flat index is the airport index.
    values, flags = sparse("value"), sparse("status")
    if not any(v is not None for v in values.values()):
        raise ValueError("empty Eurostat observations")
    return [(code, values.get(i), flags.get(i)) for i, code in enumerate(airports)]


def airport_index(csv_text):
    reader = csv.DictReader(io.StringIO(csv_text))
    required = {"ident", "gps_code", "iata_code", "iso_country", "type"}
    if not required <= set(reader.fieldnames or []):
        raise ValueError("missing OurAirports columns")
    rows = [r for r in reader if r["type"] != "closed"]
    by_icao, by_iata = collections.defaultdict(list), collections.Counter()
    for r in rows:
        iata = r["iata_code"]
        icao = r["gps_code"]
        if re.fullmatch(r"[A-Z0-9]{3}", iata):
            by_iata[iata] += 1
        if re.fullmatch(r"[A-Z]{4}", icao):
            by_icao[icao].append(r)
    return by_icao, by_iata


def read_tsv(text):
    return list(csv.DictReader((line for line in text.splitlines()
                                if line and not line.startswith("#")), delimiter="\t"))


def plan(doc, year, airports_csv, catalogue, historical):
    by_icao, by_iata = airport_index(airports_csv)
    old = {r["iata"]: r for r in read_tsv(catalogue)}
    if len(old) != len(read_tsv(catalogue)):
        raise ValueError("duplicate catalogue IATA")
    blocked = BLOCKED | {r["iata"] for r in read_tsv(historical)}
    candidates, review = [], []
    source_rows = observations(doc, year)
    # Count reporting identities before any value, country or flag filtering.
    reporting_counts = collections.Counter(m.group(2) for code, _, _ in source_rows
                                          if (m := re.fullmatch(r"([A-Z]{2})_([A-Z]{4})", code)))
    for code, value, flag in source_rows:
        reason = None
        match = re.fullmatch(r"([A-Z]{2})_([A-Z]{4})", code)
        iata = ""
        if not match:
            reason = "aggregate_or_non_icao"
        else:
            country, icao = match.groups()
            country = ALIASES.get(country, country)
            if country not in COUNTRIES:
                reason = "outside_reuse_scope"
            elif reporting_counts[icao] != 1:
                reason = "duplicate_reporting_identity"
            else:
                matches = by_icao.get(icao, [])
                if len(matches) != 1:
                    reason = "missing_or_ambiguous_icao"
                else:
                    airport = matches[0]
                    iata = airport["iata_code"]
                    if (airport["ident"] != icao or airport["iso_country"] != country
                            or not re.fullmatch(r"[A-Z0-9]{3}", iata)
                            or by_iata[iata] != 1):
                        reason = "ambiguous_identity"
                    elif iata in blocked:
                        reason = "historical_or_alias_review"
                    elif iata not in old:
                        reason = "no_existing_catalogue_row"
                    elif value is None:
                        reason = "missing"
                    elif flag not in (None, ""):
                        reason = "flagged_observation"
                    elif type(value) is not int or value <= 0:
                        reason = "zero_or_invalid"
                    elif not re.fullmatch(r"wikidata-p3872-\d{4}-\d{2}-\d{2}", old[iata]["source"]):
                        reason = "preserve_reviewed_source"
                    elif int(old[iata]["year"]) > year:
                        reason = "preserve_newer_observation"
        if reason:
            # Do not redistribute restricted-country measurements in reports.
            review.append({"reporting_airport": code, "iata": iata,
                           "value": value if reason != "outside_reuse_scope" else None,
                           "flag": flag if reason != "outside_reuse_scope" else None, "reason": reason})
        else:
            candidates.append({"iata": iata, "passengers": value, "year": year,
                               "source": url(year, code), "reporting_airport": code,
                               "previous_passengers": int(old[iata]["passengers"]),
                               "previous_year": int(old[iata]["year"])})
    counts = collections.Counter(r["iata"] for r in candidates)
    # A physical airport must have exactly one selected source observation.
    safe = []
    for row in candidates:
        if counts[row["iata"]] == 1:
            safe.append(row)
        else:
            review.append({"reporting_airport": row["reporting_airport"],
                           "iata": row["iata"], "value": row["passengers"],
                           "flag": None, "reason": "duplicate_reporting_identity"})
    return sorted(safe, key=lambda r: r["iata"]), review


def proposed_catalogue(catalogue, candidates):
    changes = {r["iata"]: r for r in candidates}
    lines = []
    for line in catalogue.splitlines():
        key = line.split("\t", 1)[0]
        if key in changes:
            row = changes.pop(key)
            lines.append("\t".join(str(row[k]) for k in ("iata", "passengers", "year", "source")))
        else:
            lines.append(line)
    if changes:
        raise ValueError("candidate not in original catalogue")
    comment = "# Eurostat avia_paoa: annual passengers carried, all schedules and transport; direct transit excluded. Adapted by Tripventory; Eurostat is not responsible for the adaptation."
    if comment not in lines and candidates:
        lines.insert(lines.index("iata\tpassengers\tyear\tsource"), comment)
    return "\n".join(lines) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--year", type=int, required=True)
    parser.add_argument("--airports", type=pathlib.Path, required=True)
    parser.add_argument("--snapshot", type=pathlib.Path, help="saved JSON-stat response instead of live API")
    parser.add_argument("--retrieved-on", type=datetime.date.fromisoformat, help="original access date (required for snapshot replay)")
    parser.add_argument("--out", type=pathlib.Path, required=True, help="new directory outside catalogue")
    args = parser.parse_args()
    if not 1990 <= args.year <= 2100:
        parser.error("invalid year")
    if args.snapshot and not args.retrieved_on:
        parser.error("--snapshot requires the original --retrieved-on date")
    retrieved_on = args.retrieved_on or datetime.datetime.now(datetime.timezone.utc).date()
    raw_airports = args.airports.read_bytes()
    if hashlib.sha256(raw_airports).hexdigest() != PIN:
        raise ValueError("OurAirports snapshot checksum mismatch")
    if args.snapshot:
        raw = args.snapshot.read_bytes()
    else:
        raw = fetch_live(args.year)
    if len(raw) > 20_000_000:
        raise ValueError("Eurostat response exceeds limit")
    catalogue = (CAT / "airport-passengers.tsv").read_text(encoding="utf-8")
    historical = (CAT / "airport-historical-codes.tsv").read_text(encoding="utf-8")
    doc = json.loads(raw)
    source_updated = datetime.datetime.fromisoformat(doc["updated"])
    if source_updated.tzinfo is None or source_updated.date() > retrieved_on:
        raise ValueError("invalid source update timestamp")
    candidates, review = plan(doc, args.year, raw_airports.decode("utf-8-sig"), catalogue, historical)
    out = args.out.resolve()
    if out == CAT or CAT in out.parents:
        raise ValueError("output must not be in the runtime catalogue")
    out.mkdir(parents=True, exist_ok=False)
    report = {"source": url(args.year), "source_updated": doc["updated"], "retrieved_on": retrieved_on.isoformat(),
              "snapshot_sha256": hashlib.sha256(raw).hexdigest(),
              "airport_snapshot_sha256": PIN,
              "base_catalogue_sha256": hashlib.sha256(catalogue.encode()).hexdigest(),
              "year": args.year, "candidate_count": len(candidates),
              "review_counts": dict(sorted(collections.Counter(r["reason"] for r in review).items())),
              "candidates": candidates, "review": review}
    # Full source includes observations outside the commercial reuse scope. Keep it local, not in the published artifact.
    (out / "eurostat.json").write_bytes(raw)
    fields = ("iata", "passengers", "year", "reporting_airport", "source", "source_updated",
              "retrieved_on", "snapshot_sha256", "airport_snapshot_sha256")
    with (out / "eurostat-airport-provenance.tsv").open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=fields, delimiter="\t", lineterminator="\n", extrasaction="ignore")
        writer.writeheader()
        for row in candidates:
            writer.writerow({**row, **{key: report[key] for key in fields[5:]}})
    (out / "report.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    (out / "airport-passengers.tsv").write_text(proposed_catalogue(catalogue, candidates), encoding="utf-8")
    print(json.dumps({k: v for k, v in report.items() if k not in ("candidates", "review")}, indent=2))
    # Stable compact candidate records in read-only CI logs for review.
    for row in candidates:
        print("EUROSTAT_CANDIDATE " + json.dumps(row, separators=(",", ":")))


if __name__ == "__main__":
    main()
