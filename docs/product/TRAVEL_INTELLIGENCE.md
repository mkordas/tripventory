# Travel intelligence: experience guidance, airport knowledge, Airport Passport and Crown Jewels

Status: product contract from the TV-1000 reset (2026-12-19), approved on merge. The rating method lives in the [rating guide](../research/top-1000/RATING_GUIDE.md). Rarity and WOW stay independent, and rarity semantics are unchanged.

Rules shared by everything below:

- **Structured facts, never prose generated at read time.**
- **Every non-empty field has a source and a `verified_on` date.**
- **Unknown stays empty.** It is shown as nothing or "unknown", never as a default.
- **No AI writes facts.** Agents research and cite, and a reviewer merges.

## Experience Intelligence

Experience Intelligence is structured, sourced visit intelligence for a canonical `ACTIVE` `ATTRACTION`, answering: how extraordinary a place can be, what makes it exceptional, when and how to experience it at its best, what could diminish a visit, whether it justifies a detour, and how well it fits different travel styles. Storage is sharded static TSV files under `backend/src/main/resources/catalogue/`, each at most 512 KB, with **no per-place translation requirement**. A structured-only shard has no i18n directory; optional exceptional local copy uses a complete 7-locale `experience-i18n/<shard>/` pack.

### Intrinsic appeal vs. visit reality (`SightScore`)

The existing `v0.4` five-dimension scale (`wow` 30%, `uniqueness` 25%, `significance` 20%, `atmosphere` 15%, `experience` 10%; unchanged weights and anchors in [RATING_GUIDE.md](../research/top-1000/RATING_GUIDE.md)) exposes two normalized read-only views in `shared/api/SightScore.kt` without introducing a second rating system:

- **Intrinsic appeal** (`wow`, `uniqueness`, `significance` normalized to `0..100_000` ten-thousandths).
- **Visit reality** (`atmosphere`, `experience` normalized to `0..100_000` ten-thousandths).
- **Material reality gap** (`hasMaterialRealityGap`): true when `intrinsic - realistic >= 12_000` (`>= 1.2` points), surfacing a quiet friction note in `SightScoreProfile` explaining that timing and preparation matter.

Personal interest re-weighting (`TravelerInterestPreset` and `ExperienceFitEvaluator` in `shared/experience/ExperienceDomain.kt`) never mutates the universal `SightScore` or official rankings.

### Structured-first research and premium visit profile (owner direction)

- The default research output is `place_key + stable factor code + polarity + severity + explicit fact state + optional measurement + original evidence URL + verification date + optional variant_id`. Choose the most specific applicable code (e.g. `GUIDE_REQUIRED`, `PHOTO_RESTRICTED`, `MIDDAY_CROWDS`, `FRIDAY_CLOSURE`) rather than a broad code plus a bespoke sentence. Do not assign both umbrella and specific code for the same fact. Avoid duplicate penalties, and separate intensity (typed quantity), impact (severity and polarity), avoidability (editorial optimal-visit judgment) and applicability/scope.
- Translate the global code dictionary once in all seven UI languages (`experience.factor.*`); translations and miniature icon families ship with clients. A 15–25-place research batch changes only TSV data and identity bindings; **do not create place-specific translation keys by default**. `python3 scripts/validate-experience-intelligence.py --summary --structured-only-shard <lane>` is the scalable admission gate. Missing evidence is unknown, not false; no AI narrative generation or guessed quantitative values at read time.
- A hand-curated note may be retained for a truly unique viewpoint, exception, precise local regulation or atypical visit variant not expressible using a stable type. It is supplemental, behind a local-details disclosure, never a prerequisite for coverage. Add a reusable semantic type if a limitation repeats across places. Colosseum is an example of exception copy; Dholavira and five other anchors are examples of structured-only profiles.
- The visit experience UI is graphical first: 12-month qualitative season chart; explicit unknown cells (no made-up good/mixed ratings), daypart recommendation rail and verified local-clock intervals (relative opening and golden hour never fabricated as clock times), concise duration/reliability, factor icon tiles with impact and measured values, expandable variants, optimizer, personal fit and readable source labels. Intrinsic versus realistic score uses two bars on the same 0–10 scale; WOW Calendar shows counts of confirmed eligible seasonal records, not predictive scores.
- A future evidence-backed timing extension can represent GOOD/MIXED separately from unknown, multiple scoped windows for light / quiet / visibility / wildlife, exact local-time intervals and objective-specific risk curves. Never infer hourly crowd or weather probabilities from a best-month string. Calculate solar times from coordinates/date (civil timezone) only when a qualified astronomical implementation exists. Keep that extension separate from the current deterministic daypart recommendations.

