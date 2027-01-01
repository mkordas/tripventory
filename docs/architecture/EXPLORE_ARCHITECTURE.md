# Living Atlas — pinned technical contracts

Binding for TV-800–893 ([product contract](../product/EXPLORE_LIVING_ATLAS.md), OD-37). Each ticket links one section; read only that. Names below are the names to use. Numbers marked *(default)* are starting values that the named ticket calibrates and then records here; everything else changes only with an explicit escalation.

## Principles

1. **The catalogue is small; the client owns the map.** The curated attraction + UNESCO union is about 1,600 places and uses the existing sync mechanism on each client via `GET /api/v1/places/snapshot` (TV-261, `PlaceLocalStore`). Filtering, sorting, clustering, counting, radius and corridor queries are pure `:shared` functions over that snapshot. There is **no server viewport, cluster, radius or corridor endpoint** and no cursor. The design holds up to 20,000 places; beyond that, revisit this section before adding places.
2. **The server contributes bounded owner state:** existing touched-entity footprint plus qualifying evidence summaries and Want episodes (O(U + E + W), with E evidence and W intent history). Current state loads without full history; page history separately as needed and label partial projections.
3. **One renderer per concern:** one shared Compose marker/art layer on every platform and basemap; one `PlaceArt` renderer for UI, Studio and Motion.
4. **Raw auto-visit location stays on the device.** The detector runs locally; the server receives an identified place visit and a coordinate-free receipt, which still disclose where a person was. Existing separately consented trip-track recording is unchanged. OSM tile requests and external navigation can disclose map area to their providers; TV-888 reviews this explicitly.
5. Reuse, never fork: footprint, evaluator, `HumanCheckInSheet`, Discovery Inbox, `OfflineOutbox`, `ChunkedLocalStore`, archive/erasure, `ScreenStates`, Motion frame contract.

## Catalogue index

Package `shared/.../explore/`.

```kotlin
data class ExplorePlace(
    val id: String, val name: String, val lat: Double?, val lon: Double?,
    val categoryCode: String?, val unescoKind: UnescoKind?,      // CULTURAL | NATURAL | MIXED
    val rarity: RarityTier?, val prominence: Int,                // lower = drawn first
    val countryIso3: List<String>, val setCodes: List<String>,
    val artKey: String?, val componentCount: Int, val componentPoints: List<GeoPoint>, val autoVisit: AutoVisitMode  // AUTO | SUGGEST | OFF
)
data class ExploreQuery(val bounds: GeoBounds?, val filter: ExploreFilter, val sort: ExploreSort, val origin: GeoPoint?)
class ExploreIndex(places: List<ExplorePlace>) {
    fun query(q: ExploreQuery, state: ExploreState): ExploreResult        // ordered ids + Counts(total, been, want)
    fun nodes(q: ExploreQuery, state: ExploreState, zoom: Int): List<MapNode>
    fun within(center: GeoPoint, radiusM: Double): List<Hit>              // distance + initial bearing
    fun along(path: List<GeoPoint>, halfWidthM: Double): List<Hit>
}
sealed interface MapNode {
    data class Place(val id: String) : MapNode
    data class Cluster(val key: String, val lat: Double, val lon: Double, val total: Int, val been: Int,
                       val want: Int, val topPlaceId: String, val bounds: GeoBounds) : MapNode
}
```

