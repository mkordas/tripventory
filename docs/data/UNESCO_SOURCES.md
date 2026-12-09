# UNESCO World Heritage catalogue sources (TV-232)

Generated, never hand-typed, by `scripts/generate-unesco-manifest.py` (Python stdlib only) from the Wikidata Query Service. Wikidata structured data is CC0. UNESCO identifiers (`P757`) are used as stable external references only.

## Files (`backend/src/main/resources/catalogue/sets/`)

| File | Content |
|---|---|
| `unesco-sites.tsv` | One row per inscribed property: `unesco_ref`, `wikidata_id`, `latitude`, `longitude`, `country_codes` (ISO alpha-3, `\|` separated; several = transboundary), `city_geonames_id`, `component_count`, `in_danger`. |
| `unesco-components.tsv` | One row per serial component point (`COMPONENT_POINT`): `unesco_ref`, `component_ref` (`<ref>-<nnn>`), `latitude`, `longitude`. |
| `unesco-i18n/{en,pl,de,es,fr,it,pt}.properties` | `unesco.<ref>.name=` localized labels (Wikidata label, English fallback; rare properties may lack a label). |

## Rules

- A property is included when Wikidata holds `P757` (digits only) and a current (not end-dated) `P1435 = World Heritage Site`.
- `country_codes` come from `P17`; when absent, from a 1-2 hop `P131` chain. Blank = honestly unknown (Tier E), never guessed. Transboundary sights keep every country; explicit country-side selection remains a user choice (OD-01).
- `city_geonames_id` is set only when `P131` points to a city/town/municipality-class item that carries a GeoNames id (`P1566`). It is a `WITHIN_CITY_BOUNDARY` *candidate* for the importer, resolved against canonical `CITY` entities; it never creates a city. City stats stay hidden for non-capital/non-Top-250 cities (OD-11).
- Properties without a main point fall back to their first component; blank when none exists.
- Output is sorted by numeric ref, so re-runs give a minimal diff.

## Regenerate

```bash
python3 -I scripts/generate-unesco-manifest.py            # live queries
python3 -I scripts/generate-unesco-manifest.py --cache-dir /tmp/unesco-cache   # reuse saved results
./gradlew -q verifyStaticDataPolicy && scripts/check.sh backend '*Unesco*'
```

Nothing here loads the catalogue into `geo_entity` or `place_detail` yet; that wiring and the Explore UI come with the World Sets / Explore tickets.
