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

Sources are the airport operator, a civil-aviation authority or a government page. Agents enter them manually with a URL. OpenStreetMap-derived values need the ODbL handling recorded in the data-source register (TV-1008). Community contributions are deferred; there are no user edits in v1.

## Airport Passport

The airport card becomes a passport page (TV-1043). Its sections:

- **Stamp header:** code, name, rarity, first and latest visit.
- **Your visits by kind:** take-off, landing, transit, stay. Kinds with zero count are hidden.
- **Knowledge facts:** from the engine above.
- **Compact strip:** weather and local time.
- **Details disclosure:** time-zone ID and status.

The personal ordinal ("your 12th airport") appears only when every earlier flight has a date.

## Crown Jewels

"Crown Jewels" is the working name of a fixed, curated airport edition. It is never called "Holy Grails". "Crown Jewels" is already the title of a Tower of London sub-achievement (`tower-of-london.crown-jewels`), so the user-facing label must name airports explicitly (for example "Airport Crown Jewels") in every locale. It is not a rarity tier and does not reuse rarity names.

- It is an edition, not a ranking. The membership list is versioned and frozen per edition, so collecting progress never shifts under the user.
- Each member needs a cited reason in at least one of these:
  - **Experience:** an airport WOW score of 8.5 or more under rating guide v0.4.
  - **Remarkable approach or setting:** for example Lukla, Saba, Paro.
  - **Architecture or landmark status:** documented by a primary or reputable architectural source.
  - **Historic significance:** documented.
- Size is 25–40 airports. Two members from the same metropolitan area need separate reasons.
- No TP or rarity change follows from membership. Merging the curation PR is the owner's approval (TV-1044).
