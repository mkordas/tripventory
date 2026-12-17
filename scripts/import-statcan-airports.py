#!/usr/bin/env python3
"""Stage annual Statistics Canada airport passenger data, never mutate runtime files."""
import argparse
import collections
import csv
import datetime
import hashlib
import io
import json
import pathlib
import re
import urllib.request
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[1]
CAT = ROOT / "backend/src/main/resources/catalogue"
SOURCE = "https://doi.org/10.25318/2310025301-eng"
DOWNLOAD = "https://www150.statcan.gc.ca/n1/en/tbl/csv/23100253-eng.zip"
WDS = "https://www150.statcan.gc.ca/t1/wds/rest/getFullTableDownloadCSV/23100253/en"
ALLOWED_DOWNLOADS = {DOWNLOAD, "https://www150.statcan.gc.ca/n1/tbl/csv/23100253-eng.zip"}
LICENCE = "https://www.statcan.gc.ca/en/terms-conditions/open-licence"
METRIC = "Total, passengers enplaned and deplaned"
PIN = "fc01f53f6bf92a1082836cc6d0c80d4cb35182c8003555f4e56ec60c90765921"
MAX_BYTES = 50_000_000


def resolve_download(response):
    """The documented WDS endpoint must return the expected product, not an arbitrary URL."""
    if not isinstance(response, dict) or response.get("status") != "SUCCESS":
        raise ValueError("Statistics Canada WDS did not return SUCCESS")
    url = response.get("object")
    if not isinstance(url, str) or url not in ALLOWED_DOWNLOADS:
        raise ValueError("unexpected Statistics Canada download URL")
    return url


def tsv(text):
    return list(csv.DictReader((x for x in text.splitlines() if x and not x.startswith("#")), delimiter="\t"))


def observations(text, year):
    reader = csv.DictReader(io.StringIO(text))
    required = {"REF_DATE", "GEO", "Air passenger traffic", "UOM", "SCALAR_FACTOR", "VALUE", "STATUS", "VECTOR", "COORDINATE"}
    if not required <= set(reader.fieldnames or []):
        raise ValueError("unexpected Statistics Canada table schema")
    selected = [r for r in reader if r["REF_DATE"] == str(year) and r["Air passenger traffic"] == METRIC]
    if not selected:
        raise ValueError("no annual total observations")
    if len({r["GEO"] for r in selected}) != len(selected):
        raise ValueError("duplicate geography totals")
    return selected


def plan(text, year, mapping, airports, catalogue, history):
    identities = tsv(mapping)
    by_name = {r["geography"]: r for r in identities}
    for key in ("geography", "iata", "icao"):
        if len({r[key] for r in identities}) != len(identities):
            raise ValueError("duplicate reviewed identity " + key)
    airport_rows = list(csv.DictReader(io.StringIO(airports)))
    iata_index, icao_index = collections.defaultdict(list), collections.defaultdict(list)
    for r in airport_rows:
        if r["type"] != "closed":
            iata_index[r["iata_code"]].append(r)
            icao_index[r["gps_code"]].append(r)
    old = {r["iata"]: r for r in tsv(catalogue)}
    if len(old) != len(tsv(catalogue)):
        raise ValueError("duplicate catalogue IATA")
    historical = {r["iata"] for r in tsv(history)}
    candidates, review = [], []
    for r in observations(text, year):
        name = r["GEO"]
        match = by_name.get(name)
        reason = None
        if not match:
            reason = "unmapped_geography"
        else:
            iata, icao = match["iata"], match["icao"]
            matches = icao_index[icao]
            if (not re.fullmatch(r"[A-Z]{3}", iata) or not re.fullmatch(r"[A-Z]{4}", icao)
                    or len(matches) != 1 or len(iata_index[iata]) != 1
                    or matches[0] != iata_index[iata][0] or matches[0]["ident"] != icao
                    or matches[0]["iso_country"] != "CA"):
                reason = "ambiguous_identity"
            elif iata in historical:
                reason = "historical_identity"
            elif iata not in old:
                reason = "no_existing_catalogue_row"
            elif r["UOM"] != "Number" or r["SCALAR_FACTOR"] != "units":
                reason = "unexpected_unit"
            elif r["STATUS"].strip() or not re.fullmatch(r"[1-9][0-9]*", r["VALUE"]):
                reason = "missing_flagged_or_nonpositive"
            elif not re.fullmatch(r"wikidata-p3872-\d{4}-\d{2}-\d{2}", old[iata]["source"]):
                reason = "preserve_reviewed_source"
            elif int(old[iata]["year"]) > year:
                reason = "preserve_newer_observation"
        if reason:
            review.append({"geography": name, "reason": reason, "status": r["STATUS"]})
        else:
            candidates.append({"iata": iata, "icao": icao, "geography": name, "passengers": int(r["VALUE"]),
                               "year": year, "source": SOURCE, "metric": "ENPLANED_DEPLANED",
                               "vector": r["VECTOR"], "coordinate": r["COORDINATE"],
                               "previous_passengers": int(old[iata]["passengers"]), "previous_year": int(old[iata]["year"])})
    missing = set(by_name) - {r["GEO"] for r in observations(text, year)}
    review.extend({"geography": name, "reason": "reviewed_name_missing"} for name in sorted(missing))
    return sorted(candidates, key=lambda x: x["iata"]), review


