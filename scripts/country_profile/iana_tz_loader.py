"""
Loads authoritative IANA time zones from system tzdb (/usr/share/zoneinfo/zone1970.tab)
for all ISO 3166-1 alpha-2 territories, plus explicit verified mappings for the 21 curated
non-ISO Tripventory territorial units, and official ISO 4217 names from /usr/share/iso-codes.
"""

from __future__ import annotations

import json
from pathlib import Path

ZONE_TAB_PATH = Path("/usr/share/zoneinfo/zone1970.tab")
ISO_4217_PATH = Path("/usr/share/iso-codes/json/iso_4217.json")

# Verified IANA mappings for the 21 curated non-ISO territories (and any ISO2 missing from zone1970.tab).
CURATED_TIME_ZONES: dict[str, list[str]] = {
    "ABKHAZIA": ["Asia/Tbilisi"],
    "ALDERNEY": ["Europe/Guernsey"],
    "ASCENSION_ISLAND": ["Atlantic/St_Helena"],
    "BONAIRE": ["America/Kralendijk"],
    "ENGLAND": ["Europe/London"],
    "GUERNSEY_ISLAND": ["Europe/Guernsey"],
    "JAN_MAYEN": ["Europe/Oslo"],
    "KOSOVO": ["Europe/Belgrade"],
    "NORTHERN_CYPRUS": ["Asia/Nicosia"],
    "NORTHERN_IRELAND": ["Europe/London"],
    "SABA": ["America/Kralendijk"],
    "SAINT_HELENA_ISLAND": ["Atlantic/St_Helena"],
    "SARK": ["Europe/Guernsey"],
    "SCOTLAND": ["Europe/London"],
    "SINT_EUSTATIUS": ["America/Kralendijk"],
    "SOMALILAND": ["Africa/Mogadishu"],
    "SOUTH_OSSETIA": ["Asia/Tbilisi"],
    "SVALBARD": ["Arctic/Longyearbyen"],
    "TRANSNISTRIA": ["Europe/Chisinau"],
    "TRISTAN_DA_CUNHA": ["Atlantic/St_Helena"],
    "WALES": ["Europe/London"],
    # ISO territories absent or sparse in zone1970.tab
    "BVT": ["Europe/Oslo"],
    "HMD": ["Indian/Kerguelen"],
}

# Preferred primary zone for multi-zone ISO2 codes where alphabetical/file order picks a minor zone.
PRIMARY_TZ_OVERRIDES: dict[str, str] = {
    "AU": "Australia/Sydney",
    "BR": "America/Sao_Paulo",
    "CA": "America/Toronto",
    "CL": "America/Santiago",
    "CN": "Asia/Shanghai",
    "CY": "Asia/Nicosia",
    "DE": "Europe/Berlin",
    "EC": "America/Guayaquil",
    "ES": "Europe/Madrid",
    "FM": "Pacific/Pohnpei",
    "GL": "America/Nuuk",
    "ID": "Asia/Jakarta",
    "KI": "Pacific/Tarawa",
    "KZ": "Asia/Almaty",
    "MH": "Pacific/Majuro",
    "MN": "Asia/Ulaanbaatar",
    "MX": "America/Mexico_City",
    "MY": "Asia/Kuala_Lumpur",
    "NZ": "Pacific/Auckland",
    "PF": "Pacific/Tahiti",
    "PG": "Pacific/Port_Moresby",
    "PT": "Europe/Lisbon",
    "RU": "Europe/Moscow",
    "UA": "Europe/Kyiv",
    "US": "America/New_York",
    "UZ": "Asia/Tashkent",
    "CD": "Africa/Kinshasa",
    "AQ": "Antarctica/McMurdo",
    "TF": "Indian/Kerguelen",
    "UM": "Pacific/Midway",
}

ZERO_DECIMAL_CURRENCIES = {
    "BIF", "CLP", "DJF", "GNF", "ISK", "JPY", "KMF", "KRW",
    "PYG", "RWF", "UGX", "VND", "VUV", "XAF", "XOF", "XPF",
    "IDR", "HUF", "MMK",
}
THREE_DECIMAL_CURRENCIES = {"BHD", "IQD", "JOD", "KWD", "LYD", "OMR", "TND"}

