#!/usr/bin/env python3
"""Deterministic builder and verifier for the TV-1198 Airport Briefing scope manifest (S = E u G)."""

from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import sys
import uuid
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parent.parent
PASSENGERS_TSV = REPO_ROOT / "backend/src/main/resources/catalogue/airport-passengers.tsv"
IDENTITIES_TSV = REPO_ROOT / "backend/src/main/resources/catalogue/airport-knowledge-identities.tsv"
DETAIL_ONLY_IDENTITIES_TSV = REPO_ROOT / "docs/research/airport-knowledge/detail-only-identities.tsv"
WITHHELD_TSV = REPO_ROOT / "docs/research/airport-knowledge/withheld-identities.tsv"
RESEARCH_DIR = REPO_ROOT / "docs/research/airport-knowledge/v1"
DEFAULT_MANIFEST = RESEARCH_DIR / "scope-manifest.json"

EXCLUDED_CLOSED_HUBS = {
    "TXL": {"reason": "Closed 2020-11-08 (replaced by BER)", "snapshotRank": 117},
    "HEW": {"reason": "Closed 2001-03-28 (code reused by GA field CN-0238)", "snapshotRank": 190},
}

REPLACEMENTS = {
    "HET": {
        "newIcao": "ZBHH",
        "ourAirportsIdent": "CN-0418",
        "note": "Hohhot Shengle International opened 2026-11-26 replacing Hohhot Baita",
    }
}

# Poland passenger airports (15 active scheduled/seasonal civil airports, ULC 2025/2026)
POLAND_AIRPORTS = {
    "WAW": "EPWA",
    "KRK": "EPKK",
    "KTW": "EPKT",
    "GDN": "EPGD",
    "WRO": "EPWR",
    "POZ": "EPPO",
    "WMI": "EPMO",
    "RZE": "EPRZ",
    "SZZ": "EPSC",
    "BZG": "EPBY",
    "LUZ": "EPLB",
    "LCJ": "EPLL",
    "SZY": "EPSY",
    "RDO": "EPRA",
    "IEG": "EPZG",
}

# Key European hub & LCC verification sets (subset of E; full E/W/R discovery requires official live route maps)
EUROPEAN_CORE_AIRPORTS = {
    # Poland
    *POLAND_AIRPORTS.keys(),
    # Italy
    "MXP", "BGY", "LIN", "FCO", "CIA", "NAP", "VCE", "TSF", "BLQ", "PSA", "FLR", "CTA", "PMO", "BRI", "BDS", "TRN", "VRN", "CAG", "OLB", "AHO", "SUF", "TRS", "GOA", "AOI", "PSR", "PEG", "REG", "RMI", "CIY", "TPS",
    # Spain & Portugal
    "MAD", "BCN", "GRO", "REU", "ALC", "AGP", "PMI", "IBZ", "MAH", "VLC", "SVQ", "BIO", "TFS", "TFN", "LPA", "ACE", "FUE", "SPC", "SDR", "SCQ", "OVD", "ZAZ", "VGO", "LCG", "GRX", "LEI", "RMU", "XRY", "LIS", "OPO", "FAO", "FNC", "PDL", "TER",
    # UK & Ireland
    "LHR", "LGW", "STN", "LTN", "LCY", "MAN", "EDI", "BHX", "BRS", "GLA", "NCL", "LPL", "EMA", "BFS", "BHD", "ABZ", "LBA", "SOU", "SEN", "CWL", "PIK", "BOH", "EXT", "NQY", "INV", "LDY", "BRR", "DUB", "SNN", "ORK", "NOC", "KIR",
    # France & Benelux
    "CDG", "ORY", "BVA", "NCE", "LYS", "MRS", "TLS", "BOD", "NTE", "BSL", "LIL", "SXB", "RNS", "MPL", "BIQ", "BZR", "CCF", "FNI", "PGF", "FSC", "AJA", "BIA", "BRU", "CRL", "ANR", "OST", "LGG", "AMS", "EIN", "RTM", "MST", "GRQ", "LUX",
    # DACH
    "FRA", "HHN", "MUC", "FMM", "BER", "DUS", "NRN", "HAM", "STR", "CGN", "NUE", "HAJ", "BRE", "DTM", "FKB", "LEJ", "DRS", "PAD", "FMO", "SCN", "RLG", "ZRH", "GVA", "BRN", "VIE", "SZG", "INN", "GRZ", "LNZ", "KLU",
    # Nordics & Baltics
    "ARN", "NYO", "BMA", "GOT", "MMX", "VST", "ORB", "CPH", "BLL", "AAL", "AAR", "OSL", "TRF", "BGO", "TRD", "SVG", "TOS", "BOO", "AES", "KRS", "SVJ", "HEL", "TMP", "TKU", "OUL", "RVN", "KEF", "AEY", "VNO", "KUN", "PLQ", "RIX", "TLL", "FAE",
    # Central, South-East & Eastern Europe
    "PRG", "BRQ", "OSR", "PED", "BTS", "KSC", "TAT", "BUD", "DEB", "OTP", "BBU", "CLJ", "TSR", "IAS", "SBZ", "CRA", "SCV", "OMR", "BCM", "CND", "SOF", "VAR", "BOJ", "PDV", "ATH", "SKG", "HER", "RHO", "CFU", "CHQ", "JMK", "JTR", "KGS", "ZTH", "PVK", "EFL", "KLX", "AXD", "SKP", "OHD", "TIA", "ZAG", "SPU", "DBV", "ZAD", "PUY", "RJK", "OSI", "LJU", "BEG", "INI", "SJJ", "TZL", "BNX", "TGD", "TIV", "PRN", "LCA", "PFO", "MLA", "RMO", "KBP", "IEV", "LWO", "ODS", "EVN", "TBS", "BUS", "KUT", "GIB", "ADB", "IST", "SAW", "AYT", "ESB", "DLM", "BJV",
}

