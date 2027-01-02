# Google Timeline film and import

`/timeline` turns a Google Timeline export into a film on the device of the person, and can then add chosen visits to their account. The page opens without an account. The same page opens from **Wrapped → Video → Google Timeline file** and from **Past Trips → Travel files → Timeline**, where the review stands first.

## One reading for everything

`TimelineReader` takes the file piece by piece, so its size does not decide the memory. `TimelineAnalyzer` builds one `TimelineHistory` and `TimelineFacts` applies the decisions of the person. The film, its covers and captions, the list of what was found and the import all read those facts. Nothing is sent while a film is made. Nothing about the history goes to an address, a cookie or the storage of the browser, so closing the page forgets it.

Three decisions stay apart:

| Decision | Film | Import |
|---|---|---|
| "I was not there" | leaves | leaves |
| "Hide in the film" | leaves | stays |
| Year of the film | changes | stays |
| Choice of visits to add | stays | changes |

## What counts

Strong evidence counts, a suggestion waits for an answer, and a skipped stay stays out unless the person confirms it.

- A recorded stay or a recovered one of at least 30 minutes is strong. Shorter ones, few positions and a low probability of Google are suggestions.
- A stay is recovered only from positions that kept to one spot: 10 minutes within 150 m or 30 minutes within 600 m, without a gap over 20 minutes. Gaps are never filled in.
- Changing planes without a trace outside the airport, being on board and a short call at a port are not visits. Airport-only stays are suggestions.
- A country needs a point well inside its outline, or the nearest known city when the border is close.
- A point near a World Heritage property is always a suggestion, because the catalogue has points and not outlines.
- A mode without a reliable class draws no vehicle. There is no default aircraft.

Home, work and weekly places come from labels or from habit. Work and weekly places are never approached, named or offered for the import. The line begins and ends at the centre of the home town, never at the door. The last 48 hours of the file stay out of the film, because they would tell where the person is now.

## Film

One year is one glowing line on a globe with a running count of kilometres. It opens with the finished line, runs back to January, follows every journey and ends with how far that was: laps around the Earth, or the Moon when the line really is 384,400 km long.

- `TimelineJourneys` cuts the year into journeys: from leaving the surroundings of home until coming back. A journey over New Year belongs to the year that holds its middle. One that touches anything hidden is left out as a whole, because a gap would point at the hidden place.
- `TimelinePlanner` shares out the time. Frequent places near home take a fifth of a second and have no name. Nearby journeys take about a second, and the eye stays still over them. Far and rare ones get the rest and a closer view.
- Each far journey has one place, or up to four when there is time, to which the eye goes down until its roads fill the picture, at the lowest about 75 km wide. First the eye arrives, then the ride begins. The way back is short. The eye never rises or falls by more than about an eighth of its height between two pictures.
- `TimelineRoads` draws every road around such a place once. The vehicle takes the way to the farthest point and on to the end, and the other roads light up from the crossings it passes. The kilometres stay those of everything that was driven. It does nothing when a place is hidden, because then the recorded points must not be moved.
- Every change of transport changes the colour of the line. The model changes too when it stays for at least .6 s, because nobody can follow a shorter ride; frequent places have the light alone. A vehicle on the ground never leans, and its heading is smoothed over about half a second. Google does not name the aircraft, so its model follows the length of the flight and the page says so.
- The plan counts thirtieths of a second and the film has two pictures for each: 60 s are 3600 and 90 s are 5400 pictures at 60 per second, 1080 × 1920, H.264 `yuv420p`, silent, with the index at the front and no place in the file. A year with few journeys makes a shorter film, and the page says so first.

The preview, covers and the file draw the same frame of the same plan, and `revision` names it. A film on screen or saved for an older revision is withdrawn when a decision changes it.

| Platform | Preview | MP4 |
|---|---|---|
| Web | yes | WebCodecs, checked before the file is chosen |
| Android | yes | MediaCodec |
| iOS | yes | AVFoundation |
| Desktop | host command | ffmpeg, see [local export](../architecture/MOTION_LOCAL_EXPORT.md) |

In the browser a graphics card paints the film. Without one, or with an imitated one, the processor does it at about two pictures a second, and the film then has 30 pictures a second instead of 60. Both ways hand BT.709 in limited range to the encoder.

The demo is an invented history and can never be imported.

## Import

It is off. "Only film" is the first choice. "Add chosen visits" and "Import the whole reviewed history" first build a TVX document and send it to the existing preview of [Travel files](../exchange/README.md). That document has names, countries, days and catalogue identities. It has no position, Google identifier or file name. The existing commit saves it in one transaction with one key, so a repeated request after a lost answer saves nothing twice.

Visits already in the account are left alone. Dates that disagree are shown and not changed. Flights are only counted as "may be missing"; none is made. "Undo import" removes the journeys of this import, and keeps one that the person has changed since.

## Catalogue

`files/timeline/places.tsv` and the seven `names-*.tsv` are an index of catalogue places, made by `scripts/timeline/places-index.py` from the sources in [Data sources](../legal/DATA_SOURCES.md). Borders are the outlines of the existing maps. `towns.tsv` comes from the same script and only gives names and town lights in the film: the larger town stands for its surroundings.

Close to the ground `TimelineGlobe` goes over from the plain outlines to the coasts and borders of `files/globe/coasts.bin`. Without that file the film is made from the plain outlines.

`files/timeline/craft.bin` holds the 3D models, built by `scripts/craft/export-mesh.py` from the aircraft dimensions in `render-craft.py`. They are our own geometry without airline marks. `TimelineRaster` draws them with a depth for every point, so no part shows through another.
