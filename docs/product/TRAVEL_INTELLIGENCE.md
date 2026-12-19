# Travel intelligence: experience guidance, airport knowledge, Airport Passport and Crown Jewels

Status: product contract from the TV-1000 reset (2026-12-19), approved on merge. The rating method lives in the [rating guide](../research/top-1000/RATING_GUIDE.md). Rarity and WOW stay independent, and rarity semantics are unchanged.

Rules shared by everything below:

- **Structured facts, never prose generated at read time.**
- **Every non-empty field has a source and a `verified_on` date.**
- **Unknown stays empty.** It is shown as nothing or "unknown", never as a default.
- **No AI writes facts.** Agents research and cite, and a reviewer merges.

## Experience Intelligence

Experience Intelligence is structured visit guidance for an attraction, keyed by its canonical attraction ID. It answers "when and how do I get the experience people come for?" Storage is a static TSV under `catalogue/experience/` of at most 512 KB (TV-1035).

| Field | Type | Meaning |
|---|---|---|
| `best_months` | month ranges, e.g. `4-5,9-10` | When the signature experience is most likely and conditions are best |
| `avoid_months` | month ranges | Closures, extreme heat, flooding, dry seasons that remove the experience |
| `best_time_of_day` | enum `OPENING`, `MORNING`, `MIDDAY`, `AFTERNOON`, `GOLDEN_HOUR`, `NIGHT`, `ANY` | When the experience is best, or crowds are lowest |
| `typical_duration_min` | integer range | On-site time for a typical visit |
| `signature_experience` | localized key | The moment people come for |
| `signature_conditions` | enum set `CLEAR_SKY`, `SUN_ANGLE`, `HIGH_WATER`, `LOW_WATER`, `SNOW`, `NIGHT_SKY`, `NONE` | What must be true for the moment to happen |
| `weather_sensitivity` | `LOW`, `MEDIUM`, `HIGH` | How often weather removes the experience |
| `crowd_sensitivity` | `LOW`, `MEDIUM`, `HIGH` | How much crowds degrade the experience |
| `reservation` | `NONE`, `RECOMMENDED`, `REQUIRED`, `GUIDED_ONLY` | Booking reality |
| `access` | enum set `STEPS`, `STEEP`, `ALTITUDE`, `BOAT`, `PERMIT`, `LONG_WALK`, `ROAD_ONLY` | Physical or administrative access |
| `detour_worthiness` | `DESTINATION`, `WORTH_A_DETOUR`, `IF_NEARBY`, `NICHE` | Whether to travel for it |
| `photo_tip` | localized key, optional | One factual tip, e.g. the light direction |
| `source`, `verified_on` | URL, date | One per non-empty field group |

The twelve calibration anchors in the rating guide carry the first evidence. Research batches follow the Top Sights collection order (TV-1036, TV-1037). The UI is one collapsed "Plan your visit" section on place detail (TV-1038). It is hidden when no verified field exists.

### Storage and API contract (TV-1035)

- **Files.** `backend/src/main/resources/catalogue/experience/experience.tsv`, UTF-8, tab-separated, with this exact header:
  `attraction_id	best_months	avoid_months	best_time_of_day	typical_duration_min	signature_experience	signature_conditions	weather_sensitivity	crowd_sensitivity	reservation	access	detour_worthiness	photo_tip	source	verified_on`
  Localized keys resolve in `catalogue/experience-i18n/<locale>.properties` in all seven locales, read with `Utf8Properties.parseStrict`.
- **Grammar.** Month ranges are `m-m` or `m`, comma-separated, months 1–12. A wrap such as `11-2` is allowed, and ranges must not overlap. `typical_duration_min` is `a-b` with `0 < a ≤ b ≤ 1440`. Enum sets are `|`-separated, sorted and unique. `source` is one or more `https://` URLs separated by `|`. `verified_on` is an ISO date that is not in the future.
- **Empty means unknown.** An empty cell is unknown and is never defaulted. A row needs `source` and `verified_on` as soon as any field is non-empty.
- **Loader.** `ExperienceCatalogue` validates at startup. It fails the build test on an unknown `attraction_id` (not an ACTIVE attraction), a duplicate ID, a bad grammar or enum, a missing locale key, or a file over 512 KB.
- **API.** `GET /api/v1/places/{id}/experience` returns `ExperienceGuideDto`, or `204` when no verified field exists. Every field in the DTO is nullable. `sourceUrls` and `verifiedOn` are always present. The DTO lives in `shared/api/ExperienceApiModels.kt`. The endpoint is public catalogue data, so it needs no user scope.
- **Staleness.** None for experience facts: seasons do not expire. A research batch re-verifies a row when its `verified_on` is more than 36 months old.

## Airport Knowledge Engine

The Airport Knowledge Engine stores structured facts per canonical airport entity (TV-1040). This supersedes the FP-05 de-prioritisation of lounge and shower information, by the owner's 2026-12-19 brief.

Every fact is tri-state (`YES`, `NO` or `UNKNOWN`) or a bounded value, each with a `source` and a `verified_on` date. A fact older than 24 months renders as unknown.

| Group | Facts |
|---|---|
| Transit | Airside transfer without immigration; transit visa required for most nationalities (`UNKNOWN` unless official); minimum connection time (minutes, official only) |
| Rest | Airside sleeping areas; transit hotel airside; showers airside; 24-hour terminal operation |
| Lounges | Number of airside lounges; pay-per-use lounge available |
| Getting there | Rail link to the city centre; typical rail time (minutes) |
| Highlights | Observation deck; notable architecture or art (localized key); signature amenity (localized key, e.g. Changi Jewel, landside) |
| Practical | Free Wi-Fi; drinking-water refill stations |

