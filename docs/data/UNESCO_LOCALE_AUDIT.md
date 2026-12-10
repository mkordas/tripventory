# UNESCO locale audit (PR #88)

**Audit date:** 2026-12-10  
**Audited branch:** `unesco-world-heritage-manifest`  
**Dataset:** UNESCO DataHub `whc001`  
**Scope:** every record in all seven locale files.

## Coverage and integrity

The audit compares all **8,911 locale/property cells** (1,273 UNESCO properties × 7 locales). Each locale must have exactly 1,273 unique, non-empty keys.

## Corrections in this pass

The review found that the previous lexical audit under-reported English fallbacks: it excluded exact English matches before checking whether the title was descriptive, and its English-fragment vocabulary was too narrow. The generator and locale files have now been corrected together.

- Added **56 Polish**, **51 German**, **1 Spanish**, and **30 Portuguese** curated translations for descriptive titles that had remained in English.
- Corrected sentence-style capitalization patterns in **85 Spanish**, **135 Portuguese**, and **1 French** title occurrence(s).
- Added an explicit generator normalization step so those capitalization corrections persist after regeneration.
- Updated the reproducible locale audit to flag descriptive English titles, likely English fragments, and known capitalization regressions separately.
- Updated override counts: `pl:436,de:219,es:9,fr:2,it:1,pt:319`.

Examples fixed include Polish *Stare miasta Dżenne*, *Wenecja i jej laguna*, *Wielki Mur Chiński* and *Lumbini, miejsce narodzin Buddy*; German *Altstädte von Djenné*, *Bergfestungen Rajasthans* and *Freiheitsstatue*; Portuguese *Auschwitz-Birkenau. Campo alemão nazi de concentração e extermínio*, *Grande Muralha da China* and *Igrejas da Moldávia*; and Spanish *Nan Madol: centro ceremonial de Micronesia oriental*.

## Remaining editorial review

An identical English title is not automatically an error: established place names, indigenous names, and official proper names may legitimately remain unchanged. The updated audit deliberately reports descriptive-looking matches for manual review instead of hiding them.

The current candidate count is shown in the matrix and in the script output. These counts are **review queues, not a claim that every candidate is definitely mistranslated**. A native-language editorial pass is still needed for uncertain proper-name cases and for any title not covered by the curated corrections. This report does not certify every localized name as native-editor reviewed.

## Complete record-level audit matrix

`UNESCO_LOCALE_AUDIT.tsv` contains one row for every locale/property cell, with the UNESCO ID, English source title, stored localized title and audit status:

- `canonical-english-source`: canonical English title.
- `localized-or-valid-local-form`: non-English title without a detected warning.
- `unchanged-descriptive-title-review`: title still identical to English and containing a descriptive phrase or geographic descriptor.
- `unchanged-name-review`: identical title without a detected descriptive phrase; may be a valid proper name, but remains reviewable.
- `unchanged-established-proper-name`: specifically reviewed unchanged proper name, such as *Robben Island* in German and French.
- `possible-english-fragment-review`: a non-identical localized title containing common English connectors or descriptive phrases.
- `capitalization-review`: known sentence-style capitalization pattern needing correction.

## Method and limitations

- UNESCO DataHub is authoritative for the catalogue and its English, French and Spanish fields used by the generator.
- Italian prefers the licensed Unesco.cc Italian-name field. Polish, German and Portuguese use available Wikidata labels, curated corrections, and conservative title-template fallbacks.
- The audit is exhaustive for structure and applies explicit lexical/style heuristics. It is not a substitute for native-language review of every proper name.
- Curated translations are stored in `scripts/sync-unesco-from-whc.py`, so regeneration preserves them. No translation API runs during generation.

## Reproduce

```bash
python3 -I scripts/audit-unesco-locales.py
./gradlew -q verifyStaticDataPolicy
scripts/check.sh backend '*Unesco*'
```

Sources: [UNESCO DataHub dataset](https://data.unesco.org/explore/assets/whc001/), [UNESCO World Heritage List](https://whc.unesco.org/en/list/), [UNESCO DataHub schema](https://data.unesco.org/explore/dataset/whc001/information/).