# Verified baseline subsets (marked explicitly as provisional baseline pending live carrier API reconciliation)
WIZZ_EUROPEAN_BASELINE = {
    "WAW", "KRK", "KTW", "GDN", "WRO", "POZ", "RZE", "SZZ", "LUZ", "RDO",
    "BUD", "DEB", "LTN", "LGW", "VIE", "OTP", "BBU", "CLJ", "TSR", "IAS", "SBZ", "CRA", "SCV", "BCM",
    "SOF", "VAR", "BOJ", "TIA", "SKP", "BEG", "INI", "SJJ", "TZL", "TGD", "PRN",
    "FCO", "CIA", "MXP", "BGY", "NAP", "VCE", "TSF", "BLQ", "PSA", "CTA", "PMO", "BRI", "TRN", "VRN", "CAG", "OLB", "AHO", "SUF", "RMI", "TPS",
    "BCN", "MAD", "ALC", "AGP", "PMI", "VLC", "SVQ", "BIO", "TFS", "LPA", "ACE", "FUE", "ZAZ", "LIS", "OPO", "FAO", "FNC",
    "CRL", "EIN", "DTM", "CGN", "HHN", "FMM", "HAM", "STR", "NUE", "BER", "FKB", "BSL", "LYS", "NCE", "BVA",
    "PRG", "BTS", "KSC", "VNO", "KUN", "PLQ", "RIX", "TLL", "LCA", "MLA", "ATH", "SKG", "HER", "RHO", "CFU", "CHQ", "JMK", "JTR", "ZTH",
    "KUT", "EVN", "RMO", "TRF", "MMX", "ARN", "CPH", "BLL", "TKU", "KEF", "SPU", "DBV", "RJK", "OSI", "LJU", "ABZ", "GLA",
}

RYANAIR_EUROPEAN_BASELINE = {
    "WAW", "KRK", "KTW", "GDN", "WRO", "POZ", "WMI", "RZE", "SZZ", "BZG", "LUZ", "LCJ", "SZY",
    "DUB", "SNN", "ORK", "NOC", "KIR", "STN", "LTN", "LGW", "MAN", "EDI", "BHX", "BRS", "GLA", "NCL", "LPL", "EMA", "BFS", "ABZ", "LBA", "PIK", "BOH", "EXT", "NQY",
    "MXP", "BGY", "FCO", "CIA", "NAP", "VCE", "TSF", "BLQ", "PSA", "CTA", "PMO", "BRI", "BDS", "TRN", "VRN", "CAG", "OLB", "AHO", "SUF", "TRS", "GOA", "AOI", "PSR", "PEG", "REG", "RMI", "CIY", "TPS",
    "BCN", "GRO", "REU", "MAD", "ALC", "AGP", "PMI", "IBZ", "MAH", "VLC", "SVQ", "BIO", "TFS", "TFN", "LPA", "ACE", "FUE", "SDR", "SCQ", "OVD", "ZAZ", "VGO", "LCG", "XRY", "RMU", "LIS", "OPO", "FAO", "FNC", "PDL", "TER",
    "CRL", "BRU", "EIN", "MST", "LUX", "BVA", "MRS", "TLS", "BOD", "NTE", "LIL", "SXB", "MPL", "BIQ", "BZR", "CCF", "FNI", "PGF", "FSC",
    "FRA", "HHN", "BER", "CGN", "DTM", "NRN", "FMM", "NUE", "HAM", "BRE", "FKB", "FMO", "STR", "VIE", "SZG", "KLU", "LNZ", "BSL",
    "ARN", "NYO", "GOT", "MMX", "VST", "ORB", "CPH", "BLL", "AAR", "AAL", "OSL", "TRF", "HEL", "RVN", "VNO", "KUN", "PLQ", "RIX", "TLL",
    "PRG", "BRQ", "OSR", "PED", "BTS", "KSC", "BUD", "OTP", "CLJ", "IAS", "SOF", "VAR", "BOJ", "PDV",
    "ATH", "SKG", "HER", "RHO", "CFU", "CHQ", "JMK", "JTR", "KGS", "ZTH", "PVK", "EFL", "KLX", "TIA", "ZAG", "SPU", "DBV", "ZAD", "PUY", "RJK", "OSI", "TGD", "BNX", "SJJ", "LCA", "PFO", "MLA",
}