### Core visit profile (`catalogue/experience/<shard>.tsv`)

UTF-8, tab-separated, exact header:
`place_key	best_months	avoid_months	best_time_of_day	typical_duration_min	reliability	detour_worthiness	signature_experience	pro_tip	best_viewpoint	source	verified_on`

| Field | Grammar / Type | Meaning |
|---|---|---|
| `place_key` | `(curated\|unesco\|sight):[a-z0-9-]+` | Key bound 1:1 in `catalogue/experience-identities.tsv` |
| `best_months` | comma-separated `m` or `m-m` (`1..12`, wrap like `11-2` allowed) | Optimal months for the signature experience; no overlaps |
| `avoid_months` | same grammar; disjoint from `best_months` | Closures, extreme heat, peak haze/spray, or off-season loss |
| `best_time_of_day` | `DAWN`, `OPENING`, `MORNING`, `MIDDAY`, `AFTERNOON`, `GOLDEN_HOUR`, `NIGHT`, `ANY` | Optimal arrival window |
| `typical_duration_min` | `a-b` (`1 <= a <= b <= 1440`) | Realistic on-site duration range in minutes |
| `reliability` | `CONSISTENT`, `SEASONAL`, `WEATHER_DEPENDENT`, `RARE_CONDITIONS` | How reliably an optimally timed visit delivers |
| `detour_worthiness` | `WORLD_JOURNEY`, `MAJOR_DETOUR`, `WORTH_A_STOP`, `IF_PASSING_BY`, `SKIP_OR_NICHE` | Whether it justifies extra travel time and effort |
| `signature_experience` | localized key (`<= 140` code points) | The defining moment travelers come for |
| `pro_tip` | localized key (`<= 140` code points) | Concise, actionable advice that materially improves the visit |
| `best_viewpoint` | localized key (`<= 140` code points) | Specific location or perspective revealing the attraction |
| `source`, `verified_on` | `\|`-separated `https://` URLs with host (no userinfo), ISO date `<= today` | Required whenever any profile field is populated |

Profile rows expire at read time when `verified_on < today.minusMonths(12)`. Individual operational factors expire sooner according to their code.

### Extensible 153-factor taxonomy (`catalogue/experience-factors/<shard>.tsv`)

UTF-8, tab-separated, exact header:
`place_key	factor	polarity	severity	detail_key	source	verified_on`

Every factor pairs a canonical `ExperienceFactorCode` with:
- **`polarity`**: `ENHANCES` (improves the visit), `CONDITION` (neutral framing rule — e.g. mandatory guide where it protects fragile heritage or shapes the route), or `DIMINISHES` (operational friction or drawback).
- **`severity`**: `LOW`, `MODERATE`, `HIGH`, `CRITICAL`. High cost with extraordinary delivery (`VALUE_FOR_MONEY`, `CONDITION` or `ENHANCES`) is distinct from an overpriced mediocre attraction (`DIMINISHES`, `HIGH`/`CRITICAL`).
- **`detail_key`**: normally empty; exceptional localized explanation (`<= 140` code points) in `catalogue/experience-i18n/<shard>/<locale>.properties`.

