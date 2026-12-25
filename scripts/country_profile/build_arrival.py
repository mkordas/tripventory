"""Rebuild the public, account-independent subset used when the profile API is unreachable."""
import csv
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CAT = ROOT / "backend/src/main/resources/catalogue"
BUNDLE = ROOT / "composeApp/src/commonMain/composeResources/files/country"


def rows(name):
    with (CAT / "country-profile" / name).open(encoding="utf-8") as source:
        yield from csv.DictReader(source, delimiter="\t")


def profile(row, name, phrases):
    key = row["map_key"]

    def field(column):
        return row[column] or None

    def number(column):
        return int(row[column]) if field(column) else None

    def source(url, date, state):
        return dict(sourceName="Travel reference", sourceUrl=field(url), reviewedAt=field(date), state=state)

    def category(column):
        return "UNKNOWN" if row[column] in ("", "NOT_APPLICABLE") else row[column]

    essentials = dict(
        primaryTimeZoneId=field("primary_tz"),
        currencies=[dict(code=row["currency_code"], name=row["currency_name"],
                         symbol=row["currency_symbol"], decimals=number("currency_decimals") or 0)],
        tapWater=dict(
            verdict=category("tap_water_verdict"), scope=field("tap_water_scope"),
            validUntil=field("tap_water_review_due"),
            provenance=source("tap_water_source_url", "reviewed_at",
                              "VERIFIED" if field("tap_water_source_url") else "UNKNOWN")),
        power=dict(socketTypes=row["socket_types"].split(",") if field("socket_types") else [],
                   voltageMin=number("voltage_min"), voltageMax=number("voltage_max"),
                   frequencyHz=number("frequency_hz"), additionalFrequencyHz=number("frequency_alt_hz")),
        driving=dict(side=category("driving_side")),
        cardCash=dict(band=category("card_cash_band")),
        emergency=dict(
            general=field("emergency_general"), police=field("emergency_police"),
            ambulance=field("emergency_ambulance"), fire=field("emergency_fire"),
            reviewDue=field("emergency_review_due"),
            provenance=source("emergency_source_url", "emergency_reviewed_at", row["emergency_state"] or "UNKNOWN")),
        phrases=[dict(key=p["phrase_key"], nativeText=p["native_text"], transliteration=p["transliteration"] or None)
                 for p in phrases if p["map_key"] == key],
    )
    return dict(geoEntityId=key, mapKey=key, name=name, isoAlpha2=field("iso2"), essentials=essentials)


def build():
    names = dict(line.split("=", 1) for line in (CAT / "territories-i18n/en.properties").read_text(
        encoding="utf-8").splitlines() if "=" in line and not line.startswith("#"))
    phrases = list(rows("phrases.tsv"))
    result = []
    for row in rows("essentials-core.tsv"):
        key = row["map_key"]
        data = profile(row, names[key], phrases)
        result.append(key + "\t" + json.dumps(data, ensure_ascii=False, separators=(",", ":")) + "\n")
    return "".join(result)


if __name__ == "__main__":
    (BUNDLE / "arrival.tsv").write_text(build(), encoding="utf-8")
