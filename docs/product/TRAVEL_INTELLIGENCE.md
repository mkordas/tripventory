# Travel intelligence: experience guidance, airport knowledge, Airport Passport and Crown Jewels

Status: product contract from the TV-1000 reset (2026-12-19), approved on merge. The rating method lives in the [rating guide](../research/top-1000/RATING_GUIDE.md). Rarity and WOW stay independent, and rarity semantics are unchanged.

Rules shared by everything below:

- **Structured facts, never prose generated at read time.**
- **Every non-empty field has a source and a `verified_on` date.**
- **Unknown stays empty.** It is shown as nothing or "unknown", never as a default.
- **No AI writes facts.** Agents research and cite, and a reviewer merges.

## Experience Intelligence

Experience Intelligence is structured visit guidance for an attraction, keyed by its canonical attraction ID. It answers "when and how do I get the experience people come for?" Storage is static TSV shards under `catalogue/experience/`, each at most 512 KB (TV-1035).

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

The twelve calibration anchors in the rating guide carry the first evidence. Research batches follow the Top Sights collection order in batches of 60:

- 1–120: TV-1036, TV-1037
- 121–480: TV-1080 to TV-1085

Beyond 480, a new batch ticket is added only when the official ranking has more rated places than the covered range. The UI is one collapsed "Plan your visit" section on place detail (TV-1038). It is hidden when no verified field exists.

### Storage and API contract (TV-1035)

- **Files.** One shard per batch under `backend/src/main/resources/catalogue/experience/`: `anchors.tsv` from TV-1035, then one file per guide batch named after its lane (`top-001-060.tsv`, `top-061-120.tsv`, …). Each is UTF-8, tab-separated, with this exact header:
  `attraction_id	best_months	avoid_months	best_time_of_day	typical_duration_min	signature_experience	signature_conditions	weather_sensitivity	crowd_sensitivity	reservation	access	detour_worthiness	photo_tip	source	verified_on`
  Localized keys resolve in `catalogue/experience-i18n/<shard>/<locale>.properties`, one directory per shard with its own `translation-state.tsv`, in all seven locales, read with `Utf8Properties.parseStrict`. A batch therefore writes only its own files, and parallel batch PRs never touch the same file.
- **Grammar.** Month ranges are `m-m` or `m`, comma-separated, months 1–12. A wrap such as `11-2` is allowed, and ranges must not overlap. `typical_duration_min` is `a-b` with `0 < a ≤ b ≤ 1440`. Enum sets are `|`-separated, sorted and unique. `source` is one or more `https://` URLs separated by `|`. `verified_on` is an ISO date that is not in the future.
- **Empty means unknown.** An empty cell is unknown and is never defaulted. A row needs `source` and `verified_on` as soon as any field is non-empty.
- **Loader.** `ExperienceCatalogue` validates at startup. It reads every shard in file-name order. It fails the build test on an unknown `attraction_id` (not an ACTIVE attraction), an ID in two shards (naming both files), a key defined in two shard directories, a bad grammar or enum, a missing locale key, or a file over 512 KB.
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

- **Files.** One shard per batch under `backend/src/main/resources/catalogue/airport-knowledge/` (`anchors.tsv` from TV-1040, then `top-001-050.tsv`, `top-051-100.tsv` and `top-101-200.tsv`), in long format, one fact per row, each with this exact header:
  `iata	fact	value	source	verified_on`
- **Fact codes and value types:**

  | Code | Type |
  |---|---|
  | `AIRSIDE_TRANSFER`, `TRANSIT_VISA_REQUIRED`, `AIRSIDE_SLEEP_AREA`, `AIRSIDE_TRANSIT_HOTEL`, `AIRSIDE_SHOWERS`, `OPEN_24H`, `PAY_PER_USE_LOUNGE`, `CITY_RAIL_LINK`, `OBSERVATION_DECK`, `FREE_WIFI`, `WATER_REFILL` | `YES` or `NO` |
  | `MIN_CONNECTION_MIN` | integer 10–360 |
  | `AIRSIDE_LOUNGES` | integer 0–200 |
  | `CITY_RAIL_MIN` | integer 1–240 |
  | `ARCHITECTURE`, `SIGNATURE_AMENITY` | localized key in `catalogue/airport-knowledge-i18n/<shard>/<locale>.properties` |

