# TV-233 coordinate provenance audit

**Audit date:** 2026-12-09  
**Audited revision:** PR branch after the source-match follow-up (see current PR head).  
**Result:** **PROVENANCE NOT VERIFIED**. The coordinates are syntactically valid and internally consistent, but their original sources cannot be reconstructed from the repository.

## Scope and reproducible checks

The five generated TSVs contain 299 rows and 296 distinct slugs after merging the overlapping Ban Gioc / Detian names into one cross-border attraction. Of these, two records (`denali`, `mauna-kea`) are `SOURCE_MATCHED`; zero have received final human `VERIFIED` sign-off and 294 remain `UNVERIFIED`:

| Set | Rows |
|---|---:|
| World Icons | 125 |
| Islands | 49 |
| National Parks | 32 |
| Peaks & Volcanoes | 48 |
| Waterfalls, Caves & Deserts | 45 |
| **Total** | **299** |

Three slugs occur in two sets: `iguazu-falls`, `victoria-falls`, and `matterhorn`. Each has matching coordinates across its set occurrences. Ban Gioc and Detian now use one canonical `detian-falls` record with CHN and VNM country membership, not two achievement targets. All 296 distinct slugs have latitude and longitude values; all values pass the generator's numeric latitude/longitude range checks; the source CRS/datum is not recorded. No different slugs share an identical coordinate pair.

These checks do **not** establish that a point identifies the intended feature, is inside its boundary, or has the right point semantics.

## Findings

1. **No row-level provenance exists.** Coordinates are embedded as literals in `scripts/generate-curated-nature-sets.py` (the `ICONS`, `ISLANDS`, `PARKS`, `PEAKS` and `WCD` tables). The generated TSV schema has no source identifier, source URL, source revision, precision/uncertainty, or coordinate-role field.
2. **The manifest does not identify an upstream source.** Its `source: TRIPVENTORY_CURATED_SIGHT` value identifies this application's catalogue, not the dataset or authority from which a coordinate was obtained. `reviewedAt` is not a per-record provenance record.
3. **The generator's checks are structural only.** It checks numeric parsing and latitude/longitude ranges, and checks that repeated slugs have matching coordinate/country values. It does not geocode names, compare with source features, test point-in-polygon, or validate whether a point is a summit, entrance, viewpoint, or representative point.
4. **Decimal places are not accuracy metadata.** Values written to four or five decimal places must not be interpreted as survey-grade coordinates. The generator itself calls them rounded editorial points.
5. **Area features need explicit semantics.** Parks, islands, bays and deserts are areas, not point features. A centroid, a point-on-surface, a visitor centre, and a conventional label point are different choices. Without recording which is intended, two apparently different coordinates can both be defensible while serving different product behaviour.

## Source assessment and recommended hierarchy

There is no single best global source for this catalogue. Select a source by feature type and jurisdiction; retain the exact record identifier, geometry/version and licence. A source may be authoritative for an official name without being authoritative for a visitor entrance or a feature's best map pin.