def ourairports_uuid(ident: str) -> str:
    b = bytearray(hashlib.md5(f"OURAIRPORTS:{ident}".encode("utf-8")).digest())
    b[6] = (b[6] & 0x0F) | 0x30
    b[8] = (b[8] & 0x3F) | 0x80
    return str(uuid.UUID(bytes=bytes(b)))


def load_tsv_map(path: Path) -> dict[str, str]:
    result: dict[str, str] = {}
    for line in path.read_text(encoding="utf-8").splitlines()[1:]:
        if line.strip():
            k, v = line.split("\t")
            result[k] = v
    return result


def compute_global_top200(passengers_path: Path = PASSENGERS_TSV) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    rows_by_iata: dict[str, list[tuple[int, str, int, str]]] = {}
    for line in passengers_path.read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#") or line.startswith("iata\t"):
            continue
        iata, pax, yr, src, metric = line.split("\t")
        rows_by_iata.setdefault(iata, []).append((int(yr), metric, int(pax), src))

    ranked: list[tuple[int, str, int, str]] = []
    for iata, rows in rows_by_iata.items():
        tp = [r for r in rows if r[1] == "TOTAL_PASSENGERS"]
        if not tp:
            continue
        non_pand = [r for r in tp if r[0] not in (2020, 2021)]
        cand = non_pand if non_pand else tp
        max_yr = max(r[0] for r in cand)
        best = max((r for r in cand if r[0] == max_yr), key=lambda r: r[2])
        ranked.append((best[2], iata, best[0], best[3]))
    ranked.sort(key=lambda x: (-x[0], x[1]))

    g_list: list[dict[str, Any]] = []
    exclusions: list[dict[str, Any]] = []
    for snapshot_rank, (pax, iata, yr, src) in enumerate(ranked, 1):
        if iata in EXCLUDED_CLOSED_HUBS:
            exclusions.append({
                "iata": iata,
                "snapshotRank": snapshot_rank,
                "passengers": pax,
                "year": yr,
                "reason": EXCLUDED_CLOSED_HUBS[iata]["reason"],
            })
            continue
        if len(g_list) < 200:
            entry: dict[str, Any] = {
                "gRank": len(g_list) + 1,
                "snapshotRank": snapshot_rank,
                "iata": iata,
                "passengers": pax,
                "year": yr,
                "source": src,
            }
            if iata in REPLACEMENTS:
                entry["replacement"] = REPLACEMENTS[iata]
            g_list.append(entry)
        else:
            break
    return g_list, exclusions


