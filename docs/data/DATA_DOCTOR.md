# Tripventory Data Doctor

Run `python3 scripts/data-doctor.py` from the repository root. CI runs the same offline cross-catalogue audit before Gradle. `--json` emits stable finding codes and metrics; `--as-of YYYY-MM-DD` makes age reporting reproducible. `--strict` is an explicit release-readiness check and intentionally fails while evidence gaps remain. The tool does not update data, certify sources or change trophy rules. Existing dedicated coordinate and localization validators remain authoritative for their deeper checks.

Structural errors fail CI; review findings distinguish source/coverage debt from invalid data. Do not copy English into other locale packs, invent coordinates, or increase coverage by adding duplicate canonical entities just to make a quality report green.

## Source and release work register

| Area | Remaining work / acceptance evidence |
| --- | --- |
| Population | Per-territory observation year, definition (resident population vs seasonal presence), source URL/record, licence; reconcile composites and subunits; keep unknown distinct from zero. |
| Country rarity | Source comparable overnight international arrivals and purpose-of-trip breakdowns; label estimated/default shares; establish uncertainty bands before changing scoring. UN Tourism and national statistics are candidate sources, not blanket reuse permission. |
| Safety | Per-territory government advisories, publisher/date/coverage and methodology; no default safe rating; show snapshot date and link to current advice. Do not convert an unreviewed country into a safe one. |
| Airport passengers | Stable airport ID + measurement year + publisher + statistic definition (enplanements vs total terminal passengers) and coverage; do not map retired/reused codes blindly. FAA methodology: https://www.faa.gov/airports/planning_capacity/passenger_allcargo_stats/passenger/collection. Refresh and verify outliers before revising rarity. |
| Historic airports | Match source-specific IDs in the pinned OurAirports dump, add source-backed missing airports/lineages and dated closures; preserve existing UUIDs and historical activity. Munich Riem closure: https://www.munich-airport.com/history-of-munich-airport-453566. |
| Aircraft and airlines | Obtain permitted authoritative type and operator sources, distinguish production/delivery/active fleet, historical code holdings/brands/operating entities, ensure stable IDs across corrections. No inferred production totals or start years. |
| World Icons | Complete the 250-place editorial collection, maintaining stable canonical identities and reviewed coordinates, descriptions and eligibility. Preserve already approved trophy thresholds; show available collection size separately from long-term goal. |
| World Sets | Verify all primary coordinates/elevations and attribution roles; reconcile islands vs archipelagos, parks vs nature reserves using separate feature type and collection membership; choose editorial additions deliberately. |
| Cities and capitals | Resolve all records against pinned GeoNames IDs and aliases, not fuzzy matches. GNQ changed to Ciudad de la Paz per Decree-Law 1/2026, GeoNames 12226438. Keep the 195 national-capital list distinct from the UN-193 trophy. |
| UNESCO | Complete explicit CC BY-SA distribution decision, retain notices, review mappings for equivalence not mere proximity, monitor additions/removals/changes. |
| Attraction achievements | Independently source all subachievement coordinates and point roles (including Badwater Basin); non-point experiences can remain unlocated. |
| Localization | Translate remaining actual descriptions in all six non-English locales; independently review names and terminology. Missing descriptions remain explicit review findings, not duplicate English. |
| Geography and map | Verify boundary attribution against versioned permitted geometry; ensure separate display, sovereignty and travel-count semantics; validate imported canonical relationships and runtime API coverage in PostGIS. |

Release readiness requires the strict audit plus the dedicated coordinate provenance validator with verification required, source review, full build and real import verification. An offline structural pass is not equivalent to factual certification.
