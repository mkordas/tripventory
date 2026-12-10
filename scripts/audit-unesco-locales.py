#!/usr/bin/env python3
"""Exhaustive UNESCO locale snapshot audit with explicit review signals.

The audit separates structural validity from editorial review. Matching the
English source is not automatically wrong for a proper name, but descriptive
English phrases are surfaced rather than silently counted as clean.
"""
import argparse
import csv
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
I18N = ROOT / "backend/src/main/resources/catalogue/sets/unesco-i18n"
DEFAULT_OUTPUT = ROOT / "docs/data/UNESCO_LOCALE_AUDIT.tsv"
LOCALES = ("en", "pl", "de", "es", "fr", "it", "pt")

DESCRIPTIVE = re.compile(
    r"\b(?:and|or|the|of|with|from|including|its|planetarium in|ancient|historic|historical|national park|old town|old towns|hill fort|hill forts|historic centre|historic center|archaeological site|old city|ancient city|city|towns|island|islands|valley|parks?|forts?|hills?|mountains?|sites?|archaeological|cultural|landscape|palaces?|temples?|churches?|cathedrals?|monasteries?|rivers?|lakes?|bay|coast|sanctuaries?|reserves?|gardens?|walls?|bridges?|opera|cemeteries?|ruins|monuments?|districts?|archipelago|waterfalls?|caves?|forests?|pyramids?|volcanoes?|regions?|quarters?|fortifications?|mosques?|basilicas?|aqueducts?|mines?|railways?|industrial|refuge|refuges|memorial sites|rock art|rainforest|rainforests|mount|fortress|fortresses|wilderness|gorge|castle|shrine|column|conservation area|biblical tels|management area|mining town|vineyard terraces|karst|watchmaking town planning|watchmaking|water defence lines|ancient cities|missions|neo-confucian academies|neoconfucian academies|medieval tombstone graveyards|tombstone graveyards|tidal flats|fresco cycles|tumuli|silk roads|international fair|residence ensemble|palatial centres|palatial centers|palaeolandscape|paleolandscape|imperial tombs|theaters|theatres|western caucasus|western tian-shan|great barrier reef|laponian area|holy trinity column|old rauma|classical weimar|tasmanian wilderness|pitons management area|ironbridge gorge|san pedro de la roca castle|rock-art area|chaco culture|upper svaneti|south west new zealand|central sikhote-alin|maritime greenwich|cocos island|rock islands|mammoth cave|niah caves|kenozero lake|head-smashed-in buffalo jump|forest research institute malaysia|world heritage site|aldabra atoll|east rennell|wadden sea|saloum delta|china danxia|uvs nuur basin|chief roi mata's domain|joggins fossil cliffs|sangha trinational|bale mountains|rwenzori mountains|carlsbad caverns|sinharaja forest|glacier bay|rideau canal)\b",
    re.IGNORECASE,
)
ENGLISH_FRAGMENTS = re.compile(
    r"\b(?:and|or|the|of|with|from|including|its|eisinga planetarium in franeker|german nazi|nazi concentration|"
    r"old towns|hill forts|national park|historic centre|historic center|"
    r"archaeological site|old city|old town|ancient city|bird sanctuary|"
    r"ceremonial centre|pre-hispanic city|groundwood and board mill|wetland park|"
    r"world heritage site|forest research institute malaysia|greater accra|upper svaneti|"
    r"cocos island|rock islands|chongoni rock-art area|chaco culture|maritime greenwich|"
    r"south west new zealand|central sikhote-alin|niah caves|kenozero lake|mammoth cave|"
    r"great barrier reef|head-smashed-in buffalo jump|aldabra atoll|east rennell|wadden sea|saloum delta|china danxia|uvs nuur basin|chief roi mata's domain|joggins fossil cliffs|sangha trinational|mount sanqingshan)\b",
    re.IGNORECASE,
)
ENCODING_CORRUPTION = re.compile(r"(?:í¡|í¨|Ã.|Â.|â€™|â€“|â€œ|ï¿|�|\u00ad)")
CAPITALIZATION_PATTERNS = {
    "es": re.compile(
        r"\b(?:Parque Nacional|Centro Histórico|Santuario Nacional|Paisaje Cultural|Reserva Natural|"
        r"Montaña Sagrada|Ciudad Sagrada|Jardín Botánico)\b"
    ),
    "fr": re.compile(r"\bSite Archéologique\b|l’Ordre idéal"),
    "pt": re.compile(
        r"\b(?:Parque Nacional|Centro Histórico|Cidade Antiga|Paisagem Cultural|Santuário Nacional|"
        r"Vale Inferior|Igrejas Rupestres|Ruínas Arqueológicas|Monumentos Históricos|Cidade Sagrada|"
        r"Cidade Colonial|Sítios de Arte Rupestre|Gravuras Rupestres|Parque Marinho|Pinturas Rupestres|"
        r"Jardim Botânico|Esculturas Rupestres|Áreas Históricas|Centros Históricos|Centro histórico Urbano|"
        r"Complexo de Conservação|Reserva Florestal|Reserva Marinha|Paisagem Industrial|Complexo Industrial|"
        r"Eixo Central|Itália Central|Amazônia Central|Suriname Central)\b"
    ),
}
# The unchanged proper name is valid in both German and French.
UNCHANGED_TITLE_EXEMPTIONS = {"pl": {"488"}, "de": {"488", "916"}, "fr": {"916"}}
LOWERCASE_INITIAL_EXEMPTIONS = {}

