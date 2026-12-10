# UNESCO locale audit (PR #88)

**Audit date:** 2026-12-10  
**Audited branch:** `unesco-world-heritage-manifest`  
**Dataset:** UNESCO DataHub `whc001`  
**Scope:** every record in all seven locale files.

## Coverage and integrity

The audit compared all **8,911 locale/property cells** (1,273 UNESCO properties × 7 locales). Each locale has 1,273 unique, non-empty keys, with no missing IDs or duplicate keys.

| Locale | Keys | Same as English | Same-as-English descriptive-title candidates | Possible English-fragment candidates |
|---|---:|---:|---:|---:|
| en | 1,273 | 1,273 | — | — |
| pl | 1,273 | 348 | 0 | 0 |
| de | 1,273 | 187 | 0 | 0 |
| es | 1,273 | 59 | 0 | 0 |
| fr | 1,273 | 61 | 0 | 0 |
| it | 1,273 | 52 | 0 | 0 |
| pt | 1,273 | 296 | 0 | 0 |

**Interpretation:** same-as-English is a review signal, not proof of an error. Many UNESCO entries are proper names, indigenous names, or internationally established names that should remain unchanged. The descriptive-title candidates isolate entries where an English generic phrase (for example *Cathedral*, *National Park*, *Archaeological Site*, *Historic Centre*) remains untranslated. The established proper name *Robben Island* is deliberately retained in German and French and explicitly classified as `unchanged-established-proper-name`, not as an untranslated description. English-fragment candidates are labels that differ from English but retain common English connectors; this heuristic can produce false positives and requires context review.

## Corrections included in this pass

The PR's Polish, German, Spanish and Portuguese locale files were corrected, and the same changes were added to the generator's curated override map so they survive regeneration.

| Locale | Current curated overrides |
|---|---:|
| Polish | 380 |
| German | 168 |
| Spanish | 8 |
| French | 2 |
| Italian | 1 |
| Portuguese | 289 |

Examples include Polish *Historyczne centrum Krakowa*, *Puszcza Białowieska* and *Dzieła Antoniego Gaudíego*; German *Kölner Dom*, *Białowieża-Urwald* and *Wallfahrtskirche von Wies*; Portuguese *Catedral de Colônia*, *Mosteiro de Rila* and *Cidade Sagrada de Kandy*; Spanish *La Gran Barrera de Coral* and the completed Forts and Castles title.

## Complete record-level audit matrix

The companion file `UNESCO_LOCALE_AUDIT.tsv` contains one row for **every** locale/property cell, with the UNESCO ID, English title, stored localized title and a conservative audit status:

- `canonical-english-source`: the English source value.
- `localized-or-valid-local-form`: non-English label without a detected warning.
- `unchanged-descriptive-title-review`: non-English value equals an English title containing descriptive terms.
- `unchanged-name-review`: non-English value equals the English title but is not obviously descriptive.
- `unchanged-established-proper-name`: an unchanged name such as *Robben Island* is deliberately preserved as an established proper name.
- `possible-english-fragment-review`: a non-identical localized value contains common English connectors or generic title fragments.

These statuses are triage signals. They do not automatically classify a name as wrong. In particular, changing every unchanged title would corrupt legitimate names such as indigenous toponyms and internationally used property names.

## Source and method limits

- UNESCO DataHub is authoritative for the catalogue and its English, French and Spanish name fields used by the generator. The schema also exposes Russian, Arabic and Chinese name fields, which are not target locales in Tripventory's current seven-language set.
- Italian prefers the licensed Unesco.cc Italian-name field. Polish, German and Portuguese use available Wikidata labels, curated corrections and conservative title-template fallbacks.
- This is an exhaustive structural and lexical audit of the committed snapshot. It makes every value traceable, but it is **not** a claim that a native-language editor independently certified every one of the 8,911 labels.
- No machine-translation API was used. Curated names are stored in the generator so they survive regeneration.

## Reproduce

```bash
python3 -I scripts/audit-unesco-locales.py
./gradlew -q verifyStaticDataPolicy
scripts/check.sh backend '*Unesco*'
```

Sources: [UNESCO DataHub dataset](https://data.unesco.org/explore/assets/whc001/), [UNESCO World Heritage List](https://whc.unesco.org/en/list/), [UNESCO DataHub schema](https://data.unesco.org/explore/dataset/whc001/information/).
