# UNESCO World Heritage catalogue sources (TV-232)

The manifest is generated from UNESCO DataHub dataset **whc001 (World Heritage List)**. The source publisher is UNESCO, and the dataset is licensed **CC BY-SA 4.0**. UNESCO remains the authority for membership and official property identifiers.

## Current snapshot (2026-12-10)

- **1,273 official properties**, exactly matching the DataHub API `total_count`.
- **6,611 component points**, including existing Wikidata component points only where the official source has no usable component list.
- **53 multi-territory properties** (51 previous multi-country entries plus two serial/marine properties spanning distinct ISO territories).
- **Zero missing representative coordinates** in this snapshot.
- **Zero missing geographic territory attributions**. See the geographic override register below. UNESCO ID `148`, *Old City of Jerusalem and its Walls*, is assigned **PSE (State of Palestine)** as its geographic country. The property is in East Jerusalem. The UN and ICRC classify East Jerusalem as part of the occupied Palestinian territory. UNESCO's wording “Jerusalem (Site proposed by Jordan)” identifies the nominating State Party, not the property's geographic country; Jordan is therefore not used as the location country. This is a Tripventory geographic classification, not a claim that UNESCO itself assigns the property to PSE.
- **100 properties have no Wikidata Q-ID enrichment**. This does not affect their inclusion or official identity.
- All seven locale files contain exactly 1,273 unique, non-empty keys. English comes from UNESCO DataHub; French and Spanish prefer UNESCO's localized fields; Italian prefers the CC BY-SA 4.0 Unesco.cc names; Polish, German and Portuguese retain available Wikidata labels plus curated corrections. The generator contains **pl:672,de:287,es:44,fr:21,it:9,pt:549** curated locale overrides and **es:58,pt:92** reviewed per-record capitalization overrides. The full locale audit checks all 8,911 locale/property cells; see `docs/data/UNESCO_LOCALE_AUDIT.md` and `docs/data/UNESCO_LOCALE_AUDIT.tsv`.
- In this snapshot, labels that differ from English number **1,191 Polish, 1,187 German, 1,215 Spanish, 1,212 French, 1,220 Italian and 1,185 Portuguese**. This is a source/label difference count, not a perfect-translation score: unchanged toponyms and proper names may be correct in their original form. A second targeted editorial pass corrected **33 additional locale values**, including missing local exonyms, English conjunctions in compound names, the Portuguese Eisinga Planetarium title, and sentence-case inconsistencies. The current automated-screen results are in `docs/data/UNESCO_LOCALE_AUDIT.md`.

## UNESCO property categories (reviewed 2026-12-14)

