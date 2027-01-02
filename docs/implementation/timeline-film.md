# Google Timeline film and import

`/timeline` turns a Google Timeline export into a film on the device of the person, and can then add chosen visits to their account. The page opens without an account. The same page opens from **Wrapped → Video → Google Timeline file** and from **Past Trips → Travel files → Timeline**, where the review stands first.

## One reading for everything

`TimelineReader` takes the file piece by piece, so its size does not decide the memory. `TimelineAnalyzer` builds one `TimelineHistory` and `TimelineFacts` applies the decisions of the person. The film, its covers and captions, the list of what was found and the import all read those facts. Nothing is sent while a film is made. Nothing about the history goes to an address, a cookie or the storage of the browser, so closing the page forgets it.

Three decisions stay apart:

| Decision | Film | Import |
|---|---|---|
| "I was not there" | leaves | leaves |
| "Hide in the film" | leaves | stays |
| Range or journey of the film | changes | stays |
| Choice of visits to add | stays | changes |

## What counts

Strong evidence counts, a suggestion waits for an answer, and a skipped stay stays out unless the person confirms it.

- A recorded stay or a recovered one of at least 30 minutes is strong. Shorter ones, few positions and a low probability of Google are suggestions.
- A stay is recovered only from positions that kept to one spot: 10 minutes within 150 m or 30 minutes within 600 m, without a gap over 20 minutes. Gaps are never filled in.
- Changing planes without a trace outside the airport, being on board and a short call at a port are not visits. Airport-only stays are suggestions.
- A country needs a point well inside its outline, or the nearest known city when the border is close.
- A point near a World Heritage property is always a suggestion, because the catalogue has points and not outlines.
- A mode without a reliable class draws no vehicle. There is no default aircraft.

Home, work and weekly places come from labels or from habit. They are never approached, named or offered for the import. The home country counts. The last 48 hours of the file stay out of the film, because they would tell where the person is now.

## Film

24 s are 720 frames and 60 s are 1800 frames at 30 per second, 1080 × 1920, H.264 `yuv420p`, silent, with the index at the front and no place in the file. `TimelinePlanner` makes one plan out of the facts. The preview, covers and the file draw the same frame of the same plan, and `revision` names it. A film on screen or saved for an older revision is withdrawn when a decision changes it.

| Platform | Preview | MP4 | Own photos |
|---|---|---|---|
| Web | yes | WebCodecs, checked before the file is chosen | yes |
| Android | yes | MediaCodec | yes |
| iOS | yes | AVFoundation | yes |
| Desktop | host command | ffmpeg, see [local export](../architecture/MOTION_LOCAL_EXPORT.md) | no |

In the browser a graphics card paints the film. Without one, or with an imitated one, the processor does it at about two pictures a second. Both ways hand BT.709 in limited range to the encoder. Light that stays still is painted once (`FilmPanes`).

The demo is an invented history and can never be imported.

## Import

It is off. "Only film" is the first choice. "Add chosen visits" and "Import the whole reviewed history" first build a TVX document and send it to the existing preview of [Travel files](../exchange/README.md). That document has names, countries, days and catalogue identities. It has no position, Google identifier or file name. The existing commit saves it in one transaction with one key, so a repeated request after a lost answer saves nothing twice.

Visits already in the account are left alone. Dates that disagree are shown and not changed. Flights are only counted as "may be missing"; none is made. "Undo import" removes the journeys of this import, and keeps one that the person has changed since.

## Catalogue

`files/timeline/places.tsv` and the seven `names-*.tsv` are an index of catalogue places, made by `scripts/timeline/places-index.py` from the sources in [Data sources](../legal/DATA_SOURCES.md). Borders are the outlines of the existing maps.