CURRENCY_SYMBOLS: dict[str, str] = {
    "EUR": "€", "USD": "$", "GBP": "£", "PLN": "zł", "CHF": "CHF", "JPY": "¥",
    "CNY": "¥", "INR": "₹", "KRW": "₩", "THB": "฿", "TRY": "₺", "RUB": "₽",
    "UAH": "₴", "ILS": "₪", "PHP": "₱", "VND": "₫", "NGN": "₦", "GEL": "₾",
    "KZT": "₸", "AZN": "₼", "AMD": "֏", "MDL": "L", "RON": "lei", "BGN": "лв",
    "CZK": "Kč", "HUF": "Ft", "RSD": "din", "ALL": "L", "MKD": "ден", "BAM": "KM",
    "DKK": "kr", "SEK": "kr", "NOK": "kr", "ISK": "kr", "BRL": "R$", "ARS": "$",
    "CLP": "$", "COP": "$", "PEN": "S/", "UYU": "$U", "MXN": "$", "CAD": "C$",
    "AUD": "A$", "NZD": "NZ$", "SGD": "S$", "HKD": "HK$", "TWD": "NT$", "ZAR": "R",
    "EGP": "E£", "MAD": "MAD", "AED": "د.إ", "SAR": "﷼", "QAR": "﷼", "OMR": "OMR",
    "KWD": "KD", "BHD": "BD", "JOD": "JD", "LKR": "Rs", "NPR": "Rs", "PKR": "Rs",
    "BDT": "৳", "IDR": "Rp", "MYR": "RM", "KHR": "៛", "LAK": "₭", "MNT": "₮",
    "CRC": "₡", "GTQ": "Q", "DOP": "RD$", "JMD": "J$", "XCD": "EC$", "XOF": "CFA",
    "XAF": "FCFA", "XPF": "₣", "FJD": "FJ$", "NAD": "N$", "BWP": "P", "TZS": "TSh",
    "KES": "KSh", "UGX": "USh", "GHS": "₵", "ETB": "Br", "DZD": "DA", "TND": "DT",
    "LYD": "LD", "IQD": "IQD", "IRR": "﷼", "BYN": "Br", "KGS": "с", "TJS": "SM",
    "UZS": "soʻm", "TMT": "m", "AFN": "؋", "MMK": "K", "BND": "B$", "MOP": "MOP$",
    "MUR": "Rs", "SCR": "SR", "MVR": "Rf", "BTN": "Nu", "BOB": "Bs", "PYG": "₲",
    "VES": "Bs", "GYD": "G$", "SRD": "$", "BZD": "BZ$", "HNL": "L", "NIO": "C$",
    "PAB": "B/.", "CUP": "$", "HTG": "G", "BBD": "Bds$", "BSD": "B$", "TTD": "TT$",
    "BMD": "$", "KYD": "$", "AWG": "ƒ", "ANG": "ƒ", "XCG": "Cg", "FKP": "£",
    "GIP": "£", "SHP": "£", "AOA": "Kz", "MZN": "MT", "MWK": "MK", "ZMW": "ZK",
    "ZWL": "Z$", "ZWG": "ZiG", "SZL": "L", "LSL": "L", "MGA": "Ar", "KMF": "CF",
    "DJF": "Fdj", "ERN": "Nfk", "SOS": "Sh", "SSP": "£", "SDG": "SDG", "CDF": "FC",
    "RWF": "FRw", "BIF": "FBu", "STN": "Db", "CVE": "$", "GMD": "D", "GNF": "FG",
    "LRD": "L$", "SLE": "Le", "MRU": "UM", "WST": "WS$", "TOP": "T$", "VUV": "VT",
    "SBD": "SI$", "PGK": "K", "LBP": "L£", "SYP": "£S", "YER": "﷼",
}


def load_iso2_timezones() -> dict[str, list[str]]:
    zones: dict[str, list[str]] = {}
    if not ZONE_TAB_PATH.exists():
        return zones
    for line in ZONE_TAB_PATH.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) < 3:
            continue
        codes, tz = parts[0], parts[2].strip()
        for cc in codes.split(","):
            cc = cc.strip().upper()
            zones.setdefault(cc, [])
            if tz not in zones[cc]:
                zones[cc].append(tz)
    return zones


def resolve_timezones(map_key: str, iso2: str, iso_zones: dict[str, list[str]]) -> tuple[str, list[str]]:
    if map_key in CURATED_TIME_ZONES:
        tzs = CURATED_TIME_ZONES[map_key]
        return tzs[0], tzs
    if iso2 and iso2 in iso_zones:
        tzs = list(iso_zones[iso2])
        pref = PRIMARY_TZ_OVERRIDES.get(iso2)
        if pref and pref in tzs:
            tzs.remove(pref)
            tzs.insert(0, pref)
        elif pref:
            tzs.insert(0, pref)
        return tzs[0], tzs
    return "", []


def load_iso4217_names() -> dict[str, tuple[str, str, int]]:
    out: dict[str, tuple[str, str, int]] = {}
    if ISO_4217_PATH.exists():
        raw = json.loads(ISO_4217_PATH.read_text(encoding="utf-8")).get("4217", [])
        for row in raw:
            code = row.get("alpha_3", "").strip().upper()
            name = row.get("name", code).strip()
            if not code:
                continue
            dec = 0 if code in ZERO_DECIMAL_CURRENCIES else (3 if code in THREE_DECIMAL_CURRENCIES else 2)
            sym = CURRENCY_SYMBOLS.get(code, code)
            out[code] = (name, sym, dec)
    return out