| Category | Factor codes | Freshness (months) |
|---|---|---|
| `BOOKING_AND_VALUE` | `VALUE_FOR_MONEY`, `RESERVATION_DEMAND`, `AVAILABILITY_CAP` | `6` |
| `FREEDOM_AND_RULES` | `CROWD_PRESSURE`, `GUIDE_POLICY` / `TIME_LIMIT_INSIDE`, `PHOTO_DRONE_POLICY` | `12` / `6` |
| `FREEDOM_AND_RULES` | `INTERPRETATION_QUALITY` | `12` |
| `CONDITIONS_AND_NATURE` | `WEATHER_VISIBILITY`, `SEASONAL_VARIABILITY`, `LIGHT_TIMING_SENSITIVITY`, `WILDLIFE_PROBABILITY` | `36` |
| `ACCESS_AND_EFFORT` | `PHYSICAL_DEMAND` / `WHEELCHAIR_MOBILITY`, `TRANSPORT_REACHABILITY` | `36` / `12` |
| `ACCESS_AND_EFFORT` | `ALTITUDE_EXPOSURE` | `60` |
| `SETTING_AND_SAFETY` | `COMMERCIALIZATION_TOUTS`, `CLEANLINESS_AND_NOISE` / `SAFETY_LOGISTICS` | `12` / `6` |
| `SETTING_AND_SAFETY` | `AUTHENTICITY_INTEGRITY`, `SUITABILITY_PACE` | `36` |
| `SETTING_AND_SAFETY` | `RENOVATION_CLOSURE` | `3` |

### Structured facts and experience variants

The loader accepts the legacy profile/factor headers and their additive variants:
- Profile: append `variant_id\tvariant_kind` to the existing header. Both cells are empty for the canonical visit, or both are populated for an independently scoped variant. Variant IDs are stable slugs within a canonical place; kinds are EXTERIOR_VIEW, STANDARD_ENTRY, SUMMIT_OR_CLIMB, SPECIAL_ACCESS and EXTENDED_ROUTE. The optional additive `variant_label` column selects a reusable, centrally translated display title (for example ARENA_ACCESS); it is valid only on a variant, can itself supply structured content, and never changes identity. A variant does not create another entity, visit, rarity or achievement.
- Factor: append `fact_state\tmeasurement` and optionally `variant_id`. State is PRESENT, ABSENT, NOT_APPLICABLE or empty (unknown); measurements use `UNIT:min:max` (MINUTES, DAYS, METRES, PERCENT, COUNT, LOCAL_MINUTE_OF_DAY (0–1440, same local calendar day)) or `CURRENCY_MINOR:min:max:ISO4217:scale` (`ADMISSION_PRICE` must be stored in exact `USD`, e.g. `CURRENCY_MINOR:1950:1950:USD:2`). Do not infer machine-readable facts from prose or assign quantities to absent/inapplicable factors. Variant factors require a matching variant profile across shards.
- The independent taxonomy includes specific photo, video, drone, tripod, access, price, queue, dress, permit, child/pet suitability and environmental codes. Legacy combined codes are read-compatible, but new research should prefer separate evidence-backed facts.
- Operational freshness is deliberately shorter: admission fees 3 months, reservation/entry/closure rules 3–12 months, stable nature/environment and altitude up to 60 months. The Kotlin enum and Python validator must agree. Staleness suppresses both structured facts and prose. A low crowd severity or positive mobility observation is not proof of no crowd pressure or full step-free access. Compact summary booleans are nullable.
- `GET /api/v1/places/experience-coverage` reports the exact ACTIVE ATTRACTION canonical database denominator plus fresh guides, known seasons, per-factor, continent/category and Top 1000 coverage, and unmatched bound IDs; Top 1000 means the first up to 1000 currently published reviewed scores in canonical ranking order, never unscored filler. The static validator uses authored scores for planning and does not assert runtime lifecycle. Not a claim about all tourist sites on Earth.
- `GET /api/v1/places/experience-calendar` returns canonical active-attraction identifiers and fresh timing summaries only; Explore Collections joins current locally available sight metadata, official scores and visited state. Unknown seasons and unmatched metadata are not ranked or fabricated.
- Detail Experience Optimizer selects a month and optional visit variant; Personal Travel Fit combines multiple interest presets without modifying official score or ranking. Variant-specific operational facts (e.g. Colosseum 75/90-minute limits and standard/full Arena ticket prices) are scoped to their respective tickets. The calendar's displayed count is a count of known seasons, not a claim of world coverage.
- Sources are visible/clickable and the oldest verification date is shown rather than implying all facts have the newest date. Data research must verify individual claims against their attached sources. The validator reports fresh catalogue-key coverage (not a canonical database denominator), field/factor coverage and expiry dates.

