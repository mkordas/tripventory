# UNESCO locale audit (PR #88)

**Audit date:** 2026-12-10  
**Audited branch:** `unesco-world-heritage-manifest`  
**Dataset:** UNESCO DataHub `whc001`  
**Scope:** every record in all seven locale files.

## Coverage and integrity

The audit compares all **8,911 locale/property cells** (1,273 UNESCO properties × 7 locales). Each locale contains exactly 1,273 unique, non-empty keys.

## Corrections in this pass

The deeper editorial review found shortcomings in the earlier audit: exact English matches were not tested as descriptions, several generic title constructions were missing from the lexical rules, and the capitalization regression used an incorrectly escaped word-boundary expression. The locale files, generator overrides, tests, and audit matrix have been updated together.

- Added **245 Polish**, **87 German**, **2 Spanish**, and **190 Portuguese** curated translations for descriptive titles that had remained in English.
- Corrected sentence-style capitalization patterns in **85 Spanish**, **135 Portuguese**, and **1 French** title occurrence.
- Added reviewed, record-specific sentence-case corrections for **58 Spanish** and **92 Portuguese** titles where generic nouns/adjectives had been capitalized mid-title. These exact title corrections are stored in the generator and recorded as `locale_capitalization_overrides=es:58,pt:92`.
- Added generator-side capitalization normalization for the audited Spanish, Portuguese, and French patterns, plus explicit per-record overrides for generic noun capitalization. Corrected seven Spanish labels with visibly corrupted character encoding, including `panorí¡mico`, `clí¡sicos`, `atlí¡ntico`, and `Louvií¨re`, and added a regression check for mojibake in all six non-English locale files.
- Added Kotlin regression checks for unchanged descriptive English titles, established proper-name exceptions, corrected titles, and sentence-style capitalization.
- Current generator override counts: `pl:625,de:255,es:10,fr:2,it:1,pt:479`.

Examples fixed include Polish *Stare miasta Dżenne*, *Wenecja i jej laguna*, *Wielki Mur Chiński*, *Dzika przyroda Tasmanii*, *Zamek Wartburg* and *Teatry Amazonii*; German *Altstädte von Djenné*, *Bergfestungen Rajasthans*, *Freiheitsstatue*, *Wattenmeer* and *Jongmyo-Schrein*; Portuguese *Auschwitz-Birkenau. Campo alemão nazi de concentração e extermínio*, *Grande Muralha da China*, *Mar de Wadden*, *Cidades antigas de Pyu* and *Getbol, planícies de maré coreanas*; Spanish *Nan Madol: centro ceremonial de Micronesia oriental* and *Teatros de la Amazonía*.

## Current heuristic results

| Locale | Keys | Same as English | Descriptive English candidates | English fragment candidates | Capitalization candidates | Encoding corruption candidates |
|---|---:|---:|---:|---:|---:|---:|
| pl | 1,273 | 103 | 0 | 0 | 0 | 0 |
| de | 1,273 | 100 | 0 | 0 | 0 | 0 |
| es | 1,273 | 57 | 0 | 0 | 0 | 0 |
| fr | 1,273 | 61 | 0 | 0 | 0 | 0 |
| it | 1,273 | 52 | 0 | 0 | 0 | 0 |
| pt | 1,273 | 106 | 0 | 0 | 0 | 0 |

Same-as-English is a review signal, not automatically a defect. The remaining unchanged titles include established place names, indigenous names, and official proper names. The audit explicitly treats *Tower of London* as an established proper name in Polish and German, *Robben Island* in German and French, and *Great Barrier Reef* in German. The numbers above report results from defined lexical/style heuristics, not a native-speaker certification of every name.

## Complete record-level audit matrix

`UNESCO_LOCALE_AUDIT.tsv` contains one row for every locale/property cell, with the UNESCO ID, English source title, stored localized title, and one audit status:

- `canonical-english-source`: canonical English title.
- `localized-or-valid-local-form`: non-English title without a detected warning.
- `unchanged-descriptive-title-review`: title still identical to English and containing a descriptive phrase or geographic descriptor.
- `unchanged-name-review`: identical title without a detected descriptive phrase; may be a valid proper name, but remains reviewable.
- `unchanged-established-proper-name`: specifically reviewed unchanged proper name, such as *Tower of London*, *Robben Island*, or *Great Barrier Reef*.
- `possible-english-fragment-review`: a non-identical localized title containing common English connectors or generic title fragments.
- `capitalization-review`: known sentence-style capitalization pattern needing correction.

## Method and limitations

- UNESCO DataHub is authoritative for the catalogue and its English, French, and Spanish fields used by the generator.
- Italian prefers the licensed Unesco.cc Italian-name field. Polish, German, and Portuguese use available Wikidata labels, curated corrections, and conservative title-template fallbacks.
- The audit is exhaustive for structure and applies explicit lexical/style and encoding-corruption heuristics. It checks all six non-English locale files for the currently known mojibake signatures (including `í¡`, `í¨`, `Ã`, `Â`, and replacement characters); the current matrix contains zero encoding-corruption candidates. It is not a substitute for native-language review of every proper name or for fact-checking every translation against official local-language sources.
- Curated translations are stored in `scripts/sync-unesco-from-whc.py`, so regeneration preserves them. No translation API runs during generation.

## Reproduce

```bash
python3 -I scripts/audit-unesco-locales.py
./gradlew -q verifyStaticDataPolicy
scripts/check.sh backend '*Unesco*'
```

Sources: [UNESCO DataHub dataset](https://data.unesco.org/explore/assets/whc001/), [UNESCO World Heritage List](https://whc.unesco.org/en/list/), [UNESCO DataHub schema](https://data.unesco.org/explore/dataset/whc001/information/).
