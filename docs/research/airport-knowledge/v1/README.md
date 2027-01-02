# Airport Briefing Research Records (`v1`)

This directory stores detailed, terminal-specific Airport Briefing records outside the 5-column TSV path scanned by `AirportKnowledgeCatalogue`.

- Normative standard: [`docs/product/TRAVEL_INTELLIGENCE.md`](../../../product/TRAVEL_INTELLIGENCE.md#airport-briefing-standard-detailed-records-research--ui-contract)
- Validator & reporter: `python3 scripts/validate_airport_briefing.py --report`
- Scope manifest (`S = E ∪ G`, `|G| = 200`): `python3 scripts/verify_airport_scope.py --write --check`
- Legal lounge importer (dry-run / idempotent merge): `python3 scripts/import_lounge_catalogue.py --input <file.csv|file.json> --target <IATA.json> [--dry-run]`
- Backend deterministic packager (`<512 KB` shards): `python3 scripts/package_airport_briefings.py`
- Unit tests: `python3 -m unittest scripts/tests/test_airport_briefing_validator.py`
- Layout:
  - `docs/research/airport-knowledge/v1/<shard>/<IATA>.json` (one UTF-8 JSON per physical airport)
  - `docs/research/airport-knowledge/detail-only-identities.tsv` (detail-only airports without v1 TSV rows; strictly disjoint from runtime and withheld identities)
  - `docs/research/airport-knowledge/withheld-identities.tsv` (`BLOCKED`-only withheld identities such as `KBP`)
- Production integration ticket: **TV-1198** (reads/packages these records without duplicating them into TSVs).
