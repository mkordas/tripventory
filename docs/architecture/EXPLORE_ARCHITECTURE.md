# Living Atlas — pinned technical contracts

Binding for TV-800–890 ([product contract](../product/EXPLORE_LIVING_ATLAS.md), OD-37). Each ticket links one section; read only that. Names below are the names to use. Numbers marked *(default)* are starting values that the named ticket calibrates and then records here; everything else changes only with an explicit escalation.

## Principles

1. **The catalogue is small; the client owns the map.** The curated attraction + UNESCO union is about 1,600 places and is already synced to every client by `GET /api/v1/places/snapshot` (TV-261, `PlaceLocalStore`). Filtering, sorting, clustering, counting, radius and corridor queries are pure `:shared` functions over that snapshot. There is **no server viewport, cluster, radius or corridor endpoint** and no cursor. The design holds up to 20,000 places; beyond that, revisit this section before adding places.
2. **The server contributes only the user's `O(U)` state:** which places are Been (existing footprint) and which are Want.
3. **One renderer per concern:** one shared Compose marker/art layer on every platform and basemap; one `PlaceArt` renderer for UI, Studio and Motion.
4. **Location stays on the device.** The auto-visit detector runs locally; the server receives a visit and a coordinate-free receipt.
5. Reuse, never fork: footprint, evaluator, `HumanCheckInSheet`, Discovery Inbox, `OfflineOutbox`, `ChunkedLocalStore`, archive/erasure, `ScreenStates`, Motion frame contract.

## Catalogue index

Package `shared/.../explore/`.

```kotlin
data class ExplorePlace(
    val id: String, val name: String, val lat: Double, val lon: Double,
    val categoryCode: String?, val unescoKind: UnescoKind?,      // CULTURAL | NATURAL | MIXED
    val rarity: RarityTier?, val prominence: Int,                // lower = drawn first
    val countryIso3: List<String>, val setCodes: List<String>,
    val artKey: String?, val componentCount: Int, val autoVisit: AutoVisitMode  // AUTO | SUGGEST | OFF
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

- **Invariant (property-tested):** for one query and state, `nodes` covers every id of `query` exactly once, so cluster totals and the counter line always agree with the list.
- **Clustering:** Web-Mercator grid at the integer zoom, cell 64 dp *(default)*; a cell with one place, or whose places all fit without overlap at `zoom ≥ 15`, yields `Place` nodes; key = `z/x/y`, stable across pans. `topPlaceId` = lowest `prominence`, ties by id.
- **Bounds may cross the antimeridian** (`west > east`); distances are great-circle.
- **Prominence:** World Icons rank `r` → `r`; other curated sets → `250 + rank`; UNESCO-only → `1000 + ordinal of unesco_ref`.
- **Snapshot:** TV-804 adds `unescoKind`, `prominence`, `artKey` (the existing `illustration_asset_key`), `componentCount`, `autoVisit` to `PlaceSnapshotEntryDto` and bumps the codec (`TVPL1` → `TVPL2`; an old local copy self-heals through the existing resync). Component points are not in the snapshot; the preview loads them from the existing entity detail.
- **Budgets (20,000 synthetic places, reference mid-range Android):** build ≤ 50 ms, `query` + `nodes` ≤ 8 ms, no work per animation frame — recompute on camera settle, on integer-zoom change and on state change only.

## Explore state

`GET /api/v1/explore/state` — owner-only, `Cache-Control: private, no-store`, `ETag` = revision.

```json
{ "revision": "…",
  "been": [{ "id": "…", "firstOn": "2019-05-02", "lastOn": null, "recordedAt": "2026-12-01T10:00:00Z", "auto": false }],
  "want": [{ "id": "…", "wantedAt": "2026-12-12T09:00:00Z" }] }
