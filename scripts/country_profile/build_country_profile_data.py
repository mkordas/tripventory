#!/usr/bin/env python3
"""
Deterministic generator for Tripventory Country Profile static datasets.
Reads canonical repository sources (iso-territories.json, territories-i18n/en.properties,
country-population.properties, tourist-arrivals.properties, travel-safety.properties,
continents-m49.json) plus scripts/country_profile/curated_seed_data.py.

Outputs compact TSV/JSON files (< 512 KB each) under:
  backend/src/main/resources/catalogue/country-profile/
and reproducible coverage/calibration reports under:
  docs/research/country-profile/

Never fabricates missing data: unverified fields remain explicitly empty / UNKNOWN.
"""

from __future__ import annotations

import csv
import json
import math
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
CAT = ROOT / "backend" / "src" / "main" / "resources" / "catalogue"
OUT = CAT / "country-profile"
DOCS = ROOT / "docs" / "research" / "country-profile"

sys.path.insert(0, str(Path(__file__).resolve().parent))
from curated_seed_data import CURATED_COUNTRIES, CURRENCY_NAMES, EU_SCHENGEN_ID_OK  # noqa: E402

REVIEWED_AT = "2026-12-24"
MFA_BASE_URL = "https://www.gov.pl/web/dyplomacja/informacje-dla-podrozujacych"


def read_props(path: Path) -> dict[str, str]:
    data: dict[str, str] = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        s = line.strip()
        if not s or s.startswith("#") or "=" not in s:
            continue
        k, v = s.split("=", 1)
        data[k.strip()] = v.strip()
    return data


def compute_score(s: float, b: float, d: float, v: float) -> tuple[float, float, bool]:
    raw = 0.45 * s + 0.30 * b + 0.15 * d + 0.10 * v
    floor_applied = False
    total = raw
    if s >= 9.5 and b >= 9.0:
        fl = max(0.0, s - 1.0)
        if raw < fl:
            total = fl
            floor_applied = True
    return round(raw, 4), round(total, 4), floor_applied


