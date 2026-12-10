# UNESCO locale audit (PR #88)

**Audit date:** 2026-12-10  
**Audited branch:** `unesco-world-heritage-manifest`  
**Dataset:** UNESCO DataHub `whc001`  
**Scope:** every record in all seven locale files.

## Coverage and integrity

The audit compares all **8,911 locale/property cells** (1,273 UNESCO properties × 7 locales). Each locale contains exactly 1,273 unique, non-empty keys.

## Follow-up corrections

The earlier automated audit was too permissive. It checked structural completeness and a narrow set of English connector words, but it missed mixed-language geographic compounds and several sentence-case errors. The follow-up review compared the actual locale values against the English source, checked all values identical to English, and reviewed the newly surfaced capitalization cases. The earlier zero-candidate result should therefore be read as a limitation of the old patterns, not proof that every label had been editorially verified.

This follow-up changed **63 additional locale/property values** after the earlier audit, including the final official-name refinements below:

- Polish: replaced English geographic descriptors in the Bale, Rwenzori, Carlsbad, Mount Kenya, and Brimstone Hill titles; corrected the official spelling of `‘Uruq Bani Ma’arid`.
- German: corrected the Bale Mountains, Great Barrier Reef, Sinharaja Forest Reserve, Carlsbad Caverns, and Mount Kenya titles; corrected At-Turaif capitalization and the same Arabic place-name spelling.
- Spanish: corrected Sulaiman-Too spelling and sentence case in sacred-site names; corrected `‘Uruq Bani Ma’arid`.
- French and Italian: localized the descriptive name Glacier Bay while retaining the other proper geographic names.
- Portuguese: corrected the Sinharaja Forest Reserve title, Gyeongju spelling, Rideau Canal word order, the Ho dynasty citadel and Thang Long citadel titles, and sentence-style capitalization across archaeological, historic, botanical, industrial, and cultural-landscape names.

Examples include Polish *Park Narodowy Gór Rwenzori* and *Park Narodowy Jaskiń Carlsbad*; German *Großes Barriereriff* and *Sinharaja-Waldreservat*; Spanish *Montaña sagrada de Sulaiman-Too*; French *baie des Glaciers*; Italian *Baia dei Ghiacciai*; and Portuguese *Cidadela da dinastia Ho* and *Canal Rideau*.

The final targeted scan also found and corrected the Polish mixed-language title `Park Narodowy Mount Sanqingshan` to `Park Narodowy Góry Sanqingshan`, and corrected the German grammar in `Englisches Lake District` to `Der englische Lake District`. The generator and regression tests now preserve and guard these entries too.

The generator was updated alongside the locale files, so these changes survive regeneration. Curated overrides are counted dynamically in the generated metadata rather than maintained as a separate manually updated total.


## Deeper cross-locale corrections (2026-12-10)

A second, targeted pass examined every exact match with the English source and every remaining English connector candidate. It separated established endonyms and official proper names from untranslated descriptions. It corrected **34 additional locale values** across Polish, German, Italian and Portuguese:

- Polish: replaced English/Spanish forms with established Polish forms such as *Pafos*, *Babilon*, *Tyr* and *Efez*; localized the conjunction in the Twyfelfontein title; translated the Guanacaste description and the Talayotic Menorca descriptor.
- German: changed *Ephesus* to the standard German *Ephesos* and localized the conjunction in the Twyfelfontein title.
- Italian: corrected the conjunction in the Twyfelfontein title from *e* ("and") to *o* ("or").
- Portuguese: localized *Paphos*, *Babylon*, *Tyre*, *Ephesus*, *Talayotic Menorca*, *Twyfelfontein or*, and *Eisinga Planetarium in Franeker*. It also corrected sentence-style capitalization in generic descriptors (for example *Parques nacionais e estaduais de Redwood*, *Monumentos medievais do Kosovo*, and *Túmulos imperiais das dinastias Ming e Qing*).