```

- `been` = active curated `ATTRACTION` ids in the user's existing read-time footprint (`JdbcUserFootprintRepository`; direct visit or completed non-transit stop). `recordedAt` = latest contributing evidence `created_at`; dates are null when unknown (Tier E). One indexed `O(U)` query; within the TV-291 budget methodology.
- Client: `ExploreState` in `:shared` = server state + pending outbox mutations (`VISIT_CREATE`, `ACTIVITY_SOFT_DELETE`, `WANT_SET`, `WANT_CLEAR`), keyed by account; cleared on sign-out.
- **Derived status (pure, read-time, never stored):**
  `GHOST` (neither) · `WANT` (want, not been) · `INKED` (been; no want, or `wantedAt ≤ recordedAt` = *fulfilled*) · `GO_AGAIN` (been and `wantedAt > recordedAt`).

## Want

- Table `place_want(user_id, geo_entity_id, wanted_at, row_version)`, PK `(user_id, geo_entity_id)`, migration `V806__place_want.sql`.
- `PUT /api/v1/explore/want/{geoEntityId}` body `{ "wantedAt": "<client instant>" }` (clamped to server now; upsert; idempotent) · `DELETE /api/v1/explore/want/{geoEntityId}` (idempotent). Eligible: active curated `ATTRACTION` only; otherwise 422.
- No visit, activity, TP or footprint write — ever. Not a note, list or capsule (TV-712).
- Canonical merge/retire moves rows to the survivor keeping the earliest `wanted_at`. Included in the personal archive (TV-272 round-trip) and in account erasure.
- Offline: outbox types `WANT_SET` / `WANT_CLEAR`, one stream per entity, last write wins.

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
- **`ATLAS` basemap:** existing `world_territories.bin` geometry through `WorldMapProjection` re-based on Web Mercator; visited-country tint from the existing country state. Used for `zoom < 4` *(default)* and whenever OSM tiles are unavailable, offline or not yet approved. Zero network.
- **`OSM` basemap:** implemented by TV-802 exactly as the TV-800 decision record says. Whatever the stack, the contract is: it obeys `MapCameraState`, shows attribution, never blocks the marker layer, fails over to `ATLAS`.
- **Markers:** one shared Compose layer above either basemap draws `PlaceArt` glyphs and cluster rings at `camera.project(...)`. If TV-800 selects a native map view that cannot stay frame-locked to a Compose overlay, the adapter instead receives the same `MapNode` list plus bitmaps from `PlaceArtRasterizer`; the decision record states which. No product logic in adapters.
- **TV-800 decision rule.** Candidates: (A) MapLibre (Native on Android/iOS, GL JS on Web) with self-hosted vector tiles (e.g. one PMTiles file on existing object storage) and a custom style; (B) a shared Compose raster-tile layer over provider or self-rendered tiles in the custom style. Choose A only if it passes on all three platforms **including Wasm**: marker overlay frame-locked or bitmap-symbol path proven, no npm/JS build workflow (a vendored, hash-pinned script is a dependency that still needs approval), iOS without Swift product code beyond the allowed launcher. Otherwise choose B. Record tile source, style ownership, attribution, cache/offline terms, monthly cost at 1k/10k/100k MAU and data-processing terms. **TV-888 is the owner approval** of dependency, provider and cost; public OSM raster servers are not a production source.

## Place art

### Asset format

- Source: one SVG per place, `catalogue-art/places/<shard>/<artKey>.svg` (not shipped). `artKey` is the existing `illustration_key` (`sight-<slug>` / `unesco-<ref>`).
- **Subset:** `viewBox="0 0 96 96"`; `<g id="backdrop|subject|detail|accent">` in that order; paths and basic shapes; fills and strokes by token class only (`t-ink`, `t-shade`, `t-mid`, `t-light`, `t-paper`, `t-a1`, `t-a2`); stroke widths 1.5 / 2 / 3. No gradients, filters, text, images, scripts, external references, embedded fonts or raw colours.
- **Budget *(default, frozen by TV-890)*:** ≤ 60 paths, ≤ 1,200 path commands, ≤ 6 KB source.
- **Accents:** up to two hues per place from the fixed 12-hue atlas palette, declared in the brief.
- **Compiled pack:** `composeResources/files/art/places-NN.bin` chunks `< 512 KB`, indexed by `artKey`, loaded lazily per chunk, LRU-bounded. No path data in `.kt`.

### Renderer

```kotlin
enum class ArtLod { GLYPH, ICON, PLATE }        // ≤ 28 dp · 29–72 dp · > 72 dp
enum class InkState { GHOST, WANT, INKED, GO_AGAIN }
@Composable fun PlaceArt(artKey: String?, category: CollectibleCategory?, state: InkState, size: Dp,
    rarity: RarityTier? = null, postmark: Postmark? = null, progress: Float = 1f)
