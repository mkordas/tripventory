#!/usr/bin/env python3
"""Deterministic validator and coverage reporter for Airport Briefing JSON v1 records."""

from __future__ import annotations

import argparse
import datetime as dt
import json
import re
import sys
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

REPO_ROOT = Path(__file__).resolve().parent.parent
IDENTITIES_TSV = REPO_ROOT / "backend/src/main/resources/catalogue/airport-knowledge-identities.tsv"
WITHHELD_IDENTITIES_TSV = REPO_ROOT / "docs/research/airport-knowledge/withheld-identities.tsv"
DEFAULT_RESEARCH_DIR = REPO_ROOT / "docs/research/airport-knowledge/v1"

REQUIRED_TOP_KEYS = {
    "schemaVersion",
    "airportId",
    "iata",
    "terminals",
    "places",
    "services",
    "journeys",
    "offers",
    "evidence",
    "claims",
    "copyEn",
    "coverage",
}

FLOWS = {"ARRIVALS", "DEPARTURES", "TRANSIT", "MIXED", "UNKNOWN"}
SECURITY_SIDES = {"AIRSIDE", "LANDSIDE", "UNKNOWN"}
BORDER_SIDES = {
    "PRE_IMMIGRATION",
    "POST_IMMIGRATION",
    "DOMESTIC",
    "INTERNATIONAL_TRANSIT",
    "UNKNOWN",
}
PRICE_TYPES = {"FIXED", "FROM", "RANGE", "DYNAMIC", "FREE", "UNKNOWN"}
PRICE_UNITS = {
    "PER_PERSON",
    "PER_VEHICLE",
    "PER_GROUP",
    "PER_ROOM",
    "PER_HOUR",
    "PER_USE",
    "UNKNOWN",
}
COVERAGE_STATUSES = {
    "VERIFIED",
    "EXPLICIT_NO",
    "PARTIAL",
    "NOT_APPLICABLE",
    "NO_PUBLIC_DETAIL",
    "BLOCKED",
    "CONFLICT",
}

UUID_RE = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
IATA_RE = re.compile(r"^[A-Z0-9]{3}$")
CURRENCY_RE = re.compile(r"^[A-Z]{3}$")
DECIMAL_RE = re.compile(r"^(0|[1-9][0-9]*)(\.[0-9]{1,4})?$")
DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")


def load_identities(path: Path = IDENTITIES_TSV) -> dict[str, str]:
    identities: dict[str, str] = {}
    lines = path.read_text(encoding="utf-8").splitlines()
    if not lines or lines[0] != "iata\tgeo_entity_id":
        raise ValueError(f"{path}: unexpected header")
    for line in lines[1:]:
        if not line.strip():
            continue
        iata, geo_id = line.split("\t")
        if not IATA_RE.fullmatch(iata) or not UUID_RE.fullmatch(geo_id) or iata in identities or geo_id in identities.values():
            raise ValueError(f"{path}: invalid or duplicate airport identity: {line}")
        identities[iata] = geo_id
    return identities


def parse_iso_date(val: Any, ctx: str, errors: list[str]) -> dt.date | None:
    if val is None:
        return None
    if not isinstance(val, str) or not DATE_RE.match(val):
        errors.append(f"{ctx}: date must be ISO YYYY-MM-DD, got {val!r}")
        return None
    try:
        return dt.date.fromisoformat(val)
    except ValueError:
        errors.append(f"{ctx}: invalid calendar date {val!r}")
        return None


def validate_https_url(url: Any, ctx: str, errors: list[str]) -> None:
    if not isinstance(url, str) or not url:
        errors.append(f"{ctx}: url must be a non-empty string")
        return
    parsed = urlparse(url)
    if parsed.scheme != "https" or not parsed.hostname:
        errors.append(f"{ctx}: url must be https with a host, got {url!r}")
    if parsed.username is not None or parsed.password is not None:
        errors.append(f"{ctx}: url must not include user info")


