#!/usr/bin/env python3
"""
Deterministic generator for Tripventory Country Profile static datasets across all 270 canonical destinations.
Reads canonical repository sources (iso-territories.json, territories-i18n/en.properties,
country-population.properties, tourist-arrivals.properties, travel-safety.properties,
continents-m49.json), system IANA tzdb (zone1970.tab), ISO 4217 names (iso_4217.json),
scripts/country_profile/curated_seed_data.py (54 full anchors), and
scripts/country_profile/world_reference_270.py (remaining 216 canonical entries).

Outputs compact TSV/JSON files (< 512 KB each) under:
  backend/src/main/resources/catalogue/country-profile/
and reproducible coverage/calibration reports under:
  docs/research/country-profile/

Never fabricates missing data: unverified fields remain explicitly UNKNOWN,
and non-civilian/uninhabited/roadless facts are tagged NOT_APPLICABLE.
"""

from __future__ import annotations

import csv
import json
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
CAT = ROOT / "backend" / "src" / "main" / "resources" / "catalogue"
OUT = CAT / "country-profile"
DOCS = ROOT / "docs" / "research" / "country-profile"

sys.path.insert(0, str(Path(__file__).resolve().parent))
from curated_seed_data import CURATED_COUNTRIES, CURRENCY_NAMES  # noqa: E402
from iana_tz_loader import load_iso2_timezones, load_iso4217_names, resolve_timezones  # noqa: E402
from world_reference_270 import UNINHABITED_OR_NON_CIVILIAN, WORLD_REF_270, units_for_overall  # noqa: E402

REVIEWED_AT = "2026-12-24"
MFA_BASE_URL = "https://www.gov.pl/web/dyplomacja/informacje-dla-podrozujacych"
REF_SOURCE_TAG = "IANA tzdb / ISO 4217 / UN / official refs (2026-12)"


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


