#!/usr/bin/env python3
"""Stage ANAC airport-operator passenger movements for review; do not modify runtime data."""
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

ROOT = pathlib.Path(__file__).resolve().parents[1]
CAT = ROOT / "backend/src/main/resources/catalogue"
SOURCE = "https://sistemas.anac.gov.br/dadosabertos/Operador%20Aeroportu%C3%A1rio/Dados%20de%20Movimenta%C3%A7%C3%A3o%20Aeroportu%C3%A1rias/"
METADATA = "https://www.anac.gov.br/acesso-a-informacao/dados-abertos/areas-de-atuacao/operador-aeroportuario/dados-de-movimentacao-aeroportuaria/60-dados-de-movimentacao-aeroportuaria"
PIN = "fc01f53f6bf92a1082836cc6d0c80d4cb35182c8003555f4e56ec60c90765921"
MAX_MONTH_BYTES = 100_000_000
# Scheduled passenger/mixed, additional passenger/mixed and ordinary passenger/mixed charter.
SERVICES = set("JSQGBRCL")
PAX = ("QT_PAX_LOCAL", "QT_PAX_CONEXAO_DOMESTICO", "QT_PAX_CONEXAO_INTERNACIONAL")
REQUIRED = {"ANO", "MES", "NR_AEROPORTO", "NR_MOVIMENTO_TIPO", "NR_SERVICE_TYPE", *PAX}


def filename(year, month):
    return f"Movimentacoes_Aeroportuarias_{year}{month:02d}.csv"


def source_url(year, month=None):
    base = SOURCE + str(year) + "/"
    return base if month is None else base + filename(year, month)


def tsv(text):
    return list(csv.DictReader((line for line in text.splitlines()
                                if line and not line.startswith("#")), delimiter="\t"))


def monthly(raw, year, month):
    """Use operator-reported embarkations/disembarkations, not passengers on flight segments."""
    try:
        text = raw.decode("utf-8-sig")
    except UnicodeDecodeError:
        text = raw.decode("cp1252")
    # Restrict to the documented column names; accept semicolon or comma export.
    header = text.splitlines()[0] if text else ""
    delimiter = ";" if header.count(";") > header.count(",") else ","
    reader = csv.DictReader(io.StringIO(text), delimiter=delimiter)
    if not REQUIRED <= set(reader.fieldnames or []) or len(set(reader.fieldnames or [])) != len(reader.fieldnames or []):
        raise ValueError(f"unexpected ANAC schema for {year}-{month:02d}: {reader.fieldnames}")
    totals = collections.Counter()
    directions = collections.defaultdict(set)
    problems = collections.defaultdict(set)
    seen = set()
    rows = 0
    selected = 0
    for row in reader:
        rows += 1
        if None in row or any(v is None for v in row.values()):
            raise ValueError("malformed ANAC CSV row")
        if row["ANO"].strip() != str(year) or not re.fullmatch(r"[0-9]{1,2}", row["MES"].strip()) or int(row["MES"]) != month:
            raise ValueError("ANAC row outside declared month")
        code = row["NR_AEROPORTO"].strip().upper()
        if not re.fullmatch(r"[A-Z]{4}", code):
            raise ValueError("invalid reporting ICAO")
        service = row["NR_SERVICE_TYPE"].strip().upper()
        if service not in SERVICES:
            # Unknown or unclassified service with a passenger count is not silently discarded.
            if not service or service not in set("JSUVFMQGBARCOHLPTKDEWXIN"):
                if any(row[key].strip() not in ("", "0") for key in PAX):
                    problems[code].add("unclassified_passenger_service")
            continue
        selected += 1
        direction = row["NR_MOVIMENTO_TIPO"].strip().casefold()
        if direction not in ("pouso", "decolagem"):
            problems[code].add("unknown_direction")
            continue
        # Reject the airport if an exact duplicate occurs. Do not silently deduplicate.
        fingerprint = hashlib.sha256(json.dumps(list(row.values()), ensure_ascii=False).encode()).digest()
        if fingerprint in seen:
            problems[code].add("duplicate_movement")
            continue
        seen.add(fingerprint)
        values = [row[key].strip() for key in PAX]
        if any(not re.fullmatch(r"[0-9]+", val) for val in values):
            problems[code].add("missing_or_invalid_passengers")
            continue
        totals[code] += sum(map(int, values))
        directions[code].add(direction)
    if not rows or not selected:
        raise ValueError(f"empty ANAC passenger movement month {month}")
    return totals, directions, problems, {"rows": rows, "selected_rows": selected}