def validate_record(
    doc: dict[str, Any],
    expected_iata: str | None,
    identities: dict[str, str],
    seen_airports: set[str],
    seen_iatas: set[str],
    as_of: dt.date,
    label: str,
    withheld_identities: dict[str, str] | None = None,
) -> list[str]:
    errors: list[str] = []
    if not isinstance(doc, dict):
        return [f"{label}: root must be a JSON object"]

    missing = REQUIRED_TOP_KEYS - set(doc.keys())
    if missing:
        errors.append(f"{label}: missing top-level keys: {sorted(missing)}")
        return errors

    if doc["schemaVersion"] != "1":
        errors.append(f"{label}: schemaVersion must be '1', got {doc['schemaVersion']!r}")

    iata = doc["iata"]
    airport_id = doc["airportId"]
    if not isinstance(iata, str) or not IATA_RE.match(iata):
        errors.append(f"{label}: invalid iata {iata!r}")
    elif expected_iata is not None and iata != expected_iata:
        errors.append(f"{label}: iata {iata!r} does not match filename {expected_iata!r}")

    if not isinstance(airport_id, str) or not UUID_RE.match(airport_id):
        errors.append(f"{label}: invalid airportId UUID {airport_id!r}")
    elif iata in identities and identities[iata] != airport_id:
        errors.append(
            f"{label}: airportId {airport_id} does not match canonical identity {identities[iata]} for {iata}"
        )
    elif iata not in identities:
        if (withheld_identities or {}).get(iata) != airport_id:
            errors.append(f"{label}: {iata} is missing from canonical runtime or withheld identities")

    if iata in seen_iatas:
        errors.append(f"{label}: duplicate iata {iata} across shards/files")
    if airport_id in seen_airports:
        errors.append(f"{label}: duplicate airportId {airport_id} across shards/files")
    seen_iatas.add(str(iata))
    seen_airports.add(str(airport_id))

    for list_key in ("terminals", "places", "services", "journeys", "offers", "evidence", "claims", "coverage"):
        if not isinstance(doc[list_key], list):
            errors.append(f"{label}: {list_key} must be a list")
    if not isinstance(doc["copyEn"], dict):
        errors.append(f"{label}: copyEn must be an object")
    if errors:
        return errors

    if iata in (withheld_identities or {}):
        if iata in identities:
            errors.append(f"{label}: withheld identity is also bound to runtime")
        if not doc["coverage"] or any(not isinstance(cov, dict) or cov.get("status") != "BLOCKED" for cov in doc["coverage"]):
            errors.append(f"{label}: withheld identity requires BLOCKED-only coverage")
        if any(doc[key] for key in ("places", "services", "journeys", "offers", "claims")) or any(
            not isinstance(t, dict) or t.get("active") is not False for t in doc["terminals"]
        ):
            errors.append(f"{label}: withheld identity cannot contain current passenger facts or active terminals")

    all_ids: set[str] = {iata}
    terminal_ids: set[str] = set()
    place_ids: set[str] = set()
    service_ids: set[str] = set()
    journey_ids: set[str] = set()
    offer_ids: set[str] = set()
    evidence_ids: set[str] = set()

    def register_id(obj: Any, bucket: set[str], kind: str, idx: int) -> str | None:
        if not isinstance(obj, dict):
            errors.append(f"{label}: {kind}[{idx}] must be an object")
            return None
        oid = obj.get("id")
        if not isinstance(oid, str) or not oid.strip():
            errors.append(f"{label}: {kind}[{idx}] requires non-empty string id")
            return None
        if oid in bucket:
            errors.append(f"{label}: duplicate {kind} id {oid!r}")
            return None
        if kind != "evidence" and oid in all_ids:
            errors.append(f"{label}: id collision {oid!r} in {kind}[{idx}]")
            return None
        bucket.add(oid)
        if kind != "evidence":
            all_ids.add(oid)
        return oid

    for i, term in enumerate(doc["terminals"]):
        register_id(term, terminal_ids, "terminals", i)

    for i, place in enumerate(doc["places"]):
        pid = register_id(place, place_ids, "places", i)
        if pid is None:
            continue
        p_aid = place.get("airportId", airport_id)
        if p_aid != airport_id:
            errors.append(f"{label}: places[{pid}].airportId {p_aid} != {airport_id}")
        flow = place.get("flow", "UNKNOWN")
        if flow not in FLOWS:
            errors.append(f"{label}: places[{pid}].flow invalid: {flow!r}")
        sec = place.get("securitySide", "UNKNOWN")
        if sec not in SECURITY_SIDES:
            errors.append(f"{label}: places[{pid}].securitySide invalid: {sec!r}")
        border = place.get("borderSide", "UNKNOWN")
        if border not in BORDER_SIDES:
            errors.append(f"{label}: places[{pid}].borderSide invalid: {border!r}")
        map_url = place.get("officialMapUrl")
        if map_url is not None:
            validate_https_url(map_url, f"{label}: places[{pid}].officialMapUrl", errors)

    copy_en: dict[str, Any] = doc["copyEn"]
    for k, v in copy_en.items():
        if not isinstance(k, str) or not k.strip() or not isinstance(v, str) or not v.strip():
            errors.append(f"{label}: copyEn[{k!r}] must map non-empty key to non-empty string")

    for i, svc in enumerate(doc["services"]):
        sid = register_id(svc, service_ids, "services", i)
        if sid is None:
            continue
        pid = svc.get("placeId")
        if pid is not None and pid not in place_ids:
            errors.append(f"{label}: services[{sid}].placeId {pid!r} not found in places")
        ikey = svc.get("instructionKey")
        if ikey is not None and ikey not in copy_en:
            errors.append(f"{label}: services[{sid}].instructionKey {ikey!r} missing from copyEn")

    for i, jrn in enumerate(doc["journeys"]):
        jid = register_id(jrn, journey_ids, "journeys", i)
        if jid is None:
            continue
        if not jrn.get("origin") or not jrn.get("destination"):
            errors.append(f"{label}: journeys[{jid}] requires origin and destination")
        ikey = jrn.get("instructionKey")
        if ikey is not None and ikey not in copy_en:
            errors.append(f"{label}: journeys[{jid}].instructionKey {ikey!r} missing from copyEn")

    for i, off in enumerate(doc["offers"]):
        oid = register_id(off, offer_ids, "offers", i)
        if oid is None:
            continue
        sid = off.get("serviceId")
        jid = off.get("journeyId")
        if (sid is None) == (jid is None):
            errors.append(f"{label}: offers[{oid}] must set exactly one of serviceId or journeyId")
        elif sid is not None and sid not in service_ids:
            errors.append(f"{label}: offers[{oid}].serviceId {sid!r} not found in services")
        elif jid is not None and jid not in journey_ids:
            errors.append(f"{label}: offers[{oid}].journeyId {jid!r} not found in journeys")

        ptype = off.get("priceType", "UNKNOWN")
        if ptype not in PRICE_TYPES:
            errors.append(f"{label}: offers[{oid}].priceType invalid: {ptype!r}")
        unit = off.get("unit", "UNKNOWN")
        if unit not in PRICE_UNITS:
            errors.append(f"{label}: offers[{oid}].unit invalid: {unit!r}")

        amount = off.get("amount")
        currency = off.get("currency")
        if amount is not None:
            if not isinstance(amount, str) or not DECIMAL_RE.match(amount):
                errors.append(f"{label}: offers[{oid}].amount must be a decimal string (no Float), got {amount!r}")
            if not isinstance(currency, str) or not CURRENCY_RE.match(currency):
                errors.append(f"{label}: offers[{oid}].currency must be 3-letter ISO code when amount is set, got {currency!r}")
            if ptype == "FREE" and isinstance(amount, str) and DECIMAL_RE.match(amount) and float(amount) > 0:
                errors.append(f"{label}: offers[{oid}] marked FREE cannot have positive amount {amount!r}")
        elif currency is not None and (not isinstance(currency, str) or not CURRENCY_RE.match(currency)):
            errors.append(f"{label}: offers[{oid}].currency invalid: {currency!r}")

        vf = parse_iso_date(off.get("validFrom"), f"{label}: offers[{oid}].validFrom", errors)
        vt = parse_iso_date(off.get("validTo"), f"{label}: offers[{oid}].validTo", errors)
        if vf and vt and vf > vt:
            errors.append(f"{label}: offers[{oid}] validFrom {vf} > validTo {vt}")

    for i, ev in enumerate(doc["evidence"]):
        eid = register_id(ev, evidence_ids, "evidence", i)
        if eid is None:
            continue
        validate_https_url(ev.get("url"), f"{label}: evidence[{eid}].url", errors)
        if not ev.get("publisher"):
            errors.append(f"{label}: evidence[{eid}] requires publisher")
        if not ev.get("locator"):
            errors.append(f"{label}: evidence[{eid}] requires locator")
        verified = parse_iso_date(ev.get("verifiedOn"), f"{label}: evidence[{eid}].verifiedOn", errors)
        if verified is None:
            errors.append(f"{label}: evidence[{eid}] requires verifiedOn")
        elif verified > as_of:
            errors.append(f"{label}: evidence[{eid}].verifiedOn {verified} is after as-of {as_of}")
        vf = parse_iso_date(ev.get("validFrom"), f"{label}: evidence[{eid}].validFrom", errors)
        vt = parse_iso_date(ev.get("validTo"), f"{label}: evidence[{eid}].validTo", errors)
        parse_iso_date(ev.get("reviewDue"), f"{label}: evidence[{eid}].reviewDue", errors)
        if vf and vt and vf > vt:
            errors.append(f"{label}: evidence[{eid}] validFrom {vf} > validTo {vt}")

    for i, claim in enumerate(doc["claims"]):
        if not isinstance(claim, dict):
            errors.append(f"{label}: claims[{i}] must be an object")
            continue
        subj = claim.get("subjectId")
        if subj not in all_ids:
            errors.append(f"{label}: claims[{i}].subjectId {subj!r} not found")
        fields = claim.get("fields")
        if not isinstance(fields, list) or not fields or not all(isinstance(f, str) and f for f in fields):
            errors.append(f"{label}: claims[{i}].fields must be a non-empty list of strings")
        eids = claim.get("evidenceIds")
        if not isinstance(eids, list) or not eids:
            errors.append(f"{label}: claims[{i}].evidenceIds must be a non-empty list")
        else:
            for eid in eids:
                if eid not in evidence_ids:
                    errors.append(f"{label}: claims[{i}] references unknown evidenceId {eid!r}")
        parse_iso_date(claim.get("validFrom"), f"{label}: claims[{i}].validFrom", errors)
        parse_iso_date(claim.get("validTo"), f"{label}: claims[{i}].validTo", errors)
        parse_iso_date(claim.get("reviewDue"), f"{label}: claims[{i}].reviewDue", errors)

    for i, cov in enumerate(doc["coverage"]):
        if not isinstance(cov, dict):
            errors.append(f"{label}: coverage[{i}] must be an object")
            continue
        status = cov.get("status")
        if status not in COVERAGE_STATUSES:
            errors.append(f"{label}: coverage[{i}].status invalid: {status!r}")
        for req in ("terminals", "scenarios", "topics"):
            val = cov.get(req)
            if not isinstance(val, list) or not val:
                errors.append(f"{label}: coverage[{i}].{req} must be a non-empty list")

    return errors


