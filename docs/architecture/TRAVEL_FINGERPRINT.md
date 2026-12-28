# Travel Fingerprint

A drawing made from the real outlines of every country a person has visited, one ring for each, laid around each other in the order of the first visit. It has two equal views of the same object: the **Fingerprint** from above and the **Sculpture** from the side. A third view, **Outlines**, stacks the unchanged outlines.

## Data

- `GET /api/v1/dashboard/travel-fingerprint` returns the all-time counted countries of the Overview, once each. `TravelFingerprintService` reads the evidence, counting choices and catalogue that `OverviewStatsService` reads, so both show the same number. The client never derives countries itself.
- `DiscoveryOrder` sorts by the earliest day on which the first visit can have started. Countries without any usable date come first and form the centre. `orderCertain` is true only when the records prove a country's place; otherwise the app says so and gives no "Country #n". `earlierPossible` marks a country with another, undated visit. Ties use the entity ID, which is stable and means nothing.
- The endpoint writes nothing and creates no visits.
- `milestone` marks the steps of the existing `iso249` Achievement ladder. The app adds only the first country of each continent.

## Geometry

One geometry (`FingerprintLayout`) serves the two ring views, their animations, films and exports.

1. `FingerprintGeometry` takes the rings of `world_territories.bin`, joins pieces of one country that share a border (including at 180°), projects them around the country's own centre with equal area, and brings remote islands closer without overlaps. A country missing from the map gets a plain ring, marked in the app.
2. Rings are draped like growth rings. A ring starts from the softened relief of the one below, adds the relief of its own outline and leans towards where that country lies from the previous one. A smooth maximum keeps it outside the ring below, so rings never cross.
3. A ring depends only on earlier ones. A new country adds a ring and changes none; the same history always gives the same coordinates. A backfilled country changes the rings after its place.
4. Up to five countries are too few for a ring pattern, so true outlines show through (`openness`).
5. Small islands sit beside their ring. Longer separate parts would become slivers there, so only the true outline shows them.

Rejected after rendering all of them with the same histories: nesting the raw outlines, rotating each by the golden angle, and relaxing overlaps radially. All three cross into a tangle from about 15 countries.

`FingerprintPose` is the whole state of a picture: revealed rings, tilt, turn, zoom, focus, arrival. At tilt 0 height has no effect, so the Fingerprint *is* the Sculpture seen from above, and changing the view only moves the camera. Focusing a ring blends it into its true, undistorted outline.

### Outlines

`FingerprintPile` puts the true outlines on top of each other: north up, never bent, only enlarged as a whole, without a fill. Outline *i* is `1 + 0.5 · i^0.6` times the size of the first, so a new country changes no other. Sizes follow the order of discovery, not the area of the country; at true scale small countries would be dots. The product owner chose bare outlines over filled sheets on 2026-12-28.

The lines are the same lit wire as the rings, so changing the view unbends every ring into its country (`FingerprintPose.pile`). Light adds up where outlines cross; ink stays one colour. The first countries are brightest. Tilting shows the pile from the side.

## Drawing

`FingerprintRenderer` draws coloured triangle strips (`Canvas.drawColourMesh` for each platform) with the light of a brushed wire: brightest where the wire runs across the light. The Sculpture has dark walls between rings and is painted far side first. Android before 10 cannot draw coloured triangles on screen and gets plain lines there; saved pictures are the same everywhere.

- Simplified vertex lists are made once for each layout and picked by the error in pixels: fine at rest, coarser while moving, coarser still when `GlobePace` finds the device too slow.
- The Overview shows a bitmap made off the frame. It draws live only while something moves. Nothing asks for frames at rest, in the background or off screen.
- Materials: champagne gold (default), silver, white line, black line.

Measured on 2026-12-28 on the JVM (4 shared cores, 1080 × 1080, median):

| Countries | Outlines + layout, once, off the frame | Moving frame, geometry and draw calls only |
| --- | --- | --- |
| 35 | 62 ms | 1.0–1.2 ms |
| 133 | 212 ms | 3.1–4.2 ms |
| 200 | 263 ms | 3.9–5.5 ms |

These numbers leave out filling the pixels, which is the work of the GPU. No phone and no computer with a GPU has been measured yet.

## News

`FingerprintLedger` keeps, for each account on each device, every country ever shown. Only a fresh server answer can bring news.

| Situation | Result |
| --- | --- |
| First sight of a history | silent baseline |
| Counting choices changed (`countingVersion`) | silent |
| Country removed and back again | silent |
| New last country, first visited in the last 60 days | reveal, "Your fingerprint just changed." |
| Older, undated or mixed additions | reveal, "Your travel history has a new chapter." |
| Several at once | one reveal |

Every reveal has the same choreography (`FingerprintJoin`), for one country or two hundred, wherever they belong in the order:

1. The piece steps back. The new outlines are drawn one after another and fall onto a stack in front of it.
2. The stack draws together and sinks. Each outline becomes its ring, and older rings make room when a new one belongs between them.
3. Contact sends a light wave through the rings and the camera returns.

The more countries, the faster each follows the one before, so it takes 3.9 s for one, 5.8 s for 20 and never more than 6.5 s. With more than three countries, a line counts along and names the one that has just landed.

Until the reveal begins, the Overview draws the piece without its newcomers. The reveal is recorded as shown before it starts, runs only when the section is on screen and no other moment is open, and can be skipped or watched again. With reduced motion it is a before and after picture. A second device has its own ledger, so it can show the same news once more.

## Sharing

PNG in 9:16, 4:5, 1:1 and wallpaper size, with or without text and background; SVG of the Fingerprint and the Outlines; and a loop file for the [local exporter](MOTION_LOCAL_EXPORT.md#travel-fingerprint-loop). Everything is drawn on the device. Pictures hold no dates, except the year in "One year", and no country name, except in "Newest country".
