# Tripventory rating guide v0.4: intrinsic appeal and realistic experience

Status: v0.4 amends the v0.3 scoring contract of TV-902 (PR #344, `scoring-calibration-v03.md`). **Merging the PR that adds this file is the owner's approval of v0.4 and its anchors.** There is no separate approval step or tooling. No worldwide rating batch starts before that merge.

TV-899 (the private 48-place calibration) is complete and is not repeated. This guide reuses the existing five-dimension architecture, so the schema does not change.

## What changes from v0.3

v0.3 kept every form of friction (ticket wait, access, visitor numbers) out of the score and let crowding touch only Vibe. The owner's 2026-12-19 brief asks for **intrinsic appeal separated from realistic experience**. A traveller needs to know both how extraordinary a place is and how a typical visit actually goes.

v0.4 keeps the keys, weights, scale and storage. It changes only what `atmosphere` and `experience` measure.

| Key (display) | Weight | v0.4 criterion | Intrinsic? |
|---|---:|---|---|
| `wow` (WOW) | 30 % | Visual and multisensory impact of the place at its signature moment. Not photo popularity. | Yes |
| `uniqueness` (Unique) | 25 % | Scarcity of genuinely comparable experiences worldwide | Yes |
| `significance` (Story) | 20 % | Natural, scientific, cultural or historical importance | Yes |
| `atmosphere` (Vibe) | 15 % | Emotional character **in typical visiting conditions**, including how typical crowding changes the feel | Realistic |
| `experience` (proposed display "Visit", was "Adventure") | 10 % | **How a typical visit actually goes.** The four inputs are listed below. | Realistic |

The four inputs to `experience`:

1. **Delivery:** the chance of getting the signature experience, given season, weather and light.
2. **Structural access friction:** timed-entry sell-outs, queues, closures, heat closures and guided-only rules.
3. **On-site quality:** paths, interpretation, time allowed.
4. **Value:** price relative to the experience.

### No double counting

Each friction source lands in exactly one dimension:

- **Crowding that changes the feel** (noise, jostling, no quiet moment) goes to `atmosphere`.
- **Crowding that blocks access** (sell-outs, queues, caps) goes to `experience`.
- **Weather, season or light that removes the signature moment** goes to `experience` only. `wow` scores the moment itself.
- Intrinsic dimensions are **never** reduced for friction.

### Never scored

These stay out of every dimension, as in v0.3:

- the distance or effort to reach the region
- personal fitness, danger or thrill
- rarity, TP, visitor counts as popularity
- entrance fees, except as price relative to the experience inside `experience`

### Two read-time views, no new storage

The UI can derive two views at read time:

- **Intrinsic** = (30·wow + 25·uniqueness + 20·significance) / 75
- **Realistic** = (15·atmosphere + 10·experience) / 25

The weighted formula and scale stay the same. The anchor table displays exact weighted totals rounded half-up to two decimal places. A v0.3 rank is not directly comparable to a v0.4 rank until the affected places have been recalibrated under the same definitions. Rarity and WOW stay independent; this guide never changes rarity.

## Anti-inflation anchors

On the scale, 10 is the world benchmark for that dimension, and few places reach it. The v0.3 seed has a median total of 8.57 and a maximum of 9.84, and its `atmosphere` never falls below 7.1 (mean 8.88). That pattern shows realistic experience was under-weighted, not that every famous place feels magical in practice.

Before giving 9.5 or more in any dimension, name the comparable places and say why this one beats them.

The [anchor set](rating-anchors-v04.tsv) fixes reference points, each with sources. Each row carries:

- all five values and the computed total
- the v0.3 values where a seed existed
- a note on what changed and why

| Anchor | Kind | v0.4 total | v0.3 total | Teaches |
|---|---|---:|---:|---|
| Victoria Falls | attraction | 9.40 | 9.57 | World-benchmark nature; seasonal delivery lowers Visit, not WOW |
| Sagrada Família | attraction | 9.32 | 9.55 | Managed timed entry still delivers; midday crowds lower Vibe |
| Acropolis | attraction | 9.22 | 9.54 | Significance benchmark; caps and heat closures lower Visit |
| Matterhorn | attraction | 9.12 | 9.33 | The signature view is weather-dependent; allow several days |
| Škocjan Caves | attraction | 9.07 | 9.60 | Uniqueness inflation corrected against other great caves |
| Upper Antelope Canyon | attraction | 8.22 | 9.33 | Comparable slot canyons nearby; guided-only and seasonal beams |
| Jungfraujoch | attraction | 7.95 | 8.97 | A commercial high-alpine viewpoint with a high price and weather risk |
| Dholavira | attraction | 7.84 | — | High significance with modest visual impact; remote |
| Trevi Fountain | attraction | 7.13 | — | A famous icon whose reality is crowded |
| Four Corners Monument | attraction | 4.30 | — | Low anchor: a marker, not an experience |
| Singapore Changi | airport | 8.55 | — | Airport benchmark for Visit; Jewel is landside |
| Lukla (Tenzing-Hillary) | airport | 8.34 | — | Airport benchmark for uniqueness; weather makes Visit unreliable |

Reuse the official exact subject ID when it exists (for example, `sight:sagrada-familia` refers only to the basilica). Place keys for anchors without an existing published identity are provisional references (`candidate:`, `airport:`). TV-1030 and TV-1033 bind them to canonical IDs. The anchors are not imported as seeds.

## Airports

Airports use the same five keys, read for an airport:

| Key | Reading for an airport |
|---|---|
| `wow` | The spaces a typical passenger sees, and the approach or setting |
| `uniqueness` | Scarcity of comparable airports |
| `significance` | Aviation-historical or network importance |
| `atmosphere` | Calm, comfort and sense of place |
| `experience` | The typical passenger journey: immigration and transfer speed, amenities, reliability |

Rate the airside and standard journey of a typical passenger. A landside highlight that transit passengers cannot reach without immigration (Changi Jewel) counts only for the share of passengers who can reach it.

Airports rank only against airports (TV-1033), and they feed the Crown Jewels edition criteria ([travel intelligence](../../product/TRAVEL_INTELLIGENCE.md#crown-jewels)).

## Research rules for batches

These apply to TV-1030 onward:

- One cited source per changed value, from official sources first. The source supports the facts; the number is editorial.
- Record the anchor each changed row was compared with.
- Unknown stays unknown: never extrapolate, and never fill a collection with provisional scores.
- Leave intrinsic dimensions unchanged unless an anchor shows clear inflation, and explain any change.
- The reviewer spot-checks five random rows per batch against the anchors and their sources.