def validate_scenarios(scenarios_path: Path, records: dict[str, dict[str, Any]]) -> list[str]:
    errors: list[str] = []
    data = json.loads(scenarios_path.read_text(encoding="utf-8"))
    scenarios = data.get("scenarios", [])
    if not isinstance(scenarios, list) or not scenarios:
        return [f"{scenarios_path}: scenarios must be a non-empty list"]
    for i, sc in enumerate(scenarios):
        iata = sc.get("iata")
        if iata not in records:
            errors.append(f"{scenarios_path}: scenario[{i}] iata {iata!r} has no loaded record")
            continue
        rec = records[iata]
        known_ids = {iata}
        for key in ("terminals", "places", "services", "journeys", "offers", "evidence"):
            for item in rec.get(key, []):
                if isinstance(item, dict) and "id" in item:
                    known_ids.add(item["id"])
        for ref_key in ("expectedIds", "excludedIds"):
            for ref in sc.get(ref_key, []):
                if ref not in known_ids:
                    errors.append(f"{scenarios_path}: scenario[{sc.get('id', i)}].{ref_key} unknown id {ref!r} in {iata}")
        if not sc.get("reasonEn"):
            errors.append(f"{scenarios_path}: scenario[{sc.get('id', i)}] missing reasonEn")
    return errors