- **Invariant (property-tested):** for one query and state, `nodes` covers every mappable id of `query` exactly once. An unmapped count/list is separate, never a fake pin at (0,0). At world/global scope total = mapped + unmapped; viewport counts cover mapped IDs only. Serial properties match if any verified component or primary point is inside; choose one deterministic visible anchor for their counting node, expose other components as non-counting detail markers. No component is a second collectible. Adjacent grid collisions and maximum-zoom overlaps must expose a cluster/spider list rather than hiding places.
- **Clustering:** Web-Mercator grid at the integer zoom, cell 64 dp *(default)*; a cell with one place, or whose places all fit without overlap at `zoom ≥ 15`, yields `Place` nodes; key = `z/x/y`, stable across pans. `topPlaceId` = lowest `prominence`, ties by id.
- **Bounds may cross the antimeridian** (`west > east`); distances are great-circle.
- **Prominence:** World Icons rank `r` → `r`; other curated sets → `250 + rank`; UNESCO-only → `1000 + ordinal of unesco_ref`.
- **Snapshot:** TV-804 adds `unescoKind`, `prominence`, `artKey` (the existing `illustration_asset_key`), `componentCount`, `autoVisit` to `PlaceSnapshotEntryDto` and bumps the codec (`TVPL1` → `TVPL2`; an old local copy self-heals through the existing resync). Include all verified component points (bounded by real edition, no silent truncation), country IDs/ISO3 list, localized display names or the existing localized lookup with explicit fallback, and active/closed/historical eligibility. Profile data has its own version and invalidation. Retain the old codec/API compatibility during rolling update; verify actual coverage, translations, missing geometry and snapshot quota against TV-261/293/294. Exact count and art manifest use the same canonical edition; unresolved referenced UNESCO aliases require explicit owner resolution, never silent dedup.
- **Budgets (20,000 synthetic places, reference mid-range Android):** build ≤ 50 ms, `query` + `nodes` ≤ 8 ms, no work per animation frame — recompute on camera settle, on integer-zoom change and on state change only.

### Additive catalogue facets and shared cards

