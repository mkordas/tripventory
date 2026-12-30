# Globe Rendering Engine

> **Status:** Built for Flight Journey (TV-1191). Checked in JVM tests and desktop Chromium with software rendering. The iOS Kotlin source compiles, but the app has not been linked or run on iOS, and no physical phone has been measured; TV-1192 is the release gate.

## Decision

The globe is drawn by the shared Compose canvas: vector geography, routes, aircraft and labels in Kotlin, and per-pixel ocean, air, day and night in one small fragment program. The program is written for Skia on Web, iOS and JVM and for AGSL on Android 13 and newer. Older Android draws the same scene with gradients and polygons.

No dependency was added. This follows the [Explore map decision](EXPLORE_MAP_DECISION.md): no embedded WebGL or JavaScript view.

### Weighted comparison

Scores are the implementer's judgement on a 0–10 scale, not measurements. A and B were both built with the same `world_territories.bin`, Sun and Atlantic route; C was assessed on paper only.

| Criterion | Weight | A: Three.js / WebGL2 | B: Compose / Skia + fragment program | C: native 3D engines (Filament, SceneKit) |
| --- | ---: | ---: | ---: | ---: |
| Visual quality | 25 | 9 | 9 | 9 |
| Cross-platform fit | 20 | 3 | 9 | 3 |
| Runtime performance | 15 | 9 | 7 | 9 |
| Reuse and maintainability | 15 | 4 | 9 | 3 |
| Offline | 10 | 8 | 10 | 8 |
| Stills and video | 10 | 5 | 9 | 5 |
| Package size | 5 | 7 | 9 | 3 |
| **Weighted total** | **100** | **6.45** | **8.80** | **6.10** |

- **A** ran in the browser only: 139 KB gzip and comparable Earth quality. On phones it would need a WebView with a second canvas, bridges for state and gestures, and a JavaScript toolchain. On Web it cannot sit between Compose layers, because the whole app is one canvas.
- **C** would mean one engine per platform and native code beyond the launcher.
- **What A does better:** real depth buffer, automatic texture mipmaps, terrain and many thousands of moving objects. Reconsider it if the product needs those, or if TV-1192 shows that B misses its frame budget.

## Structure

| Part | Owner | Knows about |
| --- | --- | --- |
| Outlines, labels, 270-territory model | `WorldMapData`, `CountryMapLabels` (existing) | Geography |
| Flight facts, replay, headings, Sun position | `FlightJourneyEngine` and journey state (existing) | Flights |
| `journeyGlobeScene` | `flight/journey/FlightJourneyGlobe.kt` | Turns a journey into a scene |
| `GlobeScene` | `globe/GlobeScene.kt` | Routes, markers, aircraft, Sun, visited keys |
| `GlobeCameraState`, `GlobeFraming`, `GlobeCameraTimeline`, `GlobeRouteFilm` | `globe/` | Where the camera is |
| `GlobeRenderer`, `GlobeShaders`, `GlobeImagery` | `globe/` | Pixels |
| `GlobeCanvas` | `globe/GlobeCanvas.kt` | Frames and input |

**A new consumer** builds a `GlobeScene`, holds a `GlobeCameraState` and calls `GlobeCanvas`. For a still or a film frame it calls `GlobeRenderer.draw` with a pose. Never add a second globe, camera, Sun or outline set.

### Truthfulness

| Line | Meaning |
| --- | --- |
| Solid white | Recorded positions |
| Solid green | Recorded positions of a flight that is live now |
| Long periwinkle dashes (another colour in a theme) | Estimate from the schedule or the shortest route |
| Fine dashes | Still to fly |
| Dots | No telemetry between two recorded stretches |
| Faint grey dashes | Itinerary abandoned by a diversion |

- A finished flight is lit as it was then. If the instant is unknown, light is neutral and shows no day or night.
- The aircraft has no invented pitch, roll or altitude. A known type is drawn by the [aircraft renderer](AIRCRAFT_RENDERING.md) in the colours of its airline. An unknown type is a plain silhouette without a livery.
- The Satellite style shows July land colours in every season. No clouds or weather are drawn.

### Cinematic camera and motion

