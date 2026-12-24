# Airport Briefing Research Records (`v1`)

This directory stores detailed, terminal-specific Airport Briefing records outside the 5-column TSV path scanned by `AirportKnowledgeCatalogue`.

- Normative standard: [`docs/product/TRAVEL_INTELLIGENCE.md`](../../../product/TRAVEL_INTELLIGENCE.md#airport-briefing-standard-detailed-records-research--ui-contract)
- Validator & reporter: `python3 scripts/validate_airport_briefing.py --report`
- Unit tests: `python3 -m unittest scripts/tests/test_airport_briefing_validator.py`
- Layout: `docs/research/airport-knowledge/v1/<shard>/<IATA>.json` (one UTF-8 JSON per physical airport)
- Production integration ticket: **TV-1198** (reads/packages these records without duplicating them into TSVs).