### Storage and API contract (TV-1040)

- **File.** `backend/src/main/resources/catalogue/airport-knowledge/airport-knowledge.tsv` in long format, one fact per row, with this exact header:
  `iata	fact	value	source	verified_on`
- **Fact codes and value types:**

  | Code | Type |
  |---|---|
  | `AIRSIDE_TRANSFER`, `TRANSIT_VISA_REQUIRED`, `AIRSIDE_SLEEP_AREA`, `AIRSIDE_TRANSIT_HOTEL`, `AIRSIDE_SHOWERS`, `OPEN_24H`, `PAY_PER_USE_LOUNGE`, `CITY_RAIL_LINK`, `OBSERVATION_DECK`, `FREE_WIFI`, `WATER_REFILL` | `YES` or `NO` |
  | `MIN_CONNECTION_MIN` | integer 10–360 |
  | `AIRSIDE_LOUNGES` | integer 0–200 |
  | `CITY_RAIL_MIN` | integer 1–240 |
  | `ARCHITECTURE`, `SIGNATURE_AMENITY` | localized key in `catalogue/airport-knowledge-i18n/<locale>.properties` |

- **Unknown is a missing row.** `UNKNOWN` is never written: an absent row is the unknown state.
- **Staleness at read time.** A fact whose `verified_on` is more than 24 months before the request date is returned as unknown, with `stale = true`. The clock is injected, so tests pin the date.
- **Loader.** `AirportKnowledgeCatalogue` fails the build test on an IATA code that resolves to no ACTIVE airport, a duplicate `(iata, fact)`, a value outside its type, a missing locale key, or a file over 512 KB.
- **API.** `GET /api/v1/airports/{iata}/knowledge` returns `AirportKnowledgeDto(facts: List<AirportFactDto>)`. Each fact carries `code`, `value`, `sourceUrls`, `verifiedOn` and `stale`. The DTO lives in `shared/api/AirportKnowledgeApiModels.kt`.

Sources are the airport operator, a civil-aviation authority or a government page. Agents enter them manually with a URL. OpenStreetMap-derived values need the ODbL handling recorded in the data-source register (TV-1008). Community contributions are deferred; there are no user edits in v1.

## Airport Passport

The airport card becomes a passport page (TV-1043). Its sections:

- **Stamp header:** code, name, rarity, first and latest visit.
- **Your visits by kind:** take-off, landing, transit, stay. Kinds with zero count are hidden.
- **Knowledge facts:** from the engine above.
- **Compact strip:** weather and local time.
- **Details disclosure:** time-zone ID and status.

The personal ordinal ("your 12th airport") appears only when every earlier flight has a date.

## Airport scores (TV-1033)

Airports use the rating guide's five keys and weights, read as an airport. The storage mirrors `sight_score` from TV-902 (PR #344) without changing it:

- **Table.** `V1033__airport_scores.sql` adds `airport_score(geo_entity_id PK → geo_entity, wow, uniqueness, significance, atmosphere, experience, rationale, source, reviewed_on, review_reference, repository_managed, weighted_total GENERATED)`. It uses the same checks and the same generated total as `sight_score`.
- **Ranking view.** `current_airport_score` ranks only ACTIVE `AIRPORT` entities. Airports never rank against attractions, and the attraction view is unchanged byte for byte.
- **Seeds.** `catalogue/approved-airport-score-seeds.tsv` uses the attraction seed header with `place_key = airport:<IATA>`. The seed runner adopts rows exactly as TV-902 adopts attraction seeds.
- **Read path.** `JdbcPublishedAirportScores` is read-only and returns `PublishedSightScore` (the shared DTO, reused) for airport entity cards.

## Crown Jewels

"Crown Jewels" is the working name of a fixed, curated airport edition. It is never called "Holy Grails". "Crown Jewels" is already the title of a Tower of London sub-achievement (`tower-of-london.crown-jewels`), so the user-facing label must name airports explicitly (for example "Airport Crown Jewels") in every locale. It is not a rarity tier and does not reuse rarity names.

- It is an edition, not a ranking. The membership list is versioned and frozen per edition, so collecting progress never shifts under the user.
- **Membership needs both gates.** Neither rarity alone nor experience alone is enough.
  1. **Genuine rarity.** The canonical AirportRarity v2 tier at edition freeze is RARE, EPIC, LEGENDARY or MYTHIC. Vaulted and closed airports are excluded, because nobody can collect them.
  2. **Exceptional experience.** The airport's v0.4 rating has `wow ≥ 800` and a total of at least 8.00. The `wow` bar keeps out airports that score only on uniqueness or history.
- **Examples:**
  - Singapore Changi (COMMON, total 8.24) is excluded. It is a superb airport, but not a rare one.
  - Lukla (RARE or rarer by extremity promotion, `wow` 880, total 8.34) qualifies.
  - A remote strip that is MYTHIC because of its tiny traffic but has `wow` 600 is excluded.
- Each member carries one cited reason for its experience (approach, setting, architecture or history) in the edition file.
- Size is at most 40. If fewer than 25 airports pass both gates, the edition ships smaller, and its size is shown honestly. The gates are never relaxed to fill slots.
- Two members from the same metropolitan area need separate reasons.
- No TP or rarity change follows from membership. Merging the curation PR is the owner's approval (TV-1044).
- The candidate pool and its ratings come from the airport rating roadmap in the [rating guide](../research/top-1000/RATING_GUIDE.md#worldwide-rating-roadmap) (TV-1045 to TV-1047).
