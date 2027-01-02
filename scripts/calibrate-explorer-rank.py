#!/usr/bin/env python3
"""Reproducible offline calibration and verification for Edition D — The Atlas Odyssey (TV-410).

Reads only the repository's bundled canonical catalogue (plus an optional pinned OurAirports
directory verified by SHA-256 against scripts/lib/ourairports-offline.sh). Never touches user
data, production scoring, or runtime feature flags.

Usage:
  python3 scripts/calibrate-explorer-rank.py --verify
  python3 scripts/calibrate-explorer-rank.py --ourairports-dir <dir> --generate --export-ourairports-slice
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import json
import math
import pathlib
import re
import sys
from collections import Counter

ROOT = pathlib.Path(__file__).resolve().parent.parent
CAT = ROOT / "backend/src/main/resources/catalogue"
OUT_JSON = ROOT / "docs/product/explorer-rank-calibration-fixtures.json"
OUT_OA_AIRPORTS = ROOT / "backend/src/test/resources/calibration/ourairports-calibration-airports.csv"
OUT_OA_RUNWAYS = ROOT / "backend/src/test/resources/calibration/ourairports-calibration-runways.csv"
OA_SCRIPT = ROOT / "scripts/lib/ourairports-offline.sh"

BASE_COMMIT = "3e3f28d"
OURAIRPORTS_COMMIT = "b025de815aa02d2f0e4de740fb469f73d130e5ce"
OURAIRPORTS_AIRPORTS_SHA256 = "fc01f53f6bf92a1082836cc6d0c80d4cb35182c8003555f4e56ec60c90765921"
OURAIRPORTS_RUNWAYS_SHA256 = "4d03c6653baf6388a7f32773446be39d7a1e4ef7865e1871f20c9261558a4dc9"

ORDER = ["COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC"]
TIER_ORDINAL = {t: i for i, t in enumerate(ORDER)}
ENTITY_TP = {"COMMON": 10, "UNCOMMON": 25, "RARE": 60, "EPIC": 150, "LEGENDARY": 400, "MYTHIC": 1000}
TROPHY_TP = {"COMMON": 25, "UNCOMMON": 50, "RARE": 125, "EPIC": 300, "LEGENDARY": 750, "MYTHIC": 2000}

RESOLVED_SETS = {
    "UN_193_COUNTRIES",
    "ISO_249_TERRITORIES",
    "AIRPORTS_RARE_OR_BETTER",
    "AIRPORTS_VAULTED",
    "AIRCRAFT_RARE_OR_BETTER",
    "WORLD_ICONS_250",
    "ISLANDS_AND_NATURE",
    "UNESCO_SITES",
    "UNESCO_CULTURAL",
    "UNESCO_NATURAL",
    "UNESCO_MIXED",
}

PAVED_TOKENS = ("ASP", "CON", "PEM", "BIT", "PAVED", "TAR", "MAC")
SWISS_FSO = "https://dam-api.bfs.admin.ch/hub/api/dam/assets/36759630/master"
EUROSTAT_PREFIX = "https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/avia_paoa"

STAGES = [
    (1, "Discovery", "FIRST_STEPS", 1, 1, {
        "en": "First Steps", "pl": "Pierwsze kroki", "de": "Erste Schritte",
        "es": "Primeros pasos", "fr": "Premiers pas", "it": "Primi passi", "pt": "Primeiros passos",
    }),
    (2, "Discovery", "WANDERER", 100, 50, {
        "en": "Wanderer", "pl": "Wędrowiec", "de": "Wanderer",
        "es": "Caminante", "fr": "Arpenteur", "it": "Viandante", "pt": "Caminhante",
    }),
    (3, "Discovery", "TRAVELLER", 240, 100, {
        "en": "Traveller", "pl": "Podróżnik", "de": "Reisender",
        "es": "Viajero", "fr": "Voyageur", "it": "Viaggiatore", "pt": "Viajante",
    }),
    (4, "Discovery", "ADVENTURER", 430, 200, {
        "en": "Adventurer", "pl": "Poszukiwacz przygód", "de": "Abenteurer",
        "es": "Aventurero", "fr": "Aventurier", "it": "Avventuriero", "pt": "Aventureiro",
    }),
    (5, "Exploration", "EXPLORER", 690, 400, {
        "en": "Explorer", "pl": "Odkrywca", "de": "Entdecker",
        "es": "Explorador", "fr": "Explorateur", "it": "Esploratore", "pt": "Explorador",
    }),
    (6, "Exploration", "PATHFINDER", 1040, 700, {
        "en": "Pathfinder", "pl": "Tropiciel szlaków", "de": "Wegefinder",
        "es": "Abrecaminos", "fr": "Éclaireur", "it": "Apripista", "pt": "Desbravador",
    }),
    (7, "Exploration", "VOYAGER", 1500, 1200, {
        "en": "Voyager", "pl": "Wędrowiec świata", "de": "Fernreisender",
        "es": "Viajero de largo recorrido", "fr": "Grand voyageur",
        "it": "Viaggiatore di lungo corso", "pt": "Viajante de longo curso",
    }),
    (8, "Exploration", "TRAILBLAZER", 2150, 1800, {
        "en": "Trailblazer", "pl": "Pionier", "de": "Wegbereiter",
        "es": "Pionero", "fr": "Pionnier", "it": "Pioniere", "pt": "Pioneiro",
    }),
    (9, "The Wider World", "NAVIGATOR", 3050, 3000, {
        "en": "Navigator", "pl": "Nawigator", "de": "Navigator",
        "es": "Navegante", "fr": "Navigateur", "it": "Navigatore", "pt": "Navegador",
    }),
    (10, "The Wider World", "SEASONED_TRAVELLER", 4300, 4500, {
        "en": "Seasoned Traveller", "pl": "Doświadczony podróżnik", "de": "Erfahrener Reisender",
        "es": "Viajero experimentado", "fr": "Voyageur chevronné",
        "it": "Viaggiatore esperto", "pt": "Viajante experiente",
    }),
    (11, "The Wider World", "GLOBETROTTER", 6000, 7000, {
        "en": "Globetrotter", "pl": "Obieżyświat", "de": "Weltenbummler",
        "es": "Trotamundos", "fr": "Globe-trotteur", "it": "Giramondo", "pt": "Globetrotter",
    }),
    (12, "The Wider World", "HORIZON_CHASER", 8300, 10000, {
        "en": "Horizon Chaser", "pl": "Łowca horyzontów", "de": "Horizontjäger",
        "es": "Cazador de horizontes", "fr": "Chasseur d’horizons",
        "it": "Cacciatore di orizzonti", "pt": "Caçador de horizontes",
    }),
    (13, "The Wider World", "WORLD_COLLECTOR", 11300, 15000, {
        "en": "World Collector", "pl": "Kolekcjoner świata", "de": "Weltsammler",
        "es": "Coleccionista del mundo", "fr": "Collectionneur du monde",
        "it": "Collezionista del mondo", "pt": "Colecionador do mundo",
    }),
    (14, "Legends", "GRAND_EXPLORER", 15100, 22000, {
        "en": "Grand Explorer", "pl": "Wielki odkrywca", "de": "Großer Entdecker",
        "es": "Gran explorador", "fr": "Grand explorateur", "it": "Grande esploratore", "pt": "Grande explorador",
    }),
    (15, "Legends", "LEGENDARY_EXPLORER", 19800, 30000, {
        "en": "Legendary Explorer", "pl": "Legendarny odkrywca", "de": "Legendärer Entdecker",
        "es": "Explorador legendario", "fr": "Explorateur légendaire",
        "it": "Esploratore leggendario", "pt": "Explorador lendário",
    }),
    (16, "Legends", "TRAVEL_LEGEND", 25500, 45000, {
        "en": "Travel Legend", "pl": "Legenda podróży", "de": "Reiselegende",
        "es": "Leyenda de los viajes", "fr": "Légende du voyage",
        "it": "Leggenda dei viaggi", "pt": "Lenda das viagens",
    }),
    (17, "Legends", "LIVING_LEGEND", 32000, 60000, {
        "en": "Living Legend", "pl": "Żywa legenda", "de": "Lebende Legende",
        "es": "Leyenda viva", "fr": "Légende vivante", "it": "Leggenda vivente", "pt": "Lenda viva",
    }),
    (18, "Beyond Legend", "MYTHIC_EXPLORER", 40000, 75000, {
        "en": "Mythic Explorer", "pl": "Mityczny odkrywca", "de": "Mythischer Entdecker",
        "es": "Explorador mítico", "fr": "Explorateur mythique",
        "it": "Esploratore mitico", "pt": "Explorador mítico",
    }),
    (19, "Beyond Legend", "ETERNAL_VOYAGER", 49500, 90000, {
        "en": "Eternal Voyager", "pl": "Wieczny wędrowiec", "de": "Ewiger Weltreisender",
        "es": "Viajero eterno", "fr": "Voyageur éternel", "it": "Viaggiatore eterno", "pt": "Viajante eterno",
    }),
    (20, "Beyond Legend", "LIVING_ATLAS", 60000, 100000, {
        "en": "Living Atlas", "pl": "Żywy Atlas", "de": "Lebendiger Atlas",
        "es": "Atlas vivo", "fr": "Atlas vivant", "it": "Atlante vivente", "pt": "Atlas vivo",
    }),
]

LOCALE_REFINEMENTS = [
    {"stage": 7, "code": "VOYAGER", "locale": "pl", "draft": "Podróżnik dalekich stron", "proposed": "Wędrowiec świata", "reason": "Shorter title for narrow headers."},
    {"stage": 2, "code": "WANDERER", "locale": "fr", "draft": "Chemineur", "proposed": "Arpenteur", "reason": "Replaces archaic term with natural travel register."},
    {"stage": 6, "code": "PATHFINDER", "locale": "pl", "draft": "Odkrywca szlaków", "proposed": "Tropiciel szlaków", "reason": "Avoids repeating Odkrywca after Stage V and reduces overlap with Travel DNA MULTIMODE (Odkrywca wielu szlaków)."},
    {"stage": 6, "code": "PATHFINDER", "locale": "de", "draft": "Pfadfinder", "proposed": "Wegefinder", "reason": "Avoids strong Boy Scout association in German."},
    {"stage": 11, "code": "GLOBETROTTER", "locale": "pt", "draft": "Trotamundos", "proposed": "Globetrotter", "reason": "Replaces Spanish loanword; matches composeApp/src/commonMain/composeResources/files/i18n/pt.properties:866."},
    {"stage": 16, "code": "TRAVEL_LEGEND", "locale": "es", "draft": "Leyenda viajera", "proposed": "Leyenda de los viajes", "reason": "More idiomatic ceremonial phrasing in Spanish."},
    {"stage": 19, "code": "ETERNAL_VOYAGER", "locale": "pl", "draft": "Wieczny podróżnik", "proposed": "Wieczny wędrowiec", "reason": "Resolves exact collision with Travel DNA EVERY_YEAR (The Perennial = Wieczny podróżnik)."},
    {"stage": 19, "code": "ETERNAL_VOYAGER", "locale": "de", "draft": "Ewiger Reisender", "proposed": "Ewiger Weltreisender", "reason": "Avoids repeating bare Reisender a fourth time in the ladder."},
    {"stage": 20, "code": "LIVING_ATLAS", "locale": "de", "draft": "Lebender Atlas", "proposed": "Lebendiger Atlas", "reason": "Idiomatic German adjective for living/vital atlas."},
    {"stage": 20, "code": "LIVING_ATLAS", "locale": "es", "draft": "Atlas viviente", "proposed": "Atlas vivo", "reason": "More natural Spanish equivalent of Living Atlas."},
]

VAULTED_CLOSED_IDENTS = ["IL-0021", "KH-0003", "VC-0001", "MS-0001"]
EXCLUDED_UNINHABITED_OR_CONFLICT = {"BV", "HM", "IO", "UM", "AQ", "GS", "TF", "KP", "AF", "SO", "SS", "YE", "SY", "LY", "SD", "TD", "CF", "UA", "PS", "EH", "PN"}
EXCLUDED_CARGO_OR_PROTOTYPE = {"A225", "BLCF", "A3ST", "A337", "B37M", "MC21", "A400", "AN12", "AN26", "AN32", "DHC5"}


def sha256_file(path: pathlib.Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def load_props(path: pathlib.Path) -> dict[str, str]:
    out = {}
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        out[k.strip()] = v.strip()
    return out


def read_tsv(path: pathlib.Path) -> list[dict[str, str]]:
    with path.open(encoding="utf-8") as f:
        lines = [line for line in f if line.strip() and not line.startswith("#")]
    return list(csv.DictReader(lines, delimiter="\t"))


def country_tier(v: int | None) -> str | None:
    if v is None or v < 0:
        return None
    if v >= 3_000_000:
        return "COMMON"
    if v >= 800_000:
        return "UNCOMMON"
    if v >= 250_000:
        return "RARE"
    if v >= 50_000:
        return "EPIC"
    if v >= 10_000:
        return "LEGENDARY"
    return "MYTHIC"


def aircraft_tier(produced: int | None, classic: bool) -> str | None:
    if produced is None or produced <= 0:
        return None
    if classic and produced < 50:
        return "MYTHIC"
    if produced >= 2000:
        return "COMMON"
    if produced >= 500:
        return "UNCOMMON"
    if produced >= 150:
        return "RARE"
    if produced >= 50:
        return "EPIC"
    if produced >= 10:
        return "LEGENDARY"
    return "MYTHIC"


def airport_base_tier(p: int | None) -> str | None:
    if p is None or p <= 0:
        return None
    if p >= 5_000_000:
        return "COMMON"
    if p >= 1_000_000:
        return "UNCOMMON"
    if p >= 250_000:
        return "RARE"
    if p >= 50_000:
        return "EPIC"
    if p >= 10_000:
        return "LEGENDARY"
    return "MYTHIC"


def unusual_surface(raw: str) -> str | None:
    s = raw.upper()
    if not s or any(tok in s for tok in PAVED_TOKENS):
        return None
    if "WATER" in s:
        return "WATER"
    if "ICE" in s or "SNOW" in s:
        return "ICE_SNOW"
    if "SAND" in s or "BEACH" in s:
        return "SAND"
    if "GRVL" in s or "GRAVEL" in s or "COR" in s:
        return "GRAVEL"
    if "TURF" in s or "GRASS" in s or "GRS" in s:
        return "GRASS"
    if "DIRT" in s or "EARTH" in s or "CLAY" in s:
        return "DIRT"
    return None


def haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6_371_008.8
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp, dl = math.radians(lat2 - lat1), math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(a))


def physical_icao_for_pax(iata: str, source: str, year: int) -> str | None:
    if source.startswith(EUROSTAT_PREFIX):
        prefix = f"{EUROSTAT_PREFIX}?lang=EN&freq=A&unit=PAS&schedule=TOTAL&tra_meas=PAS_CRD&tra_cov=TOTAL&time={year}&rep_airp="
        if source.startswith(prefix):
            m = re.fullmatch(r"[A-Z]{2}_([A-Z]{4})", source[len(prefix):])
            if m:
                return m.group(1)
    if source == SWISS_FSO:
        return {"BSL": "LFSB", "LUG": "LSZA"}.get(iata)
    return None


def stage_for_tp(total_tp: int) -> dict:
    if total_tp <= 0:
        return {
            "stage": 0,
            "code": None,
            "chapter": None,
            "minTp": None,
            "nextCode": STAGES[0][2],
            "nextMinTp": STAGES[0][3],
            "tpToNext": max(0, STAGES[0][3] - max(0, total_tp)),
            "progressPercent": 0.0,
        }
    idx = 0
    for i, s in enumerate(STAGES):
        if total_tp >= s[3]:
            idx = i
    stage_num, chapter, code, min_tp, _, _ = STAGES[idx]
    if idx + 1 < len(STAGES):
        next_code = STAGES[idx + 1][2]
        next_min = STAGES[idx + 1][3]
        width = next_min - min_tp
        pct = min(999, ((total_tp - min_tp) * 1000 + width // 2) // width) / 10.0
        tp_to_next = next_min - total_tp
    else:
        next_code = None
        next_min = None
        pct = None
        tp_to_next = 0
    return {
        "stage": stage_num,
        "code": code,
        "chapter": chapter,
        "minTp": min_tp,
        "nextCode": next_code,
        "nextMinTp": next_min,
        "tpToNext": tp_to_next,
        "progressPercent": pct,
    }


def load_bundled_catalogue():
    iso_entries = json.loads((CAT / "iso-territories.json").read_text(encoding="utf-8"))["territories"]
    cls = load_props(CAT / "country-classifications.properties")
    un_non = {x.strip().upper() for x in cls["un.non_member.iso2"].split(",") if x.strip()}
    arr_raw = load_props(CAT / "tourist-arrivals.properties")
    share_raw = load_props(CAT / "tourist-leisure-share.properties")
    default_share = int(share_raw["DEFAULT"])

    countries = {}
    for e in iso_entries:
        a2 = e["isoAlpha2"].upper()
        a3 = e["isoAlpha3"].upper()
        raw = int(arr_raw[a2]) if a2 in arr_raw else None
        share = int(share_raw.get(a2, default_share)) if raw is not None else None
        leisure = (raw * share) // 100 if raw is not None else None
        countries[a2] = {
            "iso2": a2,
            "iso3": a3,
            "isUn": a2 not in un_non,
            "leisureArrivals": leisure,
            "tier": country_tier(leisure),
        }

    aircraft = {}
    for r in read_tsv(CAT / "aircraft-types.tsv"):
        icao = r["icao"].strip().upper()
        prod = int(r["produced"].strip()) if r["produced"].strip() else None
        classic = r["classic"].strip().lower() == "true"
        aircraft[icao] = {
            "icao": icao,
            "manufacturer": r["manufacturer"].strip(),
            "model": r["model"].strip(),
            "produced": prod,
            "classic": classic,
            "status": r["production_status"].strip(),
            "tier": aircraft_tier(prod, classic),
        }

    curated_sets = {
        "WORLD_ICONS_250": [r["slug"].strip() for r in read_tsv(CAT / "sets/world-icons-250.tsv")],
        "WORLD_ISLANDS": [r["slug"].strip() for r in read_tsv(CAT / "sets/islands.tsv")],
        "WORLD_NATIONAL_PARKS": [r["slug"].strip() for r in read_tsv(CAT / "sets/national-parks.tsv")],
        "WORLD_PEAKS_VOLCANOES": [r["slug"].strip() for r in read_tsv(CAT / "sets/peaks-volcanoes.tsv")],
        # Three sets since V1293; the ladder fixtures still draw from their fixed joint order.
        "WORLD_WATERFALLS_CAVES_DESERTS": [r["slug"].strip() for name in ("waterfalls", "caves", "deserts") for r in read_tsv(CAT / f"sets/{name}.tsv")],
    }
    slug_meta = {}
    for fname in ["world-icons-250.tsv", "islands.tsv", "national-parks.tsv", "peaks-volcanoes.tsv", "waterfalls.tsv", "caves.tsv", "deserts.tsv"]:
        for r in read_tsv(CAT / "sets" / fname):
            slug = r["slug"].strip()
            slug_meta.setdefault(slug, {"slug": slug, "countries": set(c for c in r["countries"].split("|") if c), "sets": set()})
            slug_meta[slug]["sets"].add(fname)

    curated_to_unesco = {r["slug"].strip(): r["unesco_ref"].strip() for name in ("unesco-curated-map", "unesco-primary") for r in read_tsv(CAT / f"sets/{name}.tsv")}
    unesco_to_curated = {}
    for slug, ref in curated_to_unesco.items():
        unesco_to_curated.setdefault(ref, []).append(slug)

    unesco_sites = {}
    for r in read_tsv(CAT / "sets/unesco-sites.tsv"):
        ref = r["unesco_ref"].strip()
        unesco_sites[ref] = {
            "ref": ref,
            "countries": set(c for c in r["country_codes"].split("|") if c),
            "componentCount": int(r["component_count"]) if r["component_count"].strip() else 1,
        }
    unesco_kinds = {r["unesco_ref"].strip(): r["unesco_kind"].strip() for r in read_tsv(CAT / "sets/unesco-kinds.tsv")}
    for ref, kind in unesco_kinds.items():
        if ref in unesco_sites:
            unesco_sites[ref]["kind"] = kind

    pax_rows = read_tsv(CAT / "airport-passengers.tsv")
    pax_by_iata = {}
    for r in pax_rows:
        iata = r["iata"].strip().upper()
        pax_by_iata[iata] = {
            "iata": iata,
            "passengers": int(r["passengers"].strip()),
            "year": int(r["year"].strip()),
            "source": r["source"].strip(),
        }

    hist_rows = read_tsv(CAT / "airport-historical-codes.tsv")
    vault_rows = read_tsv(CAT / "airport-historic-vault.tsv")
    special_rows = read_tsv(CAT / "airport-special-approaches.tsv")
    # Edition D is a historical v1 calibration. A new manifest edition must not silently rewrite it.
    manifest = json.loads((ROOT / "backend/src/test/resources/calibration/achievements-v1.json").read_text(encoding="utf-8"))
    live = json.loads((CAT / "achievements.json").read_text(encoding="utf-8"))
    for kind in ("sets", "families"):
        live_by_id = {entry["id"]: entry for entry in live[kind]}
        if any(live_by_id.get(entry["id"]) != entry for entry in manifest[kind]):
            raise ValueError(f"Existing v1 achievement {kind} changed; recalibration required")

    return {
        "countries": countries,
        "aircraft": aircraft,
        "curatedSets": curated_sets,
        "slugMeta": slug_meta,
        "curatedToUnesco": curated_to_unesco,
        "unescoToCurated": unesco_to_curated,
        "unescoSites": unesco_sites,
        "paxByIata": pax_by_iata,
        "histRows": hist_rows,
        "vaultRows": vault_rows,
        "specialRows": special_rows,
        "manifest": manifest,
    }


def load_ourairports(oa_dir: pathlib.Path, cat_data: dict):
    airports_csv = oa_dir / "airports.csv"
    runways_csv = oa_dir / "runways.csv"
    if sha256_file(airports_csv) != OURAIRPORTS_AIRPORTS_SHA256:
        raise SystemExit(f"airports.csv SHA-256 mismatch (expected {OURAIRPORTS_AIRPORTS_SHA256})")
    if sha256_file(runways_csv) != OURAIRPORTS_RUNWAYS_SHA256:
        raise SystemExit(f"runways.csv SHA-256 mismatch (expected {OURAIRPORTS_RUNWAYS_SHA256})")

    return read_airport_files(airports_csv, runways_csv, cat_data)

def read_airport_files(airports_csv, runways_csv, cat_data):
    vault_rows = cat_data["vaultRows"]
    hist_rows = cat_data["histRows"]
    pax_by_iata = cat_data["paxByIata"]

    historic_targets = [(r["ident"].strip(), r["name"].strip()) for r in vault_rows] + [
        (r["ident"].strip(), r["name"].strip()) for r in hist_rows if r["lifecycle"].strip() == "CLOSED"
    ]
    former_civil_idents = {
        r["ident"].strip().upper()
        for r in hist_rows
        if r["lifecycle"].strip() == "ANY" and r["valid_to"].strip() != "-"
    }
    hist_by_iata = {}
    for r in hist_rows:
        hist_by_iata.setdefault(r["iata"].strip().upper(), []).append(r)

    with airports_csv.open(encoding="utf-8", newline="") as f:
        reader = csv.DictReader(f)
        airports_header = reader.fieldnames or []
        raw_rows = list(reader)

    kept_raw = {}
    airports = {}
    seen_iata = set()
    for r in raw_rows:
        ident = r["ident"].strip()
        name = r["name"].strip()
        typ = r["type"].strip().lower()
        sched_raw = r["scheduled_service"].strip().lower()
        gps = r["gps_code"].strip().upper()
        historic = typ == "closed" and any(
            (hi and hi != "-" and (hi.upper() == ident.upper() or hi.upper() == gps))
            or (hn and hn.lower() == name.lower())
            for hi, hn in historic_targets
        )
        former_civil = typ == "small_airport" and sched_raw == "no" and ident.upper() in former_civil_idents
        if not (historic or former_civil or typ in ("large_airport", "medium_airport") or (sched_raw == "yes" and typ == "small_airport")):
            continue
        try:
            lat = float(r["latitude_deg"])
            lon = float(r["longitude_deg"])
        except ValueError:
            continue
        if not (-90.0 <= lat <= 90.0 and -180.0 <= lon <= 180.0):
            continue
        iata_cand = r["iata_code"].strip().upper()
        if typ == "closed" or former_civil or not re.fullmatch(r"[A-Z0-9]{3}", iata_cand):
            iata = None
        elif iata_cand in seen_iata:
            iata = None
        else:
            iata = iata_cand
            seen_iata.add(iata)
        elev = None
        if r["elevation_ft"].strip():
            try:
                em = round(float(r["elevation_ft"]) * 0.3048)
                if -500 <= em <= 6000:
                    elev = em
            except ValueError:
                pass
        sched = True if sched_raw == "yes" else (False if sched_raw == "no" else None)
        kept_raw[ident] = r
        airports[ident] = {
            "ident": ident,
            "name": name,
            "type": typ,
            "lifecycle": "CLOSED" if typ == "closed" else "ACTIVE",
            "iata": iata,
            "icao": gps if re.fullmatch(r"[A-Z0-9]{4}", gps) else None,
            "lat": lat,
            "lon": lon,
            "country": r["iso_country"].strip().upper(),
            "sched": sched,
            "elev": elev,
            "runway": None,
            "unusualSurface": None,
            "pax": None,
            "vaultTier": None,
            "nearHub": False,
        }

    # Runways
    with runways_csv.open(encoding="utf-8", newline="") as f:
        r_reader = csv.DictReader(f)
        runways_header = r_reader.fieldnames or []
        raw_runways = list(r_reader)

    best_rwy: dict[str, tuple[int, str | None]] = {}
    runways_by_ident: dict[str, list[dict[str, str]]] = {}
    for r in raw_runways:
        ident = r["airport_ident"].strip()
        if ident not in airports:
            continue
        runways_by_ident.setdefault(ident, []).append(r)
        if r["closed"].strip() == "1":
            continue
        try:
            m = round(float(r["length_ft"]) * 0.3048)
        except ValueError:
            continue
        if not (1 <= m <= 8000):
            continue
        cur = best_rwy.get(ident)
        if cur is None or m > cur[0]:
            best_rwy[ident] = (m, unusual_surface(r["surface"].strip()))
    for ident, (m, surf) in best_rwy.items():
        airports[ident]["runway"] = m
        airports[ident]["unusualSurface"] = surf

    # Passenger matching matching AirportPassengerReconciler
    active_by_iata: dict[str, list[dict]] = {}
    for a in airports.values():
        if a["lifecycle"] == "ACTIVE" and a["iata"]:
            active_by_iata.setdefault(a["iata"], []).append(a)

    for iata, fig in pax_by_iata.items():
        known = hist_by_iata.get(iata, [])
        phys = physical_icao_for_pax(iata, fig["source"], fig["year"])
        target = None
        if phys is not None:
            if known:
                continue
            matches = [
                a for a in active_by_iata.get(iata, [])
                if a["ident"].upper() == phys and (a["icao"] or "").upper() == phys
            ]
            if len(matches) == 1:
                target = matches[0]
        elif not known:
            matches = active_by_iata.get(iata, [])
            if len(matches) == 1:
                target = matches[0]
        else:
            y = fig["year"]
            overlapping = []
            for h in known:
                vf = h["valid_from"].strip()
                vt = h["valid_to"].strip()
                start_ok = vf == "-" or vf <= f"{y}-12-31"
                end_ok = vt == "-" or vt >= f"{y}-01-01"
                if start_ok and end_ok:
                    overlapping.append(h)
            if len(overlapping) == 1:
                h = overlapping[0]
                vf, vt = h["valid_from"].strip(), h["valid_to"].strip()
                if (vf == "-" or vf <= f"{y}-01-01") and (vt == "-" or vt >= f"{y}-12-31"):
                    lc = h["lifecycle"].strip()
                    hid = h["ident"].strip().upper()
                    hname = h["name"].strip().lower()
                    cands = [
                        a for a in airports.values()
                        if (lc == "ANY" or (lc == "ACTIVE" and a["lifecycle"] == "ACTIVE") or (lc == "CLOSED" and a["lifecycle"] == "CLOSED"))
                        and ((hid != "-" and ((a["icao"] or "").upper() == hid or a["ident"].upper() == hid)) or a["name"].lower() == hname)
                    ]
                    if len(cands) == 1:
                        target = cands[0]
        if target is not None:
            target["pax"] = fig["passengers"]

    # Vault matching matching AirportFacetReconciler
    for v in vault_rows:
        vid = v["ident"].strip().upper()
        vname = v["name"].strip().lower()
        vtier = v["tier"].strip().upper()
        for a in airports.values():
            if a["lifecycle"] == "CLOSED" and (
                (a["icao"] or "").upper() == vid or a["ident"].upper() == vid or a["name"].lower() == vname
            ):
                a["vaultTier"] = vtier

    # 150km hub proximity (active airports with >= 1M passengers)
    hubs = [a for a in airports.values() if a["lifecycle"] == "ACTIVE" and (a["pax"] or 0) >= 1_000_000]
    for a in airports.values():
        near = False
        for h in hubs:
            if h["ident"] == a["ident"]:
                continue
            if abs(h["lat"] - a["lat"]) > 1.4:
                continue
            if haversine_m(a["lat"], a["lon"], h["lat"], h["lon"]) <= 150_000.0:
                near = True
                break
        a["nearHub"] = near

    # Assess AirportRarityV2
    for a in airports.values():
        if a["lifecycle"] != "ACTIVE":
            if a["lifecycle"] == "CLOSED" and a["vaultTier"]:
                a["tier"], a["isVaulted"], a["explanation"] = a["vaultTier"], True, "VAULTED_HISTORIC"
            else:
                a["tier"], a["isVaulted"], a["explanation"] = None, False, "CLOSED_NOT_VAULTED"
            continue
        if a["sched"] is False:
            a["tier"], a["isVaulted"], a["explanation"] = None, False, "NOT_COMMERCIAL"
            continue
        p = a["pax"]
        if p == 0:
            a["tier"], a["isVaulted"], a["explanation"] = None, False, "ZERO_PASSENGERS"
            continue
        base_name = airport_base_tier(p)
        if base_name is None:
            a["tier"], a["isVaulted"], a["explanation"] = None, False, "NO_PASSENGER_FIGURE"
            continue
        base = TIER_ORDINAL[base_name]
        capped = a["nearHub"] and base > TIER_ORDINAL["RARE"]
        after = TIER_ORDINAL["RARE"] if capped else base
        promo = (
            (a["elev"] is not None and a["elev"] >= 2400)
            or (a["runway"] is not None and a["runway"] <= 1000)
            or bool(a["unusualSurface"])
        ) and after < TIER_ORDINAL["MYTHIC"]
        final = after + 1 if promo else after
        expl = (
            "HUB_CAPPED_EXTREMITY_PROMOTED" if (capped and promo)
            else "HUB_CAPPED" if capped
            else "EXTREMITY_PROMOTED" if promo
            else "PASSENGER_BASE"
        )
        a["tier"], a["isVaulted"], a["explanation"] = ORDER[final], False, expl

    return {
        "airports": airports,
        "keptRaw": kept_raw,
        "airportsHeader": airports_header,
        "runwaysHeader": runways_header,
        "runwaysByIdent": runways_by_ident,
        "hubs": hubs,
    }


def evaluate_fixture(
    cat_data: dict,
    oa_airports: dict[str, dict],
    country_ids: list[str],
    airport_iatas: list[str],
    closed_airport_idents: list[str],
    aircraft_icaos: list[str],
    sight_slugs: list[str],
    unesco_refs: list[str],
) -> dict:
    # Deduplicate inputs
    c_set = sorted(set(country_ids))
    ap_iata_set = sorted(set(airport_iatas))
    closed_set = sorted(set(closed_airport_idents))
    ac_set = sorted(set(aircraft_icaos))
    slug_set = sorted(set(sight_slugs))
    ref_set = sorted(set(unesco_refs))

    ap_by_iata = {a["iata"]: a for a in oa_airports.values() if a["iata"] and a["lifecycle"] == "ACTIVE"}

    # Canonical entity TP
    country_tp = 0
    country_tiers = Counter()
    un_members = set()
    iso_members = set()
    for a2 in c_set:
        c = cat_data["countries"][a2]
        iso_members.add(a2)
        if c["isUn"]:
            un_members.add(a2)
        if c["tier"]:
            country_tiers[c["tier"]] += 1
            country_tp += ENTITY_TP[c["tier"]]

    airport_tp = 0
    airport_tiers = Counter()
    rare_airports = set()
    vaulted_airports = set()
    for iata in ap_iata_set:
        a = ap_by_iata[iata]
        if a["tier"] and not a["isVaulted"]:
            airport_tiers[a["tier"]] += 1
            airport_tp += ENTITY_TP[a["tier"]]
            if TIER_ORDINAL[a["tier"]] >= TIER_ORDINAL["RARE"]:
                rare_airports.add(iata)
    # Closed vaulted airports currently have null current_iata_code and are filtered out by AirportSnapshotService.airportsByIds
    closed_vault_matches = 0
    for ident in closed_set:
        a = oa_airports[ident]
        if a["isVaulted"] and a["iata"] is None:
            closed_vault_matches += 1

    aircraft_tp = 0
    aircraft_tiers = Counter()
    rare_aircraft = set()
    for icao in ac_set:
        ac = cat_data["aircraft"][icao]
        if ac["tier"]:
            aircraft_tiers[ac["tier"]] += 1
            aircraft_tp += ENTITY_TP[ac["tier"]]
            if TIER_ORDINAL[ac["tier"]] >= TIER_ORDINAL["RARE"]:
                rare_aircraft.add(icao)

    # Sights & UNESCO canonical deduplication via unesco-curated-map.tsv and unesco-primary.tsv
    c2u = cat_data["curatedToUnesco"]
    u2c = cat_data["unescoToCurated"]
    effective_refs = set(ref_set)
    effective_slugs = set(slug_set)
    for s in slug_set:
        if s in c2u:
            effective_refs.add(c2u[s])
    for ref in list(effective_refs):
        for s in u2c.get(ref, []):
            effective_slugs.add(s)

    icons_set = set(cat_data["curatedSets"]["WORLD_ICONS_250"])
    nature_set = (
        set(cat_data["curatedSets"]["WORLD_ISLANDS"])
        | set(cat_data["curatedSets"]["WORLD_NATIONAL_PARKS"])
        | set(cat_data["curatedSets"]["WORLD_PEAKS_VOLCANOES"])
        | set(cat_data["curatedSets"]["WORLD_WATERFALLS_CAVES_DESERTS"])
    )
    collected = {
        "UN_193_COUNTRIES": un_members,
        "ISO_249_TERRITORIES": iso_members,
        "AIRPORTS_RARE_OR_BETTER": rare_airports,
        "AIRPORTS_VAULTED": vaulted_airports,
        "AIRCRAFT_RARE_OR_BETTER": rare_aircraft,
        "WORLD_ICONS_250": effective_slugs & icons_set,
        "ISLANDS_AND_NATURE": effective_slugs & nature_set,
        "UNESCO_SITES": effective_refs,
        "UNESCO_CULTURAL": {r for r in effective_refs if cat_data["unescoSites"][r]["kind"] == "CULTURAL"},
        "UNESCO_NATURAL": {r for r in effective_refs if cat_data["unescoSites"][r]["kind"] == "NATURAL"},
        "UNESCO_MIXED": {r for r in effective_refs if cat_data["unescoSites"][r]["kind"] == "MIXED"},
    }

    trophy_tp = 0
    family_results = {}
    unresolved_count = 0
    for fam in cat_data["manifest"]["families"]:
        sid = fam["setId"]
        if sid not in RESOLVED_SETS:
            unresolved_count += 1
            continue
        cnt = len(collected[sid])
        unlocked = [t["tier"] for t in fam["tiers"] if cnt >= t["threshold"]]
        ftp = sum(TROPHY_TP[t] for t in unlocked)
        trophy_tp += ftp
        if unlocked:
            family_results[fam["id"]] = {
                "collected": cnt,
                "highest": unlocked[-1],
                "tp": ftp,
            }

    entity_tp = country_tp + airport_tp + aircraft_tp
    total_tp = entity_tp + trophy_tp
    rank = stage_for_tp(total_tp)
    return {
        "entityTp": entity_tp,
        "entityTpByDomain": {"countries": country_tp, "airports": airport_tp, "aircraft": aircraft_tp, "sights": 0},
        "trophyTp": trophy_tp,
        "totalTp": total_tp,
        "rank": rank,
        "unlockedFamilies": family_results,
        "unresolvedFamilyCount": unresolved_count,
        "counts": {
            "countriesIso249": len(iso_members),
            "countriesUn193": len(un_members),
            "airportsActive": len(ap_iata_set),
            "airportsClosedVaultedUncredited": closed_vault_matches,
            "airportsRarePlus": len(rare_airports),
            "aircraftTypes": len(ac_set),
            "aircraftRarePlus": len(rare_aircraft),
            "unescoTotal": len(effective_refs),
            "unescoCultural": len(collected["UNESCO_CULTURAL"]),
            "unescoNatural": len(collected["UNESCO_NATURAL"]),
            "unescoMixed": len(collected["UNESCO_MIXED"]),
            "worldIcons": len(collected["WORLD_ICONS_250"]),
            "islandsAndNature": len(collected["ISLANDS_AND_NATURE"]),
        },
        "countryTierCounts": {t: country_tiers[t] for t in ORDER if country_tiers[t]},
        "airportTierCounts": {t: airport_tiers[t] for t in ORDER if airport_tiers[t]},
        "aircraftTierCounts": {t: aircraft_tiers[t] for t in ORDER if aircraft_tiers[t]},
    }


def pick_airports_by_country(oa_airports: dict, countries_pref: list[str], tiers: set[str], limit: int, exclude: set[str] = set()) -> list[str]:
    c_rank = {c: i for i, c in enumerate(countries_pref)}
    cands = [
        a for a in oa_airports.values()
        if a["lifecycle"] == "ACTIVE"
        and a["sched"] is True
        and a["iata"] is not None
        and a["iata"] not in exclude
        and a["tier"] in tiers
        and a["country"] in c_rank
        and a["country"] not in EXCLUDED_UNINHABITED_OR_CONFLICT
    ]
    cands.sort(key=lambda a: (c_rank[a["country"]], -(a["pax"] or 0), a["iata"]))
    return [a["iata"] for a in cands[:limit]]


def pick_airports_global(oa_airports: dict, tier: str, limit: int, exclude: set[str], preferred_countries: set[str] | None = None) -> list[str]:
    cands = [
        a for a in oa_airports.values()
        if a["lifecycle"] == "ACTIVE"
        and a["sched"] is True
        and a["iata"] is not None
        and a["iata"] not in exclude
        and a["tier"] == tier
        and a["country"] not in EXCLUDED_UNINHABITED_OR_CONFLICT
        and (preferred_countries is None or a["country"] in preferred_countries)
    ]
    # Prefer higher passenger counts (more accessible commercial routes) and stable IATA order
    cands.sort(key=lambda a: (-(a["pax"] or 0), a["iata"]))
    return [a["iata"] for a in cands[:limit]]


def pick_unesco(cat_data: dict, allowed_iso3: set[str] | None, kind_pref: str | None, limit: int, exclude: set[str] = set()) -> list[str]:
    cands = []
    for ref, s in cat_data["unescoSites"].items():
        if ref in exclude:
            continue
        if kind_pref and s.get("kind") != kind_pref:
            continue
        if allowed_iso3 is not None and not (s["countries"] & allowed_iso3):
            continue
        cands.append(int(ref))
    cands.sort()
    return [str(x) for x in cands[:limit]]


def pick_curated(cat_data: dict, set_code: str, allowed_iso3: set[str] | None, limit: int, exclude: set[str] = set()) -> list[str]:
    out = []
    for slug in cat_data["curatedSets"][set_code]:
        if slug in exclude:
            continue
        meta = cat_data["slugMeta"][slug]
        if allowed_iso3 is not None and not (meta["countries"] & allowed_iso3):
            continue
        out.append(slug)
        if len(out) >= limit:
            break
    return out


def build_fixtures(cat_data: dict, oa_data: dict) -> list[dict]:
    oa = oa_data["airports"]
    c = cat_data["countries"]
    peaceful_countries = {a2 for a2 in c if a2 not in EXCLUDED_UNINHABITED_OR_CONFLICT}
    peaceful_un = sorted(
        [a2 for a2 in peaceful_countries if c[a2]["isUn"]],
        key=lambda a2: (TIER_ORDINAL[c[a2]["tier"]], a2),
    )
    peaceful_non_un = sorted(
        [a2 for a2 in peaceful_countries if not c[a2]["isUn"]],
        key=lambda a2: (TIER_ORDINAL[c[a2]["tier"]], a2),
    )
    europe_core = ["PL", "DE", "FR", "IT", "ES", "AT", "CZ", "CH", "NL", "BE", "PT", "GR", "HR", "GB", "IE", "SE", "NO", "DK", "FI", "SI", "SK", "HU", "RO", "BG", "LU", "AD", "MC", "LI", "SM", "VA", "MT", "CY", "IS", "EE", "LV", "LT", "RS", "ME", "BA", "AL", "MK", "MD"]
    europe_iso3 = {c[a2]["iso3"] for a2 in europe_core if a2 in c}

    # Helper to select aircraft by tier cleanly excluding cargo/prototypes
    def pick_ac(tier: str, limit: int, exclude: set[str] = set(), oop_only: bool = False) -> list[str]:
        cands = [
            k for k, v in cat_data["aircraft"].items()
            if v["tier"] == tier
            and k not in EXCLUDED_CARGO_OR_PROTOTYPE
            and k not in exclude
            and (not oop_only or v["status"] == "OUT_OF_PRODUCTION")
        ]
        # Prefer classics/high-production for plausibility
        cands.sort(key=lambda k: (-(cat_data["aircraft"][k]["produced"] or 0), k))
        return cands[:limit]

    # Helper: convert iso2 list to iso3 set
    def iso3_of(a2_list: list[str]) -> set[str]:
        return {c[a2]["iso3"] for a2 in a2_list if a2 in c}

    fixtures_spec = []

    # 1. first_record_entry (10 TP -> Stage I)
    fixtures_spec.append({
        "id": "first_record_entry",
        "label": "First confirmed country",
        "notes": "Single Common country with zero flights or sights.",
        "countries": ["PL"],
        "airports": [],
        "closedVaultedAirports": [],
        "aircraft": [],
        "sightSlugs": [],
        "unescoRefs": [],
    })

    # 2. local_road_weekend (35 TP -> Stage I)
    fixtures_spec.append({
        "id": "local_road_weekend",
        "label": "Local road weekend",
        "notes": "Poland plus two Polish cultural UNESCO properties (Kraków Historic Centre 29, Wieliczka & Bochnia 32). Progress within Stage I (35 TP).",
        "countries": ["PL"],
        "airports": [],
        "closedVaultedAirports": [],
        "aircraft": [],
        "sightSlugs": [],
        "unescoRefs": ["29", "32"],
    })

    # 3. ordinary_european_holiday (Stage II Wanderer)
    f3_c = ["PL", "IT", "FR", "VA"]
    f3_u = ["29", "32", "91", "286", "600"]
    f3_s = ["colosseum", "eiffel-tower", "notre-dame-paris", "trevi-fountain", "louvre", "sicily"]
    fixtures_spec.append({
        "id": "ordinary_european_holiday",
        "label": "Ordinary European holiday",
        "notes": "Four countries (PL, IT, FR, VA), three major hubs, two common narrowbodies, five UNESCO sites, five World Icons and one island (sicily). Note: colosseum deduplicates with UNESCO 91.",
        "countries": f3_c,
        "airports": ["KRK", "FCO", "CDG"],
        "closedVaultedAirports": [],
        "aircraft": ["B738", "A320"],
        "sightSlugs": f3_s,
        "unescoRefs": f3_u,
    })

    # 4. frequent_hub_flyer_transit (Stage VI-VII, transit hubs strictly NOT in countries)
    f4_c = ["PL", "DE", "FR", "IT", "ES", "GB", "NL", "CH", "AT", "CZ", "US", "JP", "TH", "KR", "MX", "PT", "GR", "HR"]
    transit_hubs = ["DOH", "DXB", "IST", "SIN", "AUH", "HKG"]
    f4_ap_base = pick_airports_by_country(oa, f4_c, {"COMMON", "UNCOMMON"}, 27, exclude=set(transit_hubs))
    f4_ap_rare = pick_airports_global(oa, "RARE", 2, exclude=set(transit_hubs) | set(f4_ap_base), preferred_countries=set(f4_c))
    f4_ap = sorted(set(transit_hubs) | set(f4_ap_base) | set(f4_ap_rare))
    f4_ac = sorted(set(pick_ac("COMMON", 5) + pick_ac("UNCOMMON", 6) + pick_ac("RARE", 3)))
    f4_u = pick_unesco(cat_data, iso3_of(f4_c), None, 15)
    f4_s = sorted(set(pick_curated(cat_data, "WORLD_ICONS_250", iso3_of(f4_c), 15) + pick_curated(cat_data, "WORLD_ISLANDS", iso3_of(f4_c), 3)))
    fixtures_spec.append({
        "id": "frequent_hub_flyer_transit",
        "label": "Frequent hub flyer with transit-only hubs",
        "notes": "Six transit hubs (DOH, DXB, IST, SIN, AUH, HKG) are in airportIds only and NEVER credit QA, AE, TR, SG, or HK.",
        "countries": f4_c,
        "airports": f4_ap,
        "closedVaultedAirports": [],
        "aircraft": f4_ac,
        "sightSlugs": f4_s,
        "unescoRefs": f4_u,
    })

    # 5. non_flying_rail_road_explorer (0 airports, 0 aircraft -> Stage VII Voyager)
    f5_c = ["PL", "DE", "FR", "IT", "ES", "AT", "CZ", "CH", "NL", "BE", "PT", "GR", "HR", "SI", "SK", "HU", "SE", "NO", "DK", "LU", "AD", "MC", "LI", "SM", "VA"]
    f5_u = pick_unesco(cat_data, iso3_of(f5_c), None, 35)
    f5_s = sorted(set(
        pick_curated(cat_data, "WORLD_ICONS_250", iso3_of(f5_c), 28)
        + pick_curated(cat_data, "WORLD_ISLANDS", iso3_of(f5_c), 4)
        + pick_curated(cat_data, "WORLD_PEAKS_VOLCANOES", iso3_of(f5_c), 4)
        + pick_curated(cat_data, "WORLD_NATIONAL_PARKS", iso3_of(f5_c), 4)
    ))
    fixtures_spec.append({
        "id": "non_flying_rail_road_explorer",
        "label": "Non-flying European rail & road explorer",
        "notes": "Zero airports and zero aircraft. Overland Europe including microstates (LU, AD, MC, LI, SM, VA).",
        "countries": f5_c,
        "airports": [],
        "closedVaultedAirports": [],
        "aircraft": [],
        "sightSlugs": f5_s,
        "unescoRefs": f5_u,
    })

    # 6. unesco_city_specialist (Stage VIII Trailblazer, echoes_of_civilization one-shot)
    f6_c = europe_core[:32] + ["JP", "KR", "TH", "TR", "EG", "MA", "US", "CA", "MX", "PE"]
    f6_c = sorted(set(f6_c))
    f6_ap = pick_airports_by_country(oa, f6_c, {"COMMON"}, 15)
    f6_ac = pick_ac("COMMON", 3) + pick_ac("UNCOMMON", 2)
    f6_u = pick_unesco(cat_data, iso3_of(f6_c), "CULTURAL", 105) + pick_unesco(cat_data, iso3_of(f6_c), "NATURAL", 15)
    f6_s = sorted(set(
        pick_curated(cat_data, "WORLD_ICONS_250", iso3_of(f6_c), 75)
        + pick_curated(cat_data, "WORLD_ISLANDS", iso3_of(f6_c), 8)
        + pick_curated(cat_data, "WORLD_NATIONAL_PARKS", iso3_of(f6_c), 6)
        + pick_curated(cat_data, "WORLD_PEAKS_VOLCANOES", iso3_of(f6_c), 6)
    ))
    fixtures_spec.append({
        "id": "unesco_city_specialist",
        "label": "UNESCO & city specialist",
        "notes": "Light flyer focused on cultural heritage; unlocks echoes_of_civilization (+300 TP one-shot).",
        "countries": f6_c,
        "airports": f6_ap,
        "closedVaultedAirports": [],
        "aircraft": f6_ac,
        "sightSlugs": f6_s,
        "unescoRefs": f6_u,
    })

    # 7. multi_continent_generalist (Stage X)
    f7_c = sorted(set(
        ["PL", "DE", "FR", "IT", "ES", "AT", "CZ", "CH", "NL", "BE", "PT", "GR", "HR", "GB", "IE", "SE", "NO", "DK", "FI", "IS", "HU", "RO", "BG", "SI", "SK", "MT", "CY", "LU"]
        + ["US", "CA", "MX", "CR", "PE", "BR", "AR", "CL"]
        + ["JP", "KR", "TH", "VN", "SG", "MY", "ID", "IN", "TR", "AE", "JO"]
        + ["MA", "EG", "ZA", "KE", "TZ"]
        + ["AU", "NZ", "FJ"]
    ))
    f7_ap = (
        pick_airports_by_country(oa, f7_c, {"COMMON"}, 28)
        + pick_airports_by_country(oa, f7_c, {"UNCOMMON"}, 25)
    )
    f7_ap_set = set(f7_ap)
    f7_ap += pick_airports_global(oa, "RARE", 10, exclude=f7_ap_set, preferred_countries=set(f7_c))
    f7_ap += pick_airports_global(oa, "EPIC", 2, exclude=set(f7_ap), preferred_countries=set(f7_c))
    f7_ac = sorted(set(pick_ac("COMMON", 6) + pick_ac("UNCOMMON", 11) + pick_ac("RARE", 5)))
    f7_u = pick_unesco(cat_data, iso3_of(f7_c), None, 55)
    f7_s = sorted(set(
        pick_curated(cat_data, "WORLD_ICONS_250", iso3_of(f7_c), 45)
        + pick_curated(cat_data, "WORLD_ISLANDS", iso3_of(f7_c), 6)
        + pick_curated(cat_data, "WORLD_NATIONAL_PARKS", iso3_of(f7_c), 6)
        + pick_curated(cat_data, "WORLD_PEAKS_VOLCANOES", iso3_of(f7_c), 6)
    ))
    fixtures_spec.append({
        "id": "multi_continent_generalist",
        "label": "Multi-continent generalist",
        "notes": "55 countries across six inhabited continents with typical commercial hubs and regional airports.",
        "countries": f7_c,
        "airports": sorted(set(f7_ap)),
        "closedVaultedAirports": [],
        "aircraft": f7_ac,
        "sightSlugs": f7_s,
        "unescoRefs": f7_u,
    })

    # 8. non_flight_overland_veteran (0 airports, 0 aircraft -> Stage X)
    f8_c = sorted(set(
        europe_core
        + ["TR", "GE", "AM", "AZ", "KZ", "UZ", "KG", "MN", "CN", "VN", "LA", "KH", "TH", "MY", "SG", "IN", "NP", "MA", "TN", "EG", "JO", "OM", "AE", "SA", "US", "CA", "MX", "GT", "BZ", "HN", "NI", "CR", "PA", "CO", "EC", "PE", "BO", "CL", "AR", "UY", "BR", "PY", "ZA"]
    ))
    f8_c = [a2 for a2 in f8_c if a2 in c and a2 not in EXCLUDED_UNINHABITED_OR_CONFLICT][:85]
    f8_u = (
        pick_unesco(cat_data, iso3_of(f8_c), "CULTURAL", 130)
        + pick_unesco(cat_data, iso3_of(f8_c), "NATURAL", 55)
        + pick_unesco(cat_data, iso3_of(f8_c), "MIXED", 15)
    )
    f8_s = sorted(set(
        pick_curated(cat_data, "WORLD_ICONS_250", iso3_of(f8_c), 100)
        + pick_curated(cat_data, "WORLD_ISLANDS", iso3_of(f8_c), 12)
        + pick_curated(cat_data, "WORLD_NATIONAL_PARKS", iso3_of(f8_c), 12)
        + pick_curated(cat_data, "WORLD_PEAKS_VOLCANOES", iso3_of(f8_c), 12)
        + pick_curated(cat_data, "WORLD_WATERFALLS_CAVES_DESERTS", iso3_of(f8_c), 9)
    ))
    fixtures_spec.append({
        "id": "non_flight_overland_veteran",
        "label": "Non-flight overland & ferry veteran",
        "notes": "Zero airports and zero aircraft. Demonstrates overland/ferry progression well into Chapter III (The Wider World).",
        "countries": f8_c,
        "airports": [],
        "closedVaultedAirports": [],
        "aircraft": [],
        "sightSlugs": f8_s,
        "unescoRefs": f8_u,
    })

    # 9. island_territory_collector (Stage XIII)
    f9_c = sorted(set([
        "IS", "FO", "GL", "GB", "IE", "MT", "CY", "BS", "BB", "GD", "LC", "VC", "AG", "KN", "DM",
        "AW", "CW", "SX", "BQ", "BM", "KY", "TC", "PR", "VI", "GP", "MQ", "RE", "PF", "NC", "CK",
        "NU", "FK", "SH", "FJ", "MU", "SC", "MV", "CV", "ST", "KM",
    ]))
    f9_c = [a2 for a2 in f9_c if a2 in c]
    f9_ap = (
        pick_airports_by_country(oa, f9_c, {"COMMON", "UNCOMMON"}, 12)
        + pick_airports_by_country(oa, f9_c, {"RARE"}, 10)
        + pick_airports_by_country(oa, f9_c, {"EPIC"}, 8)
        + pick_airports_by_country(oa, f9_c, {"LEGENDARY"}, 6)
        + pick_airports_by_country(oa, f9_c, {"MYTHIC"}, 2)
    )
    f9_ac = sorted(set(pick_ac("COMMON", 4) + pick_ac("UNCOMMON", 7) + pick_ac("RARE", 3) + pick_ac("EPIC", 2)))
    f9_u = pick_unesco(cat_data, iso3_of(f9_c), None, 18)
    f9_s = sorted(set(
        pick_curated(cat_data, "WORLD_ISLANDS", iso3_of(f9_c), 22)
        + pick_curated(cat_data, "WORLD_PEAKS_VOLCANOES", iso3_of(f9_c), 3)
        + pick_curated(cat_data, "WORLD_ICONS_250", iso3_of(f9_c), 15)
    ))
    fixtures_spec.append({
        "id": "island_territory_collector",
        "label": "Island & overseas territory collector",
        "notes": "Island nations and overseas territories across Atlantic, Caribbean, Indian Ocean and Pacific.",
        "countries": f9_c,
        "airports": sorted(set(f9_ap)),
        "closedVaultedAirports": [],
        "aircraft": f9_ac,
        "sightSlugs": f9_s,
        "unescoRefs": f9_u,
    })

    # 10. historical_vaulted_specialist (includes the 4 real CLOSED vaulted airports!)
    f10_c = sorted(set(europe_core[:34] + ["IL", "KH", "VC", "MS", "US", "JP", "GB", "FR", "DE", "IT", "ES"]))
    f10_c = [a2 for a2 in f10_c if a2 in c]
    f10_ap = (
        pick_airports_by_country(oa, f10_c, {"COMMON"}, 20)
        + pick_airports_by_country(oa, f10_c, {"UNCOMMON"}, 22)
        + pick_airports_by_country(oa, f10_c, {"RARE"}, 15)
        + pick_airports_by_country(oa, f10_c, {"EPIC"}, 8)
    )
    f10_ac = sorted(set(
        pick_ac("COMMON", 5)
        + pick_ac("UNCOMMON", 10)
        + pick_ac("RARE", 12, oop_only=True)
        + pick_ac("EPIC", 12, oop_only=True)
        + pick_ac("LEGENDARY", 3, oop_only=True)
        + ["CONC", "B74S", "B731"]
    ))
    f10_u = pick_unesco(cat_data, iso3_of(f10_c), None, 60)
    f10_s = sorted(set(pick_curated(cat_data, "WORLD_ICONS_250", iso3_of(f10_c), 35) + pick_curated(cat_data, "WORLD_ISLANDS", iso3_of(f10_c), 12)))
    fixtures_spec.append({
        "id": "historical_vaulted_specialist",
        "label": "Historical aviation & vaulted airport specialist",
        "notes": "Includes 4 real CLOSED vaulted airports from OurAirports b025de8 (IL-0021, KH-0003, VC-0001, MS-0001) which currently score 0 TP and 0 vaulted_time_traveller progress due to null current_iata_code in AirportSnapshotService.airportsByIds; plus retired passenger classics (CONC, B74S, B731).",
        "countries": f10_c,
        "airports": sorted(set(f10_ap)),
        "closedVaultedAirports": VAULTED_CLOSED_IDENTS,
        "aircraft": f10_ac,
        "sightSlugs": f10_s,
        "unescoRefs": f10_u,
    })

    # 11. rare_airport_aircraft_collector (Stage XV)
    f11_c = sorted(set(
        ["NO", "IS", "FO", "GL", "GB", "FR", "SE", "FI", "US", "CA", "AU", "NZ", "JP", "CL", "AR", "PF", "FJ", "SB", "PG", "ID", "MY", "PH", "DE", "IT", "ES", "CH", "AT", "PL", "PT", "GR", "HR", "ZA", "NA", "BW", "TZ", "KE", "MX", "BR", "PE", "CO"]
    ))
    f11_c = [a2 for a2 in f11_c if a2 in c]
    f11_ap = (
        pick_airports_global(oa, "COMMON", 10, set(), set(f11_c))
        + pick_airports_global(oa, "UNCOMMON", 15, set(), set(f11_c))
        + pick_airports_global(oa, "RARE", 28, set(), set(f11_c))
        + pick_airports_global(oa, "EPIC", 22, set(), set(f11_c))
        + pick_airports_global(oa, "LEGENDARY", 13, set(), set(f11_c))
        + pick_airports_global(oa, "MYTHIC", 2, set(), set(f11_c))
    )
    f11_ac = sorted(set(
        pick_ac("COMMON", 5)
        + pick_ac("UNCOMMON", 15)
        + pick_ac("RARE", 15)
        + pick_ac("EPIC", 11)
        + pick_ac("LEGENDARY", 3)
        + ["CONC"]
    ))
    f11_u = pick_unesco(cat_data, iso3_of(f11_c), None, 25)
    f11_s = sorted(set(pick_curated(cat_data, "WORLD_ICONS_250", iso3_of(f11_c), 20) + pick_curated(cat_data, "WORLD_ISLANDS", iso3_of(f11_c), 10)))
    fixtures_spec.append({
        "id": "rare_airport_aircraft_collector",
        "label": "Rare airport & fleet collector",
        "notes": "Aviation specialist with 90 real scheduled commercial airports and 50 passenger aircraft types (zero cargo/prototypes).",
        "countries": f11_c,
        "airports": sorted(set(f11_ap)),
        "closedVaultedAirports": [],
        "aircraft": f11_ac,
        "sightSlugs": f11_s,
        "unescoRefs": f11_u,
    })

    # 12. experienced_near_un_completion (Stage XVIII)
    f12_c = sorted(set(peaceful_un[:175] + peaceful_non_un[:17]))
    f12_un = [a2 for a2 in f12_c if c[a2]["isUn"]]
    f12_non = [a2 for a2 in f12_c if not c[a2]["isUn"]]
    f12_c = sorted(f12_un + f12_non)
    f12_ap_set = set()
    f12_ap = []
    for tier, lim in [("COMMON", 35), ("UNCOMMON", 45), ("RARE", 45), ("EPIC", 26), ("LEGENDARY", 15), ("MYTHIC", 4)]:
        got = pick_airports_global(oa, tier, lim, f12_ap_set, set(f12_c))
        f12_ap.extend(got)
        f12_ap_set.update(got)
    f12_ac = sorted(set(
        pick_ac("COMMON", 7) + pick_ac("UNCOMMON", 17) + pick_ac("RARE", 10) + pick_ac("EPIC", 6) + pick_ac("LEGENDARY", 2)
    ))
    f12_u = (
        pick_unesco(cat_data, iso3_of(f12_c), "CULTURAL", 125)
        + pick_unesco(cat_data, iso3_of(f12_c), "NATURAL", 30)
        + pick_unesco(cat_data, iso3_of(f12_c), "MIXED", 10)
    )
    f12_s = sorted(set(
        pick_curated(cat_data, "WORLD_ICONS_250", iso3_of(f12_c), 95)
        + pick_curated(cat_data, "WORLD_ISLANDS", iso3_of(f12_c), 14)
        + pick_curated(cat_data, "WORLD_NATIONAL_PARKS", iso3_of(f12_c), 10)
        + pick_curated(cat_data, "WORLD_PEAKS_VOLCANOES", iso3_of(f12_c), 10)
        + pick_curated(cat_data, "WORLD_WATERFALLS_CAVES_DESERTS", iso3_of(f12_c), 8)
    ))
    fixtures_spec.append({
        "id": "experienced_near_un_completion",
        "label": "Experienced near-UN-completion traveller",
        "notes": "Near-complete peaceful UN-193 travel with 170 real scheduled airports and 42 passenger aircraft. Excludes uninhabited reserves and active war zones.",
        "countries": f12_c,
        "airports": sorted(set(f12_ap)),
        "closedVaultedAirports": [],
        "aircraft": f12_ac,
        "sightSlugs": f12_s,
        "unescoRefs": f12_u,
    })

    # 13. long_term_broad_collector — PLAUSIBLE TOP-RANK WITNESS (>= 60,000 TP -> Stage XX Living Atlas!)
    # Excludes BV, HM, IO, UM, AQ, GS, TF, active war zones, cargo freighters, uncertified prototypes.
    f13_c = sorted(set(peaceful_un + peaceful_non_un[:28]))
    f13_ap_set = set()
    f13_ap = []
    # 230 real scheduled commercial passenger airports across C/U/R/E/L and 10 real scheduled remote/extreme Mythic airports
    for tier, lim in [("COMMON", 40), ("UNCOMMON", 50), ("RARE", 55), ("EPIC", 40), ("LEGENDARY", 35), ("MYTHIC", 10)]:
        got = pick_airports_global(oa, tier, lim, f13_ap_set, set(f13_c))
        f13_ap.extend(got)
        f13_ap_set.update(got)
    f13_ac = sorted(set(
        pick_ac("COMMON", 7)
        + pick_ac("UNCOMMON", 15)
        + pick_ac("RARE", 20)
        + pick_ac("EPIC", 15)
        + pick_ac("LEGENDARY", 4)
        + ["CONC"]
    ))
    f13_u = (
        pick_unesco(cat_data, iso3_of(f13_c), "CULTURAL", 380)
        + pick_unesco(cat_data, iso3_of(f13_c), "NATURAL", 105)
        + pick_unesco(cat_data, iso3_of(f13_c), "MIXED", 25)
    )
    f13_s = sorted(set(
        pick_curated(cat_data, "WORLD_ICONS_250", iso3_of(f13_c), 180)
        + pick_curated(cat_data, "WORLD_ISLANDS", iso3_of(f13_c), 32)
        + pick_curated(cat_data, "WORLD_NATIONAL_PARKS", iso3_of(f13_c), 22)
        + pick_curated(cat_data, "WORLD_PEAKS_VOLCANOES", iso3_of(f13_c), 26)
        + pick_curated(cat_data, "WORLD_WATERFALLS_CAVES_DESERTS", iso3_of(f13_c), 22)
    ))
    fixtures_spec.append({
        "id": "long_term_broad_collector",
        "label": "Long-term broad collector (top-rank witness)",
        "notes": "Plausible lifetime witness using only real open scheduled passenger airports, reachable peaceful countries/territories, passenger aircraft (zero cargo/prototypes), and real UNESCO/World Set sights. Crosses Stage XX Living Atlas (60,000 TP).",
        "countries": f13_c,
        "airports": sorted(set(f13_ap)),
        "closedVaultedAirports": [],
        "aircraft": f13_ac,
        "sightSlugs": f13_s,
        "unescoRefs": f13_u,
    })

    # 14. bulk_import_multi_band_jump (transition from first_record_entry -> multi_continent_generalist)
    fixtures_spec.append({
        "id": "bulk_import_multi_band_jump",
        "label": "Bulk import multi-band jump",
        "notes": "Importing the multi_continent_generalist history on top of first_record_entry in a single confirmed batch; reveals one final title instead of sequential animations.",
        "fromFixtureId": "first_record_entry",
        "toFixtureId": "multi_continent_generalist",
        "countries": f7_c,
        "airports": sorted(set(f7_ap)),
        "closedVaultedAirports": [],
        "aircraft": f7_ac,
        "sightSlugs": f7_s,
        "unescoRefs": f7_u,
    })

    # Evaluate every fixture
    out = []
    by_id = {}
    for spec in fixtures_spec:
        ev = evaluate_fixture(
            cat_data, oa,
            spec["countries"], spec["airports"], spec["closedVaultedAirports"],
            spec["aircraft"], spec["sightSlugs"], spec["unescoRefs"],
        )
        entry = {
            "id": spec["id"],
            "label": spec["label"],
            "notes": spec["notes"],
            "inputs": {
                "countries": spec["countries"],
                "airports": spec["airports"],
                "closedVaultedAirports": spec["closedVaultedAirports"],
                "aircraft": spec["aircraft"],
                "sightSlugs": spec["sightSlugs"],
                "unescoRefs": spec["unescoRefs"],
            },
            "expected": ev,
        }
        if "fromFixtureId" in spec:
            f_prev = by_id[spec["fromFixtureId"]]["expected"]
            entry["bulkImport"] = {
                "fromFixtureId": spec["fromFixtureId"],
                "toFixtureId": spec["toFixtureId"],
                "fromStage": f_prev["rank"]["stage"],
                "fromCode": f_prev["rank"]["code"],
                "toStage": ev["rank"]["stage"],
                "toCode": ev["rank"]["code"],
                "deltaTp": ev["totalTp"] - f_prev["totalTp"],
                "crossedBandCount": ev["rank"]["stage"] - f_prev["rank"]["stage"],
            }
        out.append(entry)
        by_id[spec["id"]] = entry
    return out


def compute_census(cat_data: dict, oa_data: dict | None) -> dict:
    c = cat_data["countries"]
    c_tiers = Counter(v["tier"] for v in c.values() if v["tier"])
    un_tiers = Counter(v["tier"] for v in c.values() if v["isUn"] and v["tier"])
    ac = cat_data["aircraft"]
    ac_tiers = Counter(v["tier"] for v in ac.values() if v["tier"])
    ac_in_prod = Counter(v["tier"] for v in ac.values() if v["tier"] and v["status"] == "IN_PRODUCTION")
    ac_oop = Counter(v["tier"] for v in ac.values() if v["tier"] and v["status"] != "IN_PRODUCTION")
    ac_no_cargo_tp = sum(ENTITY_TP[v["tier"]] for k, v in ac.items() if v["tier"] and k not in EXCLUDED_CARGO_OR_PROTOTYPE)

    icons = set(cat_data["curatedSets"]["WORLD_ICONS_250"])
    isl = set(cat_data["curatedSets"]["WORLD_ISLANDS"])
    parks = set(cat_data["curatedSets"]["WORLD_NATIONAL_PARKS"])
    peaks = set(cat_data["curatedSets"]["WORLD_PEAKS_VOLCANOES"])
    water = set(cat_data["curatedSets"]["WORLD_WATERFALLS_CAVES_DESERTS"])
    nature = isl | parks | peaks | water
    unesco_kinds = Counter(s["kind"] for s in cat_data["unescoSites"].values())
    c2u = cat_data["curatedToUnesco"]

    manifest_fams = cat_data["manifest"]["families"]
    resolved_6 = [f for f in manifest_fams if f["setId"] in RESOLVED_SETS and not f.get("oneShot")]
    resolved_1 = [f for f in manifest_fams if f["setId"] in RESOLVED_SETS and f.get("oneShot")]
    unresolved = [f for f in manifest_fams if f["setId"] not in RESOLVED_SETS]

    formal_6 = sum(sum(TROPHY_TP[t["tier"]] for t in f["tiers"]) for f in resolved_6)
    formal_1 = sum(sum(TROPHY_TP[t["tier"]] for t in f["tiers"]) for f in resolved_1)
    formal_unres = sum(sum(TROPHY_TP[t["tier"]] for t in f["tiers"]) for f in unresolved)

    # Resolver-achievable trophy ceiling:
    # - AIRPORTS_VAULTED: 0 currently (null current_iata_code filter); even with OurAirports b025de8 4 closed matches < 12 MYTHIC (max 1,250 TP if resolved)
    # - ISLANDS_AND_NATURE: 179 < 250 MYTHIC -> max LEGENDARY (1,250 TP instead of 3,250 TP)
    # - Total achievable = formal_6 (26,000) - vaulted (3,250) - islands_nature mythic (2,000) + formal_1 (7,350) = 28,100 TP
    # Note: if the 4 closed vaulted airports were resolved in future, +1,250 TP -> 29,350 TP
    achievable_current_trophy = formal_6 - 3250 - 2000 + formal_1
    achievable_with_4_vaulted_trophy = achievable_current_trophy + 1250

    non_flight_countries_tp = sum(ENTITY_TP[v["tier"]] for v in c.values() if v["tier"])
    # Non-flight resolved families: un193 (3250), iso249 (3250), unesco (3250), islands_nature max LEGENDARY (1250), world_icons (3250), 6 UNESCO one-shots (7350) = 21,600 TP
    non_flight_trophy_ceiling = 3250 + 3250 + 3250 + 1250 + 3250 + formal_1
    non_flight_total_ceiling = non_flight_countries_tp + non_flight_trophy_ceiling

    result = {
        "baseCommit": BASE_COMMIT,
        "ourAirportsCommit": OURAIRPORTS_COMMIT,
        "unescoDataset": "whc001 (1,273 properties)",
        "countries": {
            "iso249Count": len(c),
            "iso249Unknown": sum(1 for v in c.values() if v["tier"] is None),
            "iso249ByTier": {t: c_tiers[t] for t in ORDER},
            "iso249TotalEntityTp": sum(c_tiers[t] * ENTITY_TP[t] for t in ORDER),
            "un193Count": sum(1 for v in c.values() if v["isUn"]),
            "un193ByTier": {t: un_tiers[t] for t in ORDER},
            "un193TotalEntityTp": sum(un_tiers[t] * ENTITY_TP[t] for t in ORDER),
        },
        "aircraft": {
            "totalScored": sum(ac_tiers.values()),
            "unknownCount": sum(1 for v in ac.values() if v["tier"] is None),
            "rarePlusCount": sum(ac_tiers[t] for t in ORDER[2:]),
            "byTier": {t: ac_tiers[t] for t in ORDER},
            "inProductionByTier": {t: ac_in_prod[t] for t in ORDER},
            "outOfProductionByTier": {t: ac_oop[t] for t in ORDER},
            "totalEntityTp": sum(ac_tiers[t] * ENTITY_TP[t] for t in ORDER),
            "totalEntityTpExcludingCargoAndPrototypes": ac_no_cargo_tp,
        },
        "sightsAndUnesco": {
            "worldIcons250": len(icons),
            "islands": len(isl),
            "nationalParks": len(parks),
            "peaksVolcanoes": len(peaks),
            "waterfallsCavesDeserts": len(water),
            "islandsAndNatureUnion": len(nature),
            "overlapIconsAndNature": len(icons & nature),
            "curatedToUnescoMappings": len(c2u),
            "curatedMappedInIcons": len(set(c2u) & icons),
            "curatedMappedInNature": len(set(c2u) & nature),
            "unescoTotal": len(cat_data["unescoSites"]),
            "unescoByKind": dict(unesco_kinds),
            "unescoSerialComponents": sum(s["componentCount"] for s in cat_data["unescoSites"].values()),
            "sightEntityTp": 0,
        },
        "manifest": {
            "totalFamilies": len(manifest_fams),
            "sixTierFamilies": sum(1 for f in manifest_fams if not f.get("oneShot")),
            "oneShotFamilies": sum(1 for f in manifest_fams if f.get("oneShot")),
            "resolvedSetsCount": len(RESOLVED_SETS),
            "resolvedFamiliesCount": len(resolved_6) + len(resolved_1),
            "unresolvedFamiliesCount": len(unresolved),
            "formalResolvedSixTierTp": formal_6,
            "formalResolvedOneShotTp": formal_1,
            "formalResolvedTotalTp": formal_6 + formal_1,
            "formalUnresolvedSixTierTp": formal_unres,
            "formalManifestCeilingTp": formal_6 + formal_1 + formal_unres,
            "achievableResolvedTrophyCeilingCurrentTp": achievable_current_trophy,
            "achievableResolvedTrophyCeilingIf4VaultedResolvedTp": achievable_with_4_vaulted_trophy,
            "unreachableMythsNote": {
                "islands_nature": "179 catalogued sights < 250 MYTHIC threshold (max LEGENDARY = 1,250 TP)",
                "vaulted_time_traveller": "10 manifest vault entries < 12 MYTHIC threshold; 4 closed matches in OurAirports b025de8 (max 1,250 TP if IATA filter changed; 0 TP today)",
            },
        },
        "nonFlightCeiling": {
            "countryEntityTp": non_flight_countries_tp,
            "trophyTp": non_flight_trophy_ceiling,
            "totalTp": non_flight_total_ceiling,
            "maxAchievableStage": stage_for_tp(non_flight_total_ceiling)["stage"],
            "note": f"Non-flight absolute ceiling from current bundled catalogue: {non_flight_total_ceiling:,} TP (including uninhabited reserves).",
        },
    }

    if oa_data is not None:
        oa_ap = oa_data["airports"]
        active_iata = [a for a in oa_ap.values() if a["iata"]]
        expl_counts = Counter(a["explanation"] for a in active_iata)
        tier_counts = Counter(a["tier"] for a in active_iata if a["tier"] and not a["isVaulted"])
        vault_matched = [a for a in oa_ap.values() if a["isVaulted"]]
        result["airports"] = {
            "passengerTsvRows": len(cat_data["paxByIata"]),
            "filteredOurAirportsRows": len(oa_ap),
            "activeIataAirports": len(active_iata),
            "explanations": dict(sorted(expl_counts.items())),
            "activeEligibleByTier": {t: tier_counts[t] for t in ORDER},
            "activeEligibleTotal": sum(tier_counts.values()),
            "activeEligibleRarePlus": sum(tier_counts[t] for t in ORDER[2:]),
            "activeEligibleTotalEntityTp": sum(tier_counts[t] * ENTITY_TP[t] for t in ORDER),
            "vaultManifestEntries": len(cat_data["vaultRows"]),
            "vaultClosedMatchesInOurAirports": sorted(a["ident"] for a in vault_matched),
            "vaultClosedMatchesWithIata": sum(1 for a in vault_matched if a["iata"]),
            "vaultClosedMatchesNote": "AirportSnapshotService.airportsByIds filters !iataCode.isNullOrBlank(), and OurAirportsImportService clears IATA on CLOSED rows, so closed vaulted airports currently contribute 0 entity TP and 0 vaulted_time_traveller set progress.",
        }
    return result


BASE_IDS = (
    "first_record_entry local_road_weekend ordinary_european_holiday frequent_hub_flyer_transit "
    "non_flying_rail_road_explorer unesco_city_specialist multi_continent_generalist "
    "non_flight_overland_veteran island_territory_collector historical_vaulted_specialist "
    "rare_airport_aircraft_collector experienced_near_un_completion long_term_broad_collector "
    "bulk_import_multi_band_jump"
).split()
INPUT_KEYS = ("countries", "airports", "closedVaultedAirports", "aircraft", "sightSlugs", "unescoRefs")


def resolve(cat, airports, inputs):
    return evaluate_fixture(cat, airports, *(inputs[k] for k in INPUT_KEYS))


def extra_profiles(cat, airports, base):
    """Deterministic stress cases. Never infer a country from an airport."""
    result = []

    def add(key, countries=(), hubs=(), fleet=(), slugs=(), refs=()):
        inputs = dict(zip(INPUT_KEYS, map(list, (countries, hubs, [], fleet, slugs, refs))))
        result.append(dict(id=key, label=key.replace("_", " ").capitalize(),
                           notes="Synthetic recorded evidence, not an itinerary or a population estimate.",
                           inputs=inputs, expected=resolve(cat, airports, inputs)))

    add("empty_log")
    add("first_flight_unknown_type", (), ["KRK", "FCO"])
    add("first_flight_epic_airport", (), ["ATH", "JNX"])
    add("return_same_airports", (), ["KRK", "FCO", "FCO", "KRK"])
    add("first_type_confirmed", (), ["KRK", "FCO"], ["A320"])
    add("first_trip_confirmed", ["PL", "IT"], ["KRK", "FCO"], ["A320"], ["colosseum"], ["91"])
    add("second_trip", ["PL", "IT", "ES"], ["KRK", "FCO", "BCN"], ["A320", "B738"], ["colosseum"], ["91"])

    countries = cat["countries"]
    members = {cc for cc, row in countries.items() if row["isUn"]}
    order = ("PL DE CZ IT ES FR AT SK GB HU GR PT HR NL BE DK SI CH RO SE IE NO FI EE LV LT BG "
             "MT CY IS RS ME BA AL MK MD LU LI AD SM MC UA BY TR GE US CA JP TH MA MX AU BR "
             "ZA AR CL EG IN VN NZ KE PE CN ID KR MY AE JO CO NP OM PH TW SG").split()
    priority = [cc for cc in order if cc in members and cc not in EXCLUDED_UNINHABITED_OR_CONFLICT]
    rest = sorted(members.difference(priority, EXCLUDED_UNINHABITED_OR_CONFLICT),
                  key=lambda cc: (TIER_ORDINAL[countries[cc]["tier"]], cc))
    pool = priority + rest
    europe = [cc for cc in order[:43] if cc in members] + ["VA", "GI"]
    # Restrict the pool to airports already requested by the original calibration.
    used = {code for f in base for code in f["inputs"]["airports"]}
    active = {a["iata"]: a for a in airports.values() if a["iata"] in used and a["lifecycle"] == "ACTIVE"}
    regular = sorted((k for k, a in active.items() if a["sched"] and a["tier"] in ORDER[:3]),
                     key=lambda k: (TIER_ORDINAL[active[k]["tier"]], k))
    fleet = "A320 B738 A321 A319 A20N B38M B788 B772 A21N B763 B77W A359 A333 E190 DH8D B789".split()
    # Country breadth, airport count, type count, curated visits and UNESCO evidence.
    # The 70-country case includes four additional real regular-airport visits
    # to retain a Stage IX boundary witness after the 2025 country data correction.
    for key, n, hubs, types, icons, refs in [
        ("beginner_5", 5, 3, 1, 2, 1), ("family_8", 8, 6, 3, 4, 4), ("holiday_15", 15, 10, 4, 8, 8),
        ("city_breaks_20", 20, 20, 5, 15, 15),
        ("weekends_30", 30, 25, 6, 22, 24), ("europe_45", 45, 28, 8, 42, 55),
        ("backpacker_70", 70, 28, 6, 60, 75), ("advanced_100", 100, 80, 12, 85, 100),
        ("independent_133", 133, 115, 16, 110, 150), ("collector_160", 160, 140, 16, 130, 195),
        ("collector_170", 170, 140, 16, 130, 195),
        ("un_193", 193, 155, 16, 165, 230), ("crew_60", 60, 170, 8, 5, 5),
        ("photographer_80", 80, 65, 10, 150, 100), ("heritage_65", 65, 15, 5, 0, 500),
    ]:
        cc = sorted(members) if n == 193 else europe if key == "europe_45" else pool[:n]
        allowed = {countries[x]["iso3"] for x in cc}
        selected = sorted(regular, key=lambda k: active[k]["country"] not in cc)[:hubs]
        if len(set(cc)) != n or len(selected) != hubs:
            raise ValueError(f"{key}: insufficient distinct countries or airports")
        add(key, cc, selected, fleet[:types],
            pick_curated(cat, "WORLD_ICONS_250", allowed, icons) if icons else [],
            pick_unesco(cat, allowed, None, refs))

    witness = next(f["inputs"] for f in base if f["id"] == "long_term_broad_collector")
    for key, hubs in [("broad_regular_only", [k for k in witness["airports"] if k in regular]),
                      ("broad_no_aviation", [])]:
        add(key, witness["countries"], hubs, fleet if hubs else [], witness["sightSlugs"], witness["unescoRefs"])
    near = next(f["inputs"] for f in base if f["id"] == "experienced_near_un_completion")
    add("near_regular_only", near["countries"], [k for k in near["airports"] if k in regular],
        fleet, near["sightSlugs"], near["unescoRefs"])
    add("broad_without_countries", [], witness["airports"], witness["aircraft"])
    add("broad_no_mythic_or_fleet", witness["countries"],
        [k for k in witness["airports"] if active[k]["tier"] != "MYTHIC" and "PROMOTED" not in active[k]["explanation"]],
        [], witness["sightSlugs"], witness["unescoRefs"])
    add("broad_without_rare_hubs", witness["countries"],
        [k for k in witness["airports"] if active[k]["tier"] not in ("LEGENDARY", "MYTHIC")],
        fleet, witness["sightSlugs"], witness["unescoRefs"])
    return result


def finale_options(tp, members, continents, heritage, icons):
    # Compare only. Confirmed visits across five continents require positive evidence.
    eligible = tp >= 60000
    return dict(tpOnly=eligible, breadth=eligible and members >= 100 and continents >= 5,
                multiplePaths=eligible and ((members >= 100 and continents >= 5)
                                             or heritage >= 500 or icons >= 200))


def balance(cat, airports, fixtures):
    rows = []
    for fx in fixtures:
        inp, ev = fx["inputs"], fx["expected"]
        total = ev["totalTp"]
        def without(*keys):
            reduced = resolve(cat, airports, {**inp, **dict.fromkeys(keys, [])})
            return reduced["totalTp"]

        ground = without("airports", "closedVaultedAirports", "aircraft")
        air = total - ground
        mapped = cat["curatedToUnesco"]
        places = len(set(inp["unescoRefs"]) | {mapped.get(s, "slug:" + s) for s in inp["sightSlugs"]})
        # Counterfactual TP policies only. The existing resolver remains authoritative.
        air_soft = min(air, 1000) + max(0, air - 1000) // 4
        breadth = max(0, len(set(inp["countries"])) - 4) * 50
        discovery = breadth + 30 * places
        variants = dict(current=total, noCountries=without("countries"), noSights=without("sightSlugs", "unescoRefs"),
                        noAirports=without("airports", "closedVaultedAirports"), noAircraft=without("aircraft"),
                        noAviation=ground, aviationTaper=ground + air_soft, sightsOnlyChange=total + 30 * places,
                        balanced=ground + air_soft + discovery)
        counts = ev["counts"]
        # A lower bound from unambiguous ISO witnesses, never a production continent resolver.
        witnesses = ("PL DE ES FR IT", "JP TH IN VN", "AU NZ", "EG ZA MA KE", "US MX CA", "BR AR CL PE")
        minimum = sum(bool(set(inp["countries"]).intersection(group.split())) for group in witnesses)
        gates = finale_options(variants["balanced"], counts["countriesUn193"], minimum,
                               counts["unescoTotal"], counts["worldIcons"])
        rows.append(dict(id=fx["id"], uniquePlaces=places, aviationTp=air,
                         confirmedContinentLowerBound=minimum, demonstratedFinalePaths=gates,
                         variants={k: dict(tp=v, stage=stage_for_tp(v)["stage"]) for k, v in variants.items()}))
    return rows


def starter_journeys(fixtures):
    """TV-409 acceptance examples. Only confirmed snapshots, never provisional import previews."""
    by_id = {f["id"]: f["expected"] for f in fixtures}
    rows = []
    for source, target, action in [
        ("empty_log", "first_record_entry", "save"),
        ("first_record_entry", "local_road_weekend", "save"),
        ("empty_log", "first_flight_unknown_type", "save"),
        ("empty_log", "first_flight_epic_airport", "save"),
        ("first_flight_unknown_type", "return_same_airports", "save"),
        ("first_flight_unknown_type", "first_type_confirmed", "edit"),
        ("first_type_confirmed", "first_trip_confirmed", "save"),
        ("first_trip_confirmed", "second_trip", "save"),
        ("second_trip", "first_trip_confirmed", "correction"),
        ("first_record_entry", "bulk_import_multi_band_jump", "import"),
        ("bulk_import_multi_band_jump", "bulk_import_multi_band_jump", "replay"),
        ("broad_no_mythic_or_fleet", "long_term_broad_collector", "import"),
    ]:
        old, new = by_id[source], by_id[target]
        delta = new["totalTp"] - old["totalTp"]
        final = new["rank"]
        promoted = final["stage"] > old["rank"]["stage"]
        if action in ("replay", "correction") or delta < 0:
            feedback = "quiet"
        elif old["rank"]["stage"] == 0 and final["stage"] == 1:
            feedback = "first_title"
        elif promoted:
            feedback = "final_title"
        elif delta > 0:
            feedback = "progress"
        else:
            feedback = "saved_route"
        rows.append(dict(source=source, target=target, action=action, deltaTp=delta,
                         feedback=feedback, reveals=int(feedback == "final_title"),
                         title=final["code"], remaining=final["tpToNext"] if final["nextCode"] else None))
    return rows


def verify_balance(data, errors):
    rows = {r["id"]: r["variants"] for r in data["balance"]}
    def score(key, variant="balanced"):
        return rows[key][variant]["tp"]

    if not (score("empty_log") == 0 and score("first_flight_unknown_type") == score("return_same_airports") == 20
            and score("first_type_confirmed") == 30 and score("local_road_weekend", "current") == 35):
        errors.append("Starter, duplicate or local progress regression")
    for variant in ("current", "balanced"):
        for key in ("first_record_entry", "first_flight_unknown_type", "first_type_confirmed",
                    "return_same_airports", "local_road_weekend"):
            if rows[key][variant]["stage"] != 1:
                errors.append(f"{key}: preserve First Steps under {variant}")
        if rows["second_trip"][variant]["stage"] != 2:
            errors.append(f"Expected Wanderer by the second confirmed example under {variant}")
    if not (score("non_flight_overland_veteran") > score("rare_airport_aircraft_collector")
            and score("broad_regular_only") >= score("broad_no_aviation") >= 60000):
        errors.append("Discovery balance or top-rank reach regression")
    for tp, members, continents, heritage, icons, expected in [
        (59999, 193, 6, 500, 200, (False, False, False)),
        (60000, 99, 5, 499, 199, (True, False, False)),
        (60000, 100, 4, 500, 0, (True, False, True)),
        (60000, 99, 4, 0, 200, (True, False, True)),
        (60000, 100, 5, 0, 0, (True, True, True)),
    ]:
        if tuple(finale_options(tp, members, continents, heritage, icons).values()) != expected:
            errors.append("Finale eligibility boundary regression")
    for key, low, high in [
        ("beginner_5", 3, 4), ("holiday_15", 5, 7), ("weekends_30", 7, 9), ("europe_45", 9, 11),
        ("backpacker_70", 11, 13), ("advanced_100", 13, 15), ("independent_133", 15, 17),
        ("collector_160", 16, 18), ("un_193", 18, 20),
    ]:
        if not low <= rows[key]["balanced"]["stage"] <= high:
            errors.append(f"{key}: outside proposed discovery band")
    for r in rows.values():
        for key in ("noCountries", "noSights", "noAirports", "noAircraft", "noAviation"):
            if r[key]["tp"] > r["current"]["tp"]:
                errors.append(f"Removal increased TP: {key}")


def compute_sensitivity(fixtures: list[dict], census: dict) -> dict:
    growth = {}
    for pct in (-50, -25, -10, 10, 25, 50):
        rows = []
        for fx in fixtures:
            if fx["id"] == "bulk_import_multi_band_jump":
                continue
            base_tp = fx["expected"]["totalTp"]
            new_tp = (base_tp * (100 + pct) + 50) // 100
            old_stage = fx["expected"]["rank"]["stage"]
            new_rank = stage_for_tp(new_tp)
            rows.append({
                "id": fx["id"],
                "baseTp": base_tp,
                "newTp": new_tp,
                "oldStage": old_stage,
                "newStage": new_rank["stage"],
                "deltaStages": new_rank["stage"] - old_stage,
            })
        growth[f"{pct:+d}%"] = rows

    # Newly resolved manifest sets (10 currently unresolved 6-tier families = 32,500 formal TP)
    witness = next(fx for fx in fixtures if fx["id"] == "long_term_broad_collector")
    w_base = witness["expected"]["totalTp"]
    unresolved_what_if = [
        {"scenario": "10 unresolved families partial (typical veteran: +4,000 TP)", "witnessTp": w_base + 4000, "stage": stage_for_tp(w_base + 4000)["stage"]},
        {"scenario": "10 unresolved families full formal (+32,500 TP upper bound)", "witnessTp": w_base + 32500, "stage": stage_for_tp(w_base + 32500)["stage"]},
        {"scenario": "OD-26–28 / OD-43–45 hypothetical future sight entity TP (500 UNESCO × 60 avg = +30,000 TP)", "witnessTp": w_base + 30000, "stage": stage_for_tp(w_base + 30000)["stage"]},
        {"scenario": "Catalogue correction removing 3 Mythic airports (−3,000 TP)", "witnessTp": w_base - 3000, "stage": stage_for_tp(w_base - 3000)["stage"]},
        {"scenario": "User deletion removing 8 Epic airports & 1 Legendary country (−1,600 TP)", "witnessTp": w_base - 1600, "stage": stage_for_tp(w_base - 1600)["stage"]},
    ]
    return {
        "tpGrowth": growth,
        "whatIfScenarios": unresolved_what_if,
        "note": "Sensitivity scenarios are labelled what-if projections only; production scoring grants zero speculative awards.",
    }


def check_locale_collisions(stages_list: list[dict]) -> dict:
    cur = json.loads((ROOT / "docs/product/curiosities.json").read_text(encoding="utf-8"))["curiosities"]
    dna = json.loads((ROOT / "docs/product/travel-dna-proposal.json").read_text(encoding="utf-8"))["rules"]

    cur_en = {c["en"].strip().lower(): c["id"] for c in cur if c.get("en")}
    cur_pl = {c["pl"].strip().lower(): c["id"] for c in cur if c.get("pl")}
    dna_en = {r["en"].strip().lower(): r["id"] for r in dna if r.get("en")}
    dna_pl = {r["pl"].strip().lower(): r["id"] for r in dna if r.get("pl")}

    exact_collisions = []
    for s in stages_list:
        en = s["names"]["en"].strip().lower()
        pl = s["names"]["pl"].strip().lower()
        if en in cur_en:
            exact_collisions.append({"stage": s["stage"], "code": s["code"], "locale": "en", "name": s["names"]["en"], "collidesWith": f"curiosity:{cur_en[en]}"})
        if pl in cur_pl:
            exact_collisions.append({"stage": s["stage"], "code": s["code"], "locale": "pl", "name": s["names"]["pl"], "collidesWith": f"curiosity:{cur_pl[pl]}"})
        if en in dna_en:
            exact_collisions.append({"stage": s["stage"], "code": s["code"], "locale": "en", "name": s["names"]["en"], "collidesWith": f"travel_dna:{dna_en[en]}"})
        if pl in dna_pl:
            exact_collisions.append({"stage": s["stage"], "code": s["code"], "locale": "pl", "name": s["names"]["pl"], "collidesWith": f"travel_dna:{dna_pl[pl]}"})

    # Duplicate check within each locale across the 20 stages
    intra_duplicates = []
    for loc in ("en", "pl", "de", "es", "fr", "it", "pt"):
        seen = {}
        for s in stages_list:
            norm = s["names"][loc].strip().lower()
            if norm in seen:
                intra_duplicates.append({"locale": loc, "name": s["names"][loc], "stages": [seen[norm], s["stage"]]})
            seen[norm] = s["stage"]

    return {
        "checkedAgainst": ["docs/product/curiosities.json", "docs/product/travel-dna-proposal.json"],
        "crossCheckLocales": ["en", "pl"],
        "intraLadderCheckLocales": ["en", "pl", "de", "es", "fr", "it", "pt"],
        "scopeNote": "travel-dna-proposal.json and curiosities.json contain EN and PL strings only; DE/ES/FR/IT/PT cross-checks against localized Traits/Curiosities remain part of native/TV-408 review.",
        "curiositiesCount": len(cur),
        "travelDnaCount": len(dna),
        "exactCollisionsAfterRefinement": exact_collisions,
        "intraLadderDuplicates": intra_duplicates,
        "refinementsApplied": LOCALE_REFINEMENTS,
        "alternativeForTv408": "For Stage XIX ETERNAL_VOYAGER (PL), owner may instead keep 'Wieczny podróżnik' as the rank title and rename Travel DNA EVERY_YEAR in PL to 'Coroczny podróżnik' or 'Stały bywalec szlaków'.",
    }


def export_ourairports_slice(oa_data: dict, fixtures: list[dict]) -> None:
    needed_iata = set()
    needed_idents = set()
    for fx in fixtures:
        needed_iata.update(fx["inputs"]["airports"])
        needed_idents.update(fx["inputs"]["closedVaultedAirports"])

    oa = oa_data["airports"]
    selected_idents = set(needed_idents)
    for a in oa.values():
        if a["iata"] in needed_iata:
            selected_idents.add(a["ident"])

    # Include EVERY active >=1M passenger hub within 160 km of any selected airport
    # so PostGIS ST_DWithin(..., 150000) reproduces exact within_150km_major_hub flags!
    hubs = oa_data["hubs"]
    for ident in list(selected_idents):
        a = oa[ident]
        for h in hubs:
            if h["ident"] == ident:
                continue
            if abs(h["lat"] - a["lat"]) > 1.55:
                continue
            if haversine_m(a["lat"], a["lon"], h["lat"], h["lon"]) <= 160_000.0:
                selected_idents.add(h["ident"])

    OUT_OA_AIRPORTS.parent.mkdir(parents=True, exist_ok=True)
    with OUT_OA_AIRPORTS.open("w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=oa_data["airportsHeader"])
        w.writeheader()
        for ident in sorted(selected_idents):
            w.writerow(oa_data["keptRaw"][ident])

    with OUT_OA_RUNWAYS.open("w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=oa_data["runwaysHeader"])
        w.writeheader()
        for ident in sorted(selected_idents):
            for r in oa_data["runwaysByIdent"].get(ident, []):
                w.writerow(r)

    print(
        f"Exported slice: {len(selected_idents)} airports "
        f"({OUT_OA_AIRPORTS.stat().st_size:,} bytes), "
        f"runways ({OUT_OA_RUNWAYS.stat().st_size:,} bytes)"
    )


def build_stages_json() -> list[dict]:
    out = []
    for i, (num, chapter, code, min_tp, prov_tp, names) in enumerate(STAGES):
        next_min = STAGES[i + 1][3] if i + 1 < len(STAGES) else None
        out.append({
            "stage": num,
            "chapter": chapter,
            "code": code,
            "minTp": min_tp,
            "provisionalMinTp": prov_tp,
            "maxTpInclusive": next_min - 1 if next_min is not None else None,
            "gapToNext": next_min - min_tp if next_min is not None else None,
            "endorsedFinale": num >= 14,
            "names": names,
        })
    return out


def generate(oa_dir: pathlib.Path, do_export: bool) -> None:
    cat_data = load_bundled_catalogue()
    oa_data = load_ourairports(oa_dir, cat_data)
    stages_list = build_stages_json()
    fixtures = build_fixtures(cat_data, oa_data)
    fixtures.extend(extra_profiles(cat_data, oa_data["airports"], fixtures))
    census = compute_census(cat_data, oa_data)
    sensitivity = compute_sensitivity(fixtures, census)
    locale_audit = check_locale_collisions(stages_list)

    occupancy = Counter(fx["expected"]["rank"]["stage"] for fx in fixtures if fx["id"] != "bulk_import_multi_band_jump")
    payload = {
        "schemaVersion": 2,
        "starterJourneys": starter_journeys(fixtures),
        "ticket": "TV-410",
        "edition": "D — The Atlas Odyssey",
        "status": "CALIBRATED_PROPOSAL_PENDING_TV408_APPROVAL",
        "explorerRankFlagEnabled": False,
        "metadata": {
            "baseCommit": BASE_COMMIT,
            "ourAirportsCommit": OURAIRPORTS_COMMIT,
            "ourAirportsAirportsSha256": OURAIRPORTS_AIRPORTS_SHA256,
            "ourAirportsRunwaysSha256": OURAIRPORTS_RUNWAYS_SHA256,
            "fixtureOccupancyNote": "Fixture occupancy counts test scenarios only and is NOT a user-population distribution.",
        },
        "stages": stages_list,
        "catalogueCensus": census,
        "fixtureOccupancyByStage": {str(k): occupancy[k] for k in sorted(occupancy)},
        "fixtures": fixtures,
        "sensitivity": sensitivity,
        "localeAudit": locale_audit,
        "balance": balance(cat_data, oa_data["airports"], fixtures),
    }

    OUT_JSON.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Wrote {OUT_JSON} ({OUT_JSON.stat().st_size:,} bytes)")
    for fx in fixtures:
        ex = fx["expected"]
        print(
            f"  {fx['id']:34s} entity={ex['entityTp']:6,d} trophy={ex['trophyTp']:6,d} "
            f"total={ex['totalTp']:6,d} -> Stage {ex['rank']['stage']:2d} {ex['rank']['code']}"
        )
    if do_export:
        export_ourairports_slice(oa_data, fixtures)


def calibration_error(message):
    print(f"ERROR: {message}", file=sys.stderr)
    return 1


def verify(oa_dir: pathlib.Path | None) -> int:
    errors = []
    if not OUT_JSON.exists():
        print(f"MISSING {OUT_JSON}", file=sys.stderr)
        return 1
    data = json.loads(OUT_JSON.read_text(encoding="utf-8"))
    if len(data["fixtures"]) != 42:
        return calibration_error("Expected 42 scenarios")
    if data.get("explorerRankFlagEnabled") is not False:
        errors.append("explorerRankFlagEnabled must remain false")

    stages = data["stages"]
    if len(stages) != 20:
        errors.append(f"Expected 20 stages, got {len(stages)}")
    chapter_counts = Counter(s["chapter"] for s in stages)
    expected_chapters = {"Discovery": 4, "Exploration": 4, "The Wider World": 5, "Legends": 4, "Beyond Legend": 3}
    if dict(chapter_counts) != expected_chapters:
        errors.append(f"Chapter sizes mismatch: {dict(chapter_counts)} != {expected_chapters}")
    codes = [s["code"] for s in stages]
    if len(set(codes)) != 20:
        errors.append("Stage codes are not unique")
    minima = [s["minTp"] for s in stages]
    if minima != sorted(set(minima)) or minima[0] != 1:
        errors.append(f"Minima not strictly ascending starting at 1: {minima}")
    gaps = [minima[i + 1] - minima[i] for i in range(19)]
    # Limit abrupt increases in effort throughout the ladder, including chapter transitions.
    for index, (previous, following) in enumerate(zip(gaps, gaps[1:]), start=2):
        if following * 100 > previous * 145:
            errors.append(f"Stage {index} gap grows by more than 45%")
    if gaps != sorted(gaps):
        errors.append(f"Promotion gaps not non-decreasing: {gaps}")
    for i, s in enumerate(stages):
        expected_gap = gaps[i] if i < 19 else None
        if s["gapToNext"] != expected_gap:
            errors.append(f"Stage {s['stage']} gapToNext={s['gapToNext']} != {expected_gap}")

    cat_data = load_bundled_catalogue()
    fresh_census = compute_census(cat_data, None)
    for section in ("countries", "aircraft", "sightsAndUnesco", "manifest", "nonFlightCeiling"):
        if data["catalogueCensus"][section] != fresh_census[section]:
            errors.append(f"catalogueCensus.{section} differs from live bundled catalogue")

    if stages != build_stages_json():
        return calibration_error("Stage table differs from generator")
    fresh_locale = check_locale_collisions(stages)
    if fresh_locale != data["localeAudit"]:
        errors.append("Locale audit differs from generator")
    fixtures = data["fixtures"]
    if [f["id"] for f in fixtures[:len(BASE_IDS)]] != BASE_IDS:
        return calibration_error("Missing or reordered baseline profiles")
    airports = read_airport_files(OUT_OA_AIRPORTS, OUT_OA_RUNWAYS, cat_data)["airports"]
    if fixtures[len(BASE_IDS):] != extra_profiles(cat_data, airports, fixtures[:len(BASE_IDS)]):
        return calibration_error("Missing or altered extended profiles")
    if {f["expected"]["rank"]["stage"] for f in fixtures} != set(range(21)):
        errors.append("Missing unranked or occupied rank")
    if data.get("schemaVersion") != 2 or data.get("balance") != balance(cat_data, airports, fixtures):
        errors.append("Domain scenarios differ from recomputation")
    else:
        verify_balance(data, errors)
    journeys = starter_journeys(fixtures)
    if journeys != data.get("starterJourneys") or [r["reveals"] for r in journeys] != [0, 0, 0, 1, 0, 0, 0, 1, 0, 1, 0, 1]:
        errors.append("Unexpected first-use, correction or replay feedback")
    first_epic = next(row for row in journeys if row["target"] == "first_flight_epic_airport")
    if (first_epic["deltaTp"], first_epic["title"], first_epic["remaining"],
            first_epic["feedback"], first_epic["reveals"]) != (185, "WANDERER", 55, "final_title", 1):
        errors.append("An exceptional first record must preserve its canonical final title with one reveal")
    for stage in stages[1:]:
        before = stage_for_tp(stage["minTp"] - 1)
        if before["progressPercent"] >= 100 or before["tpToNext"] != 1:
            errors.append("Premature promotion or incorrect remaining TP")
    if data["sensitivity"] != compute_sensitivity(fixtures, fresh_census):
        errors.append("Sensitivity rows differ from profiles")
    occupancy = Counter(str(f["expected"]["rank"]["stage"]) for f in fixtures if "bulkImport" not in f)
    if dict(occupancy) != data["fixtureOccupancyByStage"]:
        errors.append("Incorrect occupancy")
    for fx in fixtures:
        if resolve(cat_data, airports, fx["inputs"]) != fx["expected"]:
            errors.append(f"{fx['id']}: bundled recomputation differs")
    if fresh_locale["exactCollisionsAfterRefinement"]:
        errors.append(f"Exact locale collisions remain: {fresh_locale['exactCollisionsAfterRefinement']}")
    if fresh_locale["intraLadderDuplicates"]:
        errors.append(f"Intra-ladder duplicates remain: {fresh_locale['intraLadderDuplicates']}")

    by_id = {f["id"]: f for f in fixtures}
    jump = by_id["bulk_import_multi_band_jump"]
    start, end = by_id["first_record_entry"], by_id["multi_continent_generalist"]
    before, after = start["expected"], end["expected"]
    if jump["inputs"] != end["inputs"] or jump.get("bulkImport") != dict(
        fromFixtureId=start["id"], toFixtureId=end["id"], fromStage=before["rank"]["stage"],
        fromCode=before["rank"]["code"], toStage=after["rank"]["stage"], toCode=after["rank"]["code"],
        deltaTp=after["totalTp"] - before["totalTp"],
        crossedBandCount=after["rank"]["stage"] - before["rank"]["stage"],
    ):
        errors.append("Import delta or final evidence mismatch")

    # Check every fixture references real bundled catalogue entries
    oa_slice = load_ourairports_slice_map()
    for fx in data["fixtures"]:
        inp = fx["inputs"]
        for a2 in inp["countries"]:
            if a2 not in cat_data["countries"]:
                errors.append(f"{fx['id']}: unknown ISO country {a2}")
        for icao in inp["aircraft"]:
            if icao not in cat_data["aircraft"]:
                errors.append(f"{fx['id']}: unknown aircraft {icao}")
            if fx["id"] in ("long_term_broad_collector", "rare_airport_aircraft_collector", "historical_vaulted_specialist") and icao in EXCLUDED_CARGO_OR_PROTOTYPE:
                errors.append(f"{fx['id']} includes excluded cargo/military/prototype aircraft {icao}")
        c3_set = {cat_data["countries"][a2]["iso3"] for a2 in inp["countries"] if a2 in cat_data["countries"]}
        for slug in inp["sightSlugs"]:
            if slug not in cat_data["slugMeta"]:
                errors.append(f"{fx['id']}: unknown sight slug {slug}")
            elif not (cat_data["slugMeta"][slug]["countries"] & c3_set):
                errors.append(f"{fx['id']}: sight slug {slug} is outside fixture countries")
        for ref in inp["unescoRefs"]:
            if ref not in cat_data["unescoSites"]:
                errors.append(f"{fx['id']}: unknown UNESCO ref {ref}")
            elif not cat_data["unescoSites"][ref]["countries"] & c3_set:
                errors.append(f"{fx['id']}: UNESCO {ref} outside confirmed countries")
        for iata in inp["airports"]:
            if iata not in oa_slice["iata"]:
                errors.append(f"{fx['id']}: airport {iata} missing from OurAirports slice CSV")
        for ident in inp["closedVaultedAirports"]:
            if ident not in oa_slice["ident"]:
                errors.append(f"{fx['id']}: closed airport {ident} missing from OurAirports slice CSV")
        if fx["id"] == "long_term_broad_collector":
            bad_c = set(inp["countries"]) & EXCLUDED_UNINHABITED_OR_CONFLICT
            if bad_c:
                errors.append(f"top-rank witness includes excluded countries: {sorted(bad_c)}")
            if fx["expected"]["totalTp"] < 60_000 or fx["expected"]["rank"]["stage"] != 20:
                errors.append("top-rank witness does not reach Stage XX Living Atlas (60,000+ TP)")
        if fx["id"] in ("non_flying_rail_road_explorer", "non_flight_overland_veteran"):
            if inp["airports"] or inp["aircraft"] or inp["closedVaultedAirports"]:
                errors.append(f"non-flight fixture {fx['id']} must not include airports or aircraft")
        if fx["id"] == "frequent_hub_flyer_transit":
            transit_cc = {"QA", "AE", "TR", "SG", "HK"}
            overlap = set(inp["countries"]) & transit_cc
            if overlap:
                errors.append(f"frequent_hub_flyer_transit credits transit countries: {sorted(overlap)}")

    # Verify full-slice file size limits (< 512 KB each)
    for p in (OUT_JSON, OUT_OA_AIRPORTS, OUT_OA_RUNWAYS):
        if not p.exists():
            errors.append(f"Missing artifact {p}")
        elif p.stat().st_size >= 512 * 1024:
            errors.append(f"Artifact exceeds 512 KB budget: {p} ({p.stat().st_size} bytes)")

    # Verify sensitivity arithmetic
    for pct_key, rows in data["sensitivity"]["tpGrowth"].items():
        pct = int(pct_key.strip("+%"))
        for row in rows:
            expected_new = (row["baseTp"] * (100 + pct) + 50) // 100
            if row["newTp"] != expected_new:
                errors.append(f"Sensitivity {pct_key} {row['id']}: {row['newTp']} != {expected_new}")
            if row["newStage"] != stage_for_tp(expected_new)["stage"]:
                errors.append(f"Sensitivity {pct_key} {row['id']}: stage mismatch")

    if oa_dir is not None:
        oa_data = load_ourairports(oa_dir, cat_data)
        if compute_census(cat_data, oa_data) != data["catalogueCensus"]:
            errors.append("Full catalogue census differs")
        if build_fixtures(cat_data, oa_data) != fixtures[:len(BASE_IDS)]:
            errors.append("Base scenarios differ from pinned generation")
        for fx in data["fixtures"]:
            ev = evaluate_fixture(
                cat_data, oa_data["airports"],
                fx["inputs"]["countries"], fx["inputs"]["airports"], fx["inputs"]["closedVaultedAirports"],
                fx["inputs"]["aircraft"], fx["inputs"]["sightSlugs"], fx["inputs"]["unescoRefs"],
            )
            if ev != fx["expected"]:
                errors.append(f"Fixture {fx['id']} differs from OurAirports recomputation")

    if errors:
        for e in errors:
            print(f"ERROR: {e}", file=sys.stderr)
        return 1
    print(
        f"OK: verified {len(stages)} stages, {len(data['fixtures'])} fixtures, "
        f"{fresh_census['manifest']['totalFamilies']} manifest families "
        f"({fresh_census['manifest']['resolvedFamiliesCount']} resolved / "
        f"{fresh_census['manifest']['unresolvedFamiliesCount']} unresolved), "
        f"0 ladder duplicates (7 locales), 0 external collisions (EN/PL)."
    )
    return 0


def load_ourairports_slice_map() -> dict[str, set[str]]:
    iata = set()
    ident = set()
    if OUT_OA_AIRPORTS.exists():
        with OUT_OA_AIRPORTS.open(encoding="utf-8", newline="") as f:
            for r in csv.DictReader(f):
                ident.add(r["ident"].strip().upper())
                if r["iata_code"].strip():
                    iata.add(r["iata_code"].strip().upper())
    return {"iata": iata, "ident": ident}


def main() -> int:
    parser = argparse.ArgumentParser(description="Tripventory Explorer Rank (Edition D) calibration & audit tool.")
    parser.add_argument("--ourairports-dir", type=pathlib.Path, help="Directory with pinned airports.csv and runways.csv")
    parser.add_argument("--generate", action="store_true", help="Generate docs/product/explorer-rank-calibration-fixtures.json")
    parser.add_argument("--export-ourairports-slice", action="store_true", help="Export compact CSV slice for PostGIS test")
    parser.add_argument("--verify", action="store_true", help="Verify calibration JSON offline against bundled catalogue")
    args = parser.parse_args()

    if args.generate:
        if not args.ourairports_dir:
            parser.error("--generate requires --ourairports-dir")
        generate(args.ourairports_dir, args.export_ourairports_slice)
    if args.verify or not args.generate:
        try:
            return verify(args.ourairports_dir)
        except (KeyError, ValueError, IndexError, FileNotFoundError) as exc:
            return calibration_error(f"Invalid calibration input: {exc}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