`GlobeRouteFilm.poseAt(progress, position, heading)` is a pure function, so the same input gives the same pose. TV-1194 is to use it in the Motion Engine. The flight replay has no video export. The film is not offered when the system asks for reduced motion; then every camera change is immediate. The shared `platformPrefersReducedMotion()` API complements Compose motion scale on all targets (including Android's animator fallback and guarded browser query). `MotionForegroundState` retires camera motion and the explicit replay clock on a background transition, even between rendered frames. On return the free pose stays put and track/fit/script resolve from the current input; replay requires a new Play action. See the [interactive 3D contract](DESIGN_SYSTEM.md#interactive-3d-surfaces--shared-rendering-contract).

### Travel film

`GlobeScene.film` adds a `GlobeFilmLayer` to the same renderer: finished arcs, the route being drawn, place lights and rings. Arcs are raised only for the picture and never stand for altitude. `TravelFilmCamera` prepares one pose for every 1/60 s from the film axis and interpolates between them; `TravelFilmPainter` draws any moment at any size, so the Studio preview and the exported frames share one composition. Reduced motion shows one still view per leg. Export, routes and privacy: [MOTION_LOCAL_EXPORT](MOTION_LOCAL_EXPORT.md#travel-film-personal-owner-request-of-2026-12-26). The pictures' resolution also limits the film: 4K sharpens routes, borders and text, not the ground.

### Themes

`GlobeStyle` lists every look of the globe. Atlas and Satellite show the real Sun of the journey. **Night**, **Day** and **Sunset** have a `GlobeTheme`: one palette for sky, type, routes and drawn land, and a Sun that follows the camera. The same three serve the Travel film, the globe of a live or past flight and the path of one flight, so a new theme is one entry in `GlobeTheme.kt`, one in `GlobeStyle`, two labels, and one in `TravelFilmTheme` when films may use it.

`LocalGlobeLook` keeps the chosen style and the flags until the app is closed; before a choice each screen has its own default. The day/night switch is hidden while a theme is on, because staged light cannot show the hour. Line patterns keep their meaning in every theme; only the colour of estimates changes. Flags come from the country list on the device and use the bundled glyphs and artwork (`GlobeFlag`); without that list the switch is not offered.

A `GlobeStage` in the renderer replaces the ground and light shaders with `GlobeFilmShader`: city lights with a soft bloom, moonlit ground, warm and violet twilight and a bright limb. Its Sun is stage light, the one exception to the rules above. No clouds or weather are drawn there either. In a film the stage may also draw type on the sky before the Earth. A film that stays close to one place loads the full-size city lights around it (`GlobeImagery.closeUp`, at most a few of the 72 squares). Without shader support the film falls back to Atlas.

## Bundled imagery

Loaded only when a style other than Atlas is first shown. Atlas is the default and the fallback. Nothing is downloaded from NASA at runtime.

| | Blue Marble Next Generation, July 2004 | Black Marble 2016 |
| --- | --- | --- |
| Original | [`world.topo.bathy.200407.3x5400x2700.jpg`](https://assets.science.nasa.gov/content/dam/science/esd/eo/images/bmng/bmng-topography-bathymetry/july/world.topo.bathy.200407.3x5400x2700.jpg) | [`BlackMarble_2016_3km.jpg`](https://assets.science.nasa.gov/content/dam/science/esd/eo/images/imagerecords/144000/144898/BlackMarble_2016_3km.jpg) |
| Original SHA-256 | `4f4240673a3a1b173d61b92ca4b07bac5fd17059ea5f725ba6da5a9c5386b7ba` | `230aac448ae68c358be433dd518888cccb3a85ccf66f7b44326441c324ad6725` |
| Retrieved | 2026-12-24 | 2026-12-24 |
| Bundled file | `files/globe/blue-marble.webp`, 4096 × 2048, 399,050 B | `files/globe/city-lights.webp`, 4096 × 2048, 134,494 B |
| Bundled SHA-256 | `af3f942a9648502170c8dbb57e39cd4d5f010bc12f22d280b777727ab4ba9285` | `2934c7d6b0894d99d37469afbcc4f29cb78004e4f8e5dcc1904c4f66d703c485` |
| Also bundled | – | `files/globe/lights/<row>-<column>.webp`: 72 squares of 30°, 1125 × 1125 each, 974,072 B together; the same light at the size of the original, only for close film pictures |
| Change | Resized and recompressed; colour graded while drawing | Warm light separated from the painted navy land |
| Decoded with smaller copies (calculated) | 42.5 MiB | 10.6 MiB |

- **Terms:** [NASA's guidelines](https://www.nasa.gov/nasa-brand-center/images-and-media/), summarised in the [register](../legal/DATA_SOURCES.md). The credit is shown in Settings → About. Never use the pictures in a way that suggests NASA endorses Tripventory. The owner should accept these terms before a commercial release.
- **Update:** manual. `scripts/globe/build-imagery.py` checks the originals against the recorded checksums and rebuilds all files. It never runs in a build or CI.
- **Outlines:** the existing Natural Earth resource, unchanged.
- **Coasts:** `files/globe/coasts.bin` (501,381 B, SHA-256 `0b053b8e4270f47cb52e3036980832005ce5ce92f8c726ddf7f3bd5123b3e8a7`) holds 5,576 small islands, larger land cut into squares of 4° and the land borders between 60° S and 76° N. Only a film that goes low above the ground reads it. There the photograph is a blur, so the map is drawn over it from a camera distance of 0.24 Earth radii downwards; by night the city lights shine through the larger land. The sources are [`ne_10m_land.zip`](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_land.zip) (SHA-256 `e547d749445eaa0964aba76738090ec88f5e63c4585122170f98c67a7ea922dc`) and [`ne_10m_admin_0_boundary_lines_land.zip`](https://naturalearth.s3.amazonaws.com/10m_cultural/ne_10m_admin_0_boundary_lines_land.zip) (SHA-256 `16ead035f539c8b6c23650c5845d86ad3556553e7456bdf9b4730210f26aacbe`), both public domain and retrieved 2026-12-27. Outlines are simplified by distance on the ground, about 330 m for small islands and 780 m for other coasts and borders, and three times that beyond 60° north or south, to stay below the 512 KB limit of one file. `scripts/globe/build-coasts.py` rebuilds the file and never runs in a build or CI.

## Performance

Historical baseline measured on 2026-12-24 in a 4-core container without a GPU, production Wasm build, Chromium with SwiftShader. These numbers compare modes; they do **not** predict a phone.

| Median / p95 time between frames | Phone 390 × 844 at 2× | Desktop 1440 × 900 at 1× |
| --- | ---: | ---: |
| Flat map, dragging | 17 / 283 ms | 17 / 83 ms |
| Atlas, dragging | 200 / 267 ms | 150 / 167 ms |
| Atlas, chase replay | 83 / 117 ms | 67 / 83 ms |
| Satellite, dragging | 133 / 183 ms | 100 / 133 ms |

- **At rest** the globe issued no draw calls in 1.5 s.
- **Projection** of all outlines took 1–3 ms per frame on the JVM (7,000–23,000 vertices), so nearly all the time above is software pixel work.
- **Three.js** on the same software renderer took 262 ms median at 980 × 800 at 1.5×. The canvas sizes differ, so this is not a ranking.
- **Slow devices:** after 20 continuous foreground moving frames slower than 37 ms on average, moving frames drop the coast glow, the fine grid and small outline detail. Real long intervals count; lifecycle discontinuities reset the partial sample window without restoring a costly tier. The resting frame keeps full detail.
- **CI diagnostic:** `GlobeCanvasInputTest` warms and measures 60 active FREE canvas renders at 240×240 in a JVM software scene, reports p50/p95/p99 and verifies settled/background idle and owner recomposition isolation. It is not a comparable native or browser performance baseline; no new result is claimed until exact-head CI provides it.
- **Package:** against the same `main` revision, the optimised Web app grew by 135,815 B (45 KB gzip). The two pictures add 533,544 B and are fetched on Web only when first chosen.
- **Targets:** 60 FPS, at least 30 FPS. Neither is proven yet (TV-1192).

## Known limits

- Pictures have about 10 km per pixel and look soft in chase view and on short routes. A relief style is not built (TV-1197).
- Android 12 and older draw the Atlas fallback and are not offered the picture styles.
- On Web the pictures need a connection the first time; without one the control returns to Atlas. Phones carry them in the package.
- Keyboard focus has a visible ring, click-to-focus on release and plain arrow/plus/minus controls; host Ctrl/Cmd/Alt shortcuts are not consumed.
