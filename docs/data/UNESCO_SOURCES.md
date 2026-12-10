# UNESCO World Heritage catalogue sources (TV-232)

The manifest is generated from UNESCO DataHub dataset **whc001 (World Heritage List)**. The source publisher is UNESCO, and the dataset is licensed **CC BY-SA 4.0**. UNESCO remains the authority for membership and official property identifiers.

## Current snapshot (2026-12-10)

- **1,273 official properties**, exactly matching the DataHub API `total_count`.
- **6,472 component points**, including existing Wikidata component points only where the official source has no usable component list.
- **51 transboundary properties**.
- **Zero missing representative coordinates** in this snapshot.
- **Zero missing country attributions**. UNESCO ID `148`, *Old City of Jerusalem and its Walls*, is assigned **PSE (State of Palestine)** as its geographic country. The property is in East Jerusalem. The UN and ICRC classify East Jerusalem as part of the occupied Palestinian territory. UNESCO's wording “Jerusalem (Site proposed by Jordan)” identifies the nominating State Party, not the property's geographic country; Jordan is therefore not used as the location country. This is a Tripventory geographic classification, not a claim that UNESCO itself assigns the property to PSE.
- **100 properties have no Wikidata Q-ID enrichment**. This does not affect their inclusion or official identity.
- All seven locale files contain exactly 1,273 unique, non-empty keys. English comes from UNESCO DataHub; French and Spanish prefer UNESCO's localized fields; Italian prefers the CC BY-SA 4.0 Unesco.cc names; Polish, German and Portuguese retain available Wikidata labels plus curated corrections. The generator contains **pl:671,de:287,es:44,fr:21,it:9,pt:549** curated locale overrides and **es:58,pt:92** reviewed per-record capitalization overrides. The full locale audit checks all 8,911 locale/property cells; see `docs/data/UNESCO_LOCALE_AUDIT.md` and `docs/data/UNESCO_LOCALE_AUDIT.tsv`.
- In this snapshot, labels that differ from English number **1,191 Polish, 1,187 German, 1,215 Spanish, 1,212 French, 1,220 Italian and 1,185 Portuguese**. This is a source/label difference count, not a perfect-translation score: unchanged toponyms and proper names may be correct in their original form. A second targeted editorial pass corrected **33 additional locale values**, including missing local exonyms, English conjunctions in compound names, the Portuguese Eisinga Planetarium title, and sentence-case inconsistencies. The current automated-screen results are in `docs/data/UNESCO_LOCALE_AUDIT.md`.

## Files

| File | Content |
|---|---|
| `unesco-sites.tsv` | One row for every official UNESCO property: UNESCO ID, optional Wikidata Q-ID, representative latitude/longitude, current ISO alpha-3 country codes, optional GeoNames city candidate and component-point count. |
| `unesco-components.tsv` | Component point references and coordinates published by the UNESCO source, with existing Wikidata component points retained only when the source has no usable component list for that property. |
| `unesco-i18n/{en,pl,de,es,fr,it,pt}.properties` | Names in seven locales. English uses UNESCO DataHub; French and Spanish prefer DataHub localized labels; Italian prefers Unesco.cc; Polish, German and Portuguese use available Wikidata labels plus curated corrections. Untranslated proper names retain the official English label. |
| `unesco-source.properties` | Dataset identifier, publisher, source URL, licence, attribution and exact record count for the generated snapshot. |

## Source and enrichment rules

- The generator paginates the public UNESCO DataHub Records API and fails if pagination does not retrieve every record in the API's reported `total_count`.
- UNESCO `id_no` is the canonical site key. The catalogue does not depend on a Wikidata `P757` mapping to include a property.
- `wikidata_id` is optional enrichment. A blank value means no matching Wikidata record was present in the previous mapping; it never removes the official UNESCO property.
- Country codes come first from DataHub `iso_codes`. If that field is empty, the generator may use the matching `stati_iso` country values from Unesco.cc's CC BY-SA 4.0 mirror; existing validated Tripventory ISO codes are the final fallback. Two-letter ISO codes are converted to Tripventory's alpha-3 territory codes. The location-based override `148:PSE` handles East Jerusalem because UNESCO's State Party label names the nominating party, not a geographic country. Every property must have at least one valid ISO alpha-3 location-country code; the generator fails instead of writing a blank.
- Representative coordinates come first from DataHub's `geo_point_2d` or supplied GeoJSON locator. The matching Unesco.cc coordinate is a fallback only. A point is a locator, not a property boundary.
- Component points use the source's `components_list`. Existing Wikidata component points are retained only when no usable source component list is present. Internal component references are stable and parent-scoped.
- Missing representative coordinates may remain blank when the source has no valid point. Missing country attribution is a generation error and must be resolved through a documented, source-backed geographic mapping. Delisted and current properties are included according to the DataHub snapshot, rather than a Wikidata statement query.
- Name-source precedence is explicit: UNESCO DataHub for English and its French/Spanish labels; Unesco.cc's CC BY-SA 4.0 Italian name field; retained Wikidata labels for Polish, German and Portuguese; then a small, version-controlled correction map for known mistranslations or malformed labels. For Polish, German and Portuguese only, conservative exact-title rules translate simple constructions such as “City of…”, “Historic Centre/Town of…”, “... National Park”, “Fortress of…”, “Group of Monuments at…”, “Ruins of…” and “Archaeological Ensemble of…”, preserving the geographic name. Complex titles are not rewritten; legacy half-translated labels containing English connectors are discarded, and the full official English title is retained when no reliable translation rule applies. No external machine-translation service runs during the build.

## Reproducibility and licensing

Run:

```bash
python3 -I scripts/generate-unesco-manifest.py
python3 -I scripts/generate-unesco-manifest.py --cache-dir /tmp/unesco-cache
./gradlew -q verifyStaticDataPolicy && scripts/check.sh backend '*Unesco*'
```

The generated files are deterministic for the same source responses. The generator uses Python standard library only. Keep the UNESCO attribution and CC BY-SA 4.0 notice with this catalogue and with any adapted redistribution. Wikidata enrichment is CC0; Unesco.cc fallback fields are CC BY-SA 4.0. The original ticket assumed CC0 sources, so the share-alike terms for the committed catalogue and derived data need an owner licence decision (open); attribution is carried in `unesco-source.properties`.

The `Sync official UNESCO catalogue` workflow is manual (`workflow_dispatch`) and read-only: it regenerates the catalogue and fails if it differs from the committed files. It never commits, so refreshes go through a reviewed PR and CI runs on them.

Sources:
- UNESCO DataHub dataset and API: https://data.unesco.org/explore/assets/whc001/
- UNESCO World Heritage Centre master list: https://whc.unesco.org/en/list/
- UNESCO record 148 and its nomination note: https://whc.unesco.org/en/list/148/
- UNESCO record 148 map and State Party field: https://whc.unesco.org/en/list/148/maps/
- UN position on East Jerusalem as part of the Occupied Palestinian Territory: https://www.un.org/unispal/permanent-status-issues/
- ICRC position that the West Bank, including East Jerusalem, is occupied Palestinian territory: https://www.icrc.org/en/document/ihl-occupying-power-responsibilities-occupied-palestinian-territories
- UN Data country profile and ISO code for the State of Palestine: https://data.un.org/legacy/en/iso/ps.html
- Unesco.cc mirror (country/coordinate enrichment and Italian names, CC BY-SA 4.0): https://www.unesco.cc/en/world-heritage-observatory.htm

The importer into `geo_entity` / `place_detail` and the Explore UI remain follow-up work.