1. **Official national mapping agency or feature manager (primary choice).** Prefer the country's official gazetteer, topographic service, national park authority, heritage authority, or site manager. For U.S. natural features, USGS GNIS is a useful authority: it contains official geographic names and locations, with coordinates and feature information, and offers downloadable/queryable data refreshed every other month. GNIS does not cover every cultural landmark, and an official named-feature coordinate still needs to be checked against the point role needed by the app. [USGS GNIS overview](https://www.usgs.gov/faqs/what-geographic-names-information-system-gnis) · [GNIS downloads and update cadence](https://www.usgs.gov/us-board-on-geographic-names/download-gnis-data).
2. **UNESCO World Heritage List for matching properties only.** Its whc001 dataset contains site records and has downloadable geographic formats including GeoJSON and KML. The dataset is licensed CC BY-SA 4.0, so its attribution and share-alike obligations must be reviewed before incorporating it into Tripventory's distributed catalogue. It is not a global gazetteer for all 296 places. [UNESCO dataset information](https://data.unesco.org/explore/dataset/whc001/information/) · [UNESCO geographic exports and licence](https://data.unesco.org/explore/assets/whc001/export/).
3. **Wikidata as a global reconciliation index, not automatic ground truth.** Store the QID and the exact P625 statement. Preserve its precision and globe/datum metadata; the Wikidata coordinate datatype defines a precision parameter and assumes WGS84. Inspect the statement's references and rank, and reject or flag an unreferenced/ambiguous coordinate rather than treating a QID match as proof. [Wikidata geographic-coordinate datatype](https://www.wikidata.org/wiki/Help:Data_type/en).
4. **GeoNames as a broad fallback and cross-check.** GeoNames documents that its coordinates are WGS84 and its data is published under a Creative Commons Attribution licence. It aggregates more than 100 sources and permits community edits, so a GeoNames match is useful for reconciliation but should not be presented as a national survey authority. Keep the GeoNames feature ID and any discoverable upstream source information. [GeoNames data and source description](https://www.geonames.org/about.html) · [GeoNames data terms](https://www.geonames.org/export/).
5. **OpenStreetMap for detailed feature geometry, entrances and access points, subject to licence review.** Retain the OSM object type/ID, version or timestamp, relevant tags, and the exact geometry/point derivation. OSM data is ODbL and requires attribution; adaptations of the database can trigger share-alike obligations, so assess compatibility with Tripventory's distribution model before using it as a bulk source. Do not query public Nominatim as a batch geocoder: OSMF sets a maximum of one request per second, requires identification/attribution/caching, discourages periodic bulk geocoding and directs systematic data needs to extracts or other alternatives. [OSM copyright and ODbL attribution](https://www.openstreetmap.org/copyright) · [Nominatim usage policy](https://operations.osmfoundation.org/policies/nominatim/).

**Recommended policy:** prefer official source data for the final coordinate where available; use Wikidata and GeoNames to find candidate records and cross-check names; use OSM geometry only where its licence is acceptable and where it provides the required feature semantics. Record the licence per source record, not as one global licence for the whole catalogue. If a source has no usable licence or the rights are unclear, do not import its coordinate into the distributed dataset until resolved.

## First source match: Denali summit

The catalogue entry `denali` is `63.0692, -151.0070`. It matches **USGS GNIS Feature ID 1414314**:

- The GNIS record publishes the summit high-point coordinate `63.0692281, -151.0069913`. Rounded to the catalogue's four decimal places, this is exactly `63.0692, -151.0070`. The unrounded source point is approximately **3.16 m** from the catalogue point.
- USGS states that primary coordinates for features classified as summit, ridge and range are recorded at the highest point, and that GNIS geographic coordinates use NAD83. [GNIS coordinate semantics and datum](https://www.usgs.gov/us-board-on-geographic-names/what-geographic-names-information-system-gnis).
- The source record identifies feature ID 1414314 and currently displays the name **Mount McKinley**; it also records **Denali** as a prior official designation. The catalogue's English label remains Denali pending a separate product naming decision. [USGS GNIS feature 1414314](https://edits.nationalmap.gov/apps/gaz-domestic/public/search/names/1414314).
- Source CRS is recorded as EPSG:4269 (NAD83). The sidecar records EPSG:1188, “NAD83 to WGS 84 (1)”, as the stated operation, with 4 m published accuracy. The point comparison tolerance is 10 m to account for the operation accuracy and four-decimal catalogue rounding. [EPSG:1188 transformation](https://epsg.io/1188).
- USGS says data downloaded from The National Map is public domain and requests an agency acknowledgement. The sidecar stores that attribution and the licensing reference. [USGS National Map terms](https://www.usgs.gov/science/faqs/information-systems).

Both `denali` and `mauna-kea` are deliberately marked `SOURCE_MATCHED`, **not** `VERIFIED`: their official GNIS coordinate and the role of the point match, but they still need final human reviewer approval. Denali also has a current naming discrepancy that needs a product-owner decision. Mauna Kea's GNIS description explicitly notes a summit platform with multiple cinder cones, so the catalogue point is the named feature's official high point, not a claim that the mountain has one singular cone summit. These records exercise the pipeline without overstating approval.


## Candidate needing point-role review: Yosemite Falls

The catalogue currently stores `yosemite-falls` at `37.7563, -119.5966`. The USGS GNIS record for Yosemite Falls (Feature ID `252230`) publishes `37.7582583, -119.5951658`, approximately **251.6 m** away. The GNIS record classifies it as a waterfall but does not publish a specific landform point type for this coordinate. [USGS GNIS Yosemite Falls record](https://edits.nationalmap.gov/apps/gaz-domestic/public/summary/252230).

This is a **review flag, not proof that either coordinate is wrong**. The two points could represent different valid roles. NPS describes Yosemite Falls as upper fall, middle cascades and lower fall, and separately documents a Lower Yosemite Fall viewing area, so attraction, access and viewpoint coordinates are not interchangeable. [NPS Lower Yosemite Fall Viewing Area](https://www.nps.gov/places/000/yosemite-falls.htm). Until Tripventory defines and records the intended point role for waterfalls, keep the current point unchanged and leave this place `UNVERIFIED`. The catalogue should not use a broad tolerance to conceal this discrepancy.

## Candidate source disagreement: Mount St. Helens

The catalogue stores `mount-st-helens` at `46.1914, -122.1956`. USGS GNIS Feature ID `1525360` classifies Mount Saint Helens as a summit/high point and publishes `46.1911944, -122.1943855`, approximately **96.2 m** from the catalogue point. The GNIS record identifies its underlying source as a USGS 1:24,000 topographic map with distribution date 1981-12-31. [USGS GNIS Mount Saint Helens record](https://edits.nationalmap.gov/apps/gaz-domestic/public/search/names/1525360).

Unlike Yosemite Falls, this appears to be a genuine coordinate disagreement between two points both intended to represent the summit. The GNIS coordinate is an official historical gazetteer point, but its source is older and its coordinate precision/accuracy is not stated on the record. The sidecar keeps it as an `OUTSIDE_TOLERANCE` candidate. Do not move the catalogue point until it is compared with a newer official survey or elevation-derived summit point. This is a data-quality flag, not a confirmed error.

## Feature-level elevation mismatch: Death Valley

The `death-valley` record currently stores catalogue point `36.4623, -116.8672` and elevation `-86 m`. Two independent government records indicate that these fields may describe different places:

- NOAA NCEI station `USC00042319` is at `36.46263, -116.8672`, only **36.7 m** from the catalogue point, and its station metadata reports elevation **-59.1 m**. The NOAA GHCN-Daily map service declares its geographic reference system as NAD83. NCEI's general policy states NOAA-produced environmental data are public domain and that it is working to apply CC0, but the station page itself does not surface a record-level licence declaration; the sidecar records that limitation rather than asserting CC0 is confirmed for this station. [NOAA station detail](https://www.ncdc.noaa.gov/cdo-web/datasets/GHCND/stations/GHCND%3AUSC00042319/detail) · [NOAA GHCN map service CRS](https://gis.ncdc.noaa.gov/arcgis/rest/services/cdo/ghcnd/MapServer) · [NCEI data licensing policy](https://www.ncei.noaa.gov/archive).
- NPS locates a Badwater Basin ranger-talk site at `36.229805, -116.767413`, approximately **27.35 km** from the catalogue point. NPS identifies Badwater Basin as the lowest point in North America at **282 ft / 86 m below sea level**, matching the catalogue's `-86 m` value. [NPS Badwater Basin location](https://www.nps.gov/planyourvisit/event-details.htm?id=3F4F957C-0CF3-EDA5-4DF512A6E1726764) · [NPS Badwater Basin facts](https://www.nps.gov/deva/faqs.htm).

This strongly suggests the record may combine a representative/visitor-area coordinate near Furnace Creek with the feature's lowest elevation at Badwater Basin. It is not proof that the coordinate is wrong: a desert/valley can have an area-wide representative point and an extremal elevation. The domain contract for `elevation_m` must decide whether it means elevation at the stored point or a feature-level high/low extreme. Both candidate records and their source elevations are in the sidecar; no catalogue value was changed.

## Synchronization and catalogue-quality fixes

The implementation follow-up now:
- Rebuilds only `TRIPVENTORY_CURATED_SIGHT` country edges from the complete active multi-set catalogue. Stale country links are removed without touching GeoNames or user-managed relationships.
- Treats curated category and elevation as catalogue-owned fields, so a newly declared NULL clears an old curated value instead of preserving stale data.
- Removes stale source-owned locale aliases and replaces localized entry text as a complete per-entry snapshot.
- Deletes obsolete catalogue rows before reseeding and moves existing ranks above the incoming range, avoiding the unconditional unique-rank constraint during removals and reorderings. Empty sets are handled explicitly.
- Updates system collection metadata on conflict and fails fast if a collection code is already attached to a different deterministic ID.
- Requires explicit locale names. Unchanged proper names are declared in the translation override file; accidental English fallback is no longer accepted by the generator. Stale generated place keys are not carried forward.
- Canonicalizes Ban Gioc / Detian as one two-country feature. Its existing representative point remains unverified; this cleanup does not claim coordinate verification.

The remaining 294 unverified coordinates have deliberately not been promoted. Their source and point-role review remains a release-data task.

## Branch integration and CI follow-up

- Integrated `main` through commit `96d74b5d3fd308b72c63bf4770a6eab0ee2c2f11` (TV-243) with a two-parent merge commit. The merge also restores `docs/implementation/NEXT_BACKLOG.md` from the authoritative mainline version; the earlier feature branch snapshot had accidentally replaced that backlog with the agent context digest.
- The previous CI run exposed one assertion-message mismatch in `test_candidate_source_with_different_crs_requires_transform`. The validator's message now explicitly identifies the candidate source. The validation logic itself passed; 17 other tests passed.
- A fresh CI run on the merged head is required. Do not treat the previous partial run as green.

## Required provenance model before claiming verification

Keep provenance in the sidecar keyed by stable slug (so app-facing TSV columns need not change immediately). The validator requires each `SOURCE_MATCHED` and `VERIFIED` record to contain:

- source `system`, `featureId`, HTTPS `url`, `crs`, `retrievedAt`, and `derivation`;
- `license` with `name`, HTTPS `url`, `attribution`, and an explicit `shareAlike` boolean;
- `pointRole` (for example `SUMMIT`, `ENTRANCE`, `VIEWPOINT`, `FEATURE_POINT`, or `REPRESENTATIVE_POINT`);
- source coordinates and a positive `matchToleranceMeters`; the validator calculates the great-circle separation and rejects a point outside that tolerance. `precisionMeters` is optional and must be sourced, never inferred from decimal places;
- `matchedAt`, `matchedBy`, and a review note for `SOURCE_MATCHED`; `verifiedAt` and `reviewedBy` are required for `VERIFIED`.

For area features, record the source polygon/feature ID and derivation method (for example `POINT_ON_SURFACE` or `OFFICIAL_VISITOR_POINT`). Do not use a raw polygon centroid if it falls outside the feature. Retain the source licence and attribution separately for each record; do not assume all catalogue data shares one licence.

## Required follow-up validation

Before marking the coordinates verified:

1. Build the sidecar for all 296 distinct slugs; duplicates in multiple sets must reference one canonical coordinate record.
2. Check each point against the source feature geometry and expected country/territory coverage. For transboundary features, document whether the coordinate is simply a representative point or is intended to identify a specific access point.
3. Review the point role by category: summit for peaks, entrance/access point for caves, selected cascade/viewpoint for waterfalls, and documented representative point for large-area features.
4. Review outliers and ambiguous names manually; record deviations from source coordinates rather than silently replacing them.
5. Keep the CI sidecar validator green, and run `python3 scripts/validate-coordinate-provenance.py --require-verified` as a release gate. The **Coordinate provenance release gate** GitHub Actions workflow can be dispatched manually against the exact release ref and also runs for `v*` tag pushes. Do not publish until the gate passes. Review the source licence and point-role evidence before promoting any record to VERIFIED.

For `POINT_ON_SURFACE`, a VERIFIED or SOURCE_MATCHED record must store `source.geometry` with a HTTPS `url` for the exact geometry snapshot, source geometry `type` (`Polygon` or `MultiPolygon`), its 64-character `sha256` digest, and the fixed `method: POSTGIS_ST_POINTONSURFACE`. The source feature ID, URL, CRS and retrieval date identify the upstream feature and version context; the geometry URL and digest pin the exact input. This derivation must not use a point-coordinate/tolerance pair as a substitute for polygon evidence.

## Decision for PR #89

**Do not describe the current coordinate set as source-verified and do not silently rewrite values.** The current repository proves only that the coordinates are present, in range, and consistent across repeated slugs. The upstream provenance and feature-level correctness remain unverified. This audit therefore records a data-quality blocker/follow-up, not a pass.

## Repository guardrail added after the initial audit

The follow-up implementation adds:

- `scripts/data/coordinate-provenance.json`: one review record for each of the 296 canonical slugs, snapshotting the exact TSV latitude/longitude and elevation strings, elevation semantic review state, and World Set memberships; it also records explicitly unapproved candidate sources where a source was found but did not yet match or lacks point-role evidence. All 296 have explicit states: two `SOURCE_MATCHED` (Denali and Mauna Kea), zero `VERIFIED`, and 294 `UNVERIFIED`. Denali and Mauna Kea have matching external source records. Yosemite Falls has a separately stored, unapproved GNIS candidate record with a 251.6 m discrepancy (point-role ambiguity); Mount St. Helens has an official GNIS summit candidate 96.2 m away (historical-source disagreement). Both remain UNVERIFIED. No candidate has been promoted or used to silently rewrite a coordinate.
- `scripts/validate-coordinate-provenance.py`: a standard-library-only validator that checks exact slug coverage, stale coordinate and elevation snapshots, set memberships, numeric latitude/longitude range values, allowed verification states, required source/licence/CRS metadata for both matched and candidate sources, measured distance between matching source coordinates and catalogue points, and the validity of candidate-source URLs, coordinates, CRS transforms, licences, recorded candidate distances and finite optional source elevations, including both unresolved Yosemite Falls, Mount St. Helens and Death Valley records. It distinguishes `SOURCE_MATCHED` from final `VERIFIED` sign-off. It does not make network calls.
- `python3 scripts/validate-coordinate-provenance.py --require-verified`: strict release gate; intentionally fails while any record remains unverified.
- CI invokes the default validator and eighteen standard-library unit tests in the JVM verification job. This prevents new or changed catalogue coordinates from silently losing their review record, without falsely claiming the current records have authoritative provenance.

The PostGIS sync writes points using SRID 4326 (`ST_SetSRID(ST_Point(longitude, latitude), 4326)`). The sidecar's `targetCrs` records this storage target. Source CRS/datum and licence/attribution are retained per matched and candidate record. The validator requires per-record licence identity, a licence URL, attribution text, and an explicit share-alike flag for both source-matched and verified records. `--require-verified` fails while any record is unverified or only source-matched.
