# Data sources, licences and attribution register

This document is the human-readable register for external geographic, aviation, weather, map and catalogue data used by Tripventory. The machine-readable twin lives at `composeApp/src/commonMain/composeResources/files/legal/attributions.json`. Catalogue file headers are mapped to register IDs in `backend/src/main/resources/catalogue/data-source-header-refs.tsv` and validated by `scripts/check-data-sources.py`.

## UNESCO distribution

On 2026-12-31 the owner approved redistribution of the adapted World Heritage dataset under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) subject to verification of the deployed notices. The dataset combines UNESCO World Heritage Centre [whc001](https://data.unesco.org/explore/assets/whc001/) with Unesco.cc enrichment and Wikidata (CC0). Tripventory normalises labels, coordinates and country mappings. This notice covers the adapted dataset. Each independently licensed asset retains its own terms.

Keep `UNESCO_LICENSE_REVIEW` open until deployed credits, source and licence links, the change notice and ShareAlike terms are verified on each distribution surface. Record the revision and evidence before clearing the check. Web checks apply to /about, /pl/about, /methodology and /pl/methodology. Native distribution needs its own evidence.

Approved baseline sources are also listed in OD-06 (Wikidata, UNESCO coordinates/metadata, OurAirports, GeoNames).

## Catalogue header sources

| Register ID | Catalogue files (header refs) |
| --- | --- |
| `wikidata` | `airport-passengers.tsv`, `sets/unesco-sites.tsv` |
| `national_statistics` | `airport-passengers.tsv` |
| `eurostat` | `airport-passengers.tsv` |
| `aci_world` | `airport-passengers.tsv` |
| `geonames` | `country-classifications.properties` |
| `iso_3166_country_lists` | `country-classifications.properties` |
| `unesco_datahub` | `sets/unesco-sites.tsv`, `sets/unesco-kinds.tsv` |
| `unesco_cc` | `sets/unesco-sites.tsv` |

## Fetched at runtime (not bundled)

These sources are not named in catalogue headers but are included in the register because the app fetches them live.

| Register ID | Role |
| --- | --- |
| `geonames` | Full place gazetteer import (user device/server import runner) |
| `ourairports` | Airport CSV import for the world catalogue |
| `open_meteo` | Airport and flight weather summaries from public coordinates |
| `carto_osm` | Explore basemap tiles (with on-map attribution when enabled) |
| `openstreetmap_own_tiles` | Our own map files for countries saved offline |

## Register entries

### `wikidata`

- **Licence:** [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/)
- **URL:** https://www.wikidata.org/
- **Attribution:** Wikidata contributors
- **Where shown:** Airport passenger figures keyed as `wikidata-p3872-*` in `airport-passengers.tsv`; enrichment QIDs in the UNESCO snapshot. Provenance is surfaced on airport profiles when that source key is stored.

### `geonames`

- **Licence:** [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)
- **URL:** https://www.geonames.org/
- **Attribution:** GeoNames
- **Where shown:** Footer string `app.geo_credit` in all seven UI locales; README and `docs/data/GEONAMES.md`. Cities of the [offline atlas](../architecture/OFFLINE_ATLAS.md), which selects places above 2,000 people and changes some names to localized ones.

### `ourairports`

- **Licence:** Public Domain ([OurAirports data](https://ourairports.com/data/))
- **URL:** https://ourairports.com/data/
- **Attribution:** OurAirports (David Megginson)
- **Where shown:** Airports and runways of the [offline atlas](../architecture/OFFLINE_ATLAS.md). Canonical airport coordinates and facets imported via `OurAirportsImportService`; described in `docs/data/AIRPORT_INTELLIGENCE_SOURCES.md`. No dedicated in-app footer at this revision.

### `open_meteo`

- **Licence:** [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) ([Open-Meteo terms](https://open-meteo.com/en/terms))
- **URL:** https://open-meteo.com/
- **Attribution:** Open-Meteo
- **Where shown:** `airport.weather_privacy` and `flightd.weather_note` i18n strings before weather is loaded.

### `carto_osm`

- **Licence:** [CARTO Basemaps terms](https://carto.com/legal/basemaps); map data © OpenStreetMap contributors under [ODbL 1.0](https://www.openstreetmap.org/copyright)
- **URL:** https://carto.com/basemaps/
- **Attribution:** © OpenStreetMap contributors, © CARTO
- **Where shown:** Explore map attribution control (`explore-map-attribution`) when CARTO/OSM tiles are visible; qualified deployment rules in `docs/architecture/EXPLORE_MAP_DECISION.md`.

### `openstreetmap_own_tiles`

- **Licence:** map data © OpenStreetMap contributors under [ODbL 1.0](https://www.openstreetmap.org/copyright); the images are our own
- **URL:** https://www.openstreetmap.org/copyright, copied from a [Protomaps daily build](https://docs.protomaps.com/basemaps/downloads)
- **Attribution:** © OpenStreetMap contributors
- **Where shown:** Explore map attribution control (`explore-map-attribution`) while a saved country is on screen; see `scripts/map-tiles/README.md`.

### `unesco_datahub`

- **Licence:** [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) (dataset `whc001`)
- **URL:** https://data.unesco.org/explore/assets/whc001/
- **Attribution:** UNESCO World Heritage Centre via UNESCO DataHub
- **Where shown:** Bundled UNESCO catalogue under `catalogue/sets/unesco-*`; property names and categories in Explore and world collections.
- **Distribution:** See [UNESCO distribution](#unesco-distribution).

### `unesco_cc`

- **Licence:** [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)
- **URL:** https://www.unesco.cc/
- **Attribution:** Unesco.cc (enrichment only)
- **Where shown:** Documented in `sets/unesco-source.properties` as an enrichment source for geographic and Italian-name fields; not a substitute for whc001 attribution.

### `eurostat`

- **Licence:** [Eurostat reuse guidelines](https://ec.europa.eu/eurostat/help/hub/eurostat-visualisation-tools/data-reuse-guidelines) (acknowledge Eurostat as source)
- **URL:** https://ec.europa.eu/eurostat/
- **Attribution:** Source: Eurostat (localized via `airport.eurostat_attribution`)
- **Where shown:** Passenger rows in `airport-passengers.tsv` that cite `ec.europa.eu/eurostat` URLs; airport profile provenance when stored.

### `national_statistics`

- **Licence:** Varies per cited publisher (civil aviation authority, airport operator, transport ministry, national statistics office, etc.)
- **URL:** Each accepted figure must cite a direct report URL in `airport-passengers.tsv` `source` column (or an equivalent stored `passengers_source` on the airport row).
- **Attribution:** Use the publisher named in the cited report; UI uses `airport.passenger_data_source` with the stored provenance label or URL.
- **Where shown:** Airport profile passenger section with a link when a URL is stored.

### `iso_3166_country_lists`

- **Licence:** ISO 3166 and UN list terms for reference; Tripventory adds curated travel definitions on top.
- **URL:** https://www.iso.org/iso-3166-country-codes.html
- **Attribution:** ISO 3166-1; UN member and observer lists (see `country-classifications.properties` header)
- **Where shown:** Country counting definitions in settings; not third-party branding in the UI.

### `natural_earth`

- **Licence:** Public Domain ([Natural Earth terms](https://www.naturalearthdata.com/about/terms-of-use/))
- **URL:** https://www.naturalearthdata.com/
- **Attribution:** Natural Earth
- **Where shown:** README country-map note; simplified offline political boundaries in the visited-countries map; coasts and land borders in close pictures of the Travel film (`files/globe/coasts.bin`); coasts, waters, borders, regions, roads, railways, towns, peaks and names of the [offline atlas](../architecture/OFFLINE_ATLAS.md) (`files/atlas/vector`).

### `inter_font`

- **Licence:** [SIL Open Font License 1.1](https://scripts.sil.org/OFL)
- **URL:** https://rsms.me/inter/
- **Attribution:** Inter font by Rasmus Andersson
- **Where shown:** Bundled UI typography; full licence text in `docs/legal/INTER_FONT_LICENSE.txt`.

### `geist_font`

- **Licence:** [SIL Open Font License 1.1](https://scripts.sil.org/OFL)
- **URL:** https://github.com/vercel/geist-font
- **Attribution:** Copyright (c) 2023 Vercel, in collaboration with basement.studio
- **Where shown:** Large type of the Travel film (Geist Black, subset to Latin letters, digits and a few signs by `scripts/globe/build-film-font.py` from npm `geist@1.10.0`). The figures of "My year on the map" are its digit outlines (`YearMapDigits.kt`, written by `scripts/film/year-digits.py`); full licence text in `docs/legal/GEIST_FONT_LICENSE.txt`.

### `liberation_serif_font`

- **Licence:** [SIL Open Font License 1.1](https://scripts.sil.org/OFL)
- **URL:** https://github.com/liberationfonts/liberation-fonts
- **Attribution:** Digitized data copyright (c) 2010 Google Corporation. Copyright (c) 2012 Red Hat, Inc.
- **Where shown:** Airline names with serifs on drawn aircraft: outlines of the few letters used, taken from Liberation Serif Bold by `scripts/generate-aircraft-liveries.py`; full licence text in `docs/legal/LIBERATION_SERIF_FONT_LICENSE.txt`.

### `country_native_fonts`

- **Licence:** [SIL Open Font License 1.1](https://scripts.sil.org/OFL).
- **URLs:** https://github.com/googlei18n/noto-fonts and https://github.com/notofonts/noto-cjk.
- **Attribution:** Google Inc., Google LLC, Google Corporation; actual CJK font metadata credits © 2014-2021 Adobe (http://www.adobe.com/). Exact per-font copyright notices, source version/hash and subset hashes are recorded in `COUNTRY_NATIVE_FONTS.json`.
- **Where shown:** Country Profile native names/specimens/phrases; bundled `files/legal/country_native_fonts_license.txt` and `docs/legal/COUNTRY_NATIVE_FONTS_LICENSE.txt` carry the complete OFL and exact notices. Subsets have renamed families, use only static corpus glyphs, and are loaded on demand, not downloaded from an external provider.
- **Reproduction:** `python3 scripts/country_profile/build_native_fonts.py --check` with the documented pinned local Noto source files, fontTools 4.61.1 and HarfBuzz; normal CI checks the emitted asset hashes and complete corpus without installing fontTools.

## Maintenance

- When a catalogue header names a new upstream source, add a register row, a `### \`id\`` section here, and rows in `data-source-header-refs.tsv`, then run `python3 scripts/check-data-sources.py`.
- When the owner resolves `UNESCO_LICENSE_REVIEW`, update `releaseBlockers` in `attributions.json`, this document, and the data-doctor review item in the same change set (owner approval required).

### `aci_world`

- **Source:** [Airports Council International World Data Center](https://aci.aero/resources/data-center/).
- **Usage:** The airport-passenger catalogue header identifies ACI World among the publishers used for final figures. Preserve the exact source on each applicable row.
- **Rights:** Terms for the cited publication are not verified here. This register entry is not a licence determination or permission to redistribute.

### `google_translate`

- **Licence:** [Google Cloud Terms of Service](https://cloud.google.com/terms) and [Cloud Translation attribution](https://cloud.google.com/translate/attribution) / [HTML markup](https://cloud.google.com/translate/markup) requirements.
- **URL:** https://cloud.google.com/translate
- **Attribution:** Powered by Google Translate (official unaltered badge adjacent to automatic translations, linked to https://translate.google.com on web).
- **Where shown:** Shared `AttributedCatalogueTextView` for `GOOGLE`-translated offline catalogue entries, Settings → About disclosure and help, and `docs/i18n/CATALOGUE_TRANSLATION.md`. Human-authored and source-fallback copy is never attributed to Google.

### `noaa_etopo`

- **Licence:** Work of the United States government, not subject to copyright there. NOAA asks for a citation.
- **URL:** https://www.ncei.noaa.gov/products/etopo-global-relief-model
- **Attribution:** NOAA National Centers for Environmental Information, ETOPO 2022 15 Arc-Second Global Relief Model, doi:10.25921/fd45-gt74
- **Where shown:** Heights and depths behind the painted relief of the [offline atlas](../architecture/OFFLINE_ATLAS.md) (`files/atlas/relief`).

### `hydroatlas`

- **Licence:** [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) for the compendium and for the discharge column, per its technical documentation (section 4.1) and the sheet H01 of its catalogue. Read on 2027-01-01. HydroRIVERS itself has another licence with duties towards end users and is not used.
- **URL:** https://www.hydrosheds.org/hydroatlas
- **Attribution:** Linke et al. (2019), HydroATLAS v1.0, doi:10.1038/s41597-019-0300-6; river network: Lehner and Grill (2013); discharge: WaterGAP v2.2, Döll et al. (2003)
- **Where shown:** Widths of all rivers, the finer river network of Poland, the United Kingdom, Italy and Germany, and ten courses of the river collections in the [offline atlas](../architecture/OFFLINE_ATLAS.md) (`files/atlas/vector`). Changed: selected, smoothed, simplified, discharge turned into width.

### `nasa_earth_observatory`

- **Licence:** [NASA images and media usage guidelines](https://www.nasa.gov/nasa-brand-center/images-and-media/): NASA content, including texture maps for 3D models, is generally not subject to copyright in the United States. Factual use that does not imply endorsement needs no explicit permission; commercial use must not convey NASA's endorsement; NASA is to be credited. NASA does not call its imagery public domain, and its insignia is protected: none is bundled. Read on 2026-12-24; the owner should accept these terms before a commercial release.
- **URL:** https://science.nasa.gov/earth/earth-observatory/
- **Attribution:** NASA Earth Observatory (Blue Marble Next Generation: Reto Stöckli; Black Marble 2016: Joshua Stevens, Suomi NPP VIIRS data from Miguel Román, NASA GSFC)
- **Where shown:** Settings → About. Used by the optional Satellite and City lights styles of the 3D globe and by the Travel film, bundled as `files/globe/blue-marble.webp`, `files/globe/city-lights.webp` and `files/globe/lights/`. Originals, checksums and the rebuild script are recorded in [the globe engine document](../architecture/GLOBE_RENDERING_ENGINE.md#bundled-imagery). The relief of the [offline atlas](../architecture/OFFLINE_ATLAS.md) takes its green, dry and snow tones from Blue Marble (July 2004) and its city lights from Black Marble.

### `tripventory_vehicle_pictures`

- **Licence:** original work of Tripventory. `scripts/craft/render-craft.py` builds every shape from rounded overall dimensions and renders it with Blender, whose licence does not cover its output. No model, texture, logo or livery of anybody else is used.
- **URL:** none
- **Attribution:** none needed
- **Where shown:** Travel film, delivered by the web server from `server-assets/craft`.
