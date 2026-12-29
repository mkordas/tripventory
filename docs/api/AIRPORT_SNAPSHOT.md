# Airport snapshot API (`GET /api/v1/airports/snapshot`)

## Purpose

A complete, offline-usable copy of every airport that has a current IATA code, i.e. every airport that can be a flight endpoint. Clients download it once while online and refresh it only when the version changes. It is generated from the canonical PostGIS catalogue, so `geoEntityId` values are the canonical airport identities; it is never committed to git.

## Response

`200 OK` with `ETag: "<version>"` and `Cache-Control: no-cache`:

| Field | Meaning |
| --- | --- |
| `version` | First 16 hex characters of SHA-256 over every listed field of every airport. Any change to a listed airport, or an added/removed airport, changes it. Independent of row order. |
| `airports[].geoEntityId` | Canonical airport identity (UUID). Use it, never the IATA code, as the key. |
| `airports[].iataCode` / `icaoCode` | Current IATA code (always present) and ICAO code when known. |
| `airports[].name`, `cityName`, `countryName` | Language-neutral canonical names (not localized; localized names are out of scope for this stage). |
| `airports[].latitude`, `longitude`, `timeZoneId` | Coordinates and IANA zone; each may be `null` when the catalogue has no value. |
| `airports[].lifecycleStatus` | Catalogue lifecycle status; clients decide how to present non-active airports. |

Airports are ordered by IATA code, then by `geoEntityId`.

## Conditional requests

Send `If-None-Match: "<version>"` (weak `W/` form and `*` are accepted). If the version is unchanged the server answers `304 Not Modified` with no body and the client keeps its local copy. The snapshot is built on each request, so the check costs one catalogue read; there is no delta format yet, a changed version means downloading the full list again.

## Limits and notes

- Every airport with an IATA code is included whatever its `lifecycleStatus` (closed airports stay selectable for imported old flights); airports without a code stay in the catalogue but are not part of the offline set. Historical coverage and closure-date validation are tracked in TV-098.
- The payload is a few hundred KB compressed for ~9k airports; enable HTTP compression at the edge (CDN/proxy) for mobile networks.
- Browser calls use the existing `/api/**` CORS rules; `If-None-Match` is an allowed request header and a preflight test covers it.

## Client behaviour (stage 2)

- **Storage**: the snapshot is kept as compact tab-separated text in the existing key-value `OfflineCacheStorage`, split into chunks of at most ~100k characters (~1 MB total for ~9k airports, within the web ~5 MB budget). It is public reference data, so it is shared by all accounts. A save writes a complete new generation first and switches the manifest last; a checksum, row count and version are verified on load, and a missing or damaged copy is treated as absent. No local-database dependency was added; revisit when TV-089 needs richer queries.
- **No start-up cost**: nothing is read or parsed until the first offline airport search, and then on a background dispatcher. The index stays in memory.
- **Refresh**: 8 s after the screen is shown, once per run, bounded by a 90 s timeout, failing silently. Only a verified local copy's version is sent as `If-None-Match`, so a damaged copy is re-downloaded. A non-empty copy is never replaced by an empty snapshot; a client with no copy accepts one.
- **Use**: online search stays the source of truth; when it fails, the local copy answers (partial IATA/ICAO codes, city, name, country; Latin diacritics folded, other scripts match as typed).
- **Limits**: full download on change (no delta); canonical names only; offline flight capture is stages 3-4.

## Passenger figures (TV-099)

Each entry also carries nullable `annualPassengers` (long) and `passengersYear` (int), seeded from `backend/src/main/resources/catalogue/airport-passengers.tsv` (`iata<TAB>passengers<TAB>year<TAB>source`, header required, invalid rows fail startup). They are part of the version digest, so adding figures changes the version and clients re-download once. Local copies are stored as `TVAP2`; older `TVAP1` copies stay readable (no figures).

## Rarity tiers (TV-109)

The figures also drive a derived rarity label with the same six tiers as country rarity (Mythic below 10 k passengers a year, Legendary below 50 k, Epic below 250 k, Rare below 1 M, Uncommon below 5 M, Common from 5 M), computed on the client by `AirportRarity` and never stored or sent. An airport without a figure, or one that is not `ACTIVE`, has no tier. The shipped file comes from Wikidata P3872 (CC0): the latest year per airport, skipping 2020-2021 when another year exists, so years differ between airports.

## Rarity v2 and TVAP3 (TV-221)

Each entry also carries the server-computed `AirportRarityV2` result: `rarityTier` (`RarityTier` name or `null`), `isVaulted`, `aviationTraits` (sorted `AviationTrait` names) and `rarityExplanation` (`AirportRarityExplanation` code). Pipeline: Commercial Gate (`scheduled_service = false` -> no tier; unknown never gates) -> Passenger Base (v1 cut-offs) -> 150 km Hub Cap at `RARE` (`within_150km_major_hub = true`; unknown never caps) -> +1 Extremity Promotion (`HIGH_ELEVATION >= 2400 m`, `SHORT_RUNWAY <= 1000 m` longest open runway, `UNUSUAL_SURFACE`; `SPECIAL_APPROACH` is shown but never promotes; stops at Mythic). A `CLOSED` airport with a `vaulted_historic_tier` is `VAULTED` with that tier; other non-`ACTIVE` airports have no tier. Explanation codes: `NOT_COMMERCIAL`, `NO_PASSENGER_FIGURE`, `CLOSED_NOT_VAULTED`, `VAULTED_HISTORIC`, `PASSENGER_BASE`, `HUB_CAPPED`, `EXTREMITY_PROMOTED`, `HUB_CAPPED_EXTREMITY_PROMOTED`. The TV-220 facets are part of the version digest.

Local copies are stored as `TVAP3` (16 columns: the 12 of `TVAP2`, then tier, `1`/`0` vaulted flag, comma-joined traits, explanation). `TVAP2` and `TVAP1` copies stay readable with default rarity fields. The v1 `AirportRarity` enum is unchanged; the UI reads the v2 fields (TV-222) and falls back to v1 for older copies.

**Limit:** the hub cap uses proximity only; the same-landmass exemption (e.g. islands near a hub) needs a landmass dataset and is not applied yet.

## Published scores and TVAP5 (TV-1097)

Each entry carries nullable `score` (`PublishedSightScore`, the shape attraction cards use): the five criteria, competition rank, ordinal, rated-airport count, review date, methodology and cached public explanations with attribution. The response explicitly sets `publishedScoresAvailable: true` after reading that projection. Only with this marker does `null` or absent mean not rated in that catalogue copy; older responses default to unknown. No zero is ever sent for a missing score. Old clients ignore the field. Airport axes are WOW, Unique, Discover (stored in `significance`), Vibe and Comfort (stored in `experience`). The server reads all scores from `current_airport_score` in one query, and they are part of the version digest.

Local copies are stored as `TVAP5`: `TVAP4` plus one column holding the score as JSON, and a fourth header field (1/0) for server score coverage. Older copies, including unmarked TVAP5 preview copies, stay readable without a missing-score claim, but their version is not sent as `If-None-Match`, so the next refresh downloads and rewrites them. Catalogue score coverage is delivered together with the verified rows from the same indexed generation.