# Specific entries found in the complete manual cross-locale pass. These are
# regression-checked against the locale snapshot and shown distinctly in the TSV.
EXPECTED_LOCALE_NAMES = {
    "pl": {
        "79": "Pafos", "278": "Babilon", "299": "Tyr",
        "928": "Obszar ochrony Guanacaste", "1018": "Efez",
        "1255": "Twyfelfontein lub /Ui-//aes", "1528": "Talajocka Minorka", "445": "Brasília",
    },
    "de": {"1018": "Ephesos", "1255": "Twyfelfontein oder /Ui-//aes"},
    "it": {"1255": "Twyfelfontein o /Ui-//aes"},
    "pt": {
        "32": "Minas reais de sal de Wieliczka e Bochnia",
        "79": "Pafos",
        "134": "Parques nacionais e estaduais de Redwood",
        "203": "Das grandes salinas de Salins-les-Bains às salinas reais de Arc-et-Senans: produção de sal em tachos abertos",
        "278": "Babilônia", "299": "Tiro", "323": "Palácios reais de Abomei",
        "439": "Palácios imperiais das dinastias Ming e Qing em Pequim e Shenyang",
        "665": "Mosteiro real de Santa Maria de Guadalupe",
        "724": "Monumentos medievais do Kosovo",
        "951": "Parques nacionais de Phong Nha-Ke Bang e Hin Nam No",
        "1004": "Túmulos imperiais das dinastias Ming e Qing",
        "1018": "Éfeso",
        "1084": "Reais jardins botânicos de Kew",
        "1131": "Edifício real de exposições e jardins Carlton",
        "1142": "Locais sagrados e rotas de peregrinação nos Montes Kii",
        "1203": "Planaltos centrais do Sri Lanka",
        "1255": "Twyfelfontein ou /Ui-//aes",
        "1319": "Túmulos reais da dinastia Joseon",
        "1528": "Menorca talayótica",
        "1578": "Paisagem cultural de Risco Caído e das montanhas sagradas de Gran Canaria",
        "1683": "Planetário de Eisinga em Franeker",
        "1713": "Corte real de Tiébélé",
    },
}


