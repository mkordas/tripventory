# Travel analytics

Contract for TV-1135 to TV-1141 (TV-1000 reset, 2026-12-19). It defines one period-aware projection of the travel the user recorded. Overview, Wrapped, the first-time star and later per-period readers all use it. It reuses the [dates and historical availability](ROADMAP_ARCHITECTURE.md#dates-and-historical-availability) rules, the pinned footprint, landing and set interfaces, and the [honest statistics](../product/PRODUCTION_READINESS.md#honest-statistics) rules. Annual statistics are a release criterion (R7).

## Questions it answers

| Question | Figure | Where |
|---|---|---|
| How many distinct countries did I visit this year? | Countries · in period | Overview period card, Wrapped year deck |
| How many countries were new this year? | Countries · new | same |
| Which were new and which revisited? | the New, Revisited and First visit unknown lists | Overview drill-down |
| How many flights did I take, date-only ones included? | Flights | Overview, Wrapped |
| How many new airports, cities, UNESCO sites and world sights? | each kind's new count | Overview tiles and drill-down, Wrapped |
| How does this year compare with earlier years? | comparison line and By year strip | Overview, Wrapped |
| How much did I travel in a month or a custom range? | the same figures for a Month or Range period | Overview period selector |

## Gaps on `main` this contract closes

| Gap | Where |
|---|---|
| Overview counts flights, distance, airports, airlines and months from timed flights only, so a completed DATE_ONLY flight is missing from every figure. | `OverviewStatsService.kt:95` reads `flightOverview.timedFlights` |
| Overview assigns a flight to a year in the device's time zone. Wrapped uses the scheduled origin-local date, so the same flight can sit in different years. | `OverviewStatsService.kt:108`; `WrappedInputLoader` |
| There is no first-time, new or revisited figure, no month or custom range, and no comparison except Wrapped's timed-only `yearVsLast`. | `OverviewStatsDto`; `WrappedExtraSlides.kt:23` |
| The year deck shows `airport_countries`, the countries of departure and arrival airports. That count includes takeoff and transit countries, so it differs from countries visited. | `WrappedDeckBuilder.kt:357` |
| The first-time star dates visits by `ends_on` and stops by departure first. Overview dates them by `starts_on` and arrival. An undated source other than a by-hand mark never blocks the star, so "first time" is inferred from incomplete history. | `JdbcCountryCatalogRepository.kt:247`, `:258` |
| A country's `visits` adds landings and sources, so one trip with a landing, a stop and two visits counts four times. | `OverviewStatsService.kt:157` |

## One projection

- `TravelAnalytics.summarize(facts, period, comparison)` is a pure function in `shared/src/commonMain/kotlin/io/tripventory/shared/domain/analytics/` (TV-1135). It works over in-memory facts and makes no I/O.
- The server (TV-1136) builds `AnalyticsFacts` once per request from the authoritative readers below and calls the function. Overview's existing figures read the same result.
- Consumers never derive a period count of their own:
  - Overview (TV-1023, TV-1137)
  - Wrapped (TV-1138)
  - the first-time star (TV-1139)
  - later per-period readers such as the Atlas ledger (TV-887)
- **Cross-reader rule.** For the same account, evidence, preferences and edition, the lifetime count of each kind equals the count on the Countries screen, Explore and collection progress (`CollectionProgressReader`). A Testcontainers test pins it.
- Periods reuse `WrappedSpan` and `WrappedRange` from TV-375. These are inclusive local days, and an item belongs to a range only when its whole interval fits. TV-1135 may move them to `domain/period/`, leaving typealiases behind, if both behave byte for byte as before.

## Facts

Every source is one that the readers already treat as authoritative. Soft-deleted activities are excluded, and a restored activity counts again.

| Kind | Evidence | Date | Never |
|---|---|---|---|
| Flight | An eligible segment: `COMPLETED` or `DIVERTED`, activity not deleted. DATE_ONLY, MONTH and YEAR historical segments are included. | The effective departure's recorded local date at the origin (actual when known, otherwise scheduled); for coarse records, the recorded departure day, month or year. | The device time zone, the arrival date, import or row time. `PLANNED`, `UNCONFIRMED` and `CANCELLED` segments. |
| Airport | Each endpoint of an eligible segment. For a diversion only a known actual destination counts; if it is unknown the recorded segment and origin still count, but no arrival airport can be inferred. A transit airport counts. | Origin: the departure date. Destination: its recorded local arrival date, including an independently recorded DATE_ONLY arrival day. MONTH/YEAR: the recorded period, an approximate endpoint date unless separately known. | The scheduled destination of a diverted flight. |
| Country | Several sources, then the same counted-country filter the Countries screen uses (category inclusion, replacements):<br>• counted `STAY` landings, using the reader's landing classification with the user's transit threshold and per-flight overrides<br>• visits<br>• completed non-transit trip stops<br>• attraction confirmations<br>• city and attraction credit propagated by `FootprintPolicy` with explicit transboundary sides<br>• manual country marks, only when the user's setting allows them | Landing: the local arrival date or the explicitly confirmed coarse stay span. Visit: its precision span. Stop: its own arrival to departure dates, else its trip's start to end dates, else undated. | A transit landing. A takeoff country. Airport-to-city credit. `started_at` cast to UTC. `lastVisitedOn`. `Because.occurredOn` without its precision. |
| City | Visible cities only: capitals and Top Cities 250 (OD-11). Credited by direct visits, stops, and attractions `WITHIN_CITY_BOUNDARY` through `FootprintPolicy`. | The source's span. | An airport. |
| UNESCO site | A visited canonical entity that is an active member of the `WORLD_UNESCO` system-set edition. It is the exact property, resolved by its stable UNESCO ID. | The source's span. | A component, or a broader property. |
| World sight | A visited canonical entity that is an active member of the `TOP_1000_SIGHTS` edition. | The source's span. | Editorial rank used as membership. |
| Continent | Derived from country evidence: a continent's evidence is the union of its countries' evidence. Transboundary countries follow the catalogue's continent codes. | The countries' dates. | A sixth GeoEntity type. |

Date precision maps to a span:

- EXACT_INSTANT, EXACT_DAY and DATE_ONLY: that local day
- DATE_RANGE: its start to its end
- MONTH: that month (also for historical flights whose day is unknown)
- YEAR: that year (also for historical flights whose month and day are unknown)
- UNKNOWN, a by-hand mark without a date, or a stop with no dates on it or on its trip: **undated**

Historical MONTH/YEAR flights are recorded without a fabricated day or clock time (TV-1141). They contribute to flights, airport movements and distance; they contribute country stays only through the existing qualifying evidence or an explicit stay confirmation. Never infer a timed connection or a stay from a coarse date alone.

The AIRPORT historical measure is **flight airports** (eligible segment endpoints), not the separate footprint's ground-only airport presence. A ground visit may appear in the airport passport/collection under that feature's scope; it adds no flight movement here. The exact country-credit paths are shared with Countries and Overview, including manual-country permission, explicit sides, reviewed city-equivalent attractions and integral-overseas/W. Sahara choices. Where a reviewed city stop actually credits an attraction, this is attraction evidence rather than a plain city visit. A confirmed achievement gives the parent only the credit that `FootprintPolicy` establishes; independent observation geography is not inferred.

The landing classification is the one `JdbcCountryFlightLandings` applies today. When TV-371 replaces it with the pinned classifier, every consumer changes at once.

## Periods

`AnalyticsPeriod` is one of these:

- `Lifetime`
- `Year(y)` and `Month(y, m)`, which are labelled ranges
- `Range(from, to)`, inclusive local days
- `Through(y)`: cumulative up to Dec 31 of `y`, inclusive. This is the Era scrubber.

For a range P = [s, e], each evidence item falls into one of four cases:

- **inside**: its span lies wholly within P
- **crossing**: its span overlaps P but does not fit inside it, like a trip from Dec 28 to Jan 3 seen from either year, or a YEAR-precision visit seen from a month
- **outside**: its span does not overlap P
- **undated**: it has no span

`Lifetime` includes every item, dated or not. `Through(y)` includes the items that end by Dec 31 of `y`, and shows undated items as a separate layer.

The device's time zone decides only what "today" is: the current year, the current month and the year-to-date comparison. It never moves an event between periods.

## Status of an entity in a period

For an entity x with evidence E(x) and a range P = [s, e]:

| Status | Rule |
|---|---|
| **New** | Some dated item of E(x) is inside P, no dated item ends before s, and no independently dated interval crosses s with a possible earlier visit. An undated item alone does not veto the first recorded dated visit; show a quiet caveat if one exists. |
| **Revisited** | Some item is inside P, and some item ends before s. |
| **First visit unknown** | Some item is inside P, but an independent dated interval crosses s and no definite earlier visit is known. The first visit may be earlier, so the entity is not called new for that period. Undated evidence alone is not a reason to suppress New. |
| **Possibly in this period** | No item is inside P, but one crosses it. It is listed as "2 more may fall in this period" and never added to a count. |

- Rules for the counts:
  - Count in period = New + Revisited + First visit unknown, always.
  - Lifetime shows no new or revisited split. It counts every entity, and names those whose only evidence is undated.
- "New" means new in the recorded history. Its label says so ("new in your records"):
  - **Start of the records.** When no dated item of any kind ends before s, the period starts the recorded history.
  - New counts still show, captioned "Your records start in March 2026".
  - The comparison then says "No earlier records".
- First-ever status never comes from:
  - `lastVisitedOn`
  - import, row or sort timestamps
  - `Because.occurredOn` alone
  - the absence of a record treated as proof of the user's complete real-world history; New is a practical recorded-history label, not a guarantee of first-ever travel
- **Actionable uncertainty.** In the drill-down, a First visit unknown row names `CROSSES_START`; a New row with undated evidence may show `UNDATED_SOURCE` as a caveat, not a veto. "Add a date" opens the existing editor where useful. Do not annoy the user with a warning on every ordinary first recorded visit.

## Repeat visits

| Figure | Rule |
|---|---|
| Stays of an entity in P | Count the separate runs of exact-day evidence inside P. Exact-day evidence is a landing, a DATE_ONLY or timed flight endpoint, an EXACT_DAY visit, a country or city visit with a DATE_RANGE, and a stop with its own dates. A stop dated only by its trip, and every MONTH or YEAR item, is coarse. Items that overlap or touch (end and next start one day apart) merge into one stay. A coarse item (MONTH, YEAR) inside P makes the figure a lower bound ("at least 2 stays"). An entity with only coarse items shows "at least 1". |
| Movements at an airport in P | The takeoffs and landings there inside P, one per segment endpoint. A connection is one landing plus one takeoff. |
| Flights in P | Eligible segments whose recorded departure span is wholly inside P, including MONTH/YEAR. Show a separate precision breakdown and crossing/possibly-in-period count; do not silently drop coarse flights, fabricate a day or add them to every month. Lifetime and matching year/month include them. |
| Distance in P | Great-circle distance between the endpoint airports of every flight, including coarse-date flights. Complete when every airport has coordinates, partial otherwise. |
| Time in the air in P | Only timed segments with a coherent recorded pair contribute: both actual clocks, or both scheduled clocks when neither actual clock is known (scheduled duration is an estimate). A mixed or incomplete pair is not a measured duration. Coverage is partial whenever a timed pair is missing or an untimed flight exists, using TV-1024's coverage states ("at least 41 h · 3 flights without times"). |

Revisited (a number of entities) and stays (repeat visits of one entity) are different figures, and the drill-down shows stays on each row. This replaces Overview's per-country `visits`, which added sources.

## Comparison

- Comparison periods:
  - **A past year** compares with the year before it.
  - **The current year** compares Jan 1 to today with the same dates of the year before, labelled "Jan 1 – Dec 19 vs the same dates in 2025". The full total of the year before is a second line.
  - **A month** compares with the same month a year earlier.
  - **A custom range and Lifetime** have no comparison.
- The deltas cover countries in period, new countries, flights and new airports. A delta appears only when the records start on or before the earlier period's last day, and the earlier side is then captioned with the records start when it falls inside that period. Otherwise the line says "No earlier records". A zero on the earlier side is a real zero only under that rule.
- **By year.** The lifetime result has one row per year with dated evidence: countries, new countries and flights. A separate count gives the entities with undated evidence only. All rows come from the same fact load.

## Edge cases

- **New Year.** A flight counts in the year it departed, and the country it lands in counts in the year of the landing. A trip with only trip dates from Dec 28 to Jan 3 is crossing for both years.
- **Time zones.** Local dates are the ones recorded at the place. Changing the device zone changes no figure.
- **Transit.** A transit landing credits its airport, never a country. The threshold and the per-flight overrides are the ones the Countries screen uses.
- **Country-counting preferences.** A changed setting re-labels every period at once. The cache key carries the preferences version.
- **Diversions.** Only a known actual destination airport and its qualifying country credit count. An unknown destination supplies no arrival airport, country or distance; the genuine recorded flight and departure remain. The scheduled destination counts nothing.
- **DATE_ONLY / MONTH / YEAR flights.** They count in flights, airports and distance when the departure span fits the period (and in Lifetime), with their actual precision shown. Countries follow qualifying stay evidence. A YEAR-only flight counts in that year but is listed separately as date uncertain in narrower periods, not counted in all twelve months. A MONTH-only flight counts in its month and year. Time in the air is partial.
- **Duplicates.** Flights count as recorded, never merged or subtracted automatically.
  - A pair of eligible segments with the same origin, actual destination and exact departure day, and the same flight number when both have one, is a *possible duplicate*. Equal coarse periods alone are not duplicate evidence.
  - The flights figure then says "includes 1 possible duplicate", with a link to both records.
  - Entity counts are unaffected, because identity is the canonical ID.
- **Edits, deletions and restores.** Every read is computed from current facts, so the next read reflects them. No total is persisted.
- **Offline.** The client shows the last server result for that account, period, schema version and preferences version, captioned "As of 14:05".
  - Pending outbox writes are named: "2 changes waiting to sync are not counted yet".
  - The client never recomputes from partial local data.
- **Planned flights** never count. Forecasts stay in the flight previews.

## API

The reads are owner-scoped through `CurrentUserProvider`. An inaccessible ID behaves as not found.

- `GET /api/v1/dashboard/analytics` with one of these period forms:
  - `year=<y>` for Year, `year=<y>&month=<m>` for Month, or `from` and `to` as ISO local dates for a custom Range; period kind is explicit even when the bounds coincide
  - `through=<year>`
  - no period parameter: Lifetime

  Optional parameters: `compare=true`, and `timeZone`, which is used only for "today". The response is `TravelAnalyticsDto`:
  - `period {kind, from, to}`
  - `recordsStart`
  - `kinds[]`: `{kind, inPeriod, new, revisited, firstUnknown, possible, undatedOnly}` for COUNTRY, AIRPORT, CITY, UNESCO and SIGHT
  - `continents {inPeriod, new}`
  - `flights {count, dateOnly, monthOnly, yearOnly, possible, distanceKm, distanceCoverage, minutesInAir, minutesCoverage, possibleDuplicates}`
  - `comparison {from, to, countries, newCountries, flights, newAirports}`, or null
  - `byYear[] {year, countries, newCountries, flights}`, Lifetime only

  The ETag is a hash of the body, and `If-None-Match` returns 304.
- `GET /api/v1/dashboard/analytics/items` takes the same period parameters plus:
  - `kind`: COUNTRY, AIRPORT, CITY, UNESCO, SIGHT or FLIGHT
  - `status`: NEW, REVISITED, FIRST_UNKNOWN, POSSIBLE or ALL
  - `cursor` and `limit`

  Paging follows the ROADMAP list rules:
  - keyset order by (first day in the period, canonical ID)
  - `limit` from 1 to 100, default 30
  - the cursor is bound to the owner, period, kind, status and effective counting preferences, not just a last-update timestamp
  - each response reads a fresh repeatable snapshot; if the history changes between pages, the last key must still exist. These pages are not a retained immutable export snapshot.

  Rows:
  - an entity row is `{entityId, kind, status, stays, staysAtLeast, firstDay, lastDay, unknownReason, sourceRef}`
  - a COUNTRY row of one year may also carry `visits`, its separate visits as `{from, to}` in order. `stays` counts runs of recorded days; a later run is a visit of its own only when another country is on record in between or more than 31 days lie between. Records known to a month count only when they stand at least two months apart from any other. The field is absent when there is one exactly dated visit, or when a record is known only to a year
  - a flight row is `{activityId, departureSpan, datePrecision, originIata, destinationIata, diverted, possibleDuplicate}`; dates are rendered at their recorded precision

  Names are localized only for the rows returned.
- `GET /api/v1/dashboard/overview-stats` keeps its shape and reads the same summary:
  - `from` and `to` (inclusive ISO days, both together, not with `year` or `through`) select a month or custom range and are echoed in the response; a month or year precision record counts only when its whole span fits
  - its flight figures include DATE_ONLY, MONTH and YEAR flights
  - years come from the flight date defined above
  - a country's `visits` carries its stays
  - new optional fields `dateOnlyFlights`, `monthOnlyFlights`, `yearOnlyFlights`, `possibleFlights` and `minutesCoverage` have safe defaults

## Performance

- Each request makes one fact load in a read-only `REPEATABLE READ` transaction. The SQL count is fixed: it does not depend on the period's length, the number of years or the number of entities.
- The summary is computed in memory over those facts.
- `QueryBudgetPerformanceTest` gains three reads on its seed of 3,000 flights and 1,000 visits: Lifetime with `byYear`, one year with `compare`, and one items page. Each must meet p95 < 50 ms. EXPLAIN is recorded for the new SQL.

## Presentation

- **Every figure names its period.** Tile captions, accessibility labels and share cards say "in 2026", "all time", "up to 2019", "March 2026" or "4–9 Mar 2026". An annual figure and a lifetime figure never share a row unless both carry their label.
- The returning-user headline of D8 stays lifetime and says so ("All time · 47 countries · 6 continents").
- Overview owns these pieces:
  - the period selector, period tiles, comparison line and By year strip (TV-1023)
  - the drill-down sheets (TV-1137)
- Wrapped owns the year-deck slides and the shareable annual summary (TV-1138).
- Terms in EN and PL:
  - "New" / "Nowe"
  - "Revisited" / "Ponownie"
  - "First visit unknown" / "Pierwsza wizyta nieznana"
  - "new in your records" / "nowe w Twoich zapisach"

  All seven locales use plural-correct, gender-neutral forms.

## Decisions this contract records

- **Flight year — owner confirmed.** It is the local departure date at the origin airport (actual when known, scheduled otherwise), or the recorded month/year for coarse historical flights. Never use the device timezone or arrival year.
- **The first-time star — owner confirmed, pragmatic.** It follows New in the recorded history (TV-1139). Use the country's qualifying local arrival/visit span, not the flight departure day for country credit. For overlapping plausible earliest dated sources, use their joint earliest supported interval, allowing a shared star when they cannot be ordered reliably; never withhold solely because an unrelated undated entry exists or because month/year precision prevents ordering the same visit. A definitely earlier dated visit removes the star. Do not generate stars for wholly undated sources or unconfirmed/transit flights; label it first recorded visit, not proven first-ever real-world travel.
- **The Overview default period — owner confirmed.** All time, with the current year one tap away. Include historical year-only and month-only flights at their known precision; their lack of an exact day or time is not a reason to hide them.

## Everyday questions beyond the brief

A bounded pass from the view of a frequent traveller and collector. These are its results.

**Answered here, with no extra ticket:**

| Question | Answer |
|---|---|
| Which were my biggest years? | The By year strip (TV-1136, TV-1023). |
| How many continents this year, and any new? | Continent counts (TV-1135). |
| Why is Portugal not new? | The unknown reasons and "Add a date" (TV-1137). |
| Did I record that flight twice? | Possible duplicates (TV-1135, TV-1137). |
| How often have I been to Lisbon? | Stays on each drill-down row (TV-1137). |

**Not yet answered.** These are candidates after the release. They get no ticket until the owner asks:

- *Which airlines and aircraft types were new this year?* It needs two more kinds over the same segment facts and the same status rules. Wrapped's fleet recap would reuse them.
- *Which countries have I only passed through?* The landing classifier already marks transit landings. A Countries-screen filter, "Only in transit", would answer it, credit unchanged.

## Out of scope

These answer real questions but break a rule or need data the app does not hold:

- days per country or days away: home or base is excluded, and stays rarely carry every day
- trip counts: a Trip parent is optional, so the count would depend on how the user records travel
- streaks and other engagement counters
- companions and spending
