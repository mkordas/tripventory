# TV-1040-DATA: Airport Knowledge top-200 research

**Status:** EXTERNAL_DEPENDENCY (requires a web-capable agent)
**Parent:** TV-1040 (`docs/implementation/status/TV-1040.md`)
**Owner decision needed:** none. The method is fixed by TRAVEL_INTELLIGENCE.md "Airport Knowledge Engine".

## Scope
- Airports: the `anchors` shard (SIN, plus any further anchors) and the top shards `top-001-050`, `top-051-100`, `top-101-200`.
- Facts: the 16 codes in TRAVEL_INTELLIGENCE.md (lines 70-77). A fact is entered only when an official source states it.
- Sources: airport operators, civil aviation authorities, government publications. Each row needs an https URL and `verified_on` = the date the page was read.

## Done
- `anchors.tsv`: SIN `PAY_PER_USE_LOUNGE` = YES and `CITY_RAIL_LINK` = YES, from changiairport.com, verified 2026-12-20.
- The three top shards are header-only.

## Not entered, and why
- SIN `AIRSIDE_SLEEP_AREA`, `AIRSIDE_SHOWERS`: the official pages give 24-hour rest areas and shower facilities without an "airside" statement.
- SIN `OPEN_24H` (airport-wide), `CITY_RAIL_MIN`: not stated on the official pages (the rail page gives taxi time, not rail time).
- Every other airport: not researched. The session network allowlist contains no other airport operator or aviation authority.

## Why this is a dependency
Verified facts need the official pages to be opened. Search-engine snippets are not verified sources, so they cannot be used. Opening the pages requires unrestricted web access (or allowlisted operator and authority hosts) and a web-capable agent.

## Method for the web-capable agent
1. For each airport, open the operator's page for each fact. Quote the sentence that states it.
2. Enter a row only when the page states the fact. Otherwise leave it out (the absent row is the unknown state).
3. Record `source` = the exact page URL and `verified_on` = the read date.
4. Keep localized keys (`ARCHITECTURE`, `SIGNATURE_AMENITY`) out until the i18n files for their shard exist in all seven locales.
5. Run `scripts/check.sh backend '*AirportKnowledge*'` and CI after each batch.

## Acceptance (not yet satisfied)
- The top shards cover their airports with every fact the official sources state. Until then TV-1040's data acceptance remains open.