def read_properties(path):
    result = {}
    duplicates = set()
    for line_no, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line or line.startswith("#"):
            continue
        key, separator, value = line.partition("=")
        match = re.fullmatch(r"unesco\.(\d+)\.name", key)
        if not separator or not match:
            raise ValueError(f"{path}:{line_no}: malformed property")
        if match.group(1) in result:
            duplicates.add(match.group(1))
        result[match.group(1)] = value.strip()
    if duplicates:
        raise ValueError(f"{path}: duplicate UNESCO IDs: {sorted(duplicates)}")
    if any(not value for value in result.values()):
        raise ValueError(f"{path}: blank localized name")
    return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    args = parser.parse_args()
    names = {locale: read_properties(I18N / f"{locale}.properties") for locale in LOCALES}
    expected = set(names["en"])
    if len(expected) != 1273:
        raise ValueError(f"Expected 1,273 English IDs, got {len(expected)}")
    for locale, values in names.items():
        missing = expected - set(values)
        extra = set(values) - expected
        if missing or extra:
            raise ValueError(f"{locale}: missing={sorted(missing)} extra={sorted(extra)}")

    args.output.parent.mkdir(parents=True, exist_ok=True)
    stats = {}
    reviewed_corrections = 0
    reviewed_regressions = 0
    with args.output.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.writer(stream, delimiter="\t", lineterminator="\n")
        writer.writerow(("locale", "unesco_id", "english_name", "localized_name", "audit_status"))
        for locale in LOCALES:
            same = descriptive = fragments = capitalization = encoding = lowercase_initial = 0
            for site_id in sorted(expected, key=int):
                english = names["en"][site_id]
                localized = names[locale][site_id]
                if locale == "en":
                    status = "canonical-english-source"
                elif site_id in EXPECTED_LOCALE_NAMES.get(locale, {}):
                    expected_label = EXPECTED_LOCALE_NAMES[locale][site_id]
                    if localized == expected_label:
                        reviewed_corrections += 1
                        status = "reviewed-locale-correction"
                    else:
                        reviewed_regressions += 1
                        status = "reviewed-locale-correction-regression"
                elif localized == english:
                    same += 1
                    if site_id in UNCHANGED_TITLE_EXEMPTIONS.get(locale, set()):
                        status = "unchanged-established-proper-name"
                    elif DESCRIPTIVE.search(english):
                        descriptive += 1
                        status = "unchanged-descriptive-title-review"
                    else:
                        status = "unchanged-name-review"
                elif ENGLISH_FRAGMENTS.search(localized):
                    fragments += 1
                    status = "possible-english-fragment-review"
                elif ENCODING_CORRUPTION.search(localized):
                    encoding += 1
                    status = "encoding-corruption-review"
                elif CAPITALIZATION_PATTERNS.get(locale) and CAPITALIZATION_PATTERNS[locale].search(localized):
                    capitalization += 1
                    status = "capitalization-review"
                elif locale != "en" and next((char for char in localized if char.isalpha()), "").islower() and site_id not in LOWERCASE_INITIAL_EXEMPTIONS.get(locale, set()):
                    lowercase_initial += 1
                    status = "lowercase-initial-review"
                else:
                    status = "localized-or-valid-local-form"
                writer.writerow((locale, site_id, english, localized, status))
            if locale != "en":
                stats[locale] = same, descriptive, fragments, capitalization, encoding, lowercase_initial

    print("locale,keys,same_as_english,descriptive_title_candidates,english_fragment_candidates,capitalization_candidates,encoding_corruption_candidates,lowercase_initial_candidates")
    for locale in LOCALES[1:]:
        same, descriptive, fragments, capitalization, encoding, lowercase_initial = stats[locale]
        print(f"{locale},1273,{same},{descriptive},{fragments},{capitalization},{encoding},{lowercase_initial}")
    print(f"audit_rows={len(LOCALES) * len(expected)}")
    print(f"reviewed_locale_corrections={reviewed_corrections}")
    print(f"reviewed_locale_regressions={reviewed_regressions}")
    print(f"output={args.output}")
    if reviewed_regressions:
        raise SystemExit(f"{reviewed_regressions} reviewed locale corrections have regressed")


if __name__ == "__main__":
    main()
