# Aircraft rendering

> **Status:** Built (TV-1290). Checked in JVM tests and desktop Chromium. No physical phone has been measured.

One system in `compose/aircraft` draws every aircraft of the app: on the flight page, on fleet and airline cards, on the journey globe and in the Travel film. It works offline from the first launch and adds no dependency.

## Decision

Airframes are built from parameters at run time, and a small Kotlin rasteriser draws them on the CPU. A z-buffer finds the visible triangle of every sample, and only that sample is shaded. Windows, doors, cockpit glass, stripes, marks and words are evaluated there from formulas, so none of them is an object, a texture or a draw call.

| Question | Choice | Why |
| --- | --- | --- |
| Meshes at build time or at run time | Run time | The parameters of all airframes take about 26 KB, 9.3 KB after gzip. Four levels of detail of every airframe as buffers would take tens of megabytes. Building the largest mesh takes less than a millisecond on a desktop. |
| GPU engine or own rasteriser | Own rasteriser | An engine adds megabytes and a second canvas on Web. The aircraft covers a small part of the screen, and a still picture needs no renderer at all. The export must give the same pixels in every worker. |
| Liveries as textures or as a language | Language | One livery takes about 200 bytes and stays sharp at every size. |

This is not a second globe or a general 3D engine. It draws one aircraft into one transparent bitmap.

## Parts

| Part | File |
| --- | --- |
| Parameters of an airframe and of its family | `AircraftAirframe.kt`, `files/aircraft/airframes.tsv` |
| Mesh in four levels of detail | `AircraftGeometry.kt`, `AircraftMesh.kt` |
| Type from an ICAO designator, IATA code, name or unknown variant | `AircraftTypes.kt`, `files/aircraft/types.tsv` |
| Livery language and rows | `AircraftLivery.kt`, `files/aircraft/liveries.tsv`, `specials.tsv` |
| Choice of a livery, composed liveries, representatives for cards | `AircraftAppearance.kt` |
| Words and airline marks | `AircraftDecals.kt`, `files/aircraft/glyphs.tsv`, existing airline artwork |
| Shading of one sample, and the rasteriser | `AircraftPaint.kt`, `AircraftRaster.kt` |
| Shared caches and thumbnails | `AircraftStudio.kt` |
| Still picture and turnable stage | `AircraftPicture.kt` |
| Moving aircraft for the globe and the film | `AircraftActor.kt` |
| Saved flights to aircraft | `AircraftFlights.kt` |
| Cards and the panel on the flight page | `AircraftCards.kt` |

## Add an aircraft, a type or an airline