def bump(stats: dict[str, list[int]], field: str, val: object) -> None:
    """stats[field] = [verified, not_applicable, unknown]."""
    stats.setdefault(field, [0, 0, 0])
    s = "" if val is None else str(val).strip()
    if s in {"", "UNKNOWN"}:
        stats[field][2] += 1
    elif s == "NOT_APPLICABLE":
        stats[field][1] += 1
    else:
        stats[field][0] += 1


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

    iso_tzs = load_iso2_timezones()
    iso4217 = load_iso4217_names()

    all_keys = sorted(en_names.keys())
    assert len(all_keys) == 270, f"Expected 270 canonical destinations, got {len(all_keys)}"

    missing_both = [k for k in all_keys if k not in CURATED_COUNTRIES and k not in WORLD_REF_270]
    assert not missing_both, f"Missing reference rows for: {missing_both}"

    essentials_rows: list[list[object]] = []
    entry_rows: list[list[object]] = []
    atlas_rows: list[list[object]] = []
    score_rows: list[list[object]] = []
    season_rows: list[list[object]] = []
    phrase_rows: list[list[object]] = []

    field_stats: dict[str, list[int]] = {}
    region_totals: dict[str, list[int]] = {}  # [total, full_curated, ref_populated, rated]
    cal_rows: list[tuple[str, str, float, float, float, float, float, float, bool, str]] = []
    na_notes: list[str] = []
    unrated_keys: list[str] = []
    disputed_entry_keys: list[str] = []

    def currency_meta(code: str) -> tuple[str, str, int]:
        if code in CURRENCY_NAMES:
            return CURRENCY_NAMES[code]
        if code in iso4217:
            return iso4217[code]
        if code == "SLS":
            return ("Somaliland shilling (unrecognized)", "Sl.Sh.", 2)
        if code == "XCG":
            return ("Caribbean guilder", "Cg", 2)
        if code == "ZWG":
            return ("Zimbabwe Gold", "ZiG", 2)
        return (code, code, 2) if code else ("", "", 2)

    for key in all_keys:
        iso_entry = iso_by_key.get(key)
        iso2 = iso_entry["isoAlpha2"] if iso_entry else ""
        iso3 = iso_entry["isoAlpha3"] if iso_entry else key
        name = en_names[key]
        lat = iso_entry["centerLatitude"] if iso_entry else ""
        lon = iso_entry["centerLongitude"] if iso_entry else ""
        lookup_code = iso2 or key

        pop_val = pop_props.get(lookup_code)
        arr_val = arr_props.get(lookup_code)
        safety_val = safety_props.get(lookup_code)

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
        region_totals.setdefault(reg_key, [0, 0, 0, 0])
        region_totals[reg_key][0] += 1

        tz_primary_db, tz_all_db = resolve_timezones(key, iso2, iso_tzs)

        if key in CURATED_COUNTRIES:
            cur = CURATED_COUNTRIES[key]
            region_totals[reg_key][1] += 1
            cc = cur["currency"]
            cname, csym, cdec = currency_meta(cc)
            u_overall, u_dist, u_speed, u_temp, u_len, u_wt, u_fuel = cur["units"]
            em_gen, em_pol, em_amb, em_fire = cur["emergency"]
            tz_primary = cur["tz_primary"] or tz_primary_db
            tz_all = cur["tz_all"] or tz_all_db

            water_v = cur["water"]
            card_v = cur["card_cash"]
            drive_v = cur["driving"]
            en_v = cur["en_band"]
            sockets_v = ",".join(cur["sockets"])
            prefix_v = cur["prefix"]
            area_v = cur["area_total"]
            high_m_v = cur["high_m"]
            lang_v = "|".join(cur["lang_official"])

            essentials_rows.append([
                key, iso2, iso3, tz_primary, ",".join(tz_all),
                cc, cname, csym, cdec,
                water_v, cur["water_scope"],
                sockets_v, cur["v_min"], cur["v_max"], cur["hz"],
                "true" if cur["mixed_power"] else "false",
                card_v, cur["card_pct"] if cur["card_pct"] is not None else "",
                drive_v, cur["idp"], cur["min_age"], cur["tolls"],
                lang_v, "|".join(cur["lang_common"]), en_v,
                cur["script"], cur["specimen"], "true" if cur["rtl"] else "false",
                "true" if cur["bi_signs"] else "false", "true" if cur["bi_menus"] else "false",
                u_overall, u_dist, u_speed, u_temp, u_len, u_wt, u_fuel,
                em_gen, em_pol, em_amb, em_fire, prefix_v,
                "true" if cur["esim"] else "false", cur["drone"], cur["weekend"],
                cur["headline"], "VERIFIED", cur["fact_src"], REVIEWED_AT,
            ])

            outcome, id_ok, pass_ok, temp_ok, min_m, ref_evt, pages, stay, roll, onward = cur["pl_entry"]
            entry_state = "VERIFIED" if outcome != "UNKNOWN" else "UNKNOWN"
            entry_rows.append([
                key, "PL", outcome,
                "true" if id_ok else "false", "true" if pass_ok else "false",
                "true" if temp_ok else "false", min_m, ref_evt, pages, stay, roll,
                "true" if onward else "false", MFA_BASE_URL, entry_state, REVIEWED_AT,
            ])

            pop_num = int(pop_val) if (pop_val and pop_val.isdigit()) else None
            density = round(pop_num / cur["area_land"], 1) if (pop_num is not None and cur["area_land"]) else ""
            atlas_rows.append([
                key, cur["capital"], cur["endonym"], continent, subregion_name, cur["tld"],
                area_v, cur["area_land"], cur["area_water"],
                pop_val or "", density, cur["urbanization"],
                cur["high_name"], high_m_v, cur["low_name"], cur["low_m"],
                cur["mean_alt"], cur["coast_km"],
                "true" if cur["landlocked"] else "false",
                "true" if cur["island"] else "false",
                ",".join(cur["neighbours"]), cur["fact"], cur["fact_src"],
                lat, lon, arr_val or "", safety_val or "", "VERIFIED", REVIEWED_AT,
            ])

            s, b, d, v, sig_title, rec_text, d_min, d_max = cur["score"]
            raw, total, fl = compute_score(s, b, d, v)
            score_rows.append([
                key, "v1.0", total, raw, s, b, d, v,
                "true" if fl else "false", "VERIFIED", sig_title, d_min, d_max,
                rec_text, REVIEWED_AT,
            ])
            region_totals[reg_key][3] += 1
            cal_rows.append((key, name, s, b, d, v, raw, total, fl, sig_title))

            if "seasons" in cur:
                for idx, mo in enumerate(cur["seasons"], start=1):
                    tmin, tmax, prec, dl, cr, pr, rec, caut, tag = mo
                    season_rows.append([key, idx, tmin, tmax, prec, dl, cr, pr, "true" if rec else "false", "true" if caut else "false", tag])
            if "phrases" in cur:
                for pk, native, tr, lc in cur["phrases"]:
                    phrase_rows.append([key, pk, native, tr, lc, "true" if cur["rtl"] else "false"])

            bump(field_stats, "seasonality", "YES" if "seasons" in cur else "")
            bump(field_stats, "phrases", "YES" if "phrases" in cur else "")
            bump(field_stats, "destination_score", "VERIFIED")
        else:
            ref = WORLD_REF_270[key]
            (
                cc, prefix_v, tld, capital, area_v, landlocked, island,
                high_name, high_m_v, drive_v, sockets_v, v_min, v_max, hz,
                unit_overall, lang_v, script_kind, is_rtl, pl_outcome,
                water_v, card_v, en_v,
            ) = ref
            region_totals[reg_key][2] += 1
            cname, csym, cdec = currency_meta(cc)
            u_overall, u_dist, u_speed, u_temp, u_len, u_wt, u_fuel = units_for_overall(unit_overall)
            tz_primary = tz_primary_db
            tz_all = tz_all_db
            is_uninhabited = key in UNINHABITED_OR_NON_CIVILIAN
            if is_uninhabited:
                na_notes.append(f"`{key}` ({name}): non-civilian / uninhabited — utilities, road traffic, and card/cash marked `NOT_APPLICABLE`.")
            elif drive_v == "NOT_APPLICABLE":
                na_notes.append(f"`{key}` ({name}): no public motor vehicle road network — driving side marked `NOT_APPLICABLE`.")

            row_state = "NOT_APPLICABLE" if is_uninhabited else "VERIFIED"
            pop_num = int(pop_val) if (pop_val and pop_val.isdigit()) else None
            density = round(pop_num / area_v, 1) if (pop_num is not None and area_v) else ""

            essentials_rows.append([
                key, iso2, iso3, tz_primary, ",".join(tz_all),
                cc, cname, csym, cdec,
                water_v, "",
                sockets_v, v_min, v_max, hz, "false",
                card_v, "",
                drive_v, "", "", "",
                lang_v, lang_v, en_v,
                script_kind, "", "true" if is_rtl else "false",
                "", "",
                u_overall, u_dist, u_speed, u_temp, u_len, u_wt, u_fuel,
                "", "", "", "", prefix_v,
                "", "", "",
                "", row_state, REF_SOURCE_TAG, REVIEWED_AT,
            ])

            outcome = pl_outcome
            entry_state = "UNKNOWN" if outcome == "UNKNOWN" else "VERIFIED"
            if outcome == "UNKNOWN":
                disputed_entry_keys.append(key)
            id_ok = outcome == "ID_ONLY_OR_PASSPORT"
            pass_ok = outcome != "UNKNOWN"
            entry_rows.append([
                key, "PL", outcome,
                "true" if id_ok else ("" if outcome == "UNKNOWN" else "false"),
                "true" if pass_ok else "",
                "", "", "", "", "", "",
                "", MFA_BASE_URL, entry_state, REVIEWED_AT,
            ])

            atlas_rows.append([
                key, capital, "", continent, subregion_name, tld,
                area_v, "", "",
                pop_val or "", density, "",
                high_name, high_m_v, "", "",
                "", "",
                "true" if landlocked else "false",
                "true" if island else "false",
                "", "", "",
                lat, lon, arr_val or "", safety_val or "", row_state, REVIEWED_AT,
            ])

            score_rows.append([
                key, "v1.0", "", "", "", "", "", "",
                "false", "UNKNOWN", "", "", "", "", REVIEWED_AT,
            ])
            unrated_keys.append(key)
            bump(field_stats, "seasonality", "")
            bump(field_stats, "phrases", "")
            bump(field_stats, "destination_score", "UNKNOWN")

        bump(field_stats, "time_zone_iana", tz_primary)
        bump(field_stats, "currency_iso4217", cc)
        bump(field_stats, "calling_prefix", prefix_v or ("NOT_APPLICABLE" if key in UNINHABITED_OR_NON_CIVILIAN else ""))
        bump(field_stats, "atlas_area", area_v)
        bump(field_stats, "atlas_highest_point", high_m_v)
        bump(field_stats, "population_repo", pop_val)
        bump(field_stats, "safety_repo", safety_val)
        bump(field_stats, "tap_water", water_v)
        bump(field_stats, "power_sockets", sockets_v or ("NOT_APPLICABLE" if key in UNINHABITED_OR_NON_CIVILIAN else ""))
        bump(field_stats, "card_cash", card_v)
        bump(field_stats, "driving_side", drive_v)
        bump(field_stats, "entry_pl", outcome)
        bump(field_stats, "languages", lang_v or ("NOT_APPLICABLE" if key in UNINHABITED_OR_NON_CIVILIAN else ""))
        bump(field_stats, "english_band", en_v if en_v is not None else ("NOT_APPLICABLE" if key in UNINHABITED_OR_NON_CIVILIAN else ""))
        bump(field_stats, "measurement_units", u_overall)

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
        "schemaVersion": 2,
        "reviewedAt": REVIEWED_AT,
        "canonicalDestinations": len(all_keys),
        "curatedFullProfiles": len(CURATED_COUNTRIES),
        "referenceProfiles270": len(WORLD_REF_270),
        "files": [
            "essentials-core.tsv", "entry-pl.tsv", "atlas-indicators.tsv",
            "scores-v1.tsv", "seasonality.tsv", "phrases.tsv",
        ],
        "fieldStats": {k: {"verified": v[0], "notApplicable": v[1], "unknown": v[2]} for k, v in field_stats.items()},
        "scoreVersion": "v1.0",
        "fxProvider": "https://api.frankfurter.dev/v2/rates",
        "mfaReference": MFA_BASE_URL,
    }
    (OUT / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")

    # Write detailed honest coverage report
    DOCS.mkdir(parents=True, exist_ok=True)
    order = [
        ("time_zone_iana", "IANA time zones (`zone1970.tab` + curated)"),
        ("currency_iso4217", "Currency (ISO 4217)"),
        ("calling_prefix", "Calling prefix (ITU E.164)"),
        ("atlas_area", "Atlas total area (km²)"),
        ("atlas_highest_point", "Atlas highest point (m)"),
        ("population_repo", "Population (existing repo)"),
        ("safety_repo", "Travel safety (existing repo)"),
        ("driving_side", "Driving side"),
        ("power_sockets", "Power sockets / voltage / Hz"),
        ("measurement_units", "Measurement systems"),
        ("languages", "Official languages & script"),
        ("entry_pl", "Entry rules — PL citizens (`gov.pl`)"),
        ("tap_water", "Tap water guidance"),
        ("card_cash", "Card vs cash (ordinal, no fake %)"),
        ("english_band", "English practicality (1–5 band)"),
        ("destination_score", "Destination Score v1.0 (calibrated)"),
        ("seasonality", "12-month seasonality normals"),
        ("phrases", "Offline essential phrases"),
    ]
    cov_lines = [
        "# Country Profile Coverage Report (Full 270 Honest Matrix)",
        "",
        f"Generated: `{REVIEWED_AT}` by `scripts/country_profile/build_country_profile_data.py`",
        "",
        f"Total canonical destinations: **{len(all_keys)}** (249 ISO 3166-1 + 21 curated units).",
        "Epistemic policy: **Verified**, **Not Applicable**, and **Unknown (Gap)** are tracked separately. "
        "No values are fabricated, inferred from GDP/continent, or replaced with blanket defaults.",
        "",
        "## Field Coverage Matrix (All 270 Canonical Destinations)",
        "",
        "| Field | Verified | Not Applicable | Unknown (Gap) | Accounted |",
        "|---|---:|---:|---:|---:|",
    ]
    for fk, label in order:
        ver, na, unk = field_stats.get(fk, [0, 0, len(all_keys)])
        pct = (ver + na) / len(all_keys) * 100.0
        cov_lines.append(f"| {label} | {ver} | {na} | {unk} | {pct:.1f}% |")

    cov_lines += [
        "",
        "## Regional Summary",
        "",
        "| Continent | Total | Full Curated Anchors | Reference-Populated | Rated (v1.0) |",
        "|---|---:|---:|---:|---:|",
    ]
    for reg in sorted(region_totals):
        tot, full, ref_p, rated = region_totals[reg]
        cov_lines.append(f"| {reg} | {tot} | {full} | {ref_p} | {rated} |")

    cov_lines += ["", "## Explicit `NOT_APPLICABLE` Entries", ""]
    cov_lines.extend(f"- {n}" for n in na_notes)
    cov_lines += [
        "",
        f"## Disputed / Uncertain PL Entry Rules (`UNKNOWN`, {len(disputed_entry_keys)})",
        "",
        ", ".join(f"`{k}`" for k in disputed_entry_keys) if disputed_entry_keys else "None.",
        "",
        f"## Unrated Destination Scores (`UNKNOWN`, {len(unrated_keys)} / {len(all_keys)})",
        "",
        "Calibrated scoring is complete for the 54 anchor destinations in `CALIBRATION_V1.md`. "
        "The remaining destinations remain explicitly `UNKNOWN` pending dedicated editorial research (never zero or averaged).",
    ]
    (DOCS / "COVERAGE_REPORT.md").write_text("\n".join(cov_lines) + "\n", encoding="utf-8")

    cal_lines = [
        "# Destination Score v1.0 Calibration Report",
        "",
        "Formula: `0.45 * S + 0.30 * B + 0.15 * D + 0.10 * V` with single-icon floor `min = S - 1.0` when `S >= 9.5` and `B >= 9.0`.",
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

    print(f"Wrote {len(all_keys)} canonical rows ({len(CURATED_COUNTRIES)} full curated + {len(WORLD_REF_270)} reference) to {OUT}")


if __name__ == "__main__":
    main()
