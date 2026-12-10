# UNESCO locale audit (PR #88)

**Audit date:** 2026-12-10  
**Audited branch:** `unesco-world-heritage-manifest`  
**Dataset:** UNESCO DataHub `whc001`  
**Scope:** every record in all seven locale files.

## Coverage and integrity

The audit compares all **8,911 locale/property cells** (1,273 UNESCO properties × 7 locales). Each locale contains exactly 1,273 unique, non-empty keys.

## Corrections in this pass

The previous audit was too permissive. It primarily checked key coverage and a narrow set of English connector words. It did not adequately detect descriptive English place names, mixed-language compounds, sentence-case problems, lowercase initial letters, or invisible soft-hyphen corruption. The current pass expanded those checks and synchronized the property files, generator, Kotlin regression tests, audit script, and full TSV matrix.

- Corrected **166 locale/property values** across Polish, German, Spanish, French, Italian, and Portuguese.
- Removed remaining descriptive English names or English tails found in the reviewed set, including `Chaco Culture`, `Chongoni Rock-Art Area`, `Upper Svaneti`, `Central Sikhote-Alin`, `Cocos Island`, `Rock Islands`, `Niah Caves`, `Kenozero Lake`, `Aldabra Atoll`, `East Rennell`, `Wadden Sea`, `Saloum Delta`, `China Danxia`, `Uvs Nuur Basin`, `Chief Roi Mata’s Domain`, `Joggins Fossil Cliffs`, `Sangha Trinational`, and the erroneous `World Heritage Site` suffix.
- Repaired seven Spanish labels containing invisible soft hyphens or corrupted accented characters.
- Corrected remaining lowercase-initial titles and Portuguese sentence-case constructions. Added regression checks for lowercase initials, with one documented German exception for the Arabic name `at-Turaif`. Added native-language geographic forms including `Morze Wattowe`, matching the Polish UNESCO Committee’s local title.
- Updated the generator so curated corrections survive regeneration. The generator now rejects legacy/source labels with known encoding-corruption signatures instead of reintroducing them.
- Current unique generator override counts: `pl:658,de:278,es:41,fr:19,it:5,pt:523`.

Examples of corrected titles include Polish *Morze Wattowe*, *Atol Aldabra*, *Delta Saloum*, *Danxia w Chinach*, and *Kotlina Uvs Nuur*; German *Aldabra-Atoll*, *Ost-Rennell*, *Fossilklippen von Joggins*, and *Uvs-Nuur-Becken*; Spanish *Línea de ferrocarril de Semmering* and *Palacios imperiales de las dinastías Ming y Qing en Beijing y Shenyang*; Portuguese *Atol de Aldabra*, *Domínio do chefe Roi Mata*, and *Bacia de Uvs Nuur*.

## Current heuristic results

| Locale | Keys | Same as English | Descriptive English candidates | English fragment candidates | Capitalization candidates | Encoding corruption candidates | Lowercase initial candidates |
|---|---:|---:|---:|---:|---:|---:|---:|
| pl | 1,273 | 89 | 0 | 0 | 0 | 0 | 0 |
| de | 1,273 | 88 | 0 | 0 | 0 | 0 | 0 |
| es | 1,273 | 57 | 0 | 0 | 0 | 0 | 0 |
| fr | 1,273 | 61 | 0 | 0 | 0 | 0 | 0 |
| it | 1,273 | 53 | 0 | 0 | 0 | 0 | 0 |
| pt | 1,273 | 96 | 0 | 0 | 0 | 0 | 0 |

**Important distinction:** “Same as English” is a review signal, not automatically a defect. The remaining identical entries include established place names, indigenous names, and official names that are commonly retained in their original form. The matrix leaves these visible as `unchanged-name-review`; it does **not** certify every one as a correct local-language form. Specifically retained unchanged names include *Tower of London* in Polish and German, *Great Barrier Reef* in German, and *Robben Island* in German and French. The numbers above report the current lexical/style heuristics, not native-speaker certification of every title.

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
- `lowercase-initial-review`: a localized title beginning with a lowercase letter without a documented exception.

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
