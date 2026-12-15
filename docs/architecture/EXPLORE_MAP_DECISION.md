# TV-800 Explore map stack and tile source decision

> **Status:** Qualification dossier complete (TV-800). **No dependency or product code is merged in this ticket.** [TV-888](../implementation/NEXT_BACKLOG.md) applies [OD-38](OWNER_DECISIONS.md#od-37--living-atlas-individual-place-art-and-automatic-gps-visits-2026-12-12) to record final provider/privacy clearance before [TV-802](../implementation/NEXT_BACKLOG.md) implements the `OSM` basemap.

## 1. Executive decision

| Dimension | Decision |
| --- | --- |
| **Rendering stack** | **Candidate B — Shared Compose raster-tile layer (`OsmBasemap`)** behind `ExploreMap`, paired with the zero-network `ATLAS` vector basemap (`world_territories.bin` re-based on Web Mercator) for `zoom < 4` and offline/error failover. |
| **Marker path** | **Single shared Compose `Canvas` layer (`MapNodeLayer`)** rendered in the same draw pass as `ATLAS` and `OsmBasemap` from `MapCameraState`. Strictly frame-locked (`0`-frame lag); no native/WebGL adapter or bitmap-symbol bridge required. |
| **New dependencies** | **None.** Reuses pinned `kotlin = 2.5.0`, `compose-multiplatform = 1.13.0`, `ktor = 3.6.2`, `kotlinx-coroutines-core = 1.11.0`, and `multiplatform-settings = 1.3.0`. Zero `gradle/libs.versions.toml` changes. |
| **Primary zero-cost tile source (for TV-888 clearance)** | **CARTO Basemaps Raster** (`light_all` Positron / `dark_all` Dark Matter, `512 px @2x` PNG) under the CARTO Basemaps Commercial Free Tier (**up to 1,000,000 tile requests/month at $0**, free API key injected via runtime configuration). Subject to TV-888 independent terms/privacy review. |
| **Style ownership** | **Tripventory owns:** (1) a deterministic Compose `ColorMatrix` tint profile aligning CARTO Positron / Dark Matter to `TripventoryTheme` tokens, and (2) a full MapLibre Style Spec v8 JSON draft (`tripventory-quiet-light` / `tripventory-quiet-dark`) targeting OpenMapTiles so future self-rendered raster or MapLibre migration needs no redesign. |
| **Hard guardrails** | Public OSMF raster servers (`tile.openstreetmap.org`) are **disqualified** for production (OD-38, OSMF Tile Usage Policy). If TV-888 cannot clear CARTO (or before usage approaches 1M tile requests/month), keep `ATLAS` and escalate paid/self-hosted options or an explicit `ATLAS`-only scope proposal to the owner — never silently bypass TV-836. |

---

## 2. Candidate evaluation against the TV-800 decision rule

[EXPLORE_ARCHITECTURE.md § Map surface](EXPLORE_ARCHITECTURE.md#map-surface) allows **Candidate A (MapLibre)** only if it passes on **Android, iOS, and Web/Wasm** with: (1) frame-locked marker overlay or proven bitmap-symbol path, (2) no npm/JS build workflow (or a vendored, hash-pinned script cleared under OD-38), and (3) iOS without Swift product code beyond the allowed launcher. Otherwise **Candidate B** is selected.

### 2.1 Candidate A — MapLibre (disqualified for current release)

Two integration paths were evaluated:

1. **A-direct — Platform SDKs (`org.maplibre.gl:android-sdk:13.8.0` BSD-2-Clause · `maplibre-gl-native-distribution:7.1.0` SPM BSD-2-Clause · vendored `maplibre-gl:6.22.0` BSD-3-Clause + `pmtiles:4.5.0` BSD-3-Clause):**
   - **iOS gate — FAIL:** `maplibre-gl-native-distribution` `7.1.0` ships as a dynamic XCFramework via Swift Package Manager (`MLNMapView` / `MLNStyle`) and raises the minimum iOS version from `15.0` (current `iosApp/Tripventory.xcodeproj` `IPHONEOS_DEPLOYMENT_TARGET`) to `15.5+`. Bridging `MapCameraState`, `MapNode` `SymbolLayer` bitmaps, tap hit-testing, and `ATLAS` cross-fade requires substantial Swift/UIKit adapter code in `iosApp/` (violating the launcher-only Swift invariant) or introducing CocoaPods.
   - **Web/Wasm gate — FAIL:** Tripventory mounts the entire app inside a single `<canvas>` via `ComposeViewport(document.body!!)`. Placing a MapLibre GL JS `<div id="map">` behind or above that canvas breaks Compose z-ordering (bottom sheets, filter chips, search bar, preview cards, and the `ATLAS` cross-fade all live inside the Compose canvas) unless Skiko's `WebGLRenderTarget` texture bridge is re-implemented by hand.
   - **Marker lock — RISK:** Separate native/WebGL camera loops lag Compose overlays by 1–2 frames during fling/pinch; moving markers into `SymbolLayer` bitmaps via `PlaceArtRasterizer` requires maintaining a parallel invisible Compose semantics layer for screen-reader and keyboard focus traversal.

2. **A-compose — MapLibre Compose Multiplatform (`org.maplibre.compose:maplibre-compose:0.21.0`, BSD-3-Clause, released 2026-12-02, bundling `MapLibre Native FFI 0.202611.0` and `maplibre-gl 6.12.0`):**
   - *Notable progress:* `0.21.0` targets Compose Multiplatform `1.13.0` and Android `compileSdk 37.2` (matching Tripventory), adds `wasmJs` via Compose `1.13.0`'s `WebGLRenderTarget`, and links iOS through Kotlin/Native FFI without Swift product code.
   - **Web/Wasm & toolchain gate — FAIL:** `maplibre-compose-wasm-js:0.21.0` pulls `maplibre-gl` (`6.12.0`) transitively through Gradle's Kotlin/Wasm npm/yarn toolchain (`kotlin-js-store/wasm/`) rather than a vendored, hash-pinned script, adds WebWorker + WebGL2 runtime requirements (fragile in headless/software WebGL), and is explicitly **Alpha** on Web.
   - **Pre-1.0 & platform friction — FAIL:** `maplibre-compose` is pre-1.0 with breaking API changes every minor release (`0.16`–`0.21`). iOS still requires bumping `IPHONEOS_DEPLOYMENT_TARGET` `15.0 → 15.5+` and adding 8 Apple framework linker flags (`-lc++ -lz -framework CoreFoundation -framework CoreGraphics -framework CoreText -framework Foundation -framework ImageIO -framework Metal -framework QuartzCore`). Desktop/JVM runtime requires **Java 25+**, conflicting with `:composeApp`'s pinned `jvmToolchain(21)` used for fast `jvmTest`, `MotionHost`, and `placeArt`. Native binaries add ~15–25 MB across Android ABIs / iOS XCFrameworks and ~800 KB minified JS on Web, plus a dual-camera bridge to cross-fade with `ATLAS` at `zoom = 4`.

**Re-evaluation trigger:** Revisit `maplibre-compose` if it reaches `1.0.0` with stable `wasmJs`, Java 21 (or upgraded repo JVM) test support, and macOS CI verification, particularly if Tripventory wants client-rendered OpenFreeMap / Protomaps vector tiles at scale.

### 2.2 Candidate B — Shared Compose raster-tile layer (selected)

- **All three platforms + JVM from `commonMain`:** Single implementation using Compose `Canvas`, `ImageBitmap`, `Ktor` (`HttpClient`), and existing `ChunkedLocalStore` / platform file cache.
- **Zero-lag marker lock:** `ATLAS`, `OsmBasemap` tiles, and `MapNodeLayer` (`PlaceArt` glyphs + cluster progress rings) draw in **one Compose `Canvas` pass** from one `MapCameraState`.
- **No npm/JS workflow, no Swift product code, no binary bloat:** `+0 MB` mobile binary, `+0 KB` Wasm JS bundle, keeps iOS `15.0` target and Java 21 `jvmTest` intact.
- **Accessibility & failover:** Native Compose semantics in prominence order, 48 dp touch targets, `+`/`-`/arrow keyboard navigation, and seamless per-tile failover to upscaled cached parent tiles and/or `ATLAS` underneath with zero error screens.

---

## 3. Spike evidence across platforms

### 3.1 Measured Skiko/Compose benchmark (throwaway JVM spike, reverted)

Executed on Linux x86-64 (devbox, Java 21, Compose Multiplatform `1.13.0`, CPU-only software Skia via `ImageComposeScene` at `1080 × 1920`, `density = 3.0`, no GPU acceleration) against the `ExploreMap` contract with 2,000 synthetic places, a visible Web-Mercator raster tile grid (`256 px` tiles) with the quiet Tripventory `ColorMatrix` filter, and pan/zoom camera animation across 120 frames:

| Metric | Measured (CPU software Skia) | Engineering takeaway for TV-801 / TV-802 |
| --- | ---: | --- |
| Cold start (tile init + scene + first frame) | `3,578.9 ms` | Dominated by one-time JVM software Skia bootstrap; real devices/browsers initialize GPU Skiko once at app start. |
| Pan/zoom frame time — **2,000 unclustered markers** (worst-case) | `p50 161.66 ms` · `p95 240.74 ms` · `max 258.06 ms` | Software CPU rasterizes `2.07 M` pixels + per-pixel `ColorMatrix` per frame without GPU. |
| Pan/zoom frame time — **120 clustered `MapNode`s** (realistic 64 dp grid) | `p50 125.25 ms` · `p95 177.59 ms` · `max 195.48 ms` | Delta for +1,880 markers is **`36.4 ms` p50 on CPU** (~`19 µs`/marker), projecting to `< 1–2 ms` on GPU-accelerated Android/iOS/WebGL Skia. |
| Marker-to-tile lock drift (60 pan/zoom steps, `zoom 4..16`) | **`0.0038 px`** (`Float` tile origin: `0.1838 px`) | **Binding invariant:** compute tile origin & marker deltas in **`Double` world-Mercator space** before subtracting camera center and converting to `Float`/`IntOffset`; avoids `Float` cancellation at `zoom ≥ 14`. |
| Tile memory cache (`64 × 512 × 512` RGBA `ImageBitmap`s) | `0.60 MiB` JVM heap delta (**`64.00 MiB` off-heap Skia RGBA**) | **Binding invariant:** Skia allocates decoded tile pixels off-heap, invisible to JVM GC. Cap the in-memory LRU explicitly by **pixel-byte budget** (`48 MiB` mobile ≈ 48 `@2x` tiles; `64 MiB` web/desktop) with explicit eviction. |

### 3.2 Platform qualification matrix (Android, iOS, Web/Wasm)

| Platform | Candidate B verification status | Offline & failover | Accessibility | Remaining device gate |
| --- | --- | --- | --- | --- |
| **Android** | Common Compose `Canvas` + Ktor engine (`ktor-client-engine-defaults`), `minSdk 24`, `compileSdk 37.2`. GPU-accelerated Skia/Vulkan/GL. | Bounded `48 MiB` RAM LRU + `64 MiB` disk HTTP cache (`Cache-Control` / `ETag`); airplane mode or HTTP error renders cached parent tile or `ATLAS` cleanly. | Compose semantics in prominence order, TalkBack traversal, 48 dp touch targets, non-color state cues. | TV-802 device smoke (real GPU frame times & airplane-mode test recorded in `status/TV-802.md`). |
| **iOS** | Common Compose `Canvas` + Ktor Darwin engine (`IPHONEOS_DEPLOYMENT_TARGET = 15.0`, zero Swift product code beyond existing launcher). GPU-accelerated Skia/Metal. | Bounded `48 MiB` RAM LRU + `64 MiB` disk HTTP cache (`NSCachesDirectory`); offline/error fails over to `ATLAS` without error screen. | Compose semantics mapped to UIAccessibility / VoiceOver in prominence order, 48 dp targets. | TV-802 simulator/device smoke on macOS CI / owner device (Linux devbox has no Xcode). |
| **Web / Wasm** | Common Compose `Canvas` + Ktor JS/Fetch engine inside `ComposeViewport`, zero npm/JS additions, works even without WebGL2 (software Skiko fallback). | Bounded `64 MiB` RAM LRU + browser HTTP cache (respecting CORS & `Cache-Control`); network error or CORS failure falls back to `ATLAS` with zero console errors. | Keyboard `+`/`-`/arrow pan & zoom, focusable `MapNode` traversal in prominence order, full list parity without map. | TV-802 Playwright Wasm smoke (`TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`). |

---

## 4. Quiet Tripventory style specification

The Living Atlas contract requires **paper-like land, soft water, and few labels** so `PlaceArt` miniatures are the loudest element on screen, in the dark app theme, north-up only, with attribution always visible on OSM tiles.

### 4.1 Candidate B runtime style (CARTO Positron / Dark Matter + Compose `ColorMatrix`)

The app now uses dark-only chrome: select Dark Matter regardless of system preference. Light remains a historical style draft, not an app option:
- **Light:** `https://{a-d}.basemaps.cartocdn.com/light_all/{z}/{x}/{y}@2x.png?key={API_KEY}` (fallback `1x` on `density < 1.5`)
- **Dark:** `https://{a-d}.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}@2x.png?key={API_KEY}`

Apply a lightweight Compose `ColorFilter.colorMatrix(...)` in `OsmBasemap` (preserving contrast and attribution legibility, zero extra network calls):
- **Light quiet paper tint** (nudges Positron's neutral `#F2F2F2` toward the former light background `#F6F7FB` and softens water toward `#E2E9FF`):
  `[0.96, 0, 0, 0, 6,  0, 0.96, 0, 0, 5,  0, 0, 0.94, 0, 3,  0, 0, 0, 1, 0]`
- **Dark quiet slate tint** (aligns Dark Matter toward `TripventoryDarkColors.background` `#0D1220` / `surface` `#141B2B`):
  `[0.92, 0, 0, 0, 4,  0, 0.94, 0, 0, 6,  0, 0, 1.04, 0, 12,  0, 0, 0, 1, 0]`

Cross-fade `ATLAS` → `OSM` linearly over `zoom 3.5..4.5` (with `ATLAS` held at `alpha = 1f` underneath while any visible tile is still loading or failed).

### 4.2 Vector style draft (MapLibre Style Spec v8 — OpenMapTiles / OpenFreeMap schema)

Owned by Tripventory for future self-rendered raster (`tileserver-gl` / Martin) or Candidate A migration. Zero OSM POIs; minimal city/country labels; palette derived from `TripventoryTheme.kt`:

```json
{
  "version": 8,
  "name": "tripventory-quiet-light",
  "sources": {
    "openmaptiles": {
      "type": "vector",
      "url": "https://tiles.openfreemap.org/planet"
    }
  },
  "glyphs": "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf",
  "layers": [
    { "id": "background", "type": "background", "paint": { "background-color": "#F6F7FB" } },
    { "id": "landcover-park", "type": "fill", "source": "openmaptiles", "source-layer": "landcover",
      "filter": ["in", "class", "wood", "grass", "farmland"],
      "paint": { "fill-color": "#EEF3EC", "fill-opacity": 0.65 } },
    { "id": "water", "type": "fill", "source": "openmaptiles", "source-layer": "water",
      "paint": { "fill-color": "#DCE6FA" } },
    { "id": "waterway", "type": "line", "source": "openmaptiles", "source-layer": "waterway",
      "paint": { "line-color": "#DCE6FA", "line-width": ["interpolate", ["linear"], ["zoom"], 6, 0.5, 14, 2.0] } },
    { "id": "boundary-country", "type": "line", "source": "openmaptiles", "source-layer": "boundary",
      "filter": ["all", ["==", "admin_level", 2], ["!=", "maritime", 1]],
      "paint": { "line-color": "#C8CFE0", "line-width": ["interpolate", ["linear"], ["zoom"], 3, 0.8, 10, 1.6] } },
    { "id": "road-minor", "type": "line", "source": "openmaptiles", "source-layer": "transportation",
      "minzoom": 11, "filter": ["in", "class", "minor", "service", "tertiary"],
      "paint": { "line-color": "#FFFFFF", "line-width": ["interpolate", ["linear"], ["zoom"], 11, 0.5, 16, 2.5] } },
    { "id": "road-major", "type": "line", "source": "openmaptiles", "source-layer": "transportation",
      "minzoom": 6, "filter": ["in", "class", "motorway", "trunk", "primary", "secondary"],
      "paint": { "line-color": "#E3E7F0", "line-width": ["interpolate", ["linear"], ["zoom"], 6, 0.6, 14, 3.2] } },
    { "id": "place-city", "type": "symbol", "source": "openmaptiles", "source-layer": "place",
      "minzoom": 4, "filter": ["in", "class", "city", "town"],
      "layout": { "text-field": ["coalesce", ["get", "name:latin"], ["get", "name"]], "text-font": ["Noto Sans Regular"],
        "text-size": ["interpolate", ["linear"], ["zoom"], 4, 10, 12, 13], "text-max-width": 8 },
      "paint": { "text-color": "#5C6375", "text-halo-color": "#F6F7FB", "text-halo-width": 1.2 } }
  ]
}
```

Dark theme (`tripventory-quiet-dark`) swaps tokens to: `background` `#0D1220`, `landcover-park` `#131E26`, `water`/`waterway` `#1A2740`, `boundary-country` `#343D52`, `road-minor` `#1B2336`, `road-major` `#252D40`, `place-city` `#8E97AE` with `#0D1220` halo.

---

## 5. Tile source pricing, licence, attribution, caching, and privacy

### 5.1 Usage model (1k / 10k / 100k MAU)

Assumptions: `zoom < 4` is served locally by `ATLAS` (zero requests); each active Explore user averages ~200 uncached raster/vector tile fetches per month after in-memory + disk HTTP caching (~35 KB average per `512 px @2x` PNG or compressed MVT tile):

- **1k MAU:** ~200,000 tile requests/month (~7 GB egress)
- **10k MAU:** ~2,000,000 tile requests/month (~70 GB egress)
- **100k MAU:** ~20,000,000 tile requests/month (~700 GB egress)

### 5.2 Cost & terms comparison (checked December 2026)

| Tile source | Format | 1k MAU / mo | 10k MAU / mo | 100k MAU / mo | Licence & attribution | Cache / offline terms | Privacy & data processing |
| --- | --- | ---: | ---: | ---: | --- | --- | --- |
| **CARTO Basemaps** *(Primary Candidate B zero-cost option for TV-888)* | Raster (`512 px @2x` PNG) & Vector | **$0** *(≤ 1M commercial free tier)* | Paid Commercial Plan *(10M reqs/mo; exceeds 1M free cap)* | Paid Commercial Plus *(50M reqs/mo)* | OSM ODbL + CARTO Basemaps Terms (2026-09-29). Mandatory `© OpenStreetMap contributors © CARTO`. Free API key required. | Standard client/browser HTTP caching (`Cache-Control`) allowed; bulk scraping / pre-downloading offline packs prohibited. | Requests hit CARTO CDN (IP, `User-Agent`, `z/x/y`, static app key; zero Tripventory user ID/cookies). Disclose CARTO in privacy policy; verify DPA in TV-888. |
| **OpenFreeMap** *(Public instance)* | Vector only (OpenMapTiles) | **$0** *(no request cap, no SLA)* | **$0** *(no request cap, no SLA)* | **$0** *(recommend self-hosting at scale)* | OSM ODbL + MIT infra (Hyperknot Software Kft., Hungary). Commercial allowed. Mandatory `OpenFreeMap © OpenMapTiles Data from OpenStreetMap`. | Explicit offline allowance: ≤ 3,000 tiles & ≤ 50 MB per user download, ≤ 4 parallel requests, unique `User-Agent`. | Privacy-leading (2026-12-11 policy): no accounts, no cookies, **no IP addresses in access logs**; error logs purged in 7 days; Hetzner DE/FI (GDPR). Requires Candidate A or self-hosted rasterizer. |
| **Protomaps PMTiles** *(Self-hosted on Cloudflare R2)* | Vector (~120 GB planet PMTiles) | ~**$2** *(110 GB billable storage; $0 egress; < 10M free reads)* | ~**$2** *(storage + < 10M free reads)* | ~**$6–$10** *(storage + ~10M billable Class B reads @ $0.36/M)* | OSM ODbL + BSD-3-Clause PMTiles. Mandatory `© OpenStreetMap contributors`. Full style ownership. | Unrestricted client caching and offline packs (Tripventory owns the tiles). | **Best privacy:** zero third-party map provider; requests go only to Tripventory's bucket/CDN. Not $0 due to ~120 GB planet storage; requires Candidate A or rasterizer. |
| **Self-hosted rasterizer** *(OpenFreeMap/PMTiles + `tileserver-gl` / Martin on VPS/CDN)* | Raster (`512 px @2x` PNG/WebP) | ~**$15–$25** *(VPS + storage)* | ~**$25–$50** *(VPS + CDN)* | ~**$80–$150** *(scaled nodes + CDN)* | OSM ODbL + MIT/BSD tooling. Mandatory `© OpenStreetMap contributors`. Full custom style ownership. | Unrestricted client caching and offline packs. | Full first-party data control; zero third-party map provider. Not $0 (requires dedicated compute/ops). |
| **Stadia Maps** *(Paid upgrade path)* | Raster & Vector | **$20** *(Starter, 1M credits; free tier is non-commercial only)* | **$80** *(Standard, 7.5M credits)* | **$250** *(Pro, 25M credits)* | OSM ODbL + Stadia Terms (2026-11-09). Mandatory `© Stadia Maps © OpenMapTiles © OpenStreetMap contributors`. | Standard HTTP caching; offline/bulk storage restricted unless using dedicated cacheable endpoints. | Privacy-focused (no user tracking/profiling, anonymous tile calls, GDPR DPA incorporated into Terms). |
| **MapTiler Cloud** *(Paid upgrade path)* | Raster & Vector | **$30** *(Flex, 25k sessions; free tier is non-commercial only)* | **$30–$100+** *(session-metered)* | **Custom / $250+** | OSM ODbL + MapTiler Cloud Terms. Mandatory `© MapTiler © OpenStreetMap contributors`. | Standard HTTP caching only; bulk/offline storage requires On-Prem/Data licence. | GDPR-compliant Swiss/EU provider with DPA. |
| **OSMF Public Raster** (`tile.openstreetmap.org`) | Raster (`256 px` PNG) | **Disqualified** | **Disqualified** | **Disqualified** | Violates OSMF Tile Usage Policy & OD-38 for production apps. | N/A | N/A |

---

## 6. Handoff to TV-888, TV-801, and TV-802

1. **TV-888 (OD-38 qualification gate):** Independently verify CARTO Basemaps Terms (2026-09-29), commercial 1M/mo free-tier cap, API key injection/rotation, privacy notice text, and attribution string (`© OpenStreetMap contributors © CARTO`). Record positive evidence in `OWNER_DECISIONS.md` to unblock TV-802; if CARTO cannot be cleared, move TV-888 to `EXTERNAL CONFIG REQUIRED` and escalate either a paid provider (Stadia Maps $20/mo / self-hosted rasterizer) or an explicit `ATLAS`-only release proposal to the owner.
2. **TV-801 (`ExploreMap` + `ATLAS`):** Implement `MapCameraState` with **`Double` world-Mercator coordinates** before subtracting camera center, shared gestures, keyboard `+`/`-`/arrows, antimeridian wrap, and `MapNodeLayer` semantics in prominence order.
3. **TV-802 (`OsmBasemap`):** Implement pure-common `OsmBasemap` behind `ExploreMap` (no per-platform map adapters needed; no ticket split required): Ktor tile fetcher with max 4 concurrent requests, no account/auth/cookie headers, `48 MiB` mobile / `64 MiB` web off-heap pixel-byte LRU cache, bounded `64 MiB` disk HTTP cache respecting `Cache-Control`, `ColorMatrix` quiet tint, `zoom 3.5..4.5` cross-fade with `ATLAS`, permanent visible attribution pill on OSM tiles, and silent failover to `ATLAS` on offline/error.