### Identity binding, loader, API, and UI contract

- **Identity binding.** `catalogue/experience-identities.tsv` (`place_key	geo_entity_id`) maps each `place_key` 1:1 to a lowercase canonical `geo_entity.id` UUID.
- **Automatic shard discovery.** `ExperienceCatalogueSource` discovers every `classpath*:catalogue/experience/*.tsv` and `classpath*:catalogue/experience-factors/*.tsv` shard automatically (requiring `anchors`), allowing parallel research batch PRs to drop profile-only, factor-only, or combined shards without editing Kotlin loader lists. Structured-only shards omit `catalogue/experience-i18n/<shard>/` altogether; if any local copy is needed, all seven `{de,en,es,fr,it,pl,pt}.properties` are required. Every `.properties` file is parsed with `Utf8Properties.parseStrict` and checked for 7-locale parity, key uniqueness across shards, non-empty values, and `<= 140` code points.
- **Read API.** `GET /api/v1/places/{id}/experience` accepts `Accept-Language` and returns `ExperienceGuideDto` (DTOs in `shared/api/ExperienceApiModels.kt`, public catalogue data). Indexed `geo_entity` PK lookup returns `404` when the ID does not exist or is deleted/hidden, and `204 No Content` when the entity is not an `ACTIVE` `ATTRACTION`, has no seeded record, or has no non-stale content left. Stale factors drop their localized `detail` and set `stale = true`; a stale profile clears profile fields while keeping any fresh factors.
- **Offline summary (TV-1170).** The place snapshot adds `explore.experience` (`ExperienceSummaryDto`: month masks, reliability, detour and three nullable flags, no prose or URLs) to `ACTIVE` `ATTRACTION` rows with fresh content. Absent means unknown, and older snapshots decode to `null`. `ExploreFilter.bestInMonth`, `detourLevels` and `stepFreeOnly` never match unknown; `excludeHighCrowdRisk` removes only a confirmed high risk. If shipped guide content is invalid, the snapshot logs an error and omits the summaries.
- **Day-bound cache.** `ShippedExperienceCache` caches successful loads for the process lifetime and caches content validation errors only for the day seen so future-dated rows re-evaluate on later days; runtime/database errors are never cached.
- **UI (TV-1038 / TV-1173).** `PlaceExperienceCard` renders *Plan your visit* on `EntityDetailPage` for `ACTIVE` `ATTRACTION` cards using `EntitySection`, custom Compose `Canvas` charts (12-month spectrum, diurnal solar arc, 24h verified interval ruler, calibrated duration gauge, exact USD price barometer), `StatIcons`, `TripventorySemanticColors` (color + icons, no ASCII polarity markers), at most 4 visible factors by default, and a unified collapsible drawer group with `clearFocus(force = true)` on collapse. Admission price and visit duration are presented as verified visual facts. Global personal-fit preferences (interest presets, preferred currency, default available time and entry budget) live in Settings (`SettingsGroup.PERSONAL_FIT`) and apply across places without per-place currency pickers. On collection rows, a single compact emblem pill (`PersonalScorePill`) shows the personal score by default (falling back to the universal score when no interests are active) with no verbose label; tapping it opens `PersonalFitDetailDialog` with breakdown, universal score reference, and quick global adjustments. The related-sight and exact-visit contract binds the guide, score and check-in to the same canonical attraction, while navigation-only sibling links and planning variants do not propagate visits or ratings. `TravelDataApi.experienceGuide` fails quietly so online-only guidance never blocks the place card.

