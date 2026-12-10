#!/usr/bin/env python3
"""Audit every UNESCO localized label against the committed English catalogue.

Deterministic, dependency-free static audit. A lexical signal is not proof of
mistranslation: unchanged toponyms and established names may be correct.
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
    r"\b(?:national park|national historic site|historic(?:al)?|old town|old city|"
    r"historic centre|historic center|historic town|city of|ancient city|cathedral|"
    r"church|monastery|abbey|temple|cave|caves|ruins|archaeological|cultural landscape|"
    r"landscape|fortress|fortifications|palace|bridge|mountain|island|forest|river|lake|"
    r"valley|natural reserve|nature reserve|sanctuary|national monument|site of|group of|"
    r"monuments|historic sites|historic areas|park|reserve|complex|mosque|basilica|"
    r"theatre|theater|aqueduct|cemetery|cemeteries|settlement|town of|village of|city and|"
    r"medina of|walls of|archipelago|garden|gardens|opera house)\b",
    re.IGNORECASE,
)
# These unchanged strings are established proper names in both locales.
# Keep the lexical audit from misclassifying them as untranslated descriptive titles.
UNCHANGED_TITLE_EXEMPTIONS = {"de": {"916"}, "fr": {"916"}}

ENGLISH_FRAGMENTS = re.compile(
    r"\b(?:and|the|of|with|from|including|its)\b|\b(?:national park|national historic site|"
    r"historic centre|historic center|archaeological site|old city|old town|ancient city|"
    r"bird sanctuary)\b",
    re.IGNORECASE,
)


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
    with args.output.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.writer(stream, delimiter="\t", lineterminator="\n")
        writer.writerow(("locale", "unesco_id", "english_name", "localized_name", "audit_status"))
        for locale in LOCALES:
            same = descriptive = fragments = 0
            for site_id in sorted(expected, key=int):
                english = names["en"][site_id]
                localized = names[locale][site_id]
                if locale == "en":
                    status = "canonical-english-source"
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
                else:
                    status = "localized-or-valid-local-form"
                writer.writerow((locale, site_id, english, localized, status))
            if locale != "en":
                stats[locale] = same, descriptive, fragments

    print("locale,keys,same_as_english,descriptive_title_candidates,english_fragment_candidates")
    for locale in LOCALES[1:]:
        same, descriptive, fragments = stats[locale]
        print(f"{locale},1273,{same},{descriptive},{fragments}")
    print(f"audit_rows={len(LOCALES) * len(expected)}")
    print(f"output={args.output}")


if __name__ == "__main__":
    main()
