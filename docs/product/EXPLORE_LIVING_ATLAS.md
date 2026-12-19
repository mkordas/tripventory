# Explore — The Living Atlas

Owner-directed, high-priority scope (2026-12-12). [OD-37](../architecture/OWNER_DECISIONS.md#od-37--living-atlas-individual-place-art-and-automatic-gps-visits-2026-12-12) is authoritative; [EXPLORE_ARCHITECTURE.md](../architecture/EXPLORE_ARCHITECTURE.md) pins the technical contracts; [TV-800–893](../implementation/NEXT_BACKLOG.md#e10---explore-the-living-atlas-high-product-priority) are the executable tickets. Specification, not shipped behaviour. Tickets link to one section of these two documents; read only that section.

## The idea

**An atlas that inks itself in as you travel.** Every curated place and UNESCO property is a hand-drawn miniature. Places you have not been to are pencil ghosts on the map; places you Want carry a dream tint; the moment you are there — one tap, or automatically by GPS — the drawing inks in, gets a dated postmark and joins your album. The same miniatures are the visual identity of the whole app: map, lists, sets, trophies, Wrapped, motion and share cards.

It must be useful in all three phases of travel, without the user choosing a mode:

| Phase | What Explore answers | Surfaces |
|---|---|---|
| **Before** | Where do I want to go? What is near my next trip? What would it unlock? | Dream Map, Next Trip, What this unlocks, hunts |
| **During** | What is around me right now? Did it count? | Around Me, compass, automatic visits, nearby alerts, day recap |
| **After** | What did I collect? How does it look? | Stamp album, Atlas ledger, time machine, Wrapped, postcards |

## Explore layout

- Explore stays one of the five primary destinations and opens on the map. The existing hub (World Sets, countries, own collections, Omni-Search) stays reachable as the **Collections** view; entity and legacy links keep working. No new primary destination.
- **Phone:** search field and filter chips over the map, a draggable sheet with the list (three stops: peek with counters, half, full list). **Wide screens:** list pane beside the map. Map and list always show the same places in the same filter: moving the map re-scopes the list; tapping a row centres the map; the selection survives a visit to the detail page.
- **Counter line** (always visible): `Inked 12 of 87 here · 5 wanted`. It is the exact number for the visible area and filter, the same number the clusters add up to.
- The list works without the map (tiles failed, WebGL missing, screen reader): it is a complete experience, not an error state. Unmapped catalogue entries remain discoverable in a labelled global list; serial components can bring a property into view without duplicate counts.

## Map

- **Basemap:** OpenStreetMap-derived tiles in a quiet custom Tripventory style (paper-like land, soft water, few labels) so the miniatures are the loudest thing on screen. Below country zoom and whenever tiles are unavailable or offline the existing drawn world atlas is shown instead, with visited countries tinted; the two cross-fade. North-up only: no rotation, no tilt. Attribution is always visible on OSM tiles.
- **Layer:** every active curated attraction and UNESCO property — never arbitrary OSM points. Zoom changes representation, never inclusion: a place is either drawn itself or counted inside exactly one cluster.
- **Clusters are progress rings:** a donut showing the inked share, the number still to collect in the middle, and the miniature of the most prominent member peeking out. Tapping zooms to its members. A fully inked cluster turns into a gold seal.
- **Declutter by prominence:** the best-known place in a crowded spot is drawn first; the others wait in the cluster until there is room.
- **Marker states (never colour alone):** ghost outline = not been · ghost with ribbon = Want · full colour = Been · full colour with ribbon = Go again. Rarity is a thin frame outside the drawing.
- **Tap a marker:** a compact preview (miniature, name, country, rarity, sets it belongs to, distance if location is known, Been / Want buttons) → existing entity page. Serial UNESCO properties show their component points when zoomed in; they remain one place.
- Optional layers, off by default: curated capitals / Top Cities 250 (OD-11), curated commercial airports as separate non-counting context, visited-country tint, own flight routes and recorded tracks.

## Been and Want

Two buttons, no Favorites, no ratings, no lists to manage.

- **Been** is never a stored flag: it is the existing footprint. The button opens the existing one-tap check-in (date optional, undo, evidence, Trash). Automatic GPS visits and completed trip stops ink a place in exactly the same way.
- **Want** is one private tap. No points, no evidence, no effect on any statistic of travel done.
- **A fulfilled dream needs no housekeeping.** When a qualifying visit actually occurs after a Want, the ribbon simply disappears and the place counts under *Dreams fulfilled* ("wanted for 2 years, inked 14 Mar 2027"). No dialog, no question. Tapping Want on a place you have already been to means **Go again** and puts it back on the Dream Map. This is derived from actual qualifying occurrence intervals and the current Want intent, never from import time. Earlier visits do not fulfil a newer dream; ambiguous dates leave it open, with optional explicit confirmation using existing visit evidence. Re-want starts a new intent; closed intentions remain private history with deletion controls.
- Bulk: multi-select in the list to add or remove Want. Never a bulk Been.

## Finding places

- **Filters:** All · Not been · Want · Been · Go again; UNESCO cultural / natural / mixed; category; rarity; set membership; country or continent. Reuse `UnescoKindFilterBar` and `UnescoKindFacet` (TV-804): counts reflect the same viewport and other active filters, All UNESCO means all three official kinds, clearing the facet returns to all attractions. List rows and marker previews show `UnescoKindLabel` and the independent attraction category and set memberships; use ochre, green and violet accents for the labels, not the artwork. Collections show per-kind progress and open the paged filtered roster. Unknowns never enter a classified subtotal. **Sort:** prominence (default), distance from me or from map centre, rarity, name, date inked, date wanted (unknown dates last).
- **One place, many identities in the catalogue, one collectible in the Atlas.** Physical kind (landmark, waterfall, castle, mountain...), verified designations (UNESCO cultural/natural/mixed) and curated set memberships are additive. A landmark can be UNESCO and in World Icons at once: show each applicable badge/label from real metadata, never make the collector choose one label or create a second place. Search, list, cards, hunts and map previews use the same facts. Filters can select overlapping facets; the union shows each place once, while each set keeps its own progress. Compact surfaces may wrap or expose an accessible overflow; the full card shows every applicable label. Art and TP belong to the canonical place, not to the number of badges. See [cross-feature consistency](../architecture/PRODUCT_PRINCIPLES.md#4-cross-feature-consistency-and-regression-prevention-mandatory).
- **Omni-Search** finds a place anywhere and flies the map to it. A search never creates a visit. The UI always says whether results are "in this area" or "everywhere".
- **Lenses** are saved filter + camera presets, each one chip:
  - **Dream Map** — open Wants, grouped by country, with the nearest and the longest-waiting.
  - **Around Me** — one-shot location (or map centre), radius ring, list by distance with a compass bearing to the nearest uncollected place. No routing.
  - **Next Trip** — for every planned flight: the places around the destination, which of them are wanted and which finish a set. Also reachable from the flight briefing and from a journey in the Logbook.
  - **Hunts** — the existing Almost There, missing members and Memory Hunt, shown on the map.
  - **Surprise me** — flies to one uncollected place in the current filter.
- **Memory Hunt** is a private retrospective prompt for an already collected destination, not a plan or proof that the visitor saw every place there. Show one richly labelled card per missing canonical attraction, use the existing artwork and supported rarity, and make details accessible. Skip is not Been. Saving a confirmed visit updates the list, place, sets and Atlas without a manual refresh; a failure keeps the user's input and offers retry. No silent country-side assumptions, automatic historical dates or additional visits on retry.
- **What this unlocks** (on the preview): the Travel Points, set progress and trophies this place would add, computed by the real evaluator and labelled hypothetical.
- **Hidden Gems** — Rare+ uncollected places using existing rarity; **Wonder Density** — exact local counts of filtered uncollected or wanted places by area, with the scale labelled. Actual journey corridor reuses Next Trip's existing-track context.
- External handoff only ("Open in maps"); explicit local GPX/KML/GeoJSON export of Dream Map with preview. No route planning, no turn-by-turn.

## Automatic visits

Default off. Opt-in, reversible, and explained in one screen. Raw auto-visit samples never leave the device; the identified visit and receipt do sync. Separately consented trip recording, tile providers and external navigation have their own data rules.

- **While the app is open:** with auto-visits on, standing at a place inks it in. No session to start or stop.
- **Travel Mode (background):** the user switches it on for a chosen period (today · 7 days · 30 days · until I turn it off; default 7 days). The phone's own low-power region monitoring watches only the nearest curated places; arriving wakes the app for a few minutes of precise fixes to confirm the visit, then it sleeps again. No track is recorded. Finite modes end with a notice and one-tap extend; until-off stays visibly enabled with a periodic reminder. OS restrictions may pause detection; explain foreground fallback.
- **While recording a road trip:** the existing recording feeds the same detector.
- **Two outcomes, by place:** compact, well-defined places **ink in automatically** (no confirmation tap). Large, vague, summit, cave and transboundary places produce a one-tap **suggestion** ("Looks like you are at Yellowstone — Been?") in the Discovery Inbox and, if allowed, as a notification; nothing is recorded until the tap. Driving past, flying over, poor accuracy and mock locations produce nothing. Use reviewed visit zones and exclusions; overlapping locations only auto-ink together if explicitly reviewed as compatible, otherwise suggest. Offline detections made under valid consent can sync after natural expiry, but revocation cancels unsynced automatic receipts.
- **Only first visits are automatic.** A place already inked is never re-recorded automatically (no spam for people who live next to a landmark). Undoing an automatic visit suppresses future detection for that place until the user explicitly resets it. Dismissed suggestions can likewise be reset. A reset never restores rejected evidence.
- **Receipt:** every automatic visit shows when, how long and how accurate, with Undo. A day recap ("Today you inked 4 places") replaces a stream of notifications and can be shared.
- **Nearby alerts** (optional inside Travel Mode): "Belém Tower, 1.2 km — on your Dream Map".
- Imported GPX and past tracks stay review-only (existing TV-254/279). Web has no background detection.
- **Memory Scan is out of scope** (OD-41, TV-885 rejected; TV-886 postponed). Do not read photo EXIF to infer travel history. Separately approved boarding-pass capture is unaffected.

## Signature art

Every active curated attraction and UNESCO property gets its own original miniature — the real place, recognisable by its real defining feature: the Eiffel Tower's lattice taper, Sigiriya's rock and plateau, the Matterhorn's steep, asymmetric summit. Never a category glyph, never a recoloured template.

- **One drawing, three sizes:** a bold silhouette for map pins (24 dp), the icon (32–64 dp) and a detailed plate (128 dp and up) for the entity page, album and exports.
- **One drawing, four states:** ghost, want, inked and inked-with-postmark are rendered from the same layers — nothing is drawn twice.
- **Layered for motion:** backdrop, subject, detail and accent layers let the same drawing ink in stroke by stroke, drift in parallax in Wrapped and assemble in motion scenes.
- **Themed by tokens:** drawings use named tones, not fixed colours, so dark app chrome, monochrome print and independent Wrapped/export palettes work without redrawing; light is available only as an offscreen artwork palette.
- **Where it appears:** map pins and clusters, list rows, entity page hero, set and collection members, trophy cards, the stamp album, the ink-in moment, Discovery Inbox suggestions, Wrapped slides, Studio templates (stamp sheet, Dream Map poster, postcard), motion scenes and share cards.
- **How quality is kept:** owner-approved Concept #3 from PR #249, embodied by the three [production miniatures](../../catalogue-art/places/production); a written brief per place naming the features that must be visible; an automatic check that no two silhouettes are confusable; a blind recognition test by an independent reviewer; contact sheets in every art PR. Details: [art contract](../architecture/EXPLORE_ARCHITECTURE.md#place-art).
- Category emblems (TV-207) remain for filters and as a labelled fallback outside the featured edition. They never count as original art. TV-817 requires reviewed originals for all 24 fixed golden keys for the first owner-only Web handoff; TV-901 tracks full active catalogue coverage separately. No place or pin depends on having original art.

## After the trip

- **Stamp album:** one page per country, continent or set — every miniature in its place, ghosts and inked, with exact progress and the catalogue edition. Each page is a share card.
- **Atlas ledger:** inked share by category, continent and rarity; rarest place inked; dreams fulfilled and the longest-waiting dream; places under your flight paths ("you have flown over 214 World Heritage properties", a labelled great-circle estimate that never counts as Been).
- **Time machine:** scrub the years and watch the atlas ink in from actual qualifying dates, not record creation; uncertain/undated evidence stays separate. This is a retrospective of the corrected history/current catalogue, not a historical snapshot of what the app once showed. Export it as a motion clip.
- **The moment:** inking a place plays a short stroke-by-stroke animation with a dated postmark (static under reduced motion), then offers the postcard.
- **My Travel Masterpiece**, **Atlas of Dreams** and **Today's Discoveries:** poster/stamp composition of collected places, the existing Dream Map poster and the existing day recap, respectively; one reusable Studio layout, optional Motion scene, explicit export, no new renderer.
- **Wrapped:** "Places inked this year", "Dreams fulfilled", rarest ink, a stamp sheet of the year.

## Rules that do not change

Canonical `GeoEntity` identity; read-time propagation to city and country; Tiers A–E; one evaluator for sets, rarity and Travel Points (Want and suggestions award nothing); OD-11 city visibility; `ONLY_ME` by default with coordinates never in public shares, analytics or logs; soft delete and Trash; the step date picker; seven locales, 48 dp targets, 200 % text, screen reader and keyboard on every new surface.

**Not in scope:** Favorites or ratings · arbitrary OSM POIs · route planning or navigation · default-on or undisclosed location use · stored location tracks from auto-visits · automatic visits from imported or historical tracks · a photo gallery · AI in the basic flow · a second catalogue, footprint, evaluator, offline store or motion renderer.

## Release gates

- **TV-836** — map, Been/Want, featured original art and labelled fallback elsewhere. Preserve Android, iOS and Web qualification; first usable delivery is the existing owner-only private Web environment from protected main (qualified in TV-836). Qualified CARTO under TV-888 is mandatory; ATLAS remains the runtime fallback, not a standalone first release. Full-catalogue art (TV-901) and private calibration (TV-899) do not gate this delivery. The separate TV-902 implementation puts one official ranking of precisely named visitor places in normal Explore for every signed-in account. Score scope does not change visit credit or the private deployment checks.
- **TV-825 → TV-889** — automatic visits, per platform, after positive field/privacy qualification and recorded release evidence under OD-40.
- P1 lenses and exports ship independently once their prerequisites are in.