Established proper names such as *New Lanark*, *Independence Hall*, *Tower of London*, *Robben Island*, *Canal du Midi* and *Writing-on-Stone / Áísínai’pi* remain unchanged where their form is a recognized endonym or official site name. They remain visible in the matrix for continued editorial review rather than being auto-translated.

The audit script now contains an explicit expected-value regression list for the reviewed corrections. The matrix uses `reviewed-locale-correction` for valid entries and `reviewed-locale-correction-regression` for a mismatch; the script exits unsuccessfully if any reviewed value regresses.

## Current heuristic results

| Locale | Keys | Same as English | Descriptive English candidates | English fragment candidates | Capitalization candidates | Encoding corruption candidates | Lowercase initial candidates |
|---|---:|---:|---:|---:|---:|---:|---:|
| pl | 1,273 | 82 | 0 | 0 | 0 | 0 | 0 |
| de | 1,273 | 86 | 0 | 0 | 0 | 0 | 0 |
| es | 1,273 | 58 | 0 | 0 | 0 | 0 | 0 |
| fr | 1,273 | 61 | 0 | 0 | 0 | 0 | 0 |
| it | 1,273 | 53 | 0 | 0 | 0 | 0 | 0 |
| pt | 1,273 | 88 | 0 | 0 | 0 | 0 | 0 |

The remaining “Same as English” entries are not automatically errors. They include official or established proper names such as *Independence Hall*, *Tower of London*, *Robben Island*, and *Canal du Midi*. In some languages, a proper name is conventionally retained rather than translated. The exact matches remain visible in the matrix for review; they are not certified by the heuristic as native-speaker-approved translations. The German *Great Barrier Reef* and Portuguese *Rideau Canal* are no longer left as English descriptive titles.

**The zeroes above describe only the current automated checks.** They do not prove that every translated title is idiomatic or independently verified against an authoritative native-language source. A manually curated catalogue still benefits from native-speaker review, especially for transliterated names and historical place names.

## Complete record-level audit matrix

`UNESCO_LOCALE_AUDIT.tsv` contains one row for every locale/property cell, with the UNESCO ID, English source title, stored localized title, and one audit status:

- `canonical-english-source`: canonical English title.
- `localized-or-valid-local-form`: non-English title with no detected issue under the current checks.
- `unchanged-descriptive-title-review`: title still identical to English and containing a descriptive phrase or geographic descriptor.
- `unchanged-name-review`: identical title without a detected descriptive phrase; may be a valid proper name, but remains reviewable.
- `unchanged-established-proper-name`: specifically documented unchanged proper name.
- `possible-english-fragment-review`: a non-identical localized title containing a known English connector or descriptive fragment.
- `capitalization-review`: known sentence-style capitalization pattern needing correction.
- `encoding-corruption-review`: known mojibake or invisible soft-hyphen signature.
- `lowercase-initial-review`: a localized title whose first alphabetic character is lowercase.

## Method and limitations

- UNESCO DataHub is authoritative for the catalogue and its English, French, and Spanish fields used by the generator.
- Italian prefers the licensed Unesco.cc Italian-name field. Polish, German, and Portuguese use available Wikidata labels, curated corrections, and conservative title-template fallbacks.
- The audit checks structure, exact-English descriptive phrases, known mixed-language fragments, known capitalization patterns, lowercase initials, and known encoding-corruption signatures across all 1,273 records in all seven locale files.
- This is a reproducible automated editorial screen, not a substitute for native-language review of every proper name or fact-checking every translation against official local-language sources. The remaining `unchanged-name-review` rows are intentionally visible for future editorial review.
- Curated translations and source-label rejection rules are stored in `scripts/sync-unesco-from-whc.py`, so regeneration preserves the corrections. No translation API runs during generation.

## Reproduce

```bash
python3 -I scripts/audit-unesco-locales.py
./gradlew -q verifyStaticDataPolicy
scripts/check.sh backend '*Unesco*'
```

Sources: [UNESCO DataHub dataset](https://data.unesco.org/explore/assets/whc001/), [UNESCO World Heritage List](https://whc.unesco.org/en/list/), [UNESCO DataHub schema](https://data.unesco.org/explore/dataset/whc001/information/).