- **Variant:** one row in `airframes.tsv` that names its base and only the values that differ. For another length that is `plug=4.27,2.67`, see [Laws](#laws-between-airframes).
- **Type:** one row in `types.tsv` with its airframe, codes, names and real operators.
- **Livery:** one row in `liveries.tsv`. The comment at the top of `AircraftLivery.kt` explains the language. Give older designs a last day.
- **New mark or serif letter:** run `python3 scripts/generate-aircraft-liveries.py`. It measures the colours of bundled marks once and never runs in the app.
- Render the sheets with `./gradlew :composeApp:jvmTest --tests '*AircraftGalleryTest*'` and look at both sides in `composeApp/build/aircraft-gallery`.

## Laws between airframes

The table holds published numbers and differences. Everything else follows from laws, so a row stays short and one correction reaches every variant.

- **Stretch.** Makers lengthen an aircraft with sections ahead of and behind the wing. `plug` gives both in metres; one number is halved where the split is not known. A station `y` of the base moves by the front section when it lies behind the first cut, and by both when it lies behind the second one. Nose, wing and tail therefore stay the same parts, and doors, windows, exits, wing and rear engines find their places.
- **Wing.** The published area `s` and the shares of the kink and tip chords give the root chord: `s = 2 (r c + (k - r)(c + c_k)/2 + (b/2 - k)(c_k + c_t)/2)` with the root `r`, the kink `k` and the span `b`.
- **Tail and engines.** Chords are shares of the span or height, sweeps are offsets to the sweep of the wing, and the length of an engine is a multiple of its diameter. A T-tail and a conventional tail have their own shares, which are the medians of the families.
- **Nose.** The crown breaks at the foot of the windscreen, whose place is that of the cockpit glass. The break fades with the height of the body: strong on a Caravan, weak on a wide-body.

- **Outline.** Six families that fly most from Polish airports have a measured outline, `lines`: Airbus A320, Boeing 737, 777 and 787, Embraer E-Jet and Bombardier CRJ. Points read from the side and plan views in the airport planning documents of the makers were fitted by least squares; in the plan view the mean distance is 2 to 9 cm, and the result was checked by drawing it over the plans. `len` is the length of the body there. The tailplane of a 737, 777, 787 or CRJ reaches past it, and a test checks the length over all.

A type may have a version for one airline: `b38m,ryanair=b38h` in `types.tsv` gives Ryanair the 737-8-200 with its extra doors, which shares the designator B38M.

A row names a proportion only when it departs from the law by more than about 5%, which is the accuracy of the sources. Wings, tails, engines and doors of the six measured families come from the same planning documents: Airbus A319 (July 2026) and A321, Boeing D6-58325-7, D6-38A004, D6-58329-2 and D6-58333, Embraer APM-1901 and APM-5824, Bombardier CSP C-020. The A320, the smaller E-Jets, the 737 Classic and other lengths follow from them by the laws. Wing, fin and tailplane of about 30 further types follow the aircraft data file of Jenkinson, Simpkin and Rhodes, *Civil Jet Aircraft Design*. Other wing areas are the makers' published figures, entered from general knowledge and not checked one by one. Noses and tail cones of all other families were set by eye.

## Which livery

1. The airframe itself, when `specials.tsv` knows its registration. The airline, the type and the day must agree.
2. The livery of the airline for this family.
3. The livery of the airline.
4. A livery composed from the colours of its bundled mark.
5. A neutral aircraft.

The operating airline comes first. The seller is used only when the operator is unknown or has no livery. The day of the flight decides between an old and a new design.

**Honesty:** the flight page says in words whether the livery is simplified, composed or unknown, and that the actual aircraft may have looked different. An unknown type shows only the tail of the airline and names no model. On the globe and in the film an unknown type keeps its plain silhouette.

**Sides:** words and marks read the same on both sides. A mark is mirrored on one side only when the livery says which way its artwork looks (`left` or `right`), because the real one faces the nose on both sides, as with the harp of Ryanair. The crane of LOT is not mirrored. Words and marks may also stand on engine cowls (`cowl`) and on upright wing tips (`tag`, `mark w`).

## Which aircraft on a card

- **Airline:** the type the traveller flew most with it, then the type it is known for, then a type it is known to have flown.
- **Model:** the airline the traveller flew most on it, then that of the last flight on it, then a real operator that the three cards before do not show. A model without a known operator stays neutral.

The same history always gives the same choice.

## Cost

- A card draws its picture once, after it comes into view, at its size in pixels. Afterwards it is a bitmap. Equal pictures are drawn once for all cards, and a card that leaves the screen cancels its request.
- Thumbnails are kept in a least-recently-used cache of at most 12 MB. There is no disk cache: a picture is made again faster than it would be read and decoded.
- The stage on the flight page draws only when its angle or size changes. It stops while it is out of view or the app is in the background. While it turns, it draws fewer pixels on a slow device, and the last frame is always drawn in full.
- An actor quantises its angles to a quarter of a degree and reuses its picture while they stay the same.
- Memory pressure on Android and iOS empties all caches.

A film file holds the type and the airline of a leg, never the registration.

## Measurements (2026-12-30)

**Coverage of the app catalogue**

| | Count |
| --- | ---: |
| ICAO types with geometry | 176 of 176 |
| IATA types with geometry | 71 of 71 |
| All known types / airframes / families | 199 / 174 / 85 |
| Airlines with a described livery | 195 of 304 |
| Airlines with a composed livery | 99 of 304 |
| Neutral, because the mark is not bundled yet | 10 of 304 |
| Livery rows, with older designs and airlines that no longer fly | 215 |
| Registrations with their own design | 8 |

**Size.** The production web build grew by 276,960 bytes, from 36,040,882 to 36,317,842. That is about 100 KB after gzip: 51 KB of code, 46 KB of tables and 2 KB of texts. Android and iOS packages were not measured. The tables have since grown to 59 KB after gzip.

**Triangles** (fewest / median / most of all airframes): 290 / 472 / 1,288 at level 0, 896 / 1,516 / 2,852 at level 1, 2,476 / 4,176 / 6,556 at level 2, 5,732 / 8,844 / 12,552 at level 3. Only large freighters exceed the targets of 500, 2,000 and 6,000 by much; the An-225 is the largest.

**Time** on one core of a cloud machine, JVM, median: card of 472×224 pixels 20 ms, once; still stage of 1080×526 pixels 58 ms; aircraft in a film, 216 pixels, 3.7 ms per frame; mesh of an A380 0.6 ms. Liveries with long curved shapes used to cost up to 156 ms at 1080×526; only the edges near a sample are measured now, which brings the same pixels to 43 to 64 ms for eight liveries tried.

**Memory:** 1.3 MB of raster buffers, 5.5 MB of shared parts after 60 different aircraft (words keep one byte a pixel, marks at most 3 MB), at most 12 MB of thumbnails.

**Web:** production build in headless Chromium with software rendering, 390×844. At rest and while the aircraft turns back, the median frame takes 16.7 ms. While it is dragged, the median is 28 ms and the 95th percentile 33 ms; the same drag beside the aircraft gives 18 ms and 37 ms.

Not measured: physical phones, 120 Hz screens, energy use.