### Epistemic Tier E, provenance hierarchy, and global coverage

- **Honest unknowns (Tier E).** Unknown or unverified fields stay empty (`null` or absent factor row); confirmed non-applicability can use `NOT_APPLICABLE`, and stale values retain a distinct stale flag. Never default or fabricate dates, fees, crowd levels, accessibility, or wildlife odds.
- **Source hierarchy.** Prefer primary managing authorities first (official monument/park/museum operator, national tourism board or ministry, UNESCO WHC property pages). CC0 Wikidata structured metadata (`TV-1181`) may populate staging candidate worksheets only and is never auto-merged without primary source verification. No scraped copyrighted guide prose.
- ****Global 95% coverage strategy & validator**.** `scripts/validate-experience-intelligence.py` validates shards, 7-locale parity, bounds, and freshness, and reports coverage by category and continent (`iso-territories.json` + `continents-m49.json`). Shipped foundation starts with the 10-attraction `anchors` shard (43 factor assignments, 153 reusable types, 7 centrally localized UI packs). Remaining rollout runs across disjoint shard lanes:
  - Top Sights batches: `TV-1036` (1–60), `TV-1037` (61–120), `TV-1080`–`TV-1085` (121–480).
  - Global diversity batches (non-European cultural, peaks, waterfalls/caves/deserts, national parks/wildlife/islands): `TV-1182`–`TV-1185`.
  - Offline snapshot, Explore filters & map pills: `TV-1170`–`TV-1172`.
  - Personal Experience Fit lens: `TV-1173`.
  - Experience Variants & Smart Alternatives: `TV-1174`–`TV-1177`.
  - Trip/Collection Seasonal Timing Assistant & Achievement prep hints: `TV-1178`–`TV-1179`.
  - CI validator hook, CC0 bootstrap worksheets, and expiring-factor refreshes: `TV-1180`, `TV-1181`, `TV-1186`.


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
- **API.** `GET /api/v1/airports/{iata}/knowledge` returns `AirportKnowledgeDto(facts: List<AirportFactDto>, airportId: String?)`. Each fact carries `code`, `value`, `sourceUrls`, `verifiedOn` and `stale`. Nonempty responses identify the bound physical airport with `airportId`; empty responses remain `{"facts":[]}`. Fresh text facts preserve the raw key in `value` and supply optional `localizedText` in the requested Accept-Language (base locale, then English). Clients must not render unresolved keys or attach facts to a different airport. The DTO lives in `shared/api/AirportKnowledgeApiModels.kt`.

Sources are the airport operator, a civil-aviation authority or a government page. Agents enter them manually with a URL. OpenStreetMap-derived values need the ODbL handling recorded in the data-source register (TV-1008). Community contributions are deferred; there are no user edits in v1.

### Airport Briefing standard (detailed records, research & UI contract)

Detailed, terminal-specific Airport Briefing records extend the v1 fact store without overloading the 5-column TSV loader. TV-1041 defines and validates the format for ranks 1–50; TV-1042 and TV-1086 reuse it; TV-1198 integrates it into Flight Details and Airport Passport.