def write_tsv(path: Path, headers: list[str], rows: list[list[object]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, delimiter="\t", lineterminator="\n")
        w.writerow(headers)
        for row in rows:
            w.writerow(["" if x is None else x for x in row])


def main() -> None:
    iso_raw = json.loads((CAT / "iso-territories.json").read_text(encoding="utf-8"))["territories"]
    iso_by_key = {t["mapKey"]: t for t in iso_raw}
    en_names = read_props(CAT / "territories-i18n" / "en.properties")
    pop_props = read_props(CAT / "country-population.properties")
    arr_props = read_props(CAT / "tourist-arrivals.properties")
    safety_props = read_props(CAT / "travel-safety.properties")
    m49 = json.loads((CAT / "continents-m49.json").read_text(encoding="utf-8"))
    m49_sub = {s["code"]: s["name"] for s in m49.get("m49Subregions", [])}
    m49_ter = {t["isoAlpha3"]: t for t in m49.get("territories", [])}

    all_keys = sorted(en_names.keys())
    assert len(all_keys) == 270, f"Expected 270 canonical destinations, got {len(all_keys)}"

    essentials_rows: list[list[object]] = []
    entry_rows: list[list[object]] = []
    atlas_rows: list[list[object]] = []
    score_rows: list[list[object]] = []
    season_rows: list[list[object]] = []
    phrase_rows: list[list[object]] = []

    cov = {
        "total": len(all_keys),
        "water_verified": 0, "power_verified": 0, "card_cash_verified": 0,
        "driving_verified": 0, "tz_verified": 0, "entry_pl_verified": 0,
        "language_verified": 0, "units_verified": 0, "score_verified": 0,
        "atlas_area_verified": 0, "population_present": 0, "safety_present": 0,
        "seasonality_present": 0, "phrases_present": 0,
    }
    region_totals: dict[str, list[int]] = {}
    cal_rows: list[tuple[str, str, float, float, float, float, float, float, bool, str]] = []

    for key in all_keys:
        iso_entry = iso_by_key.get(key)
        iso2 = iso_entry["isoAlpha2"] if iso_entry else ""
        iso3 = iso_entry["isoAlpha3"] if iso_entry else key
        name = en_names[key]
        lat = iso_entry["centerLatitude"] if iso_entry else ""
        lon = iso_entry["centerLongitude"] if iso_entry else ""
        lookup_code = iso2 or key

        pop_val = pop_props.get(lookup_code)
        if pop_val is not None:
            cov["population_present"] += 1
        arr_val = arr_props.get(lookup_code)
        safety_val = safety_props.get(lookup_code)
        if safety_val is not None:
            cov["safety_present"] += 1

        m49_entry = m49_ter.get(iso3)
        if m49_entry:
            reg_code = m49_entry.get("m49Region", "")
            sub_code = m49_entry.get("m49Subregion", "")
            continent = {
                "002": "AF",
                "142": "AS",
                "150": "EU",
                "009": "OC",
                "010": "AN",
                "019": "SA" if sub_code == "005" else "NA",
            }.get(reg_code, "")
            subregion_name = m49_sub.get(sub_code, "")
        else:
            continent = ""
            subregion_name = ""
        reg_key = continent or "CURATED_OTHER"
        region_totals.setdefault(reg_key, [0, 0, 0])
        region_totals[reg_key][0] += 1

        cur = CURATED_COUNTRIES.get(key)
        if cur:
            region_totals[reg_key][1] += 1
            cc = cur["currency"]
            cname, csym, cdec = CURRENCY_NAMES.get(cc, (cc, cc, 2))
            u_overall, u_dist, u_speed, u_temp, u_len, u_wt, u_fuel = cur["units"]
            em_gen, em_pol, em_amb, em_fire = cur["emergency"]

            essentials_rows.append([
                key, iso2, iso3, cur["tz_primary"], ",".join(cur["tz_all"]),
                cc, cname, csym, cdec,
                cur["water"], cur["water_scope"],
                ",".join(cur["sockets"]), cur["v_min"], cur["v_max"], cur["hz"],
                "true" if cur["mixed_power"] else "false",
                cur["card_cash"], cur["card_pct"] if cur["card_pct"] is not None else "",
                cur["driving"], cur["idp"], cur["min_age"], cur["tolls"],
                "|".join(cur["lang_official"]), "|".join(cur["lang_common"]), cur["en_band"],
                cur["script"], cur["specimen"], "true" if cur["rtl"] else "false",
                "true" if cur["bi_signs"] else "false", "true" if cur["bi_menus"] else "false",
                u_overall, u_dist, u_speed, u_temp, u_len, u_wt, u_fuel,
                em_gen, em_pol, em_amb, em_fire, cur["prefix"],
                "true" if cur["esim"] else "false", cur["drone"], cur["weekend"],
                cur["headline"], "VERIFIED", cur["fact_src"], REVIEWED_AT,
            ])
            cov["water_verified"] += 1
            cov["power_verified"] += 1
            cov["card_cash_verified"] += 1
            cov["driving_verified"] += 1
            cov["tz_verified"] += 1
            cov["language_verified"] += 1
            cov["units_verified"] += 1

            outcome, id_ok, pass_ok, temp_ok, min_m, ref_evt, pages, stay, roll, onward = cur["pl_entry"]
            entry_rows.append([
                key, "PL", outcome,
                "true" if id_ok else "false", "true" if pass_ok else "false",
                "true" if temp_ok else "false", min_m, ref_evt, pages, stay, roll,
                "true" if onward else "false", MFA_BASE_URL, "VERIFIED", REVIEWED_AT,
            ])
            cov["entry_pl_verified"] += 1

            pop_num = int(pop_val) if (pop_val and pop_val.isdigit()) else None
            density = round(pop_num / cur["area_land"], 1) if (pop_num is not None and cur["area_land"]) else ""
            atlas_rows.append([
                key, cur["capital"], cur["endonym"], continent, subregion_name, cur["tld"],
                cur["area_total"], cur["area_land"], cur["area_water"],
                pop_val or "", density, cur["urbanization"],
                cur["high_name"], cur["high_m"], cur["low_name"], cur["low_m"],
                cur["mean_alt"], cur["coast_km"],
                "true" if cur["landlocked"] else "false",
                "true" if cur["island"] else "false",
                ",".join(cur["neighbours"]), cur["fact"], cur["fact_src"],
                lat, lon, arr_val or "", safety_val or "", "VERIFIED", REVIEWED_AT,
            ])
            cov["atlas_area_verified"] += 1

            s, b, d, v, sig_title, rec_text, d_min, d_max = cur["score"]
            raw, total, fl = compute_score(s, b, d, v)
            score_rows.append([
                key, "v1.0", total, raw, s, b, d, v,
                "true" if fl else "false", "VERIFIED", sig_title, d_min, d_max,
                rec_text, REVIEWED_AT,
            ])
            cov["score_verified"] += 1
            region_totals[reg_key][2] += 1
            cal_rows.append((key, name, s, b, d, v, raw, total, fl, sig_title))

            if "seasons" in cur:
                cov["seasonality_present"] += 1
                for idx, mo in enumerate(cur["seasons"], start=1):
                    tmin, tmax, prec, dl, cr, pr, rec, caut, tag = mo
                    season_rows.append([key, idx, tmin, tmax, prec, dl, cr, pr, "true" if rec else "false", "true" if caut else "false", tag])

            if "phrases" in cur:
                cov["phrases_present"] += 1
                for pk, native, tr, lc in cur["phrases"]:
                    phrase_rows.append([key, pk, native, tr, lc, "true" if cur["rtl"] else "false"])
        else:
            essentials_rows.append([
                key, iso2, iso3, "", "",
                "", "", "", "",
                "UNKNOWN", "",
                "", "", "", "", "false",
                "UNKNOWN", "",
                "UNKNOWN", "", "", "",
                "", "", "",
                "UNKNOWN", "", "false",
                "", "",
                "UNKNOWN", "", "", "", "", "", "",
                "", "", "", "", "",
                "", "", "",
                "", "UNKNOWN", "", REVIEWED_AT,
            ])
            if key in EU_SCHENGEN_ID_OK:
                entry_rows.append([
                    key, "PL", "ID_ONLY_OR_PASSPORT",
                    "true", "true", "true", 0, "end of stay", 0, 90, 180,
                    "false", MFA_BASE_URL, "VERIFIED", REVIEWED_AT,
                ])
                cov["entry_pl_verified"] += 1
            else:
                entry_rows.append([
                    key, "PL", "UNKNOWN",
                    "", "", "", "", "", "", "", "",
                    "", MFA_BASE_URL, "UNKNOWN", REVIEWED_AT,
                ])
            atlas_rows.append([
                key, "", "", continent, subregion_name, "",
                "", "", "",
                pop_val or "", "", "",
                "", "", "", "",
                "", "",
                "false", "false",
                "", "", "",
                lat, lon, arr_val or "", safety_val or "", "UNKNOWN", REVIEWED_AT,
            ])
            score_rows.append([
                key, "v1.0", "", "", "", "", "", "",
                "false", "UNKNOWN", "", "", "", "", REVIEWED_AT,
            ])

    write_tsv(OUT / "essentials-core.tsv", [
        "map_key", "iso2", "iso3", "primary_tz", "all_tzs",
        "currency_code", "currency_name", "currency_symbol", "currency_decimals",
        "tap_water_verdict", "tap_water_scope",
        "socket_types", "voltage_min", "voltage_max", "frequency_hz", "mixed_power",
        "card_cash_band", "measured_card_pct",
        "driving_side", "idp_note", "min_rental_age", "toll_system",
        "lang_official", "lang_common", "english_band",
        "script_kind", "script_specimen", "is_rtl", "bilingual_signs", "bilingual_menus",
        "unit_overall", "unit_distance", "unit_speed", "unit_temp", "unit_length", "unit_weight", "unit_fuel",
        "emergency_general", "emergency_police", "emergency_ambulance", "emergency_fire",
        "calling_prefix", "esim_supported", "drone_note", "weekend_days",
        "headline", "state", "source_name", "reviewed_at",
    ], essentials_rows)

    write_tsv(OUT / "entry-pl.tsv", [
        "map_key", "citizenship_iso2", "outcome",
        "id_accepted", "passport_accepted", "temp_passport_accepted",
        "min_validity_months", "validity_ref_event", "blank_pages",
        "stay_limit_days", "rolling_window_days", "onward_proof",
        "mfa_url", "state", "reviewed_at",
    ], entry_rows)

    write_tsv(OUT / "atlas-indicators.tsv", [
        "map_key", "capital", "endonym", "continent", "subregion", "tld",
        "area_total_km2", "area_land_km2", "area_water_km2",
        "population", "density_per_km2", "urbanization_pct",
        "highest_name", "highest_m", "lowest_name", "lowest_m",
        "mean_altitude_m", "coastline_km", "landlocked", "island_nation",
        "neighbours", "memorable_fact", "fact_source",
        "center_lat", "center_lon", "annual_visitors", "safety_level", "state", "reviewed_at",
    ], atlas_rows)

    write_tsv(OUT / "scores-v1.tsv", [
        "map_key", "version", "total", "raw_total",
        "signature", "best_day", "depth", "diversity",
        "single_icon_floor", "state", "signature_highlight",
        "rec_days_min", "rec_days_max", "rec_range_label", "reviewed_at",
    ], score_rows)

    write_tsv(OUT / "seasonality.tsv", [
        "map_key", "month", "temp_min_c", "temp_max_c", "precip_mm",
        "daylight_h", "crowd_level", "price_level", "recommended", "caution", "highlight_tag",
    ], season_rows)

    write_tsv(OUT / "phrases.tsv", [
        "map_key", "phrase_key", "native_text", "transliteration", "lang_code", "is_rtl",
    ], phrase_rows)

    manifest = {
        "schemaVersion": 1,
        "reviewedAt": REVIEWED_AT,
        "canonicalDestinations": len(all_keys),
        "curatedFullProfiles": len(CURATED_COUNTRIES),
        "files": [
            "essentials-core.tsv", "entry-pl.tsv", "atlas-indicators.tsv",
            "scores-v1.tsv", "seasonality.tsv", "phrases.tsv",
        ],
        "coverage": cov,
        "scoreVersion": "v1.0",
        "fxProvider": "https://api.frankfurter.dev/v2/rates",
        "mfaReference": MFA_BASE_URL,
    }
    (OUT / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")

    # Write coverage & calibration markdown reports
    DOCS.mkdir(parents=True, exist_ok=True)
    cov_lines = [
        "# Country Profile Coverage Report",
        "",
        f"Generated: `{REVIEWED_AT}` by `scripts/country_profile/build_country_profile_data.py`",
        "",
        f"Total canonical destinations: **{cov['total']}** (249 ISO 3166-1 + 21 curated units).",
        "",
        "## Field Coverage Matrix",
        "",
        "| Field | Verified / Present | Coverage | Notes |",
        "|---|---:|---:|---|",
        f"| Tap water | {cov['water_verified']} / {cov['total']} | {cov['water_verified']/cov['total']*100:.1f}% | Remaining stay explicitly `UNKNOWN` |",
        f"| Power & sockets | {cov['power_verified']} / {cov['total']} | {cov['power_verified']/cov['total']*100:.1f}% | Front-view SVGs + device voltage rules |",
        f"| Card vs cash | {cov['card_cash_verified']} / {cov['total']} | {cov['card_cash_verified']/cov['total']*100:.1f}% | Ordinal action phrases (no fabricated %) |",
        f"| Driving side | {cov['driving_verified']} / {cov['total']} | {cov['driving_verified']/cov['total']*100:.1f}% | Immune to UI language mirroring |",
        f"| Time zones | {cov['tz_verified']} / {cov['total']} | {cov['tz_verified']/cov['total']*100:.1f}% | IANA primary + multi-zone lists |",
        f"| Entry rules (PL) | {cov['entry_pl_verified']} / {cov['total']} | {cov['entry_pl_verified']/cov['total']*100:.1f}% | Polish citizens tourism only (`gov.pl`) |",
        f"| Languages & scripts | {cov['language_verified']} / {cov['total']} | {cov['language_verified']/cov['total']*100:.1f}% | 1–5 editorial practicality bands |",
        f"| Measurement systems | {cov['units_verified']} / {cov['total']} | {cov['units_verified']/cov['total']*100:.1f}% | Per-domain including mixed UK/CA/MM |",
        f"| Destination Score v1.0 | {cov['score_verified']} / {cov['total']} | {cov['score_verified']/cov['total']*100:.1f}% | Calibration anchors; unrated stay `UNKNOWN` |",
        f"| Atlas area/elevation | {cov['atlas_area_verified']} / {cov['total']} | {cov['atlas_area_verified']/cov['total']*100:.1f}% | Competition ranking excludes `UNKNOWN` |",
        f"| Population (existing repo) | {cov['population_present']} / {cov['total']} | {cov['population_present']/cov['total']*100:.1f}% | From `country-population.properties` |",
        f"| Travel safety (existing repo) | {cov['safety_present']} / {cov['total']} | {cov['safety_present']/cov['total']*100:.1f}% | From `travel-safety.properties` |",
        f"| Seasonality (12-mo) | {cov['seasonality_present']} / {cov['total']} | {cov['seasonality_present']/cov['total']*100:.1f}% | Monthly normals for anchor destinations |",
        f"| Offline phrases | {cov['phrases_present']} / {cov['total']} | {cov['phrases_present']/cov['total']*100:.1f}% | Native script + vetted transliteration |",
        "",
        "## Regional Summary",
        "",
        "| Continent | Total | Full Curated Profiles | Rated (v1.0) |",
        "|---|---:|---:|---:|",
    ]
    for reg in sorted(region_totals):
        tot, full, rated = region_totals[reg]
        cov_lines.append(f"| {reg} | {tot} | {full} | {rated} |")
    (DOCS / "COVERAGE_REPORT.md").write_text("\n".join(cov_lines) + "\n", encoding="utf-8")

    cal_lines = [
        "# Destination Score v1.0 Calibration Report",
        "",
        f"Formula: `0.45 * S + 0.30 * B + 0.15 * D + 0.10 * V` with single-icon floor `min = S - 1.0` when `S >= 9.5` and `B >= 9.0`.",
        "",
        f"Calibration anchors: **{len(cal_rows)}** diverse destinations.",
        "",
        "| Key | Destination | S | B | D | V | Raw | Final | Floor? | Signature |",
        "|---|---|---:|---:|---:|---:|---:|---:|:---:|---|",
    ]
    for row in sorted(cal_rows, key=lambda r: (-r[7], r[0])):
        k, nm, s, b, d, v, raw, tot, fl, sig = row
        cal_lines.append(f"| `{k}` | {nm} | {s:.1f} | {b:.1f} | {d:.1f} | {v:.1f} | {raw:.2f} | **{tot:.2f}** | {'Yes' if fl else '—'} | {sig} |")
    (DOCS / "CALIBRATION_V1.md").write_text("\n".join(cal_lines) + "\n", encoding="utf-8")

    print(f"Wrote {len(all_keys)} canonical rows ({len(CURATED_COUNTRIES)} full curated profiles) to {OUT}")


if __name__ == "__main__":
    main()
