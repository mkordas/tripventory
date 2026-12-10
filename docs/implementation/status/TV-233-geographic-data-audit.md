# TV-233 geographic data audit and resolution

**Audit date:** 2026-12-10  
**Resolved revision:** current PR branch after the geographic resolution follow-up.  
**Scope:** all five World Sets, deterministic generator input/output, coordinate provenance, primary-point roles, elevation semantics, and country-footprint interpretation.

## Executive result

The catalogue is structurally consistent and several high-impact geographic ambiguities have been resolved according to Tripventory's travel-collector purpose. It is **not globally source-verified yet**.

| Measure | Result |
|---|---:|
| World Set rows | 299 |
| Distinct attractions | 296 |
| Distinct ISO-3 codes used | 99 |
| Coordinate provenance records | 296 |
| Coordinate status: `SOURCE_MATCHED` | 4 |
| Coordinate status: `VERIFIED` | 0 |
| Coordinate status: `UNVERIFIED` | 292 |
| Attractions with an explicit primary-point role decision | 296 |
| Populated elevations | 69 |
| Null elevations | 227 |
| Elevations with a separate source record | 6 |

Set counts: World Icons 125, Islands 49, National Parks 32, Peaks & Volcanoes 48, Waterfalls/Caves/Deserts 45. World Icons is still a 125-entry phase, not a completed 250-entry set.

## Structural checks