- **Research-stage storage (`v1`).** One UTF-8 JSON file per physical airport under `docs/research/airport-knowledge/v1/<shard>/<IATA>.json`, outside the path scanned by the 5-column loader. Never duplicate these records into TSVs or maintain a second hand-synced copy. Mechanical splitting applies if any packaged resource exceeds 512 KB.
- **Required top-level fields.** `schemaVersion` (`"1"`), `airportId` (canonical UUID from `airport-knowledge-identities.tsv`), `iata`, `terminals[]`, `places[]`, `services[]`, `journeys[]`, `offers[]`, `evidence[]`, `claims[]`, `copyEn{}`, `coverage[]`. Absence means unknown; explicit `false`, `0`, and free services (`"0.00"`) are preserved.
- **Logical entities.**
  - `Place`: stable local ID, `airportId`, `terminal`, `concourse`, `level`, `gateOrLandmark`, `flow` (`ARRIVALS`/`DEPARTURES`/`TRANSIT`/`MIXED`), `securitySide` (`AIRSIDE`/`LANDSIDE`/`UNKNOWN`), `borderSide` (`PRE_IMMIGRATION`/`POST_IMMIGRATION`/`DOMESTIC`/`INTERNATIONAL_TRANSIT`/`UNKNOWN`), optional `officialMapUrl`, `localName`. Never infer distance from gate numbers or accessibility from 2D coordinates.
  - `Service`: stable ID, `placeId`, `category`, `operator`, `eligibility`, local `hours`, `exceptions`, `booking`, `amenities`, `instructionKey`. Separate public showers from hotel/club showers; separate each lounge branch.
  - `Journey`: stable ID, `origin`, `destination`, `modes[]`, `legs[]` (line, direction, ride time, walk/wait/transfers separately when known), `frequency`, `calendar`, `lastService`, `ticketRules`, `boardingPoint`. Separate directions and stations; never promise catching the last train from ETA alone.
  - `Offer`: targets exactly one `serviceId` or `journeyId`. Decimal string `amount` (never Float), ISO `currency`, `unit` (`PER_PERSON`/`PER_VEHICLE`/`PER_GROUP`/`PER_ROOM`), `priceType` (`FIXED`/`FROM`/`RANGE`/`DYNAMIC`/`FREE`/`UNKNOWN`), `surcharges`, `conditions`, `purchaseChannel`, optional `validFrom`/`validTo`. Do not compare advance-only promo fares (e.g. 30-day advance) with walk-up arrivals.
  - `Evidence`: `id`, HTTPS `url`, `publisher`, `locator`, `sourceLanguage`, `verifiedOn`, optional `validFrom`/`validTo`/`reviewDue`. Reuse one evidence entry per page/section across multiple claims.
  - `Claim`: `subjectId`, `fields[]`, `evidenceIds[]`, optional `scope` and overriding validity/review dates. Never mix conflicting validity windows; flag conflicts explicitly.
  - `Coverage`: compact `airportId × terminal × scenario × topic` status sets (`VERIFIED`, `EXPLICIT_NO`, `PARTIAL`, `NOT_APPLICABLE`, `NO_PUBLIC_DETAIL`, `BLOCKED`, `CONFLICT`) with explicit exceptions and gap notes.
  - `Hint` (derived at read/UI time): action, condition, detail, optional plan B, referencing the same entities and evidence.
- **Research protocol & spot-check.** Open each official page once per run and extract all matching facts. Start with official directory, map, and tariff; check operator/authority pages and local language for gaps. Aggregators and traveller reports are leads only. Reconcile source counts for showers/lounges and label partial water lists as confirmed locations only. Independent reviewers check at least 10 claims per shard across batches and categories.
- **Freshness & compatibility.** Existing v1 facts retain the 24-month staleness contract. Detailed records use configurable review windows (starting guidance: 30 days for fares/timetables, 90 days for hours/access, 180 days for locations); earlier `validTo` or closure notices take precedence. Expired prices drop the amount without hiding the location. `GET /api/v1/airports/{iata}/knowledge` preserves existing `facts`, empty response, and opt-in compatibility for details.
- **Translation & offline.** English is the source for descriptive keys (`copyEn{}`). Reuse `scripts/i18n/catalogue_i18n.py`, `translation-state.tsv`, `source_sha256`, TV-1079 rules, and `Accept-Language`. Small UI/pattern label sets ship in all 7 locales; bulk descriptions use the approved cached workflow (no paid requests without authorization, no EN copied into 6 locales to bypass parity). Offline packages store catalogue version, `airportId`, locale, and verification date atomically without blocking flight opening.
- **UI integration rules (TV-1198).** Reuse one dataset across Flight Details Briefing and Airport Passport slot 5 (`AirportKnowledgeSection.kt`). Compact phone first screen (390–412 dp, check 360 dp): context line (`T1 · Arrivals · local time` with terminal switcher), 1 primary decision + up to 2 secondary hints, link to searchable full guide (only non-empty categories), detail sheet with cost/location/eligibility/wayfinding/hours/plan B/map/sources. Priority: irreversible decisions first, then onward travel, cost, comfort. Hide confirmed mismatches and stale prices; never infer airside access or overnight permission from 24h opening. No extra bottom-nav tab.


