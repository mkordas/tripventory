# Experience candidate source boundaries

This page records the licensing and research boundaries for `scripts/bootstrap-experience-candidates.py`. The generator is staging-only and never writes to `backend/src/main/resources/catalogue/experience*`.

## Inputs

- **Bundled UNESCO set:** `catalogue/sets/unesco-sites.tsv` is generated from UNESCO DataHub `whc001` under CC BY-SA 4.0, with the official UNESCO category list used for `CULTURAL`, `NATURAL`, and `MIXED`. UNESCO IDs, coordinates, country codes, and official UNESCO property URLs may appear in an internal worksheet, but redistribution or production reuse of derived UNESCO content requires the open owner licence decision.
- **Curated World Sets:** reviewed set and standalone sight TSVs supply canonical `curated:<slug>` keys, category, rank, country, and coordinates. Existing `unesco-curated-map.tsv` mappings are explicit; the generator never matches by name or distance and never merges properties.
- **Wikidata JSON dumps:** only a pinned local file passed with `--wikidata` is read. Wikidata structured statements are CC0. The worksheet may copy `P856` official-website values and use `P625` only to fill missing coordinates. A missing `P856` remains blank; the generator never constructs a search URL.

## Verification boundaries

- A Wikidata website or coordinate is candidate metadata, not production Experience Intelligence. Before any shard is authored, a managing authority, national tourism board, ministry, or UNESCO WHC page must verify the operator fact.
- Operator websites and official publications are subject to their own terms. Manually verify primary facts; do not scrape, copy prose, or bypass technical restrictions.
- Copyrighted travel-guide content is prohibited as a source. Do not use AI to merge, deduplicate, or infer facts; worksheet rows are review queues only.
- UNESCO property URLs for mapped curated attractions are context only (`unesco_property_url`); they never close the narrower attraction’s `primary_source_missing` gate. Unmapped UNESCO properties use the same `LANDMARK` category as the canonical coverage validator and retain the separate UNESCO kind. Unmapped geography is explicitly `UNKNOWN`.
- The worksheet is deterministic: rows are ordered by continent/category priority, then rank and place key. The catalogue inputs are read-only, and the output path must be outside the catalogue root.