The World Heritage Centre publishes separate official lists for [cultural](https://whc.unesco.org/en/list/?type=cultural), [natural](https://whc.unesco.org/en/list/?type=natural) and [mixed](https://whc.unesco.org/en/list/?type=mixed) properties. All 240 natural and 42 mixed titles were matched uniquely to the English names of this exact DataHub edition (normalizing punctuation, case and accents); the remaining 991 IDs match the official cultural total. Delisted entries are excluded from these active totals. The resulting explicit ID-to-kind mapping covers all 1,273 shipped properties. No name inference runs in the app. A UNESCO kind is independent of the attraction category and World Set memberships.

When refreshing the edition, review the official category lists again (including reclassifications of existing IDs) and update `unesco-kinds.tsv` alongside the inventory. The generator and loader reject missing, extra, duplicate or invalid category rows. The category edition is reviewed and pinned, not fetched at application startup. Keep the existing UNESCO attribution and licence notice with it.

## Files

| File | Content |
|---|---|
| `unesco-sites.tsv` | One row for every official UNESCO property: UNESCO ID, optional Wikidata Q-ID, representative latitude/longitude, current ISO alpha-3 territory codes or the explicit non-ISO KOSOVO map key, optional GeoNames city candidate and component-point count. |
| `unesco-kinds.tsv` | Official property kind (`CULTURAL`, `NATURAL`, `MIXED`) keyed by UNESCO ID; exact coverage of the inventory. |
| `unesco-components.tsv` | Component point references and coordinates published by the UNESCO source, with existing Wikidata component points retained only when the source has no usable component list for that property. |
| `unesco-i18n/{en,pl,de,es,fr,it,pt}.properties` | Names in seven locales. English uses UNESCO DataHub; French and Spanish prefer DataHub localized labels; Italian prefers Unesco.cc; Polish, German and Portuguese use available Wikidata labels plus curated corrections. Untranslated proper names retain the official English label. |
| `unesco-source.properties` | Dataset identifier, publisher, source URL, licence, attribution and exact record count for the generated snapshot. |

## Source and enrichment rules

- The generator paginates the public UNESCO DataHub Records API and fails if pagination does not retrieve every record in the API's reported `total_count`.
- UNESCO `id_no` is the canonical site key. The catalogue does not depend on a Wikidata `P757` mapping to include a property.
- `wikidata_id` is optional enrichment. A blank value means no matching Wikidata record was present in the previous mapping; it never removes the official UNESCO property.
- Country codes come first from DataHub `iso_codes`. If that field is empty, the generator may use the matching `stati_iso` country values from Unesco.cc's CC BY-SA 4.0 mirror; existing validated Tripventory ISO codes are the final fallback. Two-letter ISO codes are converted to Tripventory's alpha-3 territory codes. The location-based override `148:PSE` handles East Jerusalem because UNESCO's State Party label names the nominating party, not a geographic country. Every property must have at least one valid ISO alpha-3 location-territory code or the explicit curated KOSOVO map key; the generator fails instead of writing a blank.
- Representative coordinates come first from DataHub's `geo_point_2d` or supplied GeoJSON locator. The matching Unesco.cc coordinate is a fallback only. A point is a locator, not a property boundary.
- Component points use the source's `components_list`. Existing Wikidata component points are retained only when no usable source component list is present. Internal component references are stable and parent-scoped.
- For 1567rev, the official World Heritage Committee document [WHC/23/45.COM/8B, pp. 150–154](https://whc.unesco.org/archive/2023/whc23-45com-8B-en.pdf#page=151) provides all 139 component centre coordinates missing in DataHub. The numeric DMS values are converted to five decimal places, preserving the official numeric suffix; 1567rev-014's longitude uses 60 seconds, carried into the next minute. These are centre points from the 2023 nomination, not boundary polygons or verified entrance locations. The inscribed property's official page confirms 139 components. The document's publication does not independently establish a licence for visual assets; existing distribution review remains open.
- Missing representative coordinates may remain blank when the source has no valid point. Missing country attribution is a generation error and must be resolved through a documented, source-backed geographic mapping. Delisted and current properties are included according to the DataHub snapshot, rather than a Wikidata statement query.
- Name-source precedence is explicit: UNESCO DataHub for English and its French/Spanish labels; Unesco.cc's CC BY-SA 4.0 Italian name field; retained Wikidata labels for Polish, German and Portuguese; then a small, version-controlled correction map for known mistranslations or malformed labels. For Polish, German and Portuguese only, conservative exact-title rules translate simple constructions such as “City of…”, “Historic Centre/Town of…”, “... National Park”, “Fortress of…”, “Group of Monuments at…”, “Ruins of…” and “Archaeological Ensemble of…”, preserving the geographic name. Complex titles are not rewritten; legacy half-translated labels containing English connectors are discarded, and the full official English title is retained when no reliable translation rule applies. No external machine-translation service runs during the build.

## Geographic attribution review (2026-12-12)

UNESCO State Party information identifies nomination and treaty responsibility, not necessarily geographic travel territory. The following explicit overrides are preserved by the generator. These do not assert sovereign status, change the UNESCO ID or invent ISO assignments.

| UNESCO ID | Geographic key(s) | Reason |
| --- | --- | --- |
| [148](https://whc.unesco.org/en/list/148/) | `PSE` | East Jerusalem, existing documented geographic choice |
| [266](https://whc.unesco.org/en/list/266/) | `PRI` | Puerto Rico |
| [487](https://whc.unesco.org/en/list/487/) | `PCN` | Pitcairn Islands |
| [577](https://whc.unesco.org/en/list/577/) | `HMD` | Heard and McDonald Islands |
| [724](https://whc.unesco.org/en/list/724/) | `KOSOVO` | Kosovo, existing non-ISO travel lens |
| [740](https://whc.unesco.org/en/list/740/) | `SHN` | Gough and Inaccessible Islands, Saint Helena, Ascension and Tristan da Cunha ISO territory |
| [819](https://whc.unesco.org/en/list/819/) | `CUW` | Curaçao |
| [983](https://whc.unesco.org/en/list/983/) | `BMU` | Bermuda |
| [1110](https://whc.unesco.org/en/list/1110/) | `MAC` | Macao |
| [1115](https://whc.unesco.org/en/list/1115/) | `NCL` | New Caledonia |
| [1149](https://whc.unesco.org/en/list/1149/) | `GRL` | Greenland |
| [1306](https://whc.unesco.org/en/list/1306/) | `AUS|NFK` | Australian mainland/Tasmania and the Norfolk Island component Kingston and Arthur’s Vale |
| [1317](https://whc.unesco.org/en/list/1317/) | `REU` | Réunion |
| [1326](https://whc.unesco.org/en/list/1326/) | `USA|UMI` | Hawaiian islands and Midway Atoll (US Minor Outlying Islands), within the inscribed 2010 marine monument |
| [1500](https://whc.unesco.org/en/list/1500/) | `GIB` | Gibraltar |
| [1529](https://whc.unesco.org/en/list/1529/) | `PYF` | French Polynesia |
| [1536](https://whc.unesco.org/en/list/1536/) | `GRL` | Greenland |
| [1557](https://whc.unesco.org/en/list/1557/) | `GRL` | Greenland |
| [1603](https://whc.unesco.org/en/list/1603/) | `ATF` | French Southern Territories |
| [1657](https://whc.unesco.org/en/list/1657/) | `MTQ` | Martinique |
| [1707](https://whc.unesco.org/en/list/1707/) | `PYF` | French Polynesia |

For the serial/marine exceptions, see the [official component list for Australian Convict Sites](https://whc.unesco.org/en/list/1306/maps/) and the [US monument UNESCO nomination and visitation policy](https://www.papahanaumokuakea.gov/management/wh_faq.html). Existing explicit country-side selection applies to properties spanning several territories; one property remains one UNESCO collectible. No historical visit is rewritten by the catalogue update.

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

The live verification compares each pinned reference's `unesco_kind` to the official DataHub `category` field, not just totals or reference coverage. Missing source categories and existing-ID reclassifications fail the check and require a reviewed edition update.