## Airport Passport

The airport card becomes a passport page (TV-1043). It fixes defect D13, so it is a release item. It uses only data that exists at release; later sections plug into fixed slots and stay hidden until their data exists.

Sections, top to bottom:

| Slot | Content | Ticket | Hidden when |
|---|---|---|---|
| 1. Stamp header | IATA code as the stamp, name, the rarity chip (existing `RarityTier` accent), first and latest visit date | TV-1043 | never |
| 2. Your visits by kind | take-off, landing, transit and stay counts as explorable chips; a chip opens the matching flight list | TV-1043 | the kind's count is 0 |
| 3. Airport score | the shared score profile, with "No. {rank} of {count} rated airports" | TV-1097 | not rated: one line, "Not rated yet" |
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

[Airport v0.4](../research/top-1000/RATING_GUIDE.md#airports) uses WOW (30%), Unique (25%), Discover (20%, stored in `significance`), Vibe (15%) and Comfort (10%, stored in `experience`). Include ordinary passenger access across the airport and destinations within a verified 15-minute walk from a public terminal exit. Historical and network importance do not contribute. Keep attraction labels and semantics separate. The storage mirrors `sight_score` from TV-902 (PR #344) without changing it:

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
  2. **Exceptional experience.** The airport's v0.4 rating has `wow ≥ 800` and a total of at least 8.00. The `wow` bar keeps out airports that score only on uniqueness or amenities.
- **Examples:**
  - Singapore Changi (COMMON, total 9.45) is excluded. It is a superb airport, but not a rare one.
  - Lukla (RARE or rarer by extremity promotion, `wow` 990, total 9.23) qualifies.
  - A remote strip that is MYTHIC because of its tiny traffic but has `wow` 600 is excluded.
- Each member carries one cited reason for its experience (approach, setting, architecture or history) in the edition file.
- Size is at most 40. If fewer than 25 airports pass both gates, the edition ships smaller, and its size is shown honestly. The gates are never relaxed to fill slots.
- Two members from the same metropolitan area need separate reasons.
- No TP or rarity change follows from membership. Merging the curation PR is the owner's approval (TV-1044).
- The candidate pool and its ratings come from the airport rating roadmap in the [rating guide](../research/top-1000/RATING_GUIDE.md#worldwide-rating-roadmap) (TV-1045 to TV-1047).
- **Product integration (TV-1098).** The frozen edition is bundled as `composeResources/files/catalogue/airport-crown-jewels-1.tsv` (`iata`, `reason_kind`). It becomes `AirportWorldSet.CROWN_JEWELS`. Its denominator is the full frozen edition (14), never the number of records available on a device. Progress uses the existing `AirportWorldSets.progress` over the verified saved catalogue; only unique active, non-vaulted catalogue airport identities with exact canonical IATA and UUID can contribute known visits (normalized spellings are checked only to detect collisions), and missing, ambiguous or inactive references leave progress explicitly partial. The app does not fetch solely to count the edition and never silently replaces an unresolved member. The original freeze file contains IATA codes but no canonical airport IDs or ICAO codes; a future sole code reassignment therefore cannot be proven safe from that file alone. Edition-bound authoritative identity provenance is required before that stronger freeze guarantee can be claimed. Reasons are localized keys `airport_crown_jewels.1.<IATA>`. The set appears with the other airport sets and as slot 4 of the Airport Passport.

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