1. All five manifest row counts match the generated TSV files: 299 rows and 296 unique slugs.
2. The only repeated slugs are `iguazu-falls`, `victoria-falls`, and `matterhorn`; each has identical coordinates and country membership wherever it appears.
3. All 296 unique attractions have numeric coordinates within legal latitude/longitude ranges; no two different slugs share an identical coordinate pair.
4. The 99 country codes used by the catalogue all exist in the canonical ISO-3166-1 territory catalogue.
5. The sidecar has exactly 296 records. Coordinate snapshots, elevation snapshots and set memberships reconcile with the TSV catalogue; no record is missing or stale.
6. The bundled Natural Earth 1:10m map geometry is a cartographic/offline map layer, not a point-accuracy authority. It is deliberately not used to auto-correct attraction countries or declare pin errors. Natural Earth describes its country layer as de-facto by default and provides alternate worldview/map-unit layers for different political/display needs. [Natural Earth Admin-0 countries](https://www.naturalearthdata.com/downloads/10m-cultural-vectors/10m-admin-0-countries/) · [Natural Earth worldview policy](https://www.naturalearthdata.com/about/disputed-boundaries-policy/).

The three repeated attractions are one canonical `ATTRACTION` each. Country memberships express the feature footprint; they do not have to match the one primary pin. OD-01 continues to require explicit side selection for confirmed visits to transboundary attractions.

## Primary-point role now defined for all 296 attractions

Every canonical attraction now has a `pointDecision`. Nine previously discussed edge cases have individual editorial/source-selected decisions; the remaining entries receive conservative category-based defaults: peaks use a summit/high-point role, volcanoes default to the principal summit/crater (with explicit representative-point exceptions for Hekla and Krakatau), islands/parks/deserts/canyons and area-like landmarks use a representative point, and point-like landmarks/waterfalls/caves use a named-feature point. These are **decisions about what the pin is intended to mean**, not geographic verification. The 292 `UNVERIFIED` coordinate records remain unverified until individual source matches and final sign-off are present.

## Product rule now locked: one useful pin, one well-defined elevation

See OD-12 and OD-13 in `docs/architecture/OWNER_DECISIONS.md`.

- The primary point is a travel-useful anchor: summit/high point for summit collectibles, public access point for visitor sites, named feature point for a named landform, or a documented representative point for a multi-part/large-area feature.
- Do not use a centroid automatically. Do not confuse a land-side visitor stop with a sea-cave entrance, an upper waterfall with the full waterfall, or a volcano-system centre with a summit.
- Elevation is independent metadata. A summit-oriented `PEAK`/`VOLCANO` stores the highest summit; other attractions store point elevation when supported; a deliberate geographic extreme may store feature minimum/maximum with an explicit semantic. Unknown or unsupported values remain unknown.
- The one pin must not be used to infer complete country membership. Country footprint remains a separate fact and follows OD-01 for visit propagation.
- Coordinate sources, elevation sources, point-role decisions and legal reuse status are stored separately. `SOURCE_MATCHED` is not `VERIFIED`.

## Decisions applied to disputed records

| Attraction | Decision applied | Evidence / remaining qualification |
|---|---|---|
| **Death Valley** | Pin moved from Furnace Creek to Badwater Basin visitor access: `36.2298, -116.7674`. `-86 m` is `FEATURE_MINIMUM`, not the old pin's elevation. | NPS identifies Badwater Basin as 282 ft / 86 m below sea level and describes it as the lowest point in North America. Its visitor page describes the walk onto the salt flat. [NPS geology](https://www.nps.gov/deva/learn/nature/geology.htm) · [NPS visit guide](https://home.nps.gov/thingstodo/visit-badwater-basin.htm). NPS event metadata is near the selected pin, but no coordinate datum is declared; coordinate status stays `UNVERIFIED`. NOAA station elevation near old Furnace Creek coordinates is not substituted for terrain elevation. |
| **Yosemite Falls** | Pin moved to GNIS's named-feature coordinate, rounded to `37.7583, -119.5952`. Role: `FEATURE_POINT`, not a scenic viewpoint. | USGS GNIS Feature 252230 is the official named feature, class Falls, feature code Waterfall; source position differs by about 5.5 m from the rounded catalogue point. [USGS GNIS Yosemite Falls](https://edits.nationalmap.gov/apps/gaz-domestic/public/summary/252230). NPS confirms the complete attraction contains upper fall, middle cascades and lower fall, and points visitors to Cook's Meadow / the western loop viewpoint for the full-height view. [NPS Yosemite Falls](https://www.nps.gov/places/000/yosemite-falls.htm) · [NPS Cook's Meadow](https://home.nps.gov/yose/planyourvisit/cooksmeadowtrail.htm). Coordinate status is `SOURCE_MATCHED`, pending final sign-off. |
| **Mount St. Helens** | Pin moved to `46.1912, -122.1944`, the GNIS High Point. Elevation changed to **2,539 m**. | GNIS Feature 1525360 explicitly classifies the feature as a summit and the point type as High Point; source position is about 1.3 m from the rounded pin. [USGS GNIS](https://edits.nationalmap.gov/apps/gaz-domestic/public/search/names/1525360). The current USGS volcano profile reports the 2009 lidar maximum at 2,539 m and explains that erosion/crater-wall collapse lowered the earlier 1982 survey height of 2,549.7 m. [USGS Mount St. Helens](https://www.usgs.gov/volcanoes/mount-st.-helens). Coordinate status is `SOURCE_MATCHED`; the elevation is sourced separately. |
| **Cotopaxi** | Kept **5,897 m** and classified it as `FEATURE_MAXIMUM`. Did not adopt the conflicting 5,911 m GVP number. | Ecuador's IG-EPN lists Cotopaxi at 5,897 m; an Ecuadorian geodetic comparison lists 5,897 m as the official cartographic value. [IG-EPN Cotopaxi](https://www2.igepn.edu.ec/sensores-sismicos-y-acusticos/content/9-cotopaxi) · [Ecuadorian height comparison](https://sirgas.ipgh.org/docs/Boletines/Bol24/69_Merizalde_et_al_2019_Alturas_cumbres_ecuatorianas.pdf#page=19). IG-EPN's latitude/longitude is a general volcano reference and is not substituted for the catalogue's more specific pin. |
| **Hekla** | Elevation updated from 1,491 m to **1,490 m**, `FEATURE_MAXIMUM`. Existing pin retained as a representative point, not claimed as a surveyed summit coordinate. | Icelandic Meteorological Office states that the Hekla central volcano rises to 1,490 m and is part of a 60 km fissure swarm. [IMO Hekla](https://en.vedur.is/volcanoes/about-volcanoes/hekla/). GVP's generic point is not used to replace the catalogue pin. |
| **Krakatau** | Kept **813 m** as `FEATURE_MAXIMUM` of the multi-island volcanic complex. The map pin remains a representative point near the central caldera/Anak Krakatau, not the Rakata summit. | Indonesia's Geological Agency describes Krakatau as a volcanic island group and identifies Rakata's 813 m summit separately from Anak Krakatau's lower cone. [Badan Geologi / ESDM catalogue](https://geologi.esdm.go.id/perpustakaan/?id=20553&keywords=&p=show_detail). The 813 m value is therefore not presented as the elevation of the representative pin. Rights status for reuse is `NOT_ASSESSED`; source is not treated as an open licence. |
| **Blue Grotto** | Kept the cave-feature point; did not move it to the Via Grotta Azzurra land-side GPS point. | The visitor page publishes GPS for Via Grotta Azzurra and separately describes the boat transfer to the grotto entrance. It is access evidence, not proof that the sea-cave coordinate is wrong. [Visitor access information](https://bluegrotto.org/plan-your-visit/). Point role is explicitly `FEATURE_POINT`; coordinate remains `UNVERIFIED`. |
| **Denali** | Kept the GNIS high point and recorded elevation as a separate `FEATURE_MAXIMUM` source record. | GNIS describes the high point at 20,310 ft; its current record reflects the 2025 federal naming change to Mount McKinley. The catalogue's 6,190 m value is taken from the NPS publication that explicitly gives the paired official value 20,310 ft / 6,190 m, not from converting feet independently. Tripventory retains the established Denali display name as an editorial/product naming choice. [USGS GNIS record](https://edits.nationalmap.gov/apps/gaz-domestic/public/gaz-record/1414314) · [NPS Denali reference](https://home.nps.gov/dena/learn/education/upload/The-High-One.pdf). |
| **Mauna Kea** | Kept the GNIS high-point coordinate. Did not promote 4,207 m to source-backed elevation. | GNIS describes a summit platform and gives the high point, but its old rounded 13,796 ft text does not exactly support the catalogue's 4,207 m. The point is `SOURCE_MATCHED`; the elevation remains `UNREVIEWED`. [USGS GNIS record](https://edits.nationalmap.gov/apps/gaz-domestic/public/gaz-record/366215). |

### Why GVP values were not copied wholesale

Smithsonian GVP is useful for scientific cross-checks, but its own terms invite non-commercial use and say other commercial uses require prior written permission. Tripventory is a freemium product with possible future paid features. We therefore do not bulk-import its website records into distributed app data without a rights determination. The database compilation and other material can have different intellectual-property status; source-specific rights must be checked. [GVP Terms of Use](https://volcano.si.edu/gvp_termsofuse.cfm).

## Provenance state after the changes

Coordinate state:
- **4 SOURCE_MATCHED:** Denali, Mauna Kea, Yosemite Falls, Mount St. Helens.
- **0 VERIFIED:** no final human reviewer sign-off has been recorded.
- **292 UNVERIFIED:** the repository still lacks sufficient accepted row-level coordinate evidence.

Separate elevation sources were added for six values: Death Valley, Denali, Mount St. Helens, Cotopaxi, Hekla and Krakatau. Mauna Kea's elevation remains unresolved; its coordinate source does not prove that the catalogue's 4,207 m is exact. The other populated elevations remain unreviewed, and unknown elevations remain NULL. Some source reuse rights (IG-EPN, IMO, ESDM) are explicitly `NOT_ASSESSED`; they are not represented as a blanket licence to redistribute.

## Required next work

1. Continue source-by-source matching for the remaining 292 coordinates, starting with features that are transboundary, area-like, volatile or have obvious visitor-access semantics.
2. For each unresolved record, choose the point role before searching for a coordinate: `SUMMIT`, `ENTRANCE`, `VIEWPOINT`, `ACCESS_POINT`, `FEATURE_POINT`, `REPRESENTATIVE_POINT`, or another justified role.
3. Verify other populated elevations independently. In particular, do not interpret a numeric elevation as a summit, minimum, or pin height unless a source says so.
4. Confirm record-level rights for non-U.S. national sources before shipping their copied values as bulk data.
5. Keep the release gate strict: do not publish until all coordinate records are independently `VERIFIED`.

## Implementation

- Updated `scripts/generate-curated-nature-sets.py` and the generated TSVs together; the generator remains the source of truth.
- Added separate `pointDecision` and `elevationSource` provenance objects.
- Extended `scripts/validate-coordinate-provenance.py` to validate editorial point roles, date and text completeness, elevation-source match, semantics and rights status. Added focused unit tests.
- No coordinate is marked `VERIFIED` merely because its source matched. The release gate remains unchanged and intentionally fails while any records are not fully reviewed.