def build_manifest(as_of: str | None = None) -> dict[str, Any]:
    audit_date = as_of or dt.datetime.now(dt.timezone.utc).date().isoformat()
    identities = load_tsv_map(IDENTITIES_TSV)
    detail_only = load_tsv_map(DETAIL_ONLY_IDENTITIES_TSV) if DETAIL_ONLY_IDENTITIES_TSV.exists() else {}
    withheld = load_tsv_map(WITHHELD_TSV)
    g_list, exclusions = compute_global_top200()
    g_set = {e["iata"] for e in g_list}
    e_set = set(EUROPEAN_CORE_AIRPORTS)
    w_set = set(WIZZ_EUROPEAN_BASELINE)
    r_set = set(RYANAIR_EUROPEAN_BASELINE)
    s_set = e_set | g_set

    published_records: set[str] = set()
    for p in RESEARCH_DIR.rglob("*.json"):
        if p.name in {"pilot-scenarios.json", "scope-manifest.json"}:
            continue
        if len(p.stem) == 3 and p.stem.isupper():
            published_records.add(p.stem)

    # Readable/usable runtime records (excluding withheld BLOCKED-only records)
    p_usable = published_records - set(withheld.keys())

    # Physical duplicate check across runtime + detail-only + withheld registries
    all_uuids: list[str] = list(identities.values()) + list(detail_only.values()) + list(withheld.values())
    duplicate_uuids = len(all_uuids) - len(set(all_uuids))

    airports_entries: list[dict[str, Any]] = []
    g_rank_by_iata = {e["iata"]: e["gRank"] for e in g_list}
    for iata in sorted(s_set):
        status = "WITHHELD" if iata in withheld else ("ACTIVE" if iata in p_usable else "PENDING_RESEARCH")
        if iata == "WMI":
            note = "Verified seasonal/winter 2026-27 Ryanair hub near Warsaw; distinct from WAW"
        else:
            note = None
        entry: dict[str, Any] = {
            "iata": iata,
            "airportId": identities.get(iata) or detail_only.get(iata) or withheld.get(iata) or (ourairports_uuid(POLAND_AIRPORTS[iata]) if iata in POLAND_AIRPORTS else None),
            "sets": sorted(
                ([ "G" ] if iata in g_set else [])
                + ([ "E" ] if iata in e_set else [])
                + ([ "PL" ] if iata in POLAND_AIRPORTS else [])
                + ([ "W" ] if iata in w_set else [])
                + ([ "R" ] if iata in r_set else [])
            ),
            "gRank": g_rank_by_iata.get(iata),
            "status": status,
            "hasBriefingJson": iata in published_records,
            "inRuntimeIdentities": iata in identities,
        }
        if note:
            entry["note"] = note
        airports_entries.append(entry)

    return {
        "schemaVersion": "1",
        "auditDate": audit_date,
        "rankingSource": "backend/src/main/resources/catalogue/airport-passengers.tsv (TOTAL_PASSENGERS, latest non-pandemic year, descending then IATA)",
        "carrierListsStatus": "PROVISIONAL_BASELINE (official Wizz Air / Ryanair route-map API reconciliation pending live verification)",
        "counts": {
            "G": len(g_set),
            "E_baseline": len(e_set),
            "PL": len(POLAND_AIRPORTS),
            "W_baseline": len(w_set),
            "R_baseline": len(r_set),
            "S_union": len(s_set),
            "P_usable": len(p_usable),
            "P_withheld": len(withheld),
            "intersection_E_G": len(e_set & g_set),
            "intersection_W_R": len(w_set & r_set),
            "duplicate_physical_uuids": duplicate_uuids,
            "missing_G_minus_P": len(g_set - p_usable),
            "missing_E_minus_P": len(e_set - p_usable),
            "missing_W_minus_P": len(w_set - p_usable),
            "missing_R_minus_P": len(r_set - p_usable),
        },
        "exclusions": exclusions,
        "withheld": [{"iata": k, "airportId": v, "status": "BLOCKED"} for k, v in sorted(withheld.items())],
        "missing": {
            "G_minus_P": sorted(g_set - p_usable),
            "E_minus_P": sorted(e_set - p_usable),
            "W_minus_P": sorted(w_set - p_usable),
            "R_minus_P": sorted(r_set - p_usable),
            "PL_minus_P": sorted(set(POLAND_AIRPORTS) - p_usable),
        },
        "airports": airports_entries,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true", help="Write scope-manifest.json")
    parser.add_argument("--check", action="store_true", help="Verify |G|==200 and no duplicate UUIDs")
    parser.add_argument("--as-of", default=None, help="Audit date YYYY-MM-DD")
    parser.add_argument("--output", type=Path, default=DEFAULT_MANIFEST)
    args = parser.parse_args(argv)

    manifest = build_manifest(args.as_of)
    if args.write:
        args.output.write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        print(f"Wrote {args.output}")

    c = manifest["counts"]
    print(
        f"Scope manifest ({manifest['auditDate']}): |G|={c['G']}, |E_base|={c['E_baseline']}, "
        f"|PL|={c['PL']}, |W_base|={c['W_baseline']}, |R_base|={c['R_baseline']}, |S|={c['S_union']}, "
        f"|P_usable|={c['P_usable']}, withheld={c['P_withheld']}, dup_uuids={c['duplicate_physical_uuids']}"
    )
    print(
        f"Differences: G-P={c['missing_G_minus_P']} {manifest['missing']['G_minus_P']}, "
        f"PL-P={len(manifest['missing']['PL_minus_P'])} {manifest['missing']['PL_minus_P']}, "
        f"E-P={c['missing_E_minus_P']}, W-P={c['missing_W_minus_P']}, R-P={c['missing_R_minus_P']}"
    )
    if args.check:
        if c["G"] != 200:
            print(f"FAIL: |G| must be 200, got {c['G']}", file=sys.stderr)
            return 1
        if c["duplicate_physical_uuids"] != 0:
            print(f"FAIL: duplicate physical UUIDs detected: {c['duplicate_physical_uuids']}", file=sys.stderr)
            return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