object PlaceArtRasterizer { fun bitmap(artKey: String, state: InkState, sizePx: Int): ImageBitmap }
```

- `GLYPH` draws the `subject` silhouette (+ `accent`); `ICON` adds `detail`; `PLATE` adds `backdrop`. `GHOST` = outline of `subject` in a pencil tone; `WANT` = ghost + ribbon; `INKED` = full tokens; `GO_AGAIN` = inked + ribbon. Ribbon, rarity frame and postmark are drawn outside the artwork by the renderer, never baked in.
- `progress` 0→1 inks layers stroke by stroke (ink-in moment, motion scenes). Reduced motion renders `1f`.
- Missing or failed art: the TV-207 category emblem in a dashed "in production" frame; counted as not covered.
- The same draw function backs `CollectorMark` (Studio/Wrapped) and Motion scenes through the existing frame contract (TV-535): `CollectorMark.Place(artKey, state)`.

### Registry and briefs

- `catalogue-art/registry.tsv`: `artKey · geo slug or unesco_ref · shard · hero · status (BRIEFED|DRAWN|REVIEWED|REJECTED) · source hash · sibling_of`. Exactly one row per active canonical attraction of the pinned catalogue edition (bijection, CI-checked); aliases share the row of their canonical id (`unesco-curated-map.tsv`).
- `catalogue-art/briefs/<shard>.tsv`: `artKey · subject · viewpoint · must-show features (2–4) · accents · references (URL + licence, ≥ 2) · notes`. The brief is written **before** drawing and is the factual checklist for review. For serial or abstract properties it names one documented representative motif.
- **Shards:** groups `non-unesco` (8), `unesco-natural` (6), `unesco-cultural` (26, includes mixed). Within a group, order by UNESCO region → country → name so that neighbours are culturally related (the 40 Gothic cathedrals are drawn and compared together), then cut into equal contiguous shards (≤ 45 places). Pinned to the edition; later additions are appended to the smallest unclaimed shard, never moved.
- `hero = true` for the World Icons rank ≤ 100 and every golden place.

### Shard contract

Applies to TV-837–868 and TV-872–879.

1. Draw exactly the `artKey`s of your shard in the approved direction (`catalogue-art/STYLE.md`, golden set from TV-890). Follow each brief; fix a wrong brief in the same PR.
2. Original work only: references establish facts, they are not traced; no copying of existing illustrations, logos or the UNESCO emblem; no generated-image tracing; no template recolours.
3. Ship in PRs of ≤ 20 places; each PR body embeds the contact sheet (`scripts/place-art.sh sheet --shard <group>/<nn>`). The ticket is `IMPLEMENTED` only when `scripts/place-art.sh validate --shard <group>/<nn>` reports 100 % `REVIEWED`.
4. Touch only your shard's sources, its brief file, its registry rows and the generated pack chunks.
5. A place you cannot make recognisable goes to `REJECTED` with a reason — never a weak drawing.

### Quality gates

| Gate | Who | Passes when |
|---|---|---|
| G1 structure | `place-art.sh validate` | subset, budget, tokens, bounding-box occupancy 70–92 %, no feature thinner than 1.5 px at 24 dp |
| G2 distinct | validator | 32×32 glyph silhouette IoU ≤ 0.85 against every other place, unless `sibling_of` is set and reviewed |
| G3 factual | reviewer | every must-show feature of the brief is visible and correct against the references |
| G4 recognition | independent reviewer (another session; sees the ICON render and five names: the true one and the four nearest by category and country) | picks the true name; serial/abstract motifs are tested against the brief's motif description |
| G5 direction | owner | TV-871 approves the direction; thereafter the owner samples contact sheets in PRs |

`place-art.sh` wraps the Gradle task `:composeApp:placeArt` (JVM target, production renderer): `validate`, `sheet` (24 / 48 / 128 dp × ghost / inked × light / dark PNG), `pack`. `--final` requires the whole edition `REVIEWED` and is the TV-817 gate.

## Automatic visits

### Profiles

- `catalogue/gps-visit-classes.tsv`: `category_code · mode · radius_m · dwell_min` — class defaults. `catalogue/gps-visit-profiles.tsv`: `key · mode · radius_m · dwell_min · reviewed_on · note` — reviewed overrides; `version` header. Effective mode is exported as `ExplorePlace.autoVisit`.
- **`AUTO` requires a reviewed row** whose radius covers the place and nothing else of note. Without one the mode is `SUGGEST`. Always `SUGGEST`: transboundary properties (country side is an explicit choice, OD-01/15), peaks and volcanoes, caves, multi-component properties, large areas. `OFF`: unsafe, closed or inaccessible places.
- Initial `AUTO` target: the World Icons 250 and single-component compact UNESCO cultural properties.

### Detector

Package `shared/.../explore/autovisit/`, pure and deterministic.

```kotlin
class AutoVisitDetector(profiles: (String) -> VisitProfile?) {
    fun onFix(fix: LocationFix): List<Detection>            // Detection.Visit(placeId, receipt) | Detection.Suggest(placeId)
}
object GeofencePlanner { fun plan(here: GeoPoint, index: ExploreIndex, state: ExploreState, limit: Int): GeofencePlan }
```

- **Valid fix *(defaults, calibrated by TV-825)*:** accuracy ≤ 50 m, age ≤ 30 s, not flagged mock, speed ≤ 3 m/s. **Inside:** `distance + accuracy ≤ radius`.
- **Visit (`AUTO`):** ≥ 3 inside fixes spanning ≥ `dwell_min` (default 4 min), no gap > 3 min, no intervening outside fix. Overlapping places are judged independently (a cathedral inside an old town inks both).
- **Suggest (`SUGGEST`):** ≥ 2 valid fixes inside within 2 min. At most one suggestion per place; a dismissed place is never suggested again.
- Skip places already Been, tombstoned, or `OFF`. State is in memory only: a rolling window ≤ 15 min, never written to disk, cleared on stop.
- `GeofencePlan`: the nearest `limit` eligible places (uncollected `AUTO`/`SUGGEST`, plus open Wants for nearby alerts) with radius `max(profile, 150 m)`, and one re-arm region centred on `here` reaching the farthest planned place.

### Commit

- Enum `VisitSource` gains `GPS_AUTOMATIC` (Tier A direct evidence, OD-37; never `DERIVED_PROPAGATION`). Created through the existing visit command (`POST /api/v1/visits`, outbox `VISIT_CREATE`), day precision = local date of the first inside fix.
- **Receipt** (stored with the visit, no coordinates): `profileVersion · firstFixAt · lastFixAt · fixCount · worstAccuracyM · trigger (FOREGROUND|GEOFENCE|TRIP_RECORDING)`.
- **Server checks:** owner; `auto_visits` consent enabled for the account (`enabled_at`, `policy_version`, `expires_at`); place active and `AUTO` for that profile version; receipt sane (`fixCount ≥ 3`, dwell ≥ profile, not in the future, ≤ 14 days old); idempotency key `(user, place, local date)`; an existing live visit returns that visit; a tombstone rejects. Timeline rules as for any visit.
- **Undo** = existing soft delete + a `place_auto_visit_tombstone(user_id, geo_entity_id)` row. Restore from Trash keeps the tombstone.
- **Trust statement (shown in the privacy text, not hidden):** an automatic visit is self-asserted evidence exactly like a manual check-in; there is no anti-tamper claim and the server never sees coordinates. Should rankings ever be published (TV-276), they must revisit this.
- Consent settings, receipts and tombstones are in the archive and are erased with the account. No coordinates in logs, analytics or shares.

### Platform

- `LocationSource` ports feed `LocationFix` to the detector: **foreground** (Explore open, when-in-use permission, ~10 s balanced updates), **trip recording** (existing `DeviceLocationRecorder` samples), **Travel Mode**.
- **Travel Mode:** OS region monitoring for the `GeofencePlan` (Android ≤ 60 regions, iOS ≤ 18 + re-arm); on entry a verification burst of ≤ 8 min of precise fixes (Android: foreground service with notification; iOS: background location indicator), then stop. Re-plan on re-arm exit. Background permission is requested only when Travel Mode is switched on. It expires at `expires_at`; after reboot it re-arms only while unexpired. Use the framework location APIs already in the app; a new SDK or Play Services dependency needs OD-35 approval first.
- **Energy budget:** ≤ 2 % battery per 24 h with Travel Mode on and no bursts, on the reference devices (TV-825).
- Web: one-shot location for Around Me only.

## Testing

Pure common tests first (`ExploreIndex` invariant and antimeridian properties, derived status table, detector replay fixtures: drive-through, train, flyover, hotel next door, GPS jitter, mock, gaps, nested places, border). `MockEngine` for the client API; Testcontainers PostGIS for Want, state, commit, archive and erasure; cross-account isolation on every new endpoint. Playwright Wasm smoke for map + list + Been/Want with zero console errors. Golden renders for `PlaceArt` at three LODs × four states. Device qualification is recorded evidence (TV-825, TV-836), not a CI job.
