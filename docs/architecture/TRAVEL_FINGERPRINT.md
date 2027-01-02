# Travel Fingerprint

The true outlines of every country a person has visited, unfilled and stacked in the order of the first visit. No outline is ever bent; the first country is the smallest and lies on top.

## Data

- `GET /api/v1/dashboard/travel-fingerprint` returns the all-time counted countries of the Overview, once each. `TravelFingerprintService` reads the evidence, counting choices and catalogue that `OverviewStatsService` reads, so both show the same number. The client never derives countries itself.
- `DiscoveryOrder` sorts by the earliest day on which the first visit can have started. Countries without any usable date come first and form the centre. `orderCertain` is true only when the records prove a country's place; otherwise the app says so and gives no "Country #n". `earlierPossible` marks a country with another, undated visit. Ties use the entity ID, which is stable and means nothing.
- The endpoint writes nothing and creates no visits.
- `milestone` marks the steps of the existing `iso249` Achievement ladder. The app adds only the first country of each continent.

## Geometry

One geometry (`FingerprintLayout`) serves the screens, the animations, films and exports.

1. `FingerprintGeometry` takes the rings of `world_territories.bin`, joins pieces of one country that share a border (including at 180°), projects them around the country's own centre with equal area, and brings remote islands closer without overlaps. Edges that only the map makes are never drawn as a coast. A country missing from the map gets a plain circle, marked in the app.
2. Each outline is centred and enlarged as a whole, north up. Outline *i* is `1 + 0.5 · i^0.6` times the size of the first. Sizes follow the order of discovery, not the area of the country; at true scale small countries would be dots.
3. A size depends only on the place in the order. A new last country changes no other. A backfilled country goes to its true place and the later ones move one place on, each still with its own outline.

`FingerprintPose` is the whole state of a picture: count, tilt, turn, zoom, focus, arrival. Seen from above height has no effect. A drag leans the stack over, and then every country has its own storey; only the camera moves. Focusing a country lifts its outline out of the stack.

The product owner chose bare outlines over filled sheets and dropped the earlier views that bent each outline into a ring, both on 2026-12-28.

## Drawing

`FingerprintRenderer` draws coloured triangle strips (`Canvas.drawColourMesh` for each platform) with the light of a brushed wire: brightest where the wire runs across the light. Light adds up where outlines cross; ink stays one colour. The first countries are brightest. Android before 10 cannot draw coloured triangles on screen and gets plain lines there; saved pictures are the same everywhere.

- Simplified vertex lists are made once for each layout and picked by the error in pixels: fine at rest, coarser while moving, coarser still when `GlobePace` finds the device too slow.
- The Overview shows a bitmap made off the frame. It draws live only while something moves. Nothing asks for frames at rest, in the background or off screen.
- Materials: champagne gold (default), silver, white line, black line.

Measured on 2026-12-28 on the JVM (4 shared cores, 1080 × 1080, median):

| Countries | Outlines + layout, once, off the frame | Moving frame, geometry and draw calls only |
| --- | --- | --- |
| 35 | 33 ms | 1.0–1.1 ms |
| 133 | 125 ms | 2.4–2.5 ms |
| 200 | 203 ms | 4.4–4.5 ms |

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

1. The camera goes to the side and the stack opens into a tall tower, every country on its own storey (`FingerprintTower`).
2. A new country is drawn facing the viewer. The tower splits where it belongs: the countries above move up, those below move down.
3. The outline lies down in front of its gap and slides in. It stays stiff all the way; light leaves its place in both directions.
4. The tower folds a little too far, springs back, and the camera returns above it.

With several countries they come from both sides, each following the one before faster. It takes 4.0 s for one, 6.2 s for 20 and never more than 6.5 s. With more than three countries, a line counts along and names the one that has just landed.

The reveal plays where the piece is: in the Overview section once most of it is on screen, or at once in the full view. After a flight, a visit or an import elsewhere in the app, a small bar (`FingerprintNewsBar`) offers it: "New countries: 20 · See it". The bar opens the full view. It comes once for each piece of news, takes neither focus nor screen, leaves after 12 seconds, waits for a saved-visit message, and stays away from stories, journeys and films. A person who ignores it finds the reveal on the Overview later. Hiding the section turns the bar off too.

Until the reveal begins, the Overview draws the piece without its newcomers. The reveal is recorded as shown before it starts, runs only when the section is on screen and no other moment is open, and can be skipped or watched again. With reduced motion it is a before and after picture. A second device has its own ledger, so it can show the same news once more.

## Sharing

PNG in 9:16, 4:5, 1:1 and wallpaper size, with or without text and background; SVG with one path for each country; and a loop file for the [local exporter](MOTION_LOCAL_EXPORT.md#travel-fingerprint-loop). Everything is drawn on the device. Pictures hold no dates, except the year in "One year", and no country name, except in "Newest country".