def print_report(records: dict[str, dict[str, Any]], as_of: dt.date) -> None:
    total = len(records)
    has_water_loc = 0
    has_shower_price = 0
    has_lounges = 0
    has_transit_modes = 0
    has_night_variant = 0
    reused_evidence = 0
    refresh_due: list[tuple[str, str, str]] = []

    for iata in sorted(records):
        rec = records[iata]
        svc_by_id = {s["id"]: s for s in rec["services"] if isinstance(s, dict) and "id" in s}
        place_ids = {p["id"] for p in rec["places"] if isinstance(p, dict) and "id" in p}
        ev_refs: dict[str, int] = {}
        for cl in rec["claims"]:
            for eid in cl.get("evidenceIds", []):
                ev_refs[eid] = ev_refs.get(eid, 0) + 1
        reused_evidence += sum(1 for c in ev_refs.values() if c > 1)

        if any(
            s.get("category") == "WATER_REFILL"
            and s.get("placeId") in place_ids
            and any(p["id"] == s["placeId"] and p.get("terminal") not in (None, "", "unspecified") and bool(p.get("gateOrLandmark")) for p in rec["places"])
            for s in svc_by_id.values()
        ):
            has_water_loc += 1
        shower_ids = {sid for sid, s in svc_by_id.items() if s.get("category") == "SHOWER"}
        if any(
            o.get("serviceId") in shower_ids and o.get("priceType") in {"FIXED", "FREE", "FROM", "RANGE"}
            for o in rec["offers"]
        ):
            has_shower_price += 1
        if any(
            s.get("category") == "LOUNGE"
            and any(p["id"] == s.get("placeId") and p.get("terminal") not in (None, "", "unspecified") and bool(p.get("gateOrLandmark")) for p in rec["places"])
            for s in svc_by_id.values()
        ):
            has_lounges += 1
        if len(rec["journeys"]) >= 1:
            has_transit_modes += 1
        if any("overnight" in (sc.lower() for sc in cov.get("scenarios", [])) for cov in rec["coverage"] if cov.get("status") in {"VERIFIED", "EXPLICIT_NO", "PARTIAL"}):
            has_night_variant += 1

        for ev in rec["evidence"]:
            due = ev.get("reviewDue") or ev.get("validTo")
            if due and due <= as_of.isoformat():
                refresh_due.append((iata, ev["id"], due))

    print(f"Airport Briefing Report (as of {as_of.isoformat()})")
    print(f"- Total detailed records: {total}")
    print(f"- Exact water refill location: {has_water_loc}/{total}")
    print(f"- Known shower price/free: {has_shower_price}/{total}")
    print(f"- Lounge entries catalogued: {has_lounges}/{total}")
    print(f"- City transit journey options: {has_transit_modes}/{total}")
    print(f"- Overnight scenario checked (VERIFIED/EXPLICIT_NO/PARTIAL): {has_night_variant}/{total}")
    print(f"- Reused evidence entries (>1 claim): {reused_evidence}")
    print(f"- Evidence due for refresh (<= {as_of.isoformat()}): {len(refresh_due)}")
    for iata, eid, due in refresh_due[:20]:
        print(f"  - {iata} {eid} (due {due})")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("dir", nargs="?", type=Path, default=DEFAULT_RESEARCH_DIR)
    # Default to the current UTC day; explicit --as-of remains reproducible for audits.
    parser.add_argument("--as-of", default=dt.datetime.now(dt.timezone.utc).date().isoformat(),
                        help="ISO date YYYY-MM-DD (default: current UTC day)")
    parser.add_argument("--report", action="store_true", help="Print measurable coverage report")
    args = parser.parse_args(argv)

    as_of = dt.date.fromisoformat(args.as_of)
    identities = load_identities()
    withheld = load_identities(WITHHELD_IDENTITIES_TSV)
    if set(identities) & set(withheld) or set(identities.values()) & set(withheld.values()):
        print("FAIL: withheld airport identities overlap runtime identities", file=sys.stderr)
        return 1
    seen_airports: set[str] = set()
    seen_iatas: set[str] = set()
    all_errors: list[str] = []
    records: dict[str, dict[str, Any]] = {}

    json_files = sorted(p for p in args.dir.rglob("*.json") if p.name != "pilot-scenarios.json")
    for path in json_files:
        try:
            doc = json.loads(path.read_text(encoding="utf-8"))
        except Exception as exc:
            all_errors.append(f"{path}: failed to parse JSON: {exc}")
            continue
        expected_iata = path.stem if len(path.stem) == 3 and path.stem.isupper() else None
        errs = validate_record(doc, expected_iata, identities, seen_airports, seen_iatas, as_of, str(path), withheld)
        all_errors.extend(errs)
        if isinstance(doc.get("iata"), str):
            records[doc["iata"]] = doc

    for sc_path in sorted(args.dir.rglob("pilot-scenarios.json")):
        all_errors.extend(validate_scenarios(sc_path, records))

    if args.dir.resolve() == DEFAULT_RESEARCH_DIR.resolve() and set(withheld) - set(records):
        all_errors.append(f"Missing withheld research records: {sorted(set(withheld) - set(records))}")

    if all_errors:
        print(f"FAIL: {len(all_errors)} validation error(s):", file=sys.stderr)
        for err in all_errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print(f"OK: validated {len(records)} Airport Briefing record(s) with 0 errors.")
    if args.report:
        print_report(records, as_of)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