def proposed_catalogue(catalogue, candidates):
    changes = {r["iata"]: r for r in candidates}
    if len(changes) != len(candidates):
        raise ValueError("duplicate candidate IATA")
    out = []
    for line in catalogue.splitlines():
        key = line.split("\t", 1)[0]
        if key in changes:
            row = changes.pop(key)
            out.append("\t".join(str(row[k]) for k in ("iata", "passengers", "year", "source")))
        else:
            out.append(line)
    if changes:
        raise ValueError("unknown candidate")
    return "\n".join(out) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--year", type=int, required=True)
    parser.add_argument("--airports", type=pathlib.Path, required=True)
    parser.add_argument("--snapshot", type=pathlib.Path)
    parser.add_argument("--retrieved-on", type=datetime.date.fromisoformat)
    parser.add_argument("--out", type=pathlib.Path, required=True)
    args = parser.parse_args()
    if not 1990 <= args.year <= 2100 or (args.snapshot and not args.retrieved_on):
        parser.error("invalid year or missing original snapshot access date")
    airport_bytes = args.airports.read_bytes()
    if hashlib.sha256(airport_bytes).hexdigest() != PIN:
        raise ValueError("OurAirports checksum mismatch")
    download = DOWNLOAD
    if args.snapshot:
        raw = args.snapshot.read_bytes()
    else:
        with urllib.request.urlopen(WDS, timeout=30) as response:
            payload = response.read(65_537)
        if len(payload) > 65_536:
            raise ValueError("Statistics Canada WDS response too large")
        download = resolve_download(json.loads(payload))
        with urllib.request.urlopen(download, timeout=90) as response:
            raw = response.read(MAX_BYTES + 1)
    if len(raw) > MAX_BYTES:
        raise ValueError("archive too large")
    with zipfile.ZipFile(io.BytesIO(raw)) as archive:
        info = archive.getinfo("23100253.csv")
        if info.file_size > MAX_BYTES:
            raise ValueError("CSV too large")
        csv_text = archive.read(info).decode("utf-8-sig")
    catalogue = (CAT / "airport-passengers.tsv").read_text(encoding="utf-8")
    history = (CAT / "airport-historical-codes.tsv").read_text(encoding="utf-8")
    mapping = (ROOT / "scripts/data/statcan-airport-identities.tsv").read_text(encoding="utf-8")
    candidates, review = plan(csv_text, args.year, mapping, airport_bytes.decode("utf-8-sig"), catalogue, history)
    out = args.out.resolve()
    if out == CAT or CAT in out.parents:
        raise ValueError("output must not be in runtime catalogue")
    out.mkdir(parents=True, exist_ok=False)
    report = {"source": SOURCE, "download": download, "licence": LICENCE,
              "retrieved_on": (args.retrieved_on or datetime.datetime.now(datetime.timezone.utc).date()).isoformat(),
              "year": args.year, "metric": "ENPLANED_DEPLANED", "snapshot_sha256": hashlib.sha256(raw).hexdigest(),
              "airport_snapshot_sha256": PIN, "base_catalogue_sha256": hashlib.sha256(catalogue.encode()).hexdigest(),
              "mapping_sha256": hashlib.sha256(mapping.encode()).hexdigest(), "candidate_count": len(candidates),
              "review_counts": dict(collections.Counter(r["reason"] for r in review)),
              "candidates": candidates, "review": review}
    (out / "report.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    (out / "airport-passengers.tsv").write_text(proposed_catalogue(catalogue, candidates), encoding="utf-8")
    print(json.dumps({k: v for k, v in report.items() if k not in ("candidates", "review")}, indent=2))
    for row in review:
        if row["reason"] in ("unmapped_geography", "reviewed_name_missing"):
            print("STATCAN_REVIEW " + json.dumps(row, ensure_ascii=False))
    for row in candidates:
        print("STATCAN_CANDIDATE " + json.dumps(row, ensure_ascii=False))


if __name__ == "__main__":
    main()
