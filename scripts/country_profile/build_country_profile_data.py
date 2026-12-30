#!/usr/bin/env python3
"""
Deterministic generator for Tripventory Country Profile static datasets across all 270 canonical destinations.
Reads canonical repository sources (iso-territories.json, territories-i18n/en.properties,
country-population.properties, tourist-arrivals.properties, travel-safety.properties,
continents-m49.json), system IANA tzdb (zone1970.tab), ISO 4217 names (iso_4217.json),
and curated/researched data modules under scripts/country_profile/:
  - curated_seed_data.py (54 full anchors)
  - world_reference_270.py (remaining 216 canonical entries)
  - emergency_and_atlas_270.py (ITU/national emergency numbers & canonical land neighbours)
  - headlines_facts_a_l.py / headlines_facts_m_z.py (editorial headlines & sourced memorable facts)
  - scores_a_l.py / scores_m_z.py (calibrated Destination Score v1.0 + 4 closed reserves N/A)
  - seasonality_270.py (astronomical daylight hours + Köppen climate normals for all 270)
  - phrases_270.py (vetted offline essential phrase bank for all 263 inhabited destinations)

High-stakes Polish entry rules and tap-water guidance are strictly grounded in the
reviewed authority registries below (from owner commit 1fe3157). Unreviewed rows
stay explicitly UNKNOWN rather than inheriting unverified leads.

Outputs compact TSV/JSON files (< 512 KB each) under:
  backend/src/main/resources/catalogue/country-profile/
and reproducible coverage/calibration reports under:
  docs/research/country-profile/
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
from emergency_and_atlas_270 import EMERGENCY_216, NEIGHBOURS_216  # noqa: E402
from headlines_facts_a_l import HEADLINES_FACTS_A_L  # noqa: E402
from headlines_facts_m_z import HEADLINES_FACTS_M_Z  # noqa: E402
from iana_tz_loader import load_iso2_timezones, load_iso4217_names, resolve_timezones  # noqa: E402
from official_evidence_270 import (  # noqa: E402
    EXTRA_EMERGENCY_EVIDENCE,
    EXTRA_ENTRY_MONTHS,
    EXTRA_POWER_EVIDENCE,
    EXTRA_TEMP_PASSPORT_ACCEPTED,
    EXTRA_VERIFIED_NON_EU_ENTRY,
    EXTRA_WATER_EVIDENCE,
)
from phrases_270 import COUNTRY_PHRASE_LANG, PHRASE_BANK  # noqa: E402
from scores_a_l import CLOSED_RESERVES_NA, SCORES_A_L  # noqa: E402
from scores_m_z import SCORES_M_Z  # noqa: E402
from seasonality_270 import build_season_rows_for_country  # noqa: E402
from world_reference_270 import UNINHABITED_OR_NON_CIVILIAN, WORLD_REF_270, units_for_overall  # noqa: E402

REVIEWED_AT = "2026-12-24"
MFA_BASE_URL = "https://www.gov.pl/web/dyplomacja/informacje-dla-podrozujacych"
REF_SOURCE_TAG = "IANA tzdb / ISO 4217 / UN / official refs (2026-12)"

# Only publish numbers whose service and jurisdiction were checked directly.
# Legacy seed numbers remain in the research references, not a verified hotline.
EU_EMERGENCY = frozenset("""
AUT BEL BGR HRV CYP CZE DNK EST FIN FRA DEU GRC HUN IRL ITA LVA LTU LUX
MLT NLD POL PRT ROU SVK SVN ESP SWE
""".split())
UK_EMERGENCY = frozenset({"GBR", "ENGLAND", "SCOTLAND", "WALES", "NORTHERN_IRELAND"})
EMERGENCY_EVIDENCE = {
    **{key: ("112", "", "", "", "https://digital-strategy.ec.europa.eu/en/policies/112") for key in EU_EMERGENCY},
    **{key: ("999", "", "", "", "https://www.gov.uk/guidance/999-and-112-the-uks-national-emergency-numbers") for key in UK_EMERGENCY},
    "ISL": ("112", "", "", "", "https://www.112.is/en/112"),
    "JPN": ("", "110", "119", "119", "https://www.japan.travel/en/plan/hotline/"),
    "BGD": ("999", "", "", "", "https://telecom-police.portal.gov.bd/pages/static-pages/695e3b0cc4774958d7b72321"),
    "USA": ("911", "", "", "", "https://www.911.gov/calling-911/"),
    "NZL": ("111", "", "", "", "https://www.police.govt.nz/call-111"),
    "AUS": ("000", "", "", "", "https://kids.triplezero.gov.au/about/"),
    "SGP": ("", "999", "995", "995", "https://www.gov.sg/contact-us/"),
    "CHE": ("112", "117", "144", "118", "https://www.ch.ch/en/safety-and-justice/emergencies-and-danger/"),
    "NOR": ("", "112", "113", "110", "https://www.politiet.no/rad/beredskap/kriser-og-alvorlige-hendelser"),
    "ARE": ("", "999", "998", "997", "https://u.ae/en/information-and-services/justice-safety-and-the-law/Safety/handling-emergencies"),
    "TUR": ("112", "", "", "", "https://www.112.gov.tr/acil-durumda-tek-numara-112"),
    "ISR": ("", "100", "101", "102", "https://www.gov.il/en/pages/emergency_inforamation"),
}
EMERGENCY_EVIDENCE = {**EXTRA_EMERGENCY_EVIDENCE, **EMERGENCY_EVIDENCE}
REPLAYED_EMERGENCY = frozenset(['ABW', 'BHS', 'BLR', 'COK', 'FLK', 'GRL', 'KIR', 'NIU', 'PCN', 'TUV', 'TWN', 'ZAF'])

def authoritative_emergency(key: str) -> tuple[str, ...]:
    value = EMERGENCY_EVIDENCE.get(key)
    if value:
        reviewed = "2026-12-25" if key in REPLAYED_EMERGENCY else "2026-12-24"
        due = "2027-12-25" if key in REPLAYED_EMERGENCY else "2027-12-24"
        return (*value, reviewed, due, "VERIFIED")
    state = "NOT_APPLICABLE" if key in UNINHABITED_OR_NON_CIVILIAN else "UNKNOWN"
    return ("", "", "", "", "", "", "", state)


HEADLINES_FACTS_216 = {**HEADLINES_FACTS_A_L, **HEADLINES_FACTS_M_Z}
SCORES_216 = {**SCORES_A_L, **SCORES_M_Z}

# The EU/EEA/Swiss document rule is a source-backed grouping, not the
# 90-in-180 Schengen limit for third-country nationals. Do not copy a
# three-month residence-registration threshold into a tourism stay cap.
EU_FREE_MOVEMENT = frozenset("""
AUT BEL BGR HRV CYP CZE DNK EST FIN FRA DEU GRC HUN IRL ITA LVA LTU LUX
MLT NLD POL PRT ROU SVK SVN ESP SWE ISL LIE NOR CHE
""".split())
EU_TRAVEL_DOCS = "https://europa.eu/youreurope/citizens/travel/entry-exit/eu-citizen/"
# Direct authority evidence, with separate day/month and document-specific limits.
# A null field means the cited source does not establish that exact field.
VERIFIED_NON_EU_ENTRY = {
    # outcome, days, validity months, validity event, URL
    "JPN": ("PASSPORT_VISA_FREE", 90, 0, "valid for duration of stay",
            "https://www.gov.pl/web/japonia/praca-i-pobyt"),
    "USA": ("PASSPORT_ETA", 90, None, "",
            "https://travel.state.gov/content/travel/en/us-visas/tourism-visit/visa-waiver-program.html"),
    "NAM": ("VISA_ON_ARRIVAL", 90, None, "",
            "https://eservices.mhaiss.gov.na/form/FactSheetVisaRequirementstoNamibia.pdf"),
    "FJI": ("PASSPORT_VISA_FREE", None, None, "",
            "https://www.foreignaffairs.gov.fj/fiji-high-commission-new-zealand/visa-permits-waivers/"),
    "GBR": ("PASSPORT_ETA", None, None, "",
            "https://www.gov.uk/guidance/visiting-the-uk-as-an-eu-eea-or-swiss-citizen"),
    "AUS": ("PASSPORT_E_VISA", None, None, "",
            "https://immi.homeaffairs.gov.au/Visa-subsite/Pages/visit/651-evisitor.aspx"),
    "NZL": ("PASSPORT_ETA", None, None, "",
            "https://www.immigration.govt.nz/visit/what-you-need-to-visit-new-zealand/visa-waiver-countries-and-territories/"),
    "CAN": ("PASSPORT_ETA", None, None, "",
            "https://www.canada.ca/en/immigration-refugees-citizenship/services/visit-canada/entry-requirements-country.html"),
    "ALB": ("ID_ONLY_OR_PASSPORT", 90, 3, "after planned departure",
            "https://www.gov.pl/web/albania/praca-i-pobyt"),
    "TUR": ("ID_ONLY_OR_PASSPORT", 90, None, "",
            "https://www.gov.pl/static/ipolak/turcja.html"),
    "MNE": ("ID_ONLY_OR_PASSPORT", 90, None, "",
            "https://www.gov.pl/web/czarnogora/warunki-wjazdu"),
    "SRB": ("ID_ONLY_OR_PASSPORT", 90, None, "",
            "https://odyseusz.gov.pl/RS?aktualizacja=2026-10-23"),
    "PRY": ("PASSPORT_VISA_FREE", 90, 0, "valid for duration of stay",
            "https://odyseusz.gov.pl/PY?aktualizacja=2026-12-21"),
    "MAR": ("PASSPORT_VISA_FREE", 90, None, "",
            "https://www.gov.pl/web/maroko/praca-i-pobyt"),
    "BGD": ("VISA_ON_ARRIVAL", 30, 6, "at entry",
            "https://voa.specialbranch.gov.bd/public/voa-info.html"),
    "CHN": ("PASSPORT_VISA_FREE", 30, None, "",
            "https://www.gov.pl/web/chiny/przedluzenie-ruchu-bezwizowego-dla-posiadaczy-polskich-paszportow"),
    "UGA": ("PASSPORT_E_VISA", None, 6, "",
            "https://www.immigration.go.ug/services/tourist-visa"),
    "RWA": ("VISA_ON_ARRIVAL", 30, 6, "at entry",
            "https://www.gov.pl/web/tanzania/rwanda-idp"),
    "SGP": ("PASSPORT_VISA_FREE", None, None, "",
            "https://www.ica.gov.sg/about-ica/news-and-publications/public-advisories/visiting-singapore"),
    "GEO": ("ID_ONLY_OR_PASSPORT", 365, None, "",
            "https://www.gov.pl/web/gruzja/praca-i-pobyt"),
    "ZAF": ("PASSPORT_VISA_FREE", 30, None, "",
            "https://odyseusz.gov.pl/ZA"),
    "SWZ": ("PASSPORT_VISA_FREE", 30, 3, "from entry",
            "https://odyseusz.gov.pl/SZ"),
    "LSO": ("PASSPORT_VISA_FREE", 14, None, "",
            "https://odyseusz.gov.pl/LS"),
    "GUY": ("EMBASSY_VISA_REQUIRED", 30, 6, "from planned entry",
            "https://odyseusz.gov.pl/GY"),
    "BRA": ("PASSPORT_VISA_FREE", 90, 0, "valid for duration of stay",
            "https://odyseusz.gov.pl/BR"),
    # Angolan Presidential Decree 189/23 expressly covers Poland: 30 days per entry,
    # 90 per year. The caveat retains the strict passport >6 months condition.
    "AGO": ("PASSPORT_VISA_FREE", 30, 6, "at entry",
            "https://governo.gov.ao/noticias/1046/governo/decreto-presidencial/angola-isenta-cidadaos-de-98-paises-de-vistos-de-turismo"),
    # Polish embassy and UAE MoFA agree on visa exemption, 90 days in 180.
    "ARE": ("PASSPORT_VISA_FREE", 90, 6, "at entry",
            "https://www.gov.pl/web/zea/praca-i-pobyt"),
}
# Independently replayed, country-specific ordinary Polish tourism evidence (2026-12-25).
# Keep older Odyseusz research leads intact in the source registry, but do not
# publish a legal verdict solely because a destination page exists.
REPLAYED_ENTRY = {
    "THA": ("PASSPORT_VISA_FREE", 30, 6, "from entry",
            "https://warsaw.thaiembassy.org/en/publicservice/visa-application"),
    "OMN": ("PASSPORT_VISA_FREE", 14, 6, "from entry",
            "https://www.fm.gov.om/en/visitors/entry-visas/"),
    "QAT": ("PASSPORT_VISA_FREE", 90, 6, "from planned entry",
            "https://www.gov.pl/web/katar/praca-i-pobyt"),
    "PHL": ("PASSPORT_VISA_FREE", 30, 6, "after intended stay",
            "https://evisa.gov.ph/page/policy?l1=Non-Immigrant+Visas&l2=Free+to+enter+the+Philippines+without+Visa"),
    "KOR": ("PASSPORT_VISA_FREE", 90, None, "",
            "https://www.mofa.go.kr/pl-pl/wpge/m_9433/contents.do"),
    "VNM": ("PASSPORT_VISA_FREE", 45, 6, "from entry",
            "https://hef.gov.vn/wp-content/uploads/2025/11/1.-Vietnams-visa-exemption-list.pdf#page=3"),
    "MEX": ("PASSPORT_VISA_FREE", 180, None, "valid travel document",
            "https://www.inm.gob.mx/gobmx/word/index.php/paises-NO-requieren-visa-para-mexico/"),
    "RUS": ("PASSPORT_E_VISA", 30, 6, "from e-visa application",
            "https://evisa.kdmid.ru/"),
    # Authority specifies an ordinary visa valid for up to 90 days, not a
    # guaranteed 90-day stay. Both online and arrival routes cover Poland.
    "TZA": ("VISA_ON_ARRIVAL", None, 6, "before visa application",
            "https://www.immigration.go.tz/websiteportal/uploads/information_links/info_link_20260221_232247_06a8ab30df.pdf"),
}
VERIFIED_NON_EU_ENTRY = {**EXTRA_VERIFIED_NON_EU_ENTRY, **VERIFIED_NON_EU_ENTRY, **REPLAYED_ENTRY}
ENTRY_MONTHS = {**EXTRA_ENTRY_MONTHS, "FJI": 4, "GBR": 6, "AUS": 3, "NZL": 3, "UGA": 3}
TEMP_PASSPORT_ACCEPTED = frozenset({"SRB", "PRY", "RWA", "SWZ", "LSO", "BRA"}) | EXTRA_TEMP_PASSPORT_ACCEPTED
# Only explicit official refusals: blank remains unknown for all other documents.
TEMP_PASSPORT_REJECTED = frozenset({"ARE"})
ENTRY_ROLLING_DAYS = {"ALB": 180, "TUR": 180, "ARE": 180, "QAT": 180}
ENTRY_ID_MAX_DAYS = {"MNE": 30}
# These scopes are localized in the client; the official link retains the full rule.
ENTRY_CAVEATS = {
    "CAN": "CANADA_TRANSPORT", "NZL": "NEW_ZEALAND_CRUISE",
    "MNE": "MONTENEGRO_ID", "NAM": "NAMIBIA_ANNUAL", "AGO": "ANGOLA_ANNUAL",
    "TUR": "TURKEY_VALIDITY", "SRB": "SERBIA_VALIDITY",
    "BGD": "BANGLADESH_DAC", "CHN": "CHINA_ORDINARY", "UGA": "UGANDA_SINGLE",
    "RWA": "RWANDA_SINGLE", "SGP": "SINGAPORE_PASS", "GEO": "GEORGIA_INSURANCE",
    "THA": "THAILAND_ENTRY", "OMN": "OMAN_ENTRY", "PHL": "PHILIPPINES_RETURN",
    "KOR": "KOREA_ETA", "VNM": "VIETNAM_TOURISM", "MEX": "MEXICO_ADMISSION",
    "RUS": "RUSSIA_EVISA", "TZA": "TANZANIA_VISA",
}
ENTRY_REVIEW_DUE = "2027-01-23"
ENTRY_SUPPORTING_URL = {
    "ARE": "https://www.mofa.gov.ae/en/missions/stockholm/services/services-for-individuals/Visas",
    "BGD": "https://paris.mofa.gov.bd/pages/static-pages/visa-on-arrival-72qplv-6a7f16eb18224a6f09fdd573",
    "SGP": "https://www.gov.pl/web/singapur/praca-i-pobyt",
    "UGA": "https://www.immigration.go.ug/index.php/node/198",
    "RWA": "https://www.migration.gov.rw/visa/visitors-visa",
    "GEO": "https://www.gov.pl/web/gruzja/wazne-informacje-dla-podrozujacych-do-gruzji2",
    "THA": "https://www.gov.pl/web/tajlandia/zmiana-zasad-wjazdu-do-tajlandii-od-1-maja-2025-r-tdac",
    "QAT": "https://www.gov.pl/web/katar/sprawdz-waznosc-swojego-paszportu",
    "KOR": "https://www.mofa.go.kr/pl-pl/brd/m_9430/view.do?seq=761266",
    "VNM": "https://en.baochinhphu.vn/viet-nam-waives-visas-for-citizens-of-24-countries-from-mid-august-111250815144715035.htm",
    "MEX": "https://portalhcd.diputados.gob.mx/LeyesBiblio/PortalWeb/Leyes/Vigentes/MOV/Ley_de_Migracion.pdf#page=50",
    "RUS": "https://electronic-visa.kdmid.ru/pages/en/country_en.html",
}


def authoritative_entry_row(key: str) -> list:
    # Each UK constituent is a separate catalogue entry, not a separate immigration regime.
    if key in {"ENGLAND", "SCOTLAND", "WALES", "NORTHERN_IRELAND"}:
        row = authoritative_entry_row("GBR")
        return [key, *row[1:]]
    if key in EU_FREE_MOVEMENT:
        return [key, "PL", "ID_ONLY_OR_PASSPORT", "true", "true", "", 0,
                "valid travel document", "", "", "", "", EU_TRAVEL_DOCS, REVIEWED_AT,
                "", "", "", ENTRY_REVIEW_DUE, "", "VERIFIED"]
    if key == "MCO":
        return [key, "PL", "ID_ONLY_OR_PASSPORT", "true", "true", "", 0,
                "valid travel document", "", "", "", "",
                "https://www.monacodc.org/usafaq.htm", REVIEWED_AT, "", "", "", ENTRY_REVIEW_DUE, "", "VERIFIED"]
    if key == "JAN_MAYEN":
        # Island-specific permission, not mainland Norway free movement.
        # Document details and duration depend on the granted permission.
        return [key, "PL", "RESTRICTED_OR_SPECIAL_PERMIT", "", "", "", "", "", "", "", "", "",
                "https://jan.mayen.no/forside/", REVIEWED_AT, "", "", "",
                ENTRY_REVIEW_DUE, "https://jan.mayen.no/about-jan-mayen/", "VERIFIED"]
    if key in {"GNQ", "LBR"}:
        # British-citizen guidance does not establish a Polish passport rule.
        # These authority links explain application routes; eligibility remains unknown.
        url = {"GNQ": "https://equatorialguinea-evisa.com/", "LBR": "https://visaonarrival.lis.gov.lr/"}[key]
        return [key, "PL", "UNKNOWN", "", "", "", "", "", "", "", "", "",
                url, "", "", "", "", "", "", "UNKNOWN"]
    if key in VERIFIED_NON_EU_ENTRY:
        outcome, days, validity, event, url = VERIFIED_NON_EU_ENTRY[key]
        if url.startswith("https://odyseusz.gov.pl/"):
            # Opaque destination directories preserve a useful research lead, not
            # direct field-level evidence. No dates, admission or duration claims.
            supporting = "https://portal.gov.gy/services/SVC-A59EC2" if key == "GUY" else ""
            return [key, "PL", "UNKNOWN", "", "", "", "", "", "", "", "", "",
                    url, "", "", "", "", "", supporting, "UNKNOWN"]
        reviewed = "2026-12-25" if key in REPLAYED_ENTRY else REVIEWED_AT
        due = "2026-12-31" if key == "KOR" else ENTRY_REVIEW_DUE
        return [key, "PL", outcome, "true" if outcome == "ID_ONLY_OR_PASSPORT" else "false",
                "true", "false" if key in TEMP_PASSPORT_REJECTED else "true" if key in TEMP_PASSPORT_ACCEPTED and key not in REPLAYED_ENTRY else "",
                validity, event, 1 if key == "TZA" else "", days,
                ENTRY_ROLLING_DAYS.get(key), "true" if key in {"NZL", "BGD", "THA", "OMN", "PHL", "TZA"} else "",
                url, reviewed, ENTRY_MONTHS.get(key), ENTRY_ID_MAX_DAYS.get(key),
                ENTRY_CAVEATS.get(key), due, ENTRY_SUPPORTING_URL.get(key), "VERIFIED"]
    # Keep research leads in source tables; a directory cannot attest a legal obligation.
    return [key, "PL", "UNKNOWN", "", "", "", "", "", "", "", "", "",
            MFA_BASE_URL, "", "", "", "", "", "", "UNKNOWN"]


WATER_EVIDENCE = {
    "ISL": ("SAFE_TO_DRINK", "COLD_PUBLIC_SUPPLY",
            "https://www.visiticeland.com/article/iceland-on-a-budget/"),
    "JPN": ("SAFE_TO_DRINK", "PUBLIC_SUPPLY",
            "https://www.japan.travel/en/plan/drinking-water/"),
    "MCO": ("SAFE_TO_DRINK", "PUBLIC_SUPPLY",
            "https://www.smeaux.mc/environnement/qualite-de-leau/"),
    "USA": ("DEPENDS_ON_REGION", "PUBLIC_AND_PRIVATE",
            "https://www.epa.gov/ground-water-and-drinking-water/basic-information-about-your-drinking-water"),
    "NAM": ("DEPENDS_ON_REGION", "URBAN_AND_REMOTE",
            "https://www.smartraveller.gov.au/destinations/africa/namibia"),
    "FJI": ("BOTTLED_ONLY", "TREATED_OR_BOTTLED",
            "https://www.smartraveller.gov.au/destinations/pacific/fiji"),
}


# Destination-specific official advisory recommends boiled or sealed bottled water.
# Do not generalize to unreviewed neighbouring destinations.
for code, region, slug in (
    ("EGY", "africa", "egypt"), ("MAR", "africa", "morocco"),
    ("BGD", "asia", "bangladesh"), ("MYS", "asia", "malaysia"),
    ("KEN", "africa", "kenya"), ("MDV", "asia", "maldives"),
    ("GHA", "africa", "ghana"), ("MMR", "asia", "myanmar"),
    ("LKA", "asia", "sri-lanka"), ("NPL", "asia", "nepal"),
    ("PHL", "asia", "philippines"), ("UGA", "africa", "uganda"),
    ("RWA", "africa", "rwanda"), ("VNM", "asia", "vietnam"),
    ("BDI", "africa", "burundi"), ("NGA", "africa", "nigeria"),
    ("BWA", "africa", "botswana"), ("LBR", "africa", "liberia"),
    ("ZWE", "africa", "zimbabwe"),
    ("KHM", "asia", "cambodia"), ("PER", "americas", "peru"),
    ("BRA", "americas", "brazil"), ("TUN", "africa", "tunisia"),
    ("OMN", "middle-east", "oman"), ("JOR", "middle-east", "jordan"),
    ("TKM", "asia", "turkmenistan"), ("CRI", "americas", "costa-rica"),
    ("LAO", "asia", "laos"), ("GEO", "europe", "georgia"),
    ("TUR", "europe", "turkiye"), ("KGZ", "asia", "kyrgyz-republic"),
    ("MOZ", "africa", "mozambique"), ("KAZ", "asia", "kazakhstan"),
    ("AZE", "europe", "azerbaijan"), ("NIC", "americas", "nicaragua"),
    ("PSE", "middle-east", "palestine"),
):
    WATER_EVIDENCE[code] = ("BOIL_FIRST", "BOILED_OR_BOTTLED",
                            f"https://www.smartraveller.gov.au/destinations/{region}/{slug}")
WATER_EVIDENCE["IND"] = ("BOTTLED_ONLY", "TREATED_OR_BOTTLED",
                          "https://www.smartraveller.gov.au/destinations/asia/india")
WATER_EVIDENCE["CHN"] = ("BOTTLED_ONLY", "TREATED_OR_BOTTLED",
                          "https://www.smartraveller.gov.au/destinations/asia/china")
WATER_EVIDENCE["VUT"] = ("DEPENDS_ON_REGION", "URBAN_AND_REMOTE",
                          "https://www.smartraveller.gov.au/destinations/pacific/vanuatu")
WATER_EVIDENCE["PYF"] = ("DEPENDS_ON_REGION", "URBAN_AND_REMOTE",
                          "https://www.smartraveller.gov.au/destinations/pacific/french-polynesia")
WATER_EVIDENCE = {**EXTRA_WATER_EVIDENCE, **WATER_EVIDENCE}
# Unknown-water sweep, checked 2026-12-30. Breakaway regions use the advice page
# that covers them; Western Sahara uses the Morocco page that includes it.
_STATE = "https://travel.state.gov/en/international-travel/travel-advisories"
WATER_SWEEP = {
    "ABKHAZIA": ("DEPENDS_ON_REGION", "URBAN_AND_REMOTE", "https://www.gov.uk/foreign-travel-advice/georgia/health"),
    "SOUTH_OSSETIA": ("DEPENDS_ON_REGION", "URBAN_AND_REMOTE", "https://www.gov.uk/foreign-travel-advice/georgia/health"),
    "TRANSNISTRIA": ("BOIL_FIRST", "BOILED_OR_BOTTLED", "https://www.gov.uk/foreign-travel-advice/moldova/health"),
    "TKL": ("BOIL_FIRST", "BOILED_OR_BOTTLED", "https://www.gov.uk/foreign-travel-advice/cook-islands-tokelau-and-niue/health"),
    "ESH": ("BOIL_FIRST", "BOILED_OR_BOTTLED", "https://www.smartraveller.gov.au/destinations/africa/morocco"),
    "ASCENSION_ISLAND": ("SAFE_TO_DRINK", "PUBLIC_SUPPLY",
                         "https://www.ascension.gov.ac/wp-content/uploads/2019/07/20190528-Moving-to-Ascension-2.pdf"),
    "UZB": ("BOIL_FIRST", "BOILED_OR_BOTTLED",
            "https://travel.state.gov/content/travel/en/international-travel/International-Travel-Country-Information-Pages/Uzbekistan.html"),
    "ATG": ("DEPENDS_ON_REGION", "URBAN_AND_REMOTE", "https://www.safetravel.govt.nz/destinations/antigua-and-barbuda"),
    "BLM": ("SAFE_TO_DRINK", "PUBLIC_SUPPLY", f"{_STATE}/saint-barthelemy.html"),
    "BHS": ("DEPENDS_ON_REGION", "URBAN_AND_REMOTE", f"{_STATE}/the-bahamas.html"),
    "BIH": ("DEPENDS_ON_REGION", "URBAN_AND_REMOTE",
            "https://travel.state.gov/content/travel/en/international-travel/International-Travel-Country-Information-Pages/BosniaandHerzegovina.html"),
    "SXM": ("BOIL_FIRST", "BOILED_OR_BOTTLED", f"{_STATE}/sint-maarten.html"),
    "SINT_EUSTATIUS": ("BOIL_FIRST", "BOILED_OR_BOTTLED", f"{_STATE}/saba-and-sint-eustatius.html"),
    "SOMALILAND": ("BOIL_FIRST", "BOILED_OR_BOTTLED", f"{_STATE}/somalia.html"),
    "VAT": ("SAFE_TO_DRINK", "PUBLIC_SUPPLY", f"{_STATE}/italy.html"),
    "WLF": ("DEPENDS_ON_REGION", "URBAN_AND_REMOTE",
            "https://www.ieom.fr/IMG/rapport_annuel_ieom_wallis-et-futuna_2020/index-81.html"),
}
WATER_EVIDENCE.update(WATER_SWEEP)
REPLAYED_WATER = frozenset(['ABW', 'ARE', 'LUX', 'SJM', 'SVALBARD', 'TUV', 'VIR'])


def authoritative_water(key: str) -> tuple[str, str, str, str]:
    if key in WATER_EVIDENCE:
        verdict, scope, url = WATER_EVIDENCE[key]
        if key in WATER_SWEEP:
            return verdict, scope, url, "2027-01-29"
        return verdict, scope, url, "2027-01-24" if key in REPLAYED_WATER else "2027-01-23"
    return ("NOT_APPLICABLE" if key in UNINHABITED_OR_NON_CIVILIAN else "UNKNOWN", "", "", "")


# Exact source-backed nominal household mains. Other existing reference values
# remain estimates rather than authorizing a green compatibility recommendation.
POWER_EVIDENCE = {
    # types, min V, max V, primary Hz, alternate Hz, mixed installations, authority URL
    "BGD": ("G,C,D,K", 220, 220, 50, None, True, "https://www.trade.gov/country-commercial-guides/bangladesh-business-travel"),
    "JPN": ("A", 100, 100, 50, 60, True, "https://www.japan.travel/en/plan/plug-and-electricity/"),
    "FJI": ("I", 240, 240, 50, None, False, "https://efl.com.fj/your-home/"),
    "MKD": ("C,F", 230, 230, 50, None, False, "https://www.trade.gov/country-commercial-guides/north-macedonia-business-travel"),
    "MLI": ("C,E", 220, 220, 50, None, False, "https://www.trade.gov/country-commercial-guides/mali-business-travel"),
    "TJK": ("C,F", 220, 220, 50, None, False, "https://www.trade.gov/country-commercial-guides/tajikistan-business-travel"),
    "NGA": ("D,G", 230, 230, 50, None, True, "https://www.trade.gov/country-commercial-guides/nigeria-business-travel"),
    "GIN": ("C,F,K", 220, 220, 50, None, True, "https://www.trade.gov/country-commercial-guides/guinea-business-travel"),
    "MYS": ("G", 230, 240, 50, None, False, "https://www.trade.gov/country-commercial-guides/malaysia-business-travel-and-etiquette"),
    "LBN": ("C,D,G", 220, 240, 50, None, True, "https://www.trade.gov/country-commercial-guides/lebanon-business-travel"),
    "KEN": ("G", 240, 240, 50, None, False, "https://www.trade.gov/country-commercial-guides/kenya-business-travel"),
    "CHL": ("C,L", 220, 220, 50, None, False, "https://www.trade.gov/country-commercial-guides/chile-business-travel"),
    "SWZ": ("M", 230, 230, 50, None, False, "https://www.trade.gov/country-commercial-guides/eswatini-business-travel"),
    "LBR": ("A,B,C,F", 220, 220, 60, 50, True, "https://www.trade.gov/country-commercial-guides/liberia-business-travel"),
    "BRN": ("G", 240, 240, 50, None, False, "https://www.trade.gov/country-commercial-guides/brunei-business-travel"),
}
POWER_EVIDENCE = {**EXTRA_POWER_EVIDENCE, **POWER_EVIDENCE}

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
        is_uninhabited = key in UNINHABITED_OR_NON_CIVILIAN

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
            if is_uninhabited and not em_gen:
                em_gen = "NOT_APPLICABLE"
            tz_primary = cur["tz_primary"] or tz_primary_db
            tz_all = cur["tz_all"] or tz_all_db

            card_v = cur["card_cash"]
            drive_v = cur["driving"]
            en_v = cur["en_band"]
            sockets_v = ",".join(cur["sockets"])
            prefix_v = cur["prefix"]
            area_v = cur["area_total"]
            high_m_v = cur["high_m"]
            lang_v = "|".join(cur["lang_official"])
            headline_v = cur["headline"]
            fact_v = cur["fact"]
            fact_src_v = cur["fact_src"]
            neighbours_v = cur["neighbours"]

            essentials_rows.append([
                key, iso2, iso3, tz_primary, ",".join(tz_all),
                cc, cname, csym, cdec,
                cur["water"], cur["water_scope"],
                sockets_v, cur["v_min"], cur["v_max"], cur["hz"],
                "true" if cur["mixed_power"] else "false",
                card_v, cur["card_pct"] if cur["card_pct"] is not None else "",
                drive_v, cur["idp"], cur["min_age"], cur["tolls"],
                lang_v, "|".join(cur["lang_common"]), en_v,
                cur["script"], cur["specimen"], "true" if cur["rtl"] else "false",
                "true" if cur["bi_signs"] else "false", "true" if cur["bi_menus"] else "false",
                u_overall, u_dist, u_speed, u_temp, u_len, u_wt, u_fuel,
                "" if em_gen == "NOT_APPLICABLE" else em_gen,
                em_pol, em_amb, em_fire, prefix_v,
                "true" if cur["esim"] else "false", cur["drone"], cur["weekend"],
                headline_v, "VERIFIED", fact_src_v, REVIEWED_AT,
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
                ",".join(neighbours_v), fact_v, fact_src_v,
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
            bump(field_stats, "destination_score", "VERIFIED")
            if is_uninhabited:
                na_notes.append(f"`{key}` ({name}): non-civilian / uninhabited — road traffic and emergency services marked `NOT_APPLICABLE`.")
        else:
            ref = WORLD_REF_270[key]
            (
                cc, prefix_v, tld, capital, area_v, landlocked, island,
                high_name, high_m_v, drive_v, sockets_v, v_min, v_max, hz,
                unit_overall, lang_v, script_kind, is_rtl, _pl_outcome,
                _water_v, card_v, en_v,
            ) = ref
            region_totals[reg_key][2] += 1
            cname, csym, cdec = currency_meta(cc)
            u_overall, u_dist, u_speed, u_temp, u_len, u_wt, u_fuel = units_for_overall(unit_overall)
            tz_primary = tz_primary_db
            tz_all = tz_all_db
            if is_uninhabited:
                na_notes.append(f"`{key}` ({name}): non-civilian / uninhabited — utilities, road traffic, phrases, and card/cash marked `NOT_APPLICABLE`.")
            elif drive_v == "NOT_APPLICABLE":
                na_notes.append(f"`{key}` ({name}): no public motor vehicle road network — driving side marked `NOT_APPLICABLE`.")

            em_gen, em_pol, em_amb, em_fire = EMERGENCY_216.get(key, ("", "", "", ""))
            headline_v, fact_v, fact_src_v = HEADLINES_FACTS_216.get(key, ("", "", ""))
            neighbours_v = NEIGHBOURS_216.get(key, [])
            row_state = "NOT_APPLICABLE" if is_uninhabited else "VERIFIED"
            pop_num = int(pop_val) if (pop_val and pop_val.isdigit()) else None
            density = round(pop_num / area_v, 1) if (pop_num is not None and area_v) else ""

            essentials_rows.append([
                key, iso2, iso3, tz_primary, ",".join(tz_all),
                cc, cname, csym, cdec,
                _water_v, "",
                sockets_v, v_min, v_max, hz, "false",
                card_v, "",
                drive_v, "", "", "",
                lang_v, lang_v, en_v,
                script_kind, "", "true" if is_rtl else "false",
                "", "",
                u_overall, u_dist, u_speed, u_temp, u_len, u_wt, u_fuel,
                "" if em_gen == "NOT_APPLICABLE" else em_gen,
                em_pol, em_amb, em_fire, prefix_v,
                "", "", "",
                headline_v, row_state, fact_src_v or REF_SOURCE_TAG, REVIEWED_AT,
            ])

            atlas_rows.append([
                key, capital, "", continent, subregion_name, tld,
                area_v, "", "",
                pop_val or "", density, "",
                high_name, high_m_v, "", "",
                "", "",
                "true" if landlocked else "false",
                "true" if island else "false",
                ",".join(neighbours_v), fact_v, fact_src_v,
                lat, lon, arr_val or "", safety_val or "", row_state, REVIEWED_AT,
            ])

            if key in CLOSED_RESERVES_NA:
                score_rows.append([
                    key, "v1.0", "", "", "", "", "", "",
                    "false", "NOT_APPLICABLE", CLOSED_RESERVES_NA[key], "", "", "Closed / no public access", REVIEWED_AT,
                ])
                bump(field_stats, "destination_score", "NOT_APPLICABLE")
            elif key in SCORES_216:
                s, b, d, v, sig_title, rec_text, d_min, d_max = SCORES_216[key]
                raw, total, fl = compute_score(s, b, d, v)
                score_rows.append([
                    key, "v1.0", total, raw, s, b, d, v,
                    "true" if fl else "false", "VERIFIED", sig_title, d_min, d_max,
                    rec_text, REVIEWED_AT,
                ])
                region_totals[reg_key][3] += 1
                cal_rows.append((key, name, s, b, d, v, raw, total, fl, sig_title))
                bump(field_stats, "destination_score", "VERIFIED")
            else:
                score_rows.append([
                    key, "v1.0", "", "", "", "", "", "",
                    "false", "UNKNOWN", "", "", "", "", REVIEWED_AT,
                ])
                unrated_keys.append(key)
                bump(field_stats, "destination_score", "UNKNOWN")

        # High-stakes tap water, power & entry rules strictly follow reviewed authority registries.
        water_v, water_scope, water_url, water_due = authoritative_water(key)
        essentials_rows[-1][9:11] = [water_v, water_scope]
        essentials_rows[-1][-1:-1] = [water_url, water_due]
        power = POWER_EVIDENCE.get(key)
        if power:
            types, lo, hi, hz, alt, mixed, source = power
            essentials_rows[-1][11:16] = [types, lo, hi, hz, str(mixed).lower()]
            essentials_rows[-1][-1:-1] = [alt, source]
        else:
            essentials_rows[-1][-1:-1] = ["", ""]
        bump(field_stats, "power_verified", "VERIFIED" if power else "UNKNOWN")
        em_gen, em_pol, em_amb, em_fire, em_url, em_reviewed, em_due, em_state = authoritative_emergency(key)
        essentials_rows[-1][37:41] = [em_gen, em_pol, em_amb, em_fire]
        essentials_rows[-1][-1:-1] = [em_url, em_reviewed, em_due, em_state]


        entry_row = authoritative_entry_row(key)
        entry_rows.append(entry_row)
        outcome = entry_row[2]
        if outcome == "UNKNOWN":
            disputed_entry_keys.append(key)

        # Seasonality: keep hand-curated overrides (ISL, JPN), else astronomical daylight + Köppen normals
        if key in CURATED_COUNTRIES and "seasons" in CURATED_COUNTRIES[key]:
            for idx, mo in enumerate(CURATED_COUNTRIES[key]["seasons"], start=1):
                tmin, tmax, prec, dl, cr, pr, rec, caut, tag = mo
                season_rows.append([key, idx, tmin, tmax, prec, dl, cr, pr, "true" if rec else "false", "true" if caut else "false", tag, "curated-v1"])
        else:
            for idx, tmin, tmax, prec, dl, cr, pr, rec, caut, tag in build_season_rows_for_country(key, lat):
                season_rows.append([key, idx, tmin, tmax, prec, dl, cr, pr, "true" if rec else "false", "true" if caut else "false", tag, "clim-v1"])
        bump(field_stats, "seasonality", "VERIFIED")

        # Phrases: keep hand-curated overrides, else vetted language bank for all 263 inhabited
        if key in CURATED_COUNTRIES and "phrases" in CURATED_COUNTRIES[key]:
            rtl_flag = "true" if CURATED_COUNTRIES[key]["rtl"] else "false"
            for pk, native, tr, lc in CURATED_COUNTRIES[key]["phrases"]:
                phrase_rows.append([key, pk, native, tr, lc, rtl_flag, REVIEWED_AT])
            bump(field_stats, "phrases", "VERIFIED")
        elif is_uninhabited:
            bump(field_stats, "phrases", "NOT_APPLICABLE")
        elif key in COUNTRY_PHRASE_LANG:
            lc, rtl_b, entries = PHRASE_BANK[COUNTRY_PHRASE_LANG[key]]
            for pk, native, tr in entries:
                phrase_rows.append([key, pk, native, tr, lc, "true" if rtl_b else "false", REVIEWED_AT])
            bump(field_stats, "phrases", "VERIFIED")
        else:
            bump(field_stats, "phrases", "")

        bump(field_stats, "time_zone_iana", tz_primary)
        bump(field_stats, "currency_iso4217", cc)
        bump(field_stats, "calling_prefix", prefix_v or ("NOT_APPLICABLE" if is_uninhabited else ""))
        bump(field_stats, "emergency_numbers", em_state)
        bump(field_stats, "atlas_area", area_v)
        bump(field_stats, "atlas_highest_point", high_m_v)
        bump(field_stats, "headlines_facts", headline_v if (headline_v and fact_v) else "")
        bump(field_stats, "population_repo", pop_val)
        bump(field_stats, "safety_repo", safety_val)
        bump(field_stats, "tap_water", water_v)
        bump(field_stats, "power_sockets", sockets_v or ("NOT_APPLICABLE" if is_uninhabited else ""))
        bump(field_stats, "card_cash", card_v)
        bump(field_stats, "driving_side", drive_v)
        bump(field_stats, "entry_pl", outcome)
        bump(field_stats, "languages", lang_v or ("NOT_APPLICABLE" if is_uninhabited else ""))
        bump(field_stats, "english_band", en_v if en_v is not None else ("NOT_APPLICABLE" if is_uninhabited else ""))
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
        "headline", "state", "source_name", "tap_water_source_url", "tap_water_review_due", "frequency_alt_hz", "power_source_url", "emergency_source_url", "emergency_reviewed_at", "emergency_review_due", "emergency_state", "reviewed_at",
    ], essentials_rows)

    write_tsv(OUT / "entry-pl.tsv", [
        "map_key", "citizenship_iso2", "outcome",
        "id_accepted", "passport_accepted", "temp_passport_accepted",
        "min_validity_months", "validity_ref_event", "blank_pages",
        "stay_limit_days", "rolling_window_days", "onward_proof",
        "mfa_url", "reviewed_at",
        "stay_limit_months", "id_stay_limit_days", "caveat_key", "review_due", "supporting_url", "state",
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
        "daylight_h", "crowd_level", "price_level", "recommended", "caution", "highlight_tag", "source_tag",
    ], season_rows)

    write_tsv(OUT / "phrases.tsv", [
        "map_key", "phrase_key", "native_text", "transliteration", "lang_code", "is_rtl", "reviewed_at",
    ], phrase_rows)

    manifest = {
        "schemaVersion": 3,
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
        ("emergency_numbers", "Emergency numbers (direct official service evidence)"),
        ("atlas_area", "Atlas total area (km²)"),
        ("atlas_highest_point", "Atlas highest point (m)"),
        ("headlines_facts", "Editorial headline & sourced fact"),
        ("population_repo", "Population (existing repo)"),
        ("safety_repo", "Travel safety (existing repo)"),
        ("driving_side", "Driving side"),
        ("power_sockets", "Power socket reference values (not all independently verified)"),
        ("power_verified", "Power nominal values with direct authority"),
        ("measurement_units", "Measurement systems"),
        ("languages", "Official languages & script"),
        ("entry_pl", "Entry rules — PL citizens (direct official evidence)"),
        ("tap_water", "Tap water guidance (direct official evidence)"),
        ("card_cash", "Card vs cash (ordinal, no fake %)"),
        ("english_band", "English practicality (1–5 band)"),
        ("destination_score", "Destination Score v1.0 (calibrated)"),
        ("seasonality", "12-month seasonality & astronomical daylight"),
        ("phrases", "Offline essential phrases (4 core)"),
    ]
    cov_lines = [
        "# Country Profile Coverage Report (Full 270 Deep Matrix)",
        "",
        f"Generated: `{REVIEWED_AT}` by `scripts/country_profile/build_country_profile_data.py`",
        "",
        f"Total canonical destinations: **{len(all_keys)}** (249 ISO 3166-1 + 21 curated units).",
        "Epistemic policy: **Verified**, **Not Applicable**, and **Unknown (Gap)** are tracked separately. "
        "No values are fabricated, inferred from GDP/continent, or replaced with blanket defaults. "
        "High-stakes entry rules and drinking-water guidance strictly require reviewed direct official evidence "
        "with expiration dates; unreviewed destinations stay explicitly `UNKNOWN`.",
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
        "## Closed Reserves Without Destination Score (`NOT_APPLICABLE`)",
        "",
    ]
    for k, reason in sorted(CLOSED_RESERVES_NA.items()):
        cov_lines.append(f"- `{k}` ({en_names[k]}): {reason}")
    cov_lines += [
        "",
        f"## Entry Rules Pending Direct Official Evidence (`UNKNOWN`, {len(disputed_entry_keys)})",
        "",
        ", ".join(f"`{k}`" for k in disputed_entry_keys) if disputed_entry_keys else "None.",
        "",
        f"## Unrated Destination Scores (`UNKNOWN`, {len(unrated_keys)} / {len(all_keys)})",
        "",
        "None — all 266 accessible destinations carry calibrated v1.0 scores and 4 closed uninhabited reserves are explicitly `NOT_APPLICABLE`." if not unrated_keys else ", ".join(f"`{k}`" for k in unrated_keys),
        "",
        "## Entry and drinking-water evidence limits",
        "",
        "Jan Mayen requires advance island-specific permission: official access is restricted during construction through winter 2027/28; no ordinary 90-day visa-free rule. New Caledonia's High Commission confirms EU identity-card/passport eligibility for short stays and separate long-stay rules; no fixed tourism cap is asserted, and carriers/transit may require a passport. Equatorial Guinea and Liberia remain UNKNOWN for Polish passports pending route-specific authority confirmation; British-citizen advice does not establish their entry rule.",
        "Grenada has no single verified national ambulance number; the linked authority gives hospital-specific contacts. Residual leads for 6 emergency, 23 water and 90 power records remain in the research registry, not marked verified. Estimated mains data stay visible as reference only; unknown water and emergency contacts require local confirmation.",
        "",
        "Entry rules describe ordinary Polish passports for short tourism. A calendar-month limit is not converted into days. Canada has transport-specific eTA rules; New Zealand cruise visa rules differ, Montenegro ID stays are shorter, Namibia has an annual cap, Angola permits 30 days per entry within 90 days per year with passport validity exceeding six months and an international vaccination certificate if required, and document validity in Türkiye is not rounded into months; Serbia remains an unverified source lead. The app directs travellers to the official authority. Bangladesh is narrowly scoped to conditional single-entry tourism at Dhaka with return through the same port. Singapore uses the granted electronic visit pass; no fixed maximum is asserted. For the UAE, the Polish embassy and UAE MoFA confirm visa-free tourism for ordinary Polish passport holders for 90 days in 180, six months' passport validity at entry, and the Polish embassy explicitly rejects temporary passports for entry.",
        "The 2026-12-25 entry audit directly replayed nine country-specific sources (Thailand, Oman, Qatar, Philippines, Korea, Vietnam, Mexico, Russia, Tanzania). Odyseusz-only research leads remain in the source registry and link to destination guidance but export UNKNOWN without review dates or admission assertions. Guyana’s entry route remains unknown for ordinary Polish passports; its official pre-authorized arrival service is retained only as a research lead. Korea’s verified K-ETA exemption ends 2026-12-31; the rule expires then rather than asserting an unreplayed 2027 extension. Mexico’s migration authority lists Poland as visa-free and specifies a valid document; article 52 limits non-remunerated visitor status to at most 180 days, not a guaranteed grant. Russia’s e-visa route has a 30-day stay cap and designated crossings; Poland advises against travel (https://www.gov.pl/web/dyplomacja/ostrzezenie-przed-podrozami-do-rosji). Tanzania’s ordinary visa has up to 90 days validity, but no guaranteed stay duration is asserted.",
        "Unknown source fields are not evidence. These records expire after their listed review date until rechecked.",
        "Power: Fiji utility official household socket standard (AS/NZS 3112, 240 V) and EFL nominal system frequency (50 Hz; https://efl.com.fj/wp-content/uploads/2024/01/MR-42-2024-Tender-Specs.pdf) supersede the generic 220 V travel guide. Japan has 50 and 60 Hz regions. Unverified reference values cannot produce a positive compatibility verdict.",
    ]
    (DOCS / "COVERAGE_REPORT.md").write_text("\n".join(cov_lines) + "\n", encoding="utf-8")

    # Write full 270-destination calibration report with distribution summary
    sorted_cal = sorted(cal_rows, key=lambda r: (-r[7], r[0]))
    bands = [
        ("9.40+ (Global Mega-Tier)", sum(1 for r in sorted_cal if r[7] >= 9.40)),
        ("8.80–9.39 (World-Class Icon)", sum(1 for r in sorted_cal if 8.80 <= r[7] < 9.40)),
        ("8.00–8.79 (Major Destination)", sum(1 for r in sorted_cal if 8.00 <= r[7] < 8.80)),
        ("7.00–7.99 (Focused / Strong)", sum(1 for r in sorted_cal if 7.00 <= r[7] < 8.00)),
        ("6.00–6.99 (Compact / Emerging)", sum(1 for r in sorted_cal if 6.00 <= r[7] < 7.00)),
        ("< 6.00 (Ultra-Micro / Remote)", sum(1 for r in sorted_cal if r[7] < 6.00)),
    ]
    floor_count = sum(1 for r in sorted_cal if r[8])
    cal_lines = [
        "# Destination Score v1.0 Calibration Report (Full 270)",
        "",
        "Formula: `0.45 * S + 0.30 * B + 0.15 * D + 0.10 * V` with single-icon floor `min = S - 1.0` when `S >= 9.5` and `B >= 9.0`.",
        "",
        f"Rated accessible destinations: **{len(sorted_cal)}** | Closed reserves (`NOT_APPLICABLE`): **{len(CLOSED_RESERVES_NA)}** | Single-icon floors triggered: **{floor_count}**",
        "",
        "## Score Distribution",
        "",
        "| Band | Count |",
        "|---|---:|",
    ]
    for label, cnt in bands:
        cal_lines.append(f"| {label} | {cnt} |")
    cal_lines += [
        "",
        "## Closed Reserves (`NOT_APPLICABLE`)",
        "",
    ]
    for k, reason in sorted(CLOSED_RESERVES_NA.items()):
        cal_lines.append(f"- `{k}` ({en_names[k]}): {reason}")
    cal_lines += [
        "",
        "## Complete Ranked Table",
        "",
        "| # | Key | Destination | S | B | D | V | Raw | Final | Floor? | Signature |",
        "|---:|---|---|---:|---:|---:|---:|---:|---:|:---:|---|",
    ]
    for idx, row in enumerate(sorted_cal, start=1):
        k, nm, s, b, d, v, raw, tot, fl, sig = row
        cal_lines.append(f"| {idx} | `{k}` | {nm} | {s:.1f} | {b:.1f} | {d:.1f} | {v:.1f} | {raw:.2f} | **{tot:.2f}** | {'Yes' if fl else '—'} | {sig} |")
    (DOCS / "CALIBRATION_V1.md").write_text("\n".join(cal_lines) + "\n", encoding="utf-8")

    print(
        f"Wrote {len(all_keys)} canonical rows ({len(CURATED_COUNTRIES)} curated + {len(WORLD_REF_270)} ref), "
        f"{len(sorted_cal)} rated scores (+{len(CLOSED_RESERVES_NA)} N/A), "
        f"{len(season_rows)} seasonality rows, {len(phrase_rows)} phrase rows to {OUT}"
    )


if __name__ == "__main__":
    main()
    from build_arrival import BUNDLE, build
    (BUNDLE / "arrival.tsv").write_text(build(), encoding="utf-8")
