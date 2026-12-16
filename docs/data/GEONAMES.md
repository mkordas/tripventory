# GeoNames place catalogue

## Import order

Run `scripts/import-geonames.sh` before importing the OurAirports CSV. The airport importer resolves each municipality against canonical GeoNames cities within the same country. If the airport catalogue was imported first, re-run the OurAirports import after GeoNames is loaded so matching municipality links can be upgraded. The import also re-applies `catalogue/constituent-airport-rules.tsv`, linking airports of `GB`, `BQ`, `GG`, `SH` and `SJ` to their constituent unit (England, Saba, Svalbard, ...) so flight stays count it when its split category is on (TV-203).

## Source files

Tripventory imports three files from the official GeoNames export server:

- `allCountries.zip`: the full worldwide gazetteer. The importer keeps feature class `P` (populated places), rather than using `cities500.zip` or higher population-threshold subsets.
- `alternateNamesV2.zip`: language-tagged alternate names, preferred/short/colloquial/historic flags and optional year validity.
- `countryInfo.txt`: country/territory names, ISO codes and GeoNames country IDs.

The importer expects UTF-8 tab-delimited records inside the ZIP files. It streams data in batches and does not send source dumps through the public HTTP API. The download script stores the source files in `data/geonames/`, which is git-ignored and excluded from application builds.

## Identity and import behavior

A GeoNames `geonameid` is a source identifier, not the Tripventory primary key. Tripventory derives a stable UUID from the source identifier and stores the original value in `geo_entity_external_id`. Alternate name IDs are stored separately and upserted by their GeoNames external IDs. This means rerunning the import or loading a newer daily dump updates the same canonical entities and names rather than creating duplicate cities.

The importer currently brings in country containment relationships and city coordinates/population/admin1/admin2/time-zone metadata. It does not yet materialize the full administrative hierarchy (`admin1`/`admin2` region entities), national boundaries, attraction/UNESCO records or every political-status distinction. Country unit kinds use a small explicit ISO-code classification map; new or uncertain political cases default to `SOVEREIGN_STATE` pending review. Do not treat this heuristic as a legal geopolitical authority.

## Localization

One place is one canonical entity, regardless of how its name is written in another language. GeoNames alternate names are rows in `geo_entity_name`, with lower-case BCP-47-compatible language tags and source metadata. The `Accept-Language` parser respects q-values and selects, in order:

1. exact language/region tag (for example `pt-br`),
2. base language (`pt`),
3. English (`en`),
4. the canonical GeoNames name (English/default source name where no localized alias is available).

Search is language-independent: a name or alias can find the canonical entity even when the current UI locale is different. This avoids separate records for names such as `Kraków`, `Cracovia` and `Krakow`.

Android/iOS derive the locale from the platform; the browser reads `navigator.language`. The shared `App(languageTag = ...)` entry point accepts an override, and all current Ktor API clients send `Accept-Language`. API display values are localized for place/airport search, trip stops/country names, visits and collection members. Static UI copy, date/number formatting and the in-app language selector are already shipped as seven complete offline packs (`en`, `pl`, `de`, `es`, `fr`, `it`, `pt`); adding another GeoNames data language does not require a schema or app-code change when the alias already exists in the source dump.

## Distance semantics

Historical city legs use Haversine great-circle distance between primary GeoNames populated-place coordinates. This is a geometric estimate, not the road route, ferry itinerary or measured distance. Missing city coordinates are never replaced with an estimate. GPS recordings continue to calculate distance from the ordered GPS samples.

## Attribution and license

GeoNames data is licensed under Creative Commons Attribution 4.0 (CC BY 4.0). Credit GeoNames with a link/reference, for example:

> Place names and geographic reference data © GeoNames, https://www.geonames.org/, licensed under CC BY 4.0.

GeoNames states that its data is provided “as is”, without a warranty or representation of accuracy, timeliness or completeness. Tripventory displays the GeoNames attribution as a link in the shared application footer and must retain it in any redistribution of the derived catalogue.

Official references:

- https://www.geonames.org/export/
- https://download.geonames.org/export/dump/readme.txt
- https://creativecommons.org/licenses/by/4.0/