The scalar `categoryCode` in the pinned model is the **primary** kind, not the complete classification. `unescoKind` and `setCodes` remain independent; where reviewed metadata supplies additional kinds, expose their codes additively without breaking existing snapshot clients. The same canonical entity ID may match multiple facets; one row, one counting marker, one Been state and one entity TP award. All relevant surfaces (search, preview, detail, hunt, list, filter and map selection) retain these facets. E.g. a verified landmark in UNESCO and World Icons shows both designations/memberships in addition to its kind. Do not infer UNESCO from text or geography; use canonical reconciled metadata. Active system-set memberships, not editorial catalogue rows alone, determine set filters. Compact cards may wrap or expose an accessible overflow control; details reveal all labels. Use shared localized labels, PlaceArt and rarity; no per-screen artwork or scoring. See [Product Principles §4](PRODUCT_PRINCIPLES.md#4-cross-feature-consistency-and-regression-prevention-mandatory).

For Hunts (including TV-353), obtain collected and missing IDs from the existing footprint and authoritative membership, not a second visit-existence query. The same eligibility controls the affordance and endpoint. Use a single atomic check-in with selected country sides, first-visit-safe retry semantics where applicable, and shared local/global invalidation. Handle stale pages, skipped vs genuinely empty state, detail failures and concurrent submission explicitly.

## Explore state

GET /api/v1/explore/state is owner-only, Cache-Control: private, no-store, ETag = revision. Return catalogue edition, authoritative state revision, current per-place evidence summaries and current Want intent. A revision-bound paged history read supplies additional evidence/closed intents on demand for Time Machine and exports; avoid unbounded response. Current summaries must be sufficient for correct Been and current fulfilment, including count of independent surviving evidence; when pending mutations make a summary insufficient refresh or mark uncertain. Reuse existing footprint/visit/stop precision and IDs; no duplicate visit ledger.

- Each active qualifying visit or completed non-transit stop contributes its stable evidence ID, local date precision and supported actual interval (lower/upper bound in local civil time or UTC when known); unknown stays unknown. Preserve enough evidence to recompute after individual deletion, restoration, correction, canonical merges or outbox changes. Do not equate created_at, import time or edit time with occurrence.
- For current Been, use the existing footprint. For a Want episode, a qualifying actual occurrence definitely after the intent starts and before its explicit end (if any) fulfils it; a definitely earlier occurrence does not. Same-day DATE_ONLY, month/year intervals crossing the boundary, and undated evidence are indeterminate and leave intent open unless the user explicitly confirms fulfilment. Never fabricate time or automatically reclassify from an import's timestamp. A later repeat visit can fulfil Go again. Explicit manual fulfilment uses a selected active qualifying evidence ID, not a new visit, and is invalidated when that evidence is removed or no longer qualifies. Undo/correction recomputes.
- GHOST = neither; WANT = open intent and not Been; INKED = Been without open intent (or fulfilled intent); GO_AGAIN = Been with open intent. Unknown fulfilment remains open with neutral wording; no false claim that a dream was fulfilled. Fulfilment duration only when actual dates support it; date precision is shown, never fake duration. The explicit fulfilment action is optional, not a prompt on every visit.
- Client ExploreState = server evidence plus pending existing visit/stop/outbox operations, keyed by account. A pending removal of one evidence must not remove Been while another survives. On revision/edition mismatch refresh atomically; label partial/stale state and do not invent exact historical totals. Public map data may be cached separately. Sign-out clears all private state.

## Want

- Keep one current private intent per place; use a small intent episode history (stable episode ID, user/entity ID, wanted_at, closed_at nullable, row version, optional explicit fulfilment evidence reference). A new Want after an earlier fulfilled/cleared intent closes any previous open row at the new intent boundary and starts a new episode; clearing an open Want closes it. No mutable visit flag or scoring. Retain closed episodes solely for the owner's dream history/exports; allow explicit history removal and account erasure. No duplicated derived fulfilment rows.
- PUT and DELETE on /api/v1/explore/want/{geoEntityId} use an explicit operation ID, expected intent revision and desired action. Server records canonical action order/time; offline client time is bounded and marked uncertain if untrusted, never silently rewritten into a proven historical time. Duplicate retries preserve original result; stale mutation cannot erase a later intent. Conflict resolution uses the existing outbox/conflict policy, not arrival-order last-write-wins. A separate owner-only action can explicitly link/unlink fulfilment to an active qualifying visit where chronology is ambiguous.
- Canonical merges preserve non-overlapping episode history and current intent; overlapping intents resolve deterministically with no fabricated duration, preserve evidence links where valid. Retired IDs remain history only; never resurrect as active without approved mapping. TV-272 archive round-trip, deletion, account isolation and erasure cover episodes and links.
- No visit, activity, TP or footprint write — ever. Not a note, list or capsule (TV-712). Only ordinary Been evidence awards progress.

### Historical projection

Time Machine is a retrospective view over the current corrected record and current catalogue edition, not an audit of past app state. At cutoff 31 December, mark Been only if an actual qualifying occurrence is definitely on or before that cutoff. Unknown or intervals crossing a cutoff remain in a separate uncertain bucket. Never use ingestion time as travel time. Repeated visits and removal/correction/restore are resolved per evidence; current state and historical totals agree at the final cutoff except undated/uncertain evidence, shown separately. Want history uses actual recorded intent episode bounds and supported fulfilment dates; pre-feature history is unavailable, not inferred. Explicit fulfilment with uncertain occurrence appears as undated/uncertain; no arbitrary historical placement. Reuse existing era scrubber and evidence projection, not a second history engine.

## Map surface

Package `composeApp/.../explore/map/`.

```kotlin
class MapCameraState(center: GeoPoint, zoom: Double)   // zoom 1.0..18.0, north-up, no tilt
    fun project(p: GeoPoint): Offset; fun unproject(o: Offset): GeoPoint
    val visibleBounds: GeoBounds; suspend fun animateTo(...); fun fit(bounds: GeoBounds, padding: Dp)
enum class Basemap { ATLAS, OSM }
@Composable fun ExploreMap(camera: MapCameraState, nodes: List<MapNode>, selectedId: String?,
    onTap: (MapNode) -> Unit, onSettled: (GeoBounds, Int) -> Unit, modifier: Modifier)
```

- Gestures (shared code): drag, fling, pinch, double-tap, two-finger tap out, wheel, `+`/`−`/arrow keys, focusable node traversal in prominence order. Horizontal world wrap.
- **`ATLAS` basemap:** the bundled [offline atlas](OFFLINE_ATLAS.md) with relief, waters, borders, roads, runways and names; visited-country tint from the existing country state on `world_territories.bin`, which is also the flat fallback. Used for `zoom < 4` *(default)* and whenever OSM tiles are unavailable, offline or not yet approved. Zero network.
- **`OSM` basemap:** implemented by TV-802 exactly as the TV-800 decision record says. Whatever the stack, the contract is: it obeys `MapCameraState`, shows attribution, never blocks the marker layer, fails over to `ATLAS`.
- **Offline countries (TV-834):** `OfflineRegions` downloads one map file per country, keeps it on the device and draws it when the live map cannot. A source must be listed in `OfflineTileSources` with reviewed terms that permit it. The only one is our own set of [country maps](../../scripts/map-tiles/README.md) (OD-67), listed in the bundled `offline_countries.json`; while that list is empty the feature is hidden. Countries of upcoming flights download by themselves on an unmetered connection while the app is open. See the [TV-834 status](../implementation/status/TV-834.md).
- **Markers:** one shared Compose layer above either basemap draws `PlaceArt` glyphs and cluster rings at `camera.project(...)`. If TV-800 selects a native map view that cannot stay frame-locked to a Compose overlay, the adapter instead receives the same `MapNode` list plus bitmaps from `PlaceArtRasterizer`; the decision record states which. No product logic in adapters.
- **TV-800 decision rule.** Candidates: (A) MapLibre (Native on Android/iOS, GL JS on Web) with self-hosted vector tiles (e.g. one PMTiles file on existing object storage) and a custom style; (B) a shared Compose raster-tile layer over provider or self-rendered tiles in the custom style. Choose A only if it passes on all three platforms **including Wasm**: marker overlay frame-locked or bitmap-symbol path proven, no npm/JS build workflow (a vendored, hash-pinned script must be included in the exact dependency/rights review under OD-38), iOS without Swift product code beyond the allowed launcher. Otherwise choose B. Record tile source, style ownership, attribution, cache/offline terms, monthly cost at 1k/10k/100k MAU and data-processing terms. **TV-888 records qualification under OD-38**: MapLibre if all platforms pass, otherwise shared Compose; compliant free/self-hosted tiles at zero incremental cost. Escalate fees, unresolved rights/privacy or scope exceptions, not the accepted stack choice; public OSM raster servers are not a production source. If neither candidate has a qualified zero-cost tile source, keep ATLAS and block the full release; an ATLAS-only release requires a separate owner scope decision, not an automatic fallback for TV-836.

## Place art

### Asset format

- One SVG per place. The owner-approved production edition lives under [`catalogue-art/places/production/`](../../catalogue-art/places/production). Candidate drawings use `catalogue-art/places/<shard>/<artKey>.svg`. Canonical review resolves protected landmarks from their production file even when the registry row is still awaiting its broader catalogue review.
- Catalogue `artKey` follows the existing `illustration_key` (`sight-<slug>` / `unesco-<ref>`). Taj Mahal has the canonical key `sight-taj-mahal`, the historic pack key `unesco-0252`, and the numeric spelling `unesco-252`. These resolve to one pack drawing and one raster cache entry. The approval manifest records the mapping and preserves the original compiled index.
- `scripts/place-art.sh pack` compiles from the production directory for the bundled destination. Preview and protocol sources require a separate output directory. `scripts/place-art.sh sheet --shard production` reads the bundled pack and renders both states at 24, 36, 48, and 128 dp. The 36 dp sample uses the map glyph, and the light sample uses the offscreen paper palette.
- [The production approval](../../catalogue-art/places/production/owner-approved.json) binds the three exact SVGs and the pack to PR #249. CI checks the original Git blobs and protects the approval and raster baseline against trusted main. Any replacement requires a documented owner decision and a new provenance binding. SVG geometry, the historical accent colors, and pixel checks must survive routine refactoring.
- **Subset:** `viewBox="0 0 96 96"`; `<g id="backdrop|subject|detail|accent">` in that order; paths and basic shapes; fills and strokes by token class only (`t-ink`, `t-shade`, `t-mid`, `t-light`, `t-paper`, `t-a1`, `t-a2`, `t-foliage`, `t-brick`); stroke widths 1.5 / 2 / 3. No gradients, filters, SVG text elements, images, scripts, external references, embedded fonts or raw colours. No captions or labels in artwork. Exception: when lettering is the physical landmark itself (currently only `sight-hollywood-sign`), original hand-drawn path outlines of the landmark may be used, subject to rights review; never use fonts or SVG text.
- **Budget:** ≤ 60 paths, ≤ 1,200 path commands, ≤ 8 KiB source in all JVM authoring operations (`PlaceArtAuthoring`: validate, sheet, pack and recognize). The low-level parser retains its conservative 6 KiB default; the shared authoring policy explicitly supplies 8 KiB. No runtime geometry or binary limit changes.
- **Accents:** up to two hues per place from the fixed 12-hue atlas palette, declared in the brief. The optional fixed material tokens supply muted natural vegetation (`t-foliage`, dark `#78985C`, paper `#587743`, wire ID 8) and fired-brick shadows (`t-brick`, dark `#94503F`, paper `#783F30`, wire ID 9) without consuming an accent slot. Existing IDs, palette values and pack layout are unchanged. Ghost rendering uses the same neutral conversion as the other tokens. `fixtures/STYLE.md` is the frozen historical synthetic-fixture review direction, not the current authoring token list; it remains byte-identical to preserve its bound reviews.
- **Compiled pack:** `composeResources/files/art/places-NN.bin` chunks `< 512 KB`, indexed by `artKey`, loaded lazily per chunk, LRU-bounded. No path data in `.kt`.

### Renderer

```kotlin
enum class ArtLod { GLYPH, ICON, PLATE }        // ≤ 28 dp · 29–72 dp · > 72 dp
enum class InkState { GHOST, WANT, INKED, GO_AGAIN }
@Composable fun PlaceArt(artKey: String?, category: CollectibleCategory?, state: InkState, size: Dp,
    rarity: RarityTier? = null, postmark: Postmark? = null, progress: Float = 1f)
object PlaceArtRasterizer { fun bitmap(artKey: String, state: InkState, sizePx: Int): ImageBitmap }
```

- `GLYPH` draws the `subject` silhouette (+ `accent`); `ICON` adds `detail`; `PLATE` adds `backdrop`. `GHOST` = the same visible LOD layers in a muted pencil palette, retaining the silhouette and details; `WANT` = ghost + ribbon; `INKED` = full tokens; `GO_AGAIN` = inked + ribbon. Ribbon, rarity frame and postmark are drawn outside the artwork by the renderer, never baked in.
- `progress` 0→1 inks layers stroke by stroke (ink-in moment, motion scenes). Reduced motion renders `1f`.
- Missing or failed art: the TV-207 category emblem in a quiet rounded category tile, distinct from custom illustrations; counted as not covered.
- The same draw function backs `CollectorMark` (Studio/Wrapped) and Motion scenes through the existing frame contract (TV-535): `CollectorMark.Place(artKey, state)`.

### Registry and briefs

- `catalogue-art/registry/<shard>.tsv`: `artKey · geo slug or unesco_ref · shard · hero · status (BRIEFED|DRAWN|REVIEWED|REJECTED) · source hash · sibling_of`. Exactly one row per active canonical attraction of the pinned catalogue edition (bijection, CI-checked); aliases share the row of their canonical id (`unesco-curated-map.tsv`).
- `catalogue-art/briefs/<shard>.tsv`: `artKey · subject · viewpoint · must-show features (2–4) · accents · references (URL + licence, ≥ 2) · notes`. The brief is written **before** drawing and is the factual checklist for review. Drafts additionally carry candidate features, readiness status, signature feature, representative component, composition, visual story, avoid/lookalike/distinction guidance, cultural sensitivity, and reviewer. Heuristic features belong only in `candidate_features`. READY requires per-place review JSON under `catalogue-art/reviews/<shard>/<artKey>.json`, separate declared author/reviewer, date, exact source and feature evidence, rights attribution, and fingerprints binding canonical inputs and approved brief. DRAWN/REVIEWED require an existing SVG whose bytes match the source hash. Offline evidence validation is structural, not a substitute for factual review. Review schema v2 binds the sorted canonical component IDs and coordinates per property (a change invalidates only that property). Serial READY evidence requires componentSelection with scope COMPONENT (a pinned componentRef) or PROPERTY_SYMBOLIC (no componentRef and an explicit documented symbolic rationale); at least one source must attest the same scope, reference and named motif. PROPERTY_SYMBOLIC is not permission to depict a particular unverified physical component. When external material is used, READY references must be specific and rights-checked. TV-890 alone can sketch original work from merged DRAFT briefs outside production; a source-free original golden brief uses the owner PR review record in the [golden workflow](../explore-art/GOLDEN_SET_EXECUTION.md). This does not bypass canonical component pins, SVG binding or release review. `scripts/generate-art-registry.py --check --require-ready --shard golden` gates production promotion for the 24; normal shard readiness is unchanged.
- **Icon concept review is separate from production readiness.** The GLYPH should express one primary iconic association at 24 dp, optionally one secondary clue; ICON adds distinguishing detail, PLATE adds context. General knowledge can establish an editorial concept for a familiar motif without photo research. Record HIGH (recognizable), MEDIUM (association plausible but refine), or LOW (research needed); these are editorial confidence, not READY or G3/G4. Use research for unfamiliar motifs, uncertain architecture, species, serial components and any actual visual references. Never infer factual or rights approval from concept confidence. Every brief has one active signature and composition; explicit 24 dp / 48 dp / PLATE instructions override shared defaults, otherwise the live `--icon-audit` resolves glyph = primary signature, icon = at most one distinguishing active cue if legible, plate = documented context. Keep the existing site-specific composition alongside those defaults; do not duplicate boilerplate into every row.
- **Shards:** groups `non-unesco` (8), `unesco-natural` (6), `unesco-cultural` (26, includes mixed). Within a group, order by UNESCO region → country → name so that neighbours are culturally related (the 40 Gothic cathedrals are drawn and compared together), then cut into bounded contiguous shards (target ≤ 45 places; split if real edition exceeds capacity). Pin edition and stable assignments in `catalogue-art/assignments.tsv`; append additions to unclaimed capacity or create explicit new shard tickets, never move claimed work. Use per-shard registry/pack ownership with deterministic aggregate index to avoid shared-file contention. PR CI compares the ledger (including retired reservations and append-only order) and existing shard ticket/file/pack ownership with the trusted base commit using `--check --base-ref`; coordinated edits cannot silently move existing work. An intentional migration requires separate owner-reviewed changes to this invariant.
- `hero = true` for the World Icons rank ≤ 100 and every golden place.

### Shard contract

Applies to TV-837–868 and TV-872–879.

1. Draw exactly the `artKey`s of your shard in the approved direction (`catalogue-art/STYLE.md`, golden set from TV-890). Before drawing, pass the shard readiness gate; follow each READY brief and fix a wrong brief in the same PR, with renewed factual review. For any of the three protected references, reuse the existing production SVG as-is and keep its pack identity.
2. Original work only: references establish facts, they are not traced; no copying of existing illustrations, logos or the UNESCO emblem; no generated-image tracing; no template recolours.
3. Each PR may cover the entire shard. Embed in its body the contact sheet (`scripts/place-art.sh sheet --shard <group>/<nn>`). The ticket is `IMPLEMENTED` only when `scripts/place-art.sh validate --shard <group>/<nn>` reports 100 % `REVIEWED`.
4. Touch only your shard's sources, its brief file, its review evidence, its registry rows and the generated pack chunks.
5. A place you cannot make recognisable goes to `REJECTED` with a reason — never a weak drawing.

### Quality gates

| Gate | Who | Passes when |
|---|---|---|
| G1 structure | `place-art.sh validate` | subset, budget, tokens, bounding-box occupancy 70–92 %, essential silhouette features remain legible at 24 dp (test rendered pixels; fine plate-only details exempt) |
| G2 distinct | validator | 32×32 glyph silhouette IoU > 0.85 flags independent pair review, not automatic rejection of genuinely similar sites; reviewed sibling exceptions require distinguishing features at ICON size |
| G3 factual | reviewer | every must-show feature of the brief is visible and correct against the references |
| G4 recognition | independent reviewer (another session; sees the ICON render and five names: the true one and the four nearest by category and country) | picks the true name from shuffled plausible options without seeing filenames/brief; serial/abstract motifs are tested against the brief's motif description. Record independent reviewer and failed attempts; no automatic pass from an author or validator |
| G5 direction | owner | Concept #3 in PR #249 and OD-39 establishes the style. The owner samples later contact sheets against the approved production miniatures. |

`place-art.sh` wraps the Gradle task `:composeApp:placeArt` (JVM target, production renderer): `validate`, `sheet` (24 / 48 / 128 dp × ghost / inked × light / dark PNG), `pack`. `--final` still requires the whole active edition `REVIEWED` (TV-901). TV-817 uses `validate --featured` for the exact featured golden source/evidence coverage, and `validate --featured-release` for the additional runtime coverage gate: all 24 reviewed originals must match the bundled production pack. The source check alone is not release approval. Outside that edition, a labelled category emblem is supported but never counted as an original. Every REVIEWED row also requires `catalogue-art/artwork-reviews/<shard>/<artKey>.json`: schemaVersion=1, artKey, svgSha256, placeSha256, briefSha256, directionSha256 (actual STYLE.md bytes), factualReviewSha256 (actual factual review JSON bytes), rendererVersion. TV-870 must verify the renderer version against the actual renderer, attach and validate G1–G4 outcomes (including independent G4 reviewer and attempt), and refuse stale evidence before marking REVIEWED. TV-817 must invoke the same checks; a matching hash alone never grants visual approval.

## Automatic visits

### Profiles

- Versioned profiles in sharded static resources: canonical key, mode, verified visit-zone geometry (circle only where appropriate, polygon/multipolygon or multiple approved zones), excluded areas, dwell, accuracy/motion bounds, point role, sources/rights, reviewed_on, compatibility group and version. Class defaults are suggestion-only and cannot by themselves qualify a suggestion without a reviewed safe zone. Effective mode and profile version are synced atomically with the local profile bundle; absent/stale/mismatched profiles cannot auto-award.
- **`AUTO` requires reviewed physical-presence zones** that exclude roads, adjacent hotels/buildings, inaccessible areas and other false-positive surfaces; containment includes the entire accuracy disc. Circle-only profiles require evidence the whole circle is appropriate. Without one the mode is `SUGGEST`. Always `SUGGEST`: transboundary properties (country side is an explicit choice, OD-01/15), peaks and volcanoes, caves, multi-component properties, large areas. `OFF`: unsafe, closed or inaccessible places.
- Initial candidate pool: World Icons 250 and compact single-component UNESCO cultural properties. Enable only individually qualified profiles, not an arbitrary coverage target. Unsafe/closed OFF; representative-only or ambiguous points SUGGEST only with reviewed safe suggestion geometry; otherwise OFF.

### Detector

Package `shared/.../explore/autovisit/`, pure and deterministic.

```kotlin
class AutoVisitDetector(profiles: (String) -> VisitProfile?) {
    fun onFix(fix: LocationFix): List<Detection>            // Detection.Visit(placeId, receipt) | Detection.Suggest(placeId)
}
object GeofencePlanner { fun plan(here: GeoPoint, index: ExploreIndex, state: ExploreState, limit: Int): GeofencePlan }
```

- **Valid fix *(defaults, calibrated by TV-825)*:** accuracy ≤ 25 m, age ≤ 30 s, not flagged mock, speed ≤ 3 m/s, monotonic sample time and plausible movement (unknown speed requires derived consistency). **Inside:** entire uncertainty disc inside an approved visit zone and disjoint from exclusions; handle antimeridian and invalid geometry conservatively.
- **Visit (`AUTO`):** ≥ 3 independent inside fixes spanning ≥ profile dwell (default 5 min), no gap > 2 min, no intervening outside/invalid fix; duplicate/stale fixes do not count. Overlap defaults to SUGGEST for affected candidates unless an explicit reviewed compatibility relation permits both (e.g. cathedral and containing historic centre with independently satisfied criteria). Never infer a feat or country side.
- **Suggest (`SUGGEST`):** ≥ 2 valid fixes in a reviewed suggestion zone within 2 min. Deduplicate suggestions; dismissal suppresses that place until the user resets it in settings. Nearby alerts never create evidence.
- Skip already Been, suppressed or OFF. Raw sample window ≤ 15 min, memory only, cleared on stop/revoke/account switch. Persist only bounded encrypted account-scoped coordinate-free receipts awaiting sync and stable suggestion IDs; no raw sample persistence. Raw verification windows remain device-only even in crash reporting.
- `GeofencePlan`: the nearest `limit` eligible places (uncollected `AUTO`/`SUGGEST`, plus open Wants for nearby alerts) with radius `max(profile, 150 m)`, and a bounded re-arm region based on the nearest omitted candidate, movement and platform limits, not the farthest monitored place alone. Re-plan on significant movement, re-arm exit, catalogue change or expiry; reserve a slot, handle no candidates and sparse regions without constant wakeups. Geofence entry is a wake hint, never a visit; platform capability/permission failures fall back to foreground only.

### Commit

- Enum `VisitSource` gains `GPS_AUTOMATIC` (Tier A direct evidence, OD-37; never `DERIVED_PROPAGATION`). Created through the existing visit command (`POST /api/v1/visits`, outbox `VISIT_CREATE`), day precision = local date of the first inside fix.
- **Receipt** (stored with the visit, no coordinates): `profileVersion · consentEpoch · firstFixAt · lastFixAt · localDate · zoneId · independentFixCount · worstAccuracyM · trigger (FOREGROUND|GEOFENCE|TRIP_RECORDING) · stable detectionId`.
- **Server checks:** owner; historical consent epoch and trigger were valid for the whole observed interval, profile version approved at capture and still acceptable (unsafe/withdrawn profile → review only); receipt sane and ≤14 days old, independent fixes ≥3, dwell ≥ profile, no future or inconsistent date/zone. Separate standing foreground consent, background interval and revocation. Natural expiry or normal stop ends capture but permits previously qualified queued receipts within the window; explicit revoke cancels unsynced automatic receipts for that epoch across devices; stale consent/receipt conflicts route to review or discard without awarding. Dedup under existing user timeline lock by stable detectionId and canonical first-visit policy across dates/devices/manual stops; existing live visit wins. Tombstone rejects until explicitly reset. Timeline rules unchanged.
- **Undo** = existing soft delete + owner-scoped suppression row, atomically. Restore from Trash keeps suppression. Settings lists suppressed places/suggestions and offers explicit reset (future detections only, no resurrection of rejected receipts). Distinguish suppression reason and revision, reject old queued detection IDs after reset. Account erasure and archive cover consent epochs, receipts and suppressions.
- **Trust statement (shown in the privacy text, not hidden):** an automatic visit is self-asserted evidence exactly like a manual check-in; there is no anti-tamper claim and the server never sees coordinates. Should rankings ever be published (TV-276), they must revisit this.
- Consent settings, receipts and tombstones are in the archive and are erased with the account. No coordinates in logs, analytics or shares.

### Platform

- `LocationSource` ports feed `LocationFix` to the detector: **foreground** (Explore open, when-in-use permission, ~10 s balanced updates), **trip recording** (existing `DeviceLocationRecorder` samples), **Travel Mode**.
- **Travel Mode:** OS region monitoring for the `GeofencePlan` (Android ≤ 60 regions, iOS ≤ 18 + re-arm); on entry a verification burst of ≤ 8 min of precise fixes (Android: foreground service with notification; iOS: background location indicator), then stop. Re-plan on re-arm exit. Background permission is requested only when Travel Mode is switched on. Finite Travel Mode expires at `expires_at`; until-off is a separately explicit duration with persistent visible status and periodic reminder, not described as expiring. Reboot re-arm only with valid consent and platform authorization; otherwise explain and require reopening the app. No silent bypass of force-stop or OS limits. Use the framework location APIs already in the app; a new location SDK or Play Services dependency is outside the approved framework-only design and needs explicit approval first (OD-40/51).
- **Energy budget:** incremental ≤ 2 percentage points per 24 h over matched baseline with no bursts, plus measured typical travel-day burst cost (TV-825). Validate on real OS versions/devices and report misses, delayed wakes, force-stop/permission limits.
- Web: one-shot location for Around Me only.

## Testing

Pure common tests first (`ExploreIndex` invariant and antimeridian properties, derived status table, detector replay fixtures: drive-through, train, flyover, hotel next door, GPS jitter, mock, gaps, nested places, border). `MockEngine` for the client API; Testcontainers PostGIS for Want, state, commit, archive and erasure; cross-account isolation on every new endpoint. Playwright Wasm smoke for map + list + Been/Want with zero console errors. Golden renders for `PlaceArt` at three LODs × four states. Device qualification is recorded evidence (TV-825, TV-836), not a CI job.

## Additional discovery and export contracts

TV-891: Hidden Gems = existing Rare+ uncollected lens (no invented popularity); Wonder Density = local aggregation of exact distinct filtered IDs at fixed zoom/scale, labelled count versus area-normalized density. Optional airport layer reads existing airport catalogue separately, no airport-to-city inference and no effect on attraction counters. Journey corridor remains TV-830 (actual trace only, stops otherwise). TV-833 adds local GPX/KML/GeoJSON export; preview redaction, escape markup, validate coordinates, no private public links. A shareable camera opened from current location must be deliberately adjusted/confirmed as a public area, never silently share a location-derived centre. TV-892: Masterpiece poster, Atlas of Dreams and Today's Discoveries use existing Studio/PlaceArt renderer with bounded layout, explicit export/redaction; reuse Dream Map poster and day recap rather than duplicate templates. TV-893: optional motion scenes use existing TV-882 registry, no new renderer or unsupported scene claim.
