# Interactive Earth and desktop reels

Owner direction, 24 December 2026. Planning contract for [E13](../implementation/NEXT_BACKLOG.md#e13---interactive-earth-and-desktop-reels). No new runtime or external service enabled by this record.

## Delivery

1. Open a future flight. The flight page shows a **Best window** card: which side to sit on, up to three named sights, and how sure the advice is (TV-1262). It needs no globe, network or imagery, so it ships first.
2. From the same flight open Journey → Preview on the globe. Compare both windows, select a sight, scrub there and return to the original flight. This must work in airplane mode with installed geography. Neither imagery, a telemetry provider, Motion nor any codec gates it.
3. Add selectable imagery, airport ends and attraction details to the same camera. ZRH–NCE is the demo route for window advice, because its answer is clear. KRK–ALC is the demo route for airports and imagery. Neither is a claim about a specific flight, departure time, runway or seat.
4. Reuse those scenes in the owner's desktop Studio. The active E8 work runs in parallel at P1. Its delivery gates are independent from the interactive release.

Use the current shared Kotlin and Compose stack. Keep the 2D camera in Explore, the spherical camera in the globe and time in FlightJourneyEngine or Motion. Share coordinates, data, provenance, image cache and pure scene inputs. Never capture a screen, create another globe or introduce a platform map SDK. No provider, cost, new keys, relay service or new hosting contract is approved.

### Integration with open branches

PR #921 merged as `7749bcf6a32c`. TV-1191 supplies the base globe in [composeApp commonMain](../../composeApp/src/commonMain/kotlin/io/tripventory/compose/globe). Its [status](../implementation/status/TV-1191.md) still records partial verification. In [Flight Journey](../../composeApp/src/commonMain/kotlin/io/tripventory/compose/flight/journey), `LiveFlightJourneyScreen` owns `GlobeCameraState` and calls `FlightJourneyGlobe`, which builds the scene and hosts `GlobeCanvas`. TV-1206 reuses this entry point and the TV-1262 verdict. Pure flight calculations, raster adapters and E8 remain independent of this integration.

The globe has no entry in Compose’s `motion/scenes/MotionSceneRegistry.kt` or shared’s `domain/motion/MotionSchemaRegistry.kt` at reconciliation. TV-1194 registers the scene using `GlobeRenderer.draw` and `GlobeCameraTimeline`. TV-1246 extends that registration. Likewise, `GlobeCameraMode` lacks the two side modes until TV-1193.

TV-1236 can measure residency against TV-1191’s `GlobeImagery` and `GlobeShaders`. TV-1197 has no landed texture-path change. Require close-up qualification for release and add a build dependency only if that path changes. TV-1255 requires the TV-1192 physical-phone baseline before comparing preview performance.

| Area | One owner | The other ticket |
|---|---|---|
| Window advice | TV-1205 alone computes the verdict from TV-1204 sights. | TV-1208 provides solar context. TV-1262 presents the advice and TV-1206 reuses it. |
| Side camera on the globe | TV-1193 (pose and modes) | TV-1209 puts it into the flight preview and defines no pose of its own (shared lane `compose-ui/globe/camera` with TV-1240). |
| Motion scene registration | TV-1194 | TV-1246 adds shots after TV-1194 is implemented (shared lane `compose-ui/motion/globe`). |
| Bundled relief style and package size | TV-1197 | TV-1236 and TV-1237 own tiles, detail levels and residency (shared lane `compose-ui/globe/imagery`). |
| Lifetime globe and private still picture | TV-1195, TV-1196 | None here. |

The globe camera orbits a point on the surface, no closer than about 250 km and tilted at most 78°. A true view from a seat at cruise height is therefore not possible. The side camera is a raised view, always labelled as simulated.

PR #887 owns live controls, archive integrity and gaps. It also changes the side returned by `windowViews` and the horizon constant. The pure daylight helper (TV-1203) is independent: create a new file using the existing main predicate and fixed fixtures, without editing `WindowDiscovery.kt`. TV-1208 and the Best window card can ship while #887 remains held. TV-1268 is the only behaviour-preserving live-wrapper reconciliation, deferred until #887 lands or closes; keep the two paths identical until that adapter is delivered. TV-1201, TV-1203, TV-1204 and TV-1205 do not touch its files. Reuse WindowDiscovery, FlightMode, WindowSide, SolarStrip and the current map controls. Never start GPS, a live lookup or a tracker from preview. No dependency on #849 or on constructing a journey from raw story text. Use only confirmed saved journeys, preserve partial ordering. PR #908 supplies candidate airport facts, not permission to publish. Keep TV-834 as the single region download manager. Read [map decision](EXPLORE_MAP_DECISION.md), [storage](STATIC_DATA_STORAGE.md), [owner decisions](OWNER_DECISIONS.md) and [local export](MOTION_LOCAL_EXPORT.md).

## Flight

**Input.** Immutable `PreviewInput` in `shared/.../flight/preview/` holds the flight ID, both endpoints, ordered WGS84 geometry with gap markers, path kind (filed if explicitly supplied, otherwise great circle), optional UTC bounds and optional selected runway ends. Use `GeoPoint` throughout and convert to `GeoCoordinate` only when calling `FlightJourneyEngine`. Take the first source that has both endpoints:

1. the prepared or loaded `FlightJourneyDto`;
2. the cached flight (`OfflineReadCache.KEY_FLIGHTS`, or `KEY_DATE_ONLY_FLIGHTS` without a clock) with coordinates from `AirportOfflineCatalogue`.

The second source makes advice work offline for a flight the user never prepared. Use revised times when both exist, otherwise scheduled times. Reject invalid coordinates and a non-positive duration. Never infer times from calendar dates. Observed replay is a separate mode with real gaps. A scheduled duration permits approximate along-route times only. Never credit visits, log synthetic events or silently convert a preview into an observed flight.

**Closest passes.** Do not sample the route to find sights. `ExploreIndex.along` already returns the exact closest pass on a great-circle path, including across 180° and near the poles. Extend it with a variant that also returns distance along the path, signed side offset (right positive, from the local course at the pass) and whether the pass is interior, meaning not at a path end. Query each contiguous part separately with a 130 km half-width (the longest range plus the lateral check). Never bridge a gap. Keep one pass per canonical place ID: the closest, then the earlier one. For an ambiguous antipodal or near-antipodal leg, use the existing deterministic interpolation midpoint to split that leg into two connected minor arcs ending at the actual endpoint. Both preview seeking and closest passes use those same arcs and their cumulative distances; the original part identity remains unchanged. Legacy Explore corridor reads keep their existing behavior.

**Assumed height.** A future flight has no altitude. Use `h = min(10,500 m, 5% of the distance along the path to the nearer airport)` and label it "typical cruise height". Observed heights are never replaced by this value.

**Range.** The first matching row applies, and never beyond the horizon `sqrt(h × (2R + h))` with `R = Geodesic.EARTH_RADIUS_M`.

| Sight | Range |
|---|---|
| Canonical Top City (daylight or unknown clock) | 60 km |
| Category `PEAK` or `VOLCANO` | 120 km |
| Explicitly reviewed large, identifiable landform | 90 km |
| Explicitly reviewed large urban ensemble | 30 km |
| Unknown extent or no aerially identifiable feature | Ineligible |

A ground rating, popularity, UNESCO `NATURAL`/`MIXED` status or a broad category never establishes aerial visibility. In particular Škocjan Caves, narrow Antelope slot canyon, Hol Chan underwater reserve and unreviewed small islands are excluded. The initial bounded identity policy below is keyed to the existing canonical UUID, never a translated name, guessed shape or a new entity; the source establishes feature identity/type/scale, not actual in-flight visibility. Add further identities only with the same evidence; omissions are deliberately conservative.

| Reviewed feature | Canonical identity | Evidence |
|---|---|---|
| Swiss Tectonic Arena Sardona | UNESCO 1179 | [Property](https://whc.unesco.org/en/list/1179/); golden landform |
| Monte San Giorgio | UNESCO 1090 | [Property](https://whc.unesco.org/en/list/1090/); golden mountain |
| Fann Mountains | `curated:fann-mountains` | [Tentative list 2107](https://whc.unesco.org/en/tentativelists/2107/), existing shortlist and standalone catalogue mountain landform |
| Jostedalsbreen | `curated:jostedalsbreen` | [Nordfjord](https://www.nordfjord.no/en/jostedalsbreen), existing shortlist and catalogue large ice cap |
| Grand Canyon | `curated:grand-canyon` linked to UNESCO 75 | [Property](https://whc.unesco.org/en/list/75/), reviewed UNESCO-to-curated mapping; large gorge |
| Namib | `curated:namib` | Existing World Icons catalogue desert with towering red dunes; distinct from UNESCO 1430 Namib Sand Sea |
| Haleakalā | `curated:haleakala-national-park` | [NPS geodiversity atlas](https://www.nps.gov/articles/nps-geodiversity-atlas-haleakala-national-park.htm), large shield volcano |
| Ivrea industrial city | UNESCO 1538 | [Property](https://whc.unesco.org/en/list/1538/); golden urban ensemble |
| Nice winter resort town | UNESCO 1635 | [Property](https://whc.unesco.org/en/list/1635/); golden urban ensemble |

**Eligibility.** A pass counts for the left or right window only when it is interior, at least 10 km to the side and closer than its range. A closer pass is hidden under the aircraft: list it as "Below", outside both scores. A pass at a path end is not listed.

**Side score.** Each eligible sight scores `weight × (1 − distance / range)`. Weight is 3 for Top Cities or `prominence` ≤ 250 (World Icons), 2 for < 1000 and 1 otherwise. A side's score is the sum of its best five sights, ordered by score, then distance along the path, then ID. When the clock is known, only sights where the Sun is up at the time of the pass count. List the others separately as passed in the dark. Without a clock count all and say that daylight is unknown.

**Verdict.** Both scores zero: no daylight recommendation. If the dark list is nonempty with known UTC bounds, distinguish known sights passed in darkness from a genuinely empty catalogue. Gap ≤ 15% of the larger score: comparable. Otherwise the larger side leads, and its certainty comes from repeating the score with the whole route moved 10 km left and 10 km right, keeping `h` and range fixed:

| Moved routes | Verdict | Wording |
|---|---|---|
| Same side leads in both | `FIRM` | "Estimated route: right side" |
| The other side leads in at least one | `DEPENDS` | "Depends on the route flown", with the best sights of both sides |
| Anything else | `LIKELY` | "Estimated route: probably right" |

A verdict’s strength describes stability under the model’s ±10 km shifts, never confidence in the actual future flight path. Put the provenance in the verdict itself (estimated route, or planned route when filed geometry is available); do not bury it in a note. Separately test a wider synthetic reroute that reverses a side, even when the nominal model is FIRM. Never show the score or a percentage. Name up to three sights, approximate times when known, the assumed great-circle route and the assumed height. This is a sightseeing heuristic, never a probability or an official place rating.

**Golden fixture.** ZRH (47.4647, 8.5492) to NCE (43.6584, 7.2159) with only these eight places, computed with the repository's `Geodesic` on 2026-12-24. Tolerance 0.01 for scores and 100 m for offsets.

| Place | Coordinates | Category · UNESCO · prominence | Offset | Score |
|---|---|---|---|---|
| Eiger | 46.5775, 8.0053 | PEAK · none · 202 | 16.0 km right | 2.60 |
| Jungfrau | 46.5369, 7.9625 | PEAK · none · 203 | 18.1 km right | 2.55 |
| Matterhorn | 45.9766, 7.6585 | PEAK · none · 13 | 26.1 km right | 2.35 |
| Mont Blanc | 45.8326, 6.8652 | PEAK · none · 197 | 82.1 km right | 0.95 |
| Sardona | 46.91667, 9.25 | SITE · NATURAL · 2179 | 66.5 km left | 0.26 |
| Monte San Giorgio | 45.8889, 8.9139 | SITE · NATURAL · 2090 | 70.5 km left | 0.22 |
| Ivrea | 45.4575, 7.86917 | CITY_SITE · CULTURAL · 2558 | 3.5 km left | Below |
| Nice | 43.70169, 7.27231 | CITY_SITE · CULTURAL · 2600 | 3.3 km left | Below |

Left 0.48, right 8.44. Moved 10 km left 0.70 / 7.44, moved 10 km right 1.36 / 3.80. Verdict: right, `FIRM`. The reverse flight gives left with the same numbers. These coordinates belong to the fixture; a catalogue correction does not change it.

**City lights.** Use only active, mappable canonical `CITY` rows from the offline snapshot belonging to `NATIONAL_CAPITALS` or `WORLD_TOP_CITIES_250`, deduplicated by canonical ID. The established daylight (including unknown-clock) Top City score uses weight 3 as before; capitals-only are not ordinary daylight candidates. Dark cities never vote in daylight and are not duplicated in the dark-attraction list. Only known-dark city passes are eligible for City lights, with the same interior/10 km rule, 60 km maximum and horizon cap. List at most three globally ranked cities, separately from daylight sights. Score weight is always 1; the same best-five-per-side, 15% gap and ±10 km route checks apply independently. Supply a separate night recommendation only when no ordinary daylight/unknown-clock eligible sight votes. A directional dawn/dusk recommendation continues to use the Sun rule and is not overridden by cities. No clock means no city lights or night recommendation. The list is not proof of actual illuminated buildings, weather or visibility.

**Sun.** TV-1203 establishes the pure daylight predicate from the existing `horizonEvents` formula; TV-1208 consumes it immediately and TV-1268 switches the live wrapper to the same helper only after its owning branch is resolved. A sight is in daylight when the Sun is up at the sight at the time of its pass (ground horizon, not the aircraft altitude); invalid coordinates are unknown, not darkness. For sunrise and sunset seen from the aircraft, evaluate the moving position and assumed height every 5 minutes, then bisect each change to ≤ 1 minute. Return the approximate time and the side of the Sun. Report glare on a side while the Sun is 0–25° high there. Suppress all clock labels without valid UTC bounds. No weather or visibility guarantees.

**Terrain.** For qualified surface data only, compare line-of-sight height to sampled surface with Earth curvature and common vertical datum. Unknown heights, voids or missing datum give unknown occlusion. No aviation navigation, safety or clearance use.

### Airport

Use OurAirports ident + runway row ID + end (le/he). Keep the physical strip, displaced thresholds and end designators distinct. Store nullable SI fields, paired coordinates, true heading, status and source edition. Feet × 0.3048 exactly once. Draw and label valid open land runways. No fabricated geometry from airport centroids. Closed, water and helipad surfaces cannot be selected as airplane runways. When both ends exist, selecting 07 means travel from that end toward the opposite end. Never treat a designator as a true bearing. Preserve the opposite direction and parallel suffixes. The default is whole-airport framing. An explicit local choice enables an illustrative straight approach or departure, with permanent Simulated label and reset. No wind prediction, implied clearance or fake taxi path. Clear choice on flight change or stale geometry. An observed track overlay alone does not establish a runway. For future official assignments require a flight-specific dated source.

## Imagery

Start with installed NASA imagery and Atlas. For online use try a single anonymous, rights-qualified public raster service per visible area, no account, token or billing. Start with metadata, then one bounded visible viewport only where allowed. A free data licence does not imply free serving, commercial embedding, export, retention or permission to bulk fetch. Record authoritative URL, access date, actual layer, CRS, matrix order, bounds, resolution, vintage, credit string, network destination, attribution visibility, rate limits and permission per use (display, 3D sampling, memory, disk, region, modified video). Unknown or denied means that use is disabled. Local test data and offline functionality remain available. No paid integration or task to acquire one.

| Candidate | First experiment | Stop rule |
|---|---|---|
| [NASA GIBS](https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/1.0.0/WMTSCapabilities.xml) | Discover a static Blue Marble EPSG:3857 layer and native matrix range. Use only for overview if sharper than installed art. | No airport-scale enlargement or dependency on daily cloud cover. |
| [GUGiK](https://www.geoportal.gov.pl/pl/dane/ortofotomapa-orto/) and [PNOA](https://pnoa.ign.es/pnoa-imagen/ortofotos-pnoa-maxima-actualidad) | Check authorized direct viewing at KRK and ALC. Otherwise use licensed downloadable sheets in local tooling only. | Reject unsupported projections for direct display. Never scrape WMS or WMTS into a pack. |
| [Sentinel-2](https://documentation.dataspace.copernicus.eu/Data/Sentinel2.html) | Optional offline preparation from lawful local quarterly mosaics or L2A RGB at 10 m. Respect [quotas](https://documentation.dataspace.copernicus.eu/Quotas.html). | No shared user credentials, live per-pan processing or airport HD claim. |
| [Copernicus DEM](https://dataspace.copernicus.eu/explore-data/data-collections/copernicus-contributing-missions/collections-description/COP-DEM) | Local GLO-30 DSM for bounded relief. Record required derivative attribution. | Includes vegetation and structures. No photoreal building or bare-earth claim. |
| [OurAirports](https://ourairports.com/help/data-dictionary.html) | Extend current runways.csv input and preserve its licence and provenance. | Not a source of active assignments or schedules. |

Use a policy-selected provider descriptor and request (source ID, edition, layer, matrix, z, x, y, density, style) with that entire tuple as cache key. No arbitrary URL from scripts. Return texture plus georeference, credit, native metres/pixel, acquisition interval and expiry or a typed unavailable result. Distinguish aerial from satellite. Resolve the sharpest authorized native coverage for the requested use and scale. At equal resolution prefer newer capture then stable ID. At >2× native magnification indicate limited detail, offer Atlas and stop requesting child tiles. Unknown dates remain unknown.

Default network off for imagery until explicit selection and existing privacy disclosure. Send only necessary tile coordinates to approved origins. No user/flight IDs, precise GPS fields, search strings, analytics joins or account headers. Explain that tiles disclose viewed area and IP. Respect reduced data and offline controls. Reuse OsmTileController placement, cancellation and LRU mechanics but isolate provider policies. Limit to visible tiles, no speculative fetch and 4 concurrent requests. Default no disk. Reject oversized/corrupt data before allocation.

**One image budget.** The [map decision](EXPLORE_MAP_DECISION.md) limit covers all decoded images together, not each layer: 48 MiB on Android and iOS, 64 MiB on Web and desktop, or a lower device or provider cap. Explore tiles, globe tiles and the globe's bundled picture share it. A 4096 × 2048 RGBA picture with mipmaps takes about 43 MiB, so load it at 2048 × 1024 (about 11 MiB) or release it before globe tiles load.

**Retries.** The automatic retries in `OsmTileController` stay for CARTO only. Imagery has none: a failed tile may be requested again after 15 seconds when the user moves the map back to it, or on an explicit Retry. On 401/403 disable the source for the session. On 429 wait for Retry-After. On timeout, missing tile, eviction or context loss keep aligned parent or Atlas, pins and camera. No paid spillover. No pack archives in Git, no central imagery upload. If no public endpoint qualifies, ship the local path, hide the Satellite and Hybrid choices and mark online coverage pending.

## Film

Owner-only desktop controls and server-side role checks for this phase, including video export. Public editorial projects take approved TV-516 facts only. Separate personal projects use existing authorized aggregate redacted Wrapped inputs only. Never share raw history with editorial tools or grant ordinary users new video creation. Keep vector playback, PNG and ZIP intact. Use MotionScript v2, existing schema limits, immutable revision and asset manifest hashes. Input media must be owned or cleared, local and opt-in. No fetching tiles while rendering. A screen-only licence cannot become an export via texture reuse. Missing rights stop export with the source ID. Local fallback to approved art requires a new preview and explicit approval. Keep required credits readable for the required duration.

Reference fixture lasts 2700 frames at 60 fps. Frames [0,180) establish Earth and hook, [180,360) compare a runway and distance, ten consecutive 216-frame rank slots [360,2520), [2520,2700) final hold and credits. Within each slot use 54 frames to travel, 108 for trace and aircraft, 54 for readable hold. Preserve labels through adjacent phases when necessary. Use fictional data for CI, independently reviewed dated facts before any real ranking. Distinguish endpoint distance, observed track length, schedule and airborne time. No claim that a route operates today from a runway file. Visual direction is Tripventory typography, semantic accent, quiet shadows, stable badges and protected top/bottom/right overlay areas. No copied third-party artwork. Keep both portrait formats, silent local output, no social posting, no remote rendering. External tools can draft only.

## Verification

Each E13 ticket below names the owning area, behavior, failure case and focused check. Tests with the named prefix are to be added alongside the implementation if absent. Use scripts/check.sh shared, composeApp or backend with the given filter, prove a nonempty selection, and record exact counts and revision. For source work keep metadata and reproducible commands, never private media or bulk images. Use synthetic fixtures in CI. In UI work reuse DESIGN_SYSTEM and PRODUCT_PRINCIPLES §5, existing seven locales, 360/390/412 dp and wide, the dark theme (the app has no light theme), 200% text, keyboard, screen reader, reduced motion and registered real captures. Preserve camera on layer change, avoid map-label collisions, give an equivalent list. Inspect before and after at the same camera. All network and GPU work is lazy. Verify cold launch and inactive screens make zero added image requests and no texture allocations. Hardware results must identify device, build and dataset. Do not count CI software rendering as device qualification.