- **Unknown is a missing row.** `UNKNOWN` is never written: an absent row is the unknown state.
- **Staleness at read time.** A fact whose `verified_on` is more than 24 months before the request date is returned as unknown, with `stale = true`. The clock is injected, so tests pin the date.
- **Loader.** `AirportKnowledgeCatalogue` reads every shard in file-name order. It fails the build test on an IATA code that resolves to no ACTIVE airport, a duplicate `(iata, fact)` within or across shards, a value outside its type, a missing locale key, or a file over 512 KB.
- **API.** `GET /api/v1/airports/{iata}/knowledge` returns `AirportKnowledgeDto(facts: List<AirportFactDto>)`. Each fact carries `code`, `value`, `sourceUrls`, `verifiedOn` and `stale`. The DTO lives in `shared/api/AirportKnowledgeApiModels.kt`.

Sources are the airport operator, a civil-aviation authority or a government page. Agents enter them manually with a URL. OpenStreetMap-derived values need the ODbL handling recorded in the data-source register (TV-1008). Community contributions are deferred; there are no user edits in v1.

## Airport Passport

The airport card becomes a passport page (TV-1043). It fixes defect D13, so it is a release item. It uses only data that exists at release; later sections plug into fixed slots and stay hidden until their data exists.

Sections, top to bottom:

| Slot | Content | Ticket | Hidden when |
|---|---|---|---|
| 1. Stamp header | IATA code as the stamp, name, the rarity chip (existing `RarityTier` accent), first and latest visit date | TV-1043 | never |
| 2. Your visits by kind | take-off, landing, transit and stay counts as explorable chips; a chip opens the matching flight list | TV-1043 | the kind's count is 0 |
| 3. Airport score | the shared score profile, with "No. 3 of 181 rated airports" | TV-1097 | not rated: one line, "Not rated yet" |
| 4. Crown Jewel | a badge with the member's cited reason | TV-1098 | not a member |
| 5. Knowledge facts | grouped as in the knowledge table above, with the source date in a disclosure | TV-1049 | no fresh fact |
| 6. Compact strip | weather and local time on one line | TV-1043 | the data is unavailable |
| 7. Details disclosure | time-zone ID, lifecycle status and coordinates | TV-1043 | never (collapsed) |

Layout rules:

- **Phone (< 600 dp).** One column. The stamp header is at most 30 % of the first viewport at 390 × 844.
- **Wide (≥ 840 dp).** Two columns: slots 1, 2 and 6 on the left, slots 3–5 on the right, and the details across the bottom.
- **Reference.** It reuses the Logbook timeline cards and the Quick Capture action list (design audit "Reusable references"). There is one accent, the rarity colour of the airport. Cards sit on `surfaceContainerLow`.
- **No ordinal by default.** The personal ordinal ("your 12th airport") appears only when every earlier flight has a date.
- **Raw identifiers stay out of the main view.** Raw time-zone IDs and "Active" never appear outside the details disclosure.

## Airport scores (TV-1033)

Airports use the rating guide's five keys and weights, read as an airport. The storage mirrors `sight_score` from TV-902 (PR #344) without changing it:

- **Table.** `V1033__airport_scores.sql` adds `airport_score(geo_entity_id PK → geo_entity, wow, uniqueness, significance, atmosphere, experience, rationale, source, reviewed_on, review_reference, repository_managed, weighted_total GENERATED)`. It uses the same checks and the same generated total as `sight_score`.
- **Ranking view.** `current_airport_score` ranks only ACTIVE `AIRPORT` entities. Airports never rank against attractions, and the attraction view is unchanged byte for byte.
- **Seeds.** `catalogue/approved-airport-score-seeds.tsv` uses the attraction seed header with `place_key = airport:<IATA>`. The seed runner adopts rows exactly as TV-902 adopts attraction seeds.
- **Read path.** `JdbcPublishedAirportScores` is read-only and returns `PublishedSightScore` (the shared DTO, reused) for airport entity cards.
- **One published source.** As for attractions (TV-1092), `current_airport_score` ranks only `repository_managed IS TRUE` rows, and the seed runner deletes repository rows that left the seed file in the same transaction. Nothing outside the seed file is published.
- **Publication.** TV-1096 writes the validated airport batches into the seed file in one commit, once every airport batch is complete. TV-1097 adds the score to the offline airport snapshot and the Airport Passport.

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
- **Product integration (TV-1098).** The frozen edition is bundled as `composeResources/files/catalogue/airport-crown-jewels-1.tsv` (`iata`, `reason_kind`). It becomes `AirportWorldSet.CROWN_JEWELS`, whose members are the listed airports that resolve in the offline airport snapshot. Progress uses the existing `AirportWorldSets.progress`, so it works offline and needs no new endpoint. Reasons are localized keys `airport_crown_jewels.1.<IATA>`. The set appears with the other airport sets and as slot 4 of the Airport Passport.

## Localized catalogue text

Catalogue text written by research agents (experience keys, airport knowledge keys, Crown Jewels reasons and world-sight names) follows one pipeline, so the catalogue grows without ever retranslating what has not changed. `scripts/i18n/catalogue_i18n.py` (TV-1079) implements it.

- **Small sets.** Translate around 20 simple source strings in all seven locales immediately in the feature PR, including short catalogue labels. Keep them outside automatic prefixes. A small shard of a large description corpus remains bulk.
- **English is the source for bulk descriptions.** Author EN by default. A unit may reserve PL or any other supported locale for editorial work. Use the [shared Google workflow](../i18n/CATALOGUE_TRANSLATION.md) for eligible public copy. Keep names and internal research outside machine translation.
- **Translation state.** `translation-state.tsv` sits in each translation unit: a `<catalogue>-i18n/` directory, or `<catalogue>-i18n/<shard>/` for sharded catalogues. Its columns are `key`, `locale`, `source_sha256`, `method` and `checked_on`. `method` is `AGENT`, `HUMAN` (a person checked it) `LEGACY` (existing text of unknown provenance) or `GOOGLE` (automatic, with additional `target_sha256` and `cache_id` columns in mixed units), and `source_sha256` is the hash of the English text that was translated.
- **Incremental updates.** `--plan` lists only the `(key, locale)` pairs that need work: the key is new, its English hash changed, or its locale row is missing. A changed English string re-translates that key alone. A deleted key is removed from every locale. Untouched keys are never re-translated, so a batch PR changes only its own keys.
- **Bulk translation.** Never use model tokens for bulk locale expansion. An authorized publisher populates the persistent Google cache for approved public text. Agents apply validated cache hits offline and review exceptions. Keep one authored source, separate human overrides and per-key provenance. A missing credential never authorizes invented translations or a bypass of locale checks.
- **Automated checks (`--check`, run by CI through `scripts/check-changed.sh` for changed i18n files):**
  - all seven locales hold the same keys, and every value is non-empty
  - `Utf8Properties.parseStrict` parses every file
  - placeholders (`{0}`, `{name}`) match the English text exactly
  - the length is between 0.5× and 2.0× the English length for texts over 20 characters, and within the field cap (signature texts 140 characters, names 80)
  - every term in `docs/i18n/glossary.tsv` is applied: proper names stay as written, and fixed terms use their approved translation. The glossary changes only in TV-1079 or in a PR of its own, never in a batch PR, so parallel batches never edit it.
  - no target text equals its English text when it has more than three words, unless the key is listed in its unit's `same-as-source.tsv`, which sits beside `translation-state.tsv`
  - the characters fit the locale's script, so no Cyrillic or CJK appears in a Latin-script locale by accident
  - every state row's hash matches the current English text
- **Sampled review.** The independent reviewer, from a different model family than the translator, reads 5 % of the PR's translated keys per locale, with at least 10 (all if fewer), and records the sample and any fixes in the status file. A failed sample sends the whole locale of that PR back.
- **Gender-neutral and concise.** The [UX rules](../../AGENTS.md) apply: idiomatic, gender-neutral, with no calques.