def plan(months, year, airports, catalogue, history):
    if set(months) != set(range(1, 13)):
        raise ValueError("all twelve calendar months are mandatory")
    totals = collections.Counter()
    reported_months = collections.defaultdict(set)
    directions = collections.defaultdict(set)
    problems = collections.defaultdict(set)
    for month, (pax, dirs, issues, _) in months.items():
        totals.update(pax)
        for code in pax:
            reported_months[code].add(month)
        for code, values in dirs.items():
            directions[code].update(values)
        for code, values in issues.items():
            problems[code].update(values)
    iata_index, icao_index = collections.defaultdict(list), collections.defaultdict(list)
    for row in csv.DictReader(io.StringIO(airports)):
        if row["type"] != "closed":
            iata_index[row["iata_code"]].append(row)
            icao_index[row["gps_code"]].append(row)
    old = {r["iata"]: r for r in tsv(catalogue)}
    if len(old) != len(tsv(catalogue)):
        raise ValueError("duplicate catalogue IATA")
    historical = {r["iata"] for r in tsv(history)}
    candidates, review = [], []
    for code in sorted(set(totals) | set(problems)):
        iata = ""
        reason = None
        matches = icao_index[code]
        if problems[code]:
            reason = ",".join(sorted(problems[code]))
        elif reported_months[code] != set(range(1, 13)):
            reason = "incomplete_airport_year"
        elif directions[code] != {"pouso", "decolagem"}:
            reason = "missing_direction"
        elif len(matches) != 1:
            reason = "missing_or_ambiguous_icao"
        else:
            airport = matches[0]
            iata = airport["iata_code"]
            if (airport["ident"] != code or airport["iso_country"] != "BR"
                    or not re.fullmatch(r"[A-Z]{3}", iata) or len(iata_index[iata]) != 1):
                reason = "ambiguous_identity"
            elif iata in historical:
                reason = "historical_identity"
            elif iata not in old:
                reason = "no_existing_catalogue_row"
            elif totals[code] <= 0:
                reason = "zero_requires_separate_review"
            elif not re.fullmatch(r"wikidata-p3872-\d{4}-\d{2}-\d{2}", old[iata]["source"]):
                reason = "preserve_reviewed_source"
            elif int(old[iata]["year"]) > year:
                reason = "preserve_newer_observation"
        if reason:
            review.append({"icao": code, "iata": iata, "reason": reason,
                           "valid_months": sorted(reported_months[code])})
        else:
            candidates.append({"iata": iata, "icao": code, "passengers": totals[code], "year": year,
                               "source": source_url(year), "metric": "OPERATOR_LOCAL_AND_TRANSFER_MOVEMENTS",
                               "previous_passengers": int(old[iata]["passengers"]), "previous_year": int(old[iata]["year"])})
    if len({r["iata"] for r in candidates}) != len(candidates):
        raise ValueError("duplicate proposed IATA")
    return sorted(candidates, key=lambda row: row["iata"]), review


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
    return "\n".join(lines) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--year", type=int, required=True)
    parser.add_argument("--airports", type=pathlib.Path, required=True)
    parser.add_argument("--snapshot-dir", type=pathlib.Path)
    parser.add_argument("--retrieved-on", type=datetime.date.fromisoformat)
    parser.add_argument("--out", type=pathlib.Path, required=True)
    args = parser.parse_args()
    if not 2019 <= args.year <= 2100 or (args.snapshot_dir and not args.retrieved_on):
        parser.error("invalid year or missing original snapshot access date")
    airport_bytes = args.airports.read_bytes()
    if hashlib.sha256(airport_bytes).hexdigest() != PIN:
        raise ValueError("OurAirports snapshot checksum mismatch")
    months, evidence = {}, []
    for month in range(1, 13):
        url = source_url(args.year, month)
        if args.snapshot_dir:
            raw = (args.snapshot_dir / filename(args.year, month)).read_bytes()
        else:
            with urllib.request.urlopen(url, timeout=120) as response:
                raw = response.read(MAX_MONTH_BYTES + 1)
        if len(raw) > MAX_MONTH_BYTES:
            raise ValueError("monthly source exceeds size limit")
        months[month] = monthly(raw, args.year, month)
        evidence.append({"month": month, "url": url, "sha256": hashlib.sha256(raw).hexdigest(),
                         **months[month][3]})
        print("ANAC_MONTH " + json.dumps(evidence[-1]), flush=True)
    catalogue = (CAT / "airport-passengers.tsv").read_text(encoding="utf-8")
    history = (CAT / "airport-historical-codes.tsv").read_text(encoding="utf-8")
    candidates, review = plan(months, args.year, airport_bytes.decode("utf-8-sig"), catalogue, history)
    out = args.out.resolve()
    if out == CAT or CAT in out.parents:
        raise ValueError("output must not be in runtime catalogue")
    out.mkdir(parents=True, exist_ok=False)
    report = {"source": source_url(args.year), "metadata": METADATA,
              "metric": "OPERATOR_LOCAL_AND_TRANSFER_MOVEMENTS",
              "services": sorted(SERVICES), "year": args.year,
              "retrieved_on": (args.retrieved_on or datetime.datetime.now(datetime.timezone.utc).date()).isoformat(),
              "airport_snapshot_sha256": PIN, "base_catalogue_sha256": hashlib.sha256(catalogue.encode()).hexdigest(),
              "source_months": evidence, "candidate_count": len(candidates),
              "review_counts": dict(sorted(collections.Counter(r["reason"] for r in review).items())),
              "candidates": candidates, "review": review}
    (out / "report.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    (out / "airport-passengers.tsv").write_text(proposed_catalogue(catalogue, candidates), encoding="utf-8")
    print(json.dumps({key: value for key, value in report.items() if key not in ("source_months", "candidates", "review")}, indent=2))
    for row in candidates:
        print("ANAC_CANDIDATE " + json.dumps(row, separators=(",", ":")))


if __name__ == "__main__":
    main()
