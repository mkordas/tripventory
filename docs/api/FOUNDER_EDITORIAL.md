# Founder editorial API

Contract and reasons: [FOUNDER_EDITORIAL.md](../architecture/FOUNDER_EDITORIAL.md). Wire models:
[FounderModels.kt](../../shared/src/commonMain/kotlin/io/tripventory/shared/api/FounderModels.kt).

## Public, anonymous

Base path `/api/v1/public/web/founder`. Query `lang=en|pl`. Responses are `no-cache`, so clients revalidate every time.

| Request | Result |
|---|---|
| `GET /` | Profile, or 404 until one is published |
| `GET /marks` | Ids of all picks, published visits and places to return to. Empty lists without a profile |
| `GET /places/{id}` | Live texts, labels and valid facts for one place. Empty when there are none |
| `GET /collections/{slug}`, `/journeys/{slug}`, `/stories/{slug}` | Live edition with its `version`, or 404 |

Stops carry an optional `point`, `artKey` and `categoryCode`, and profile listings carry up to 24 `cover` points. They are
catalogue positions of public places, never positions recorded by a device.

## Signed-in traveller

Responses are `private, no-store`.

| Request | Result |
|---|---|
| `GET /api/v1/founder/compare` | Countries on both maps, only yours, only the founder's, visited picks, and the wishlist overlap from ten places up |
| `GET`, `PUT /api/v1/founder/preference` | The traveller's choice to hide labels and the dismissed hint |
| `GET /api/v1/founder/collections/{slug}/progress` | Visited and total places |
| `POST /api/v1/founder/collections/{slug}/save-all` | Adds missing places to Want. Returns added, already saved and unavailable. Safe to repeat. Needs the `version` shown |
| `POST /api/v1/founder/journeys/{slug}/copy` | Copies chosen stops to a dated plan. The same `requestId` returns the same plan. Needs the `version` shown |
| `GET /api/v1/travel-plans`, `DELETE /api/v1/travel-plans/{id}` | The traveller's own copied plans |

When the published list differs from `version`, both writes return 409 with `"conflict": "FOUNDER_GUIDE_CHANGED"` and change
nothing. Load the page again and ask for a new choice.

## Founder Studio

Base path `/api/v1/founder/studio`. Every request except `GET /access` returns 403 to any other account.
An invited editor can read, create subjects, save drafts and order places. Everything else returns 403 to an editor.

| Request | Result |
|---|---|
| `GET /access` | `true` only for the founder. A display hint, not a permission |
| `GET /` | Queues, texts, expiring facts and released counts |
| `POST /starter` | Adds the starter biography as private drafts. Never replaces a text |
| `GET /pack`, `POST /pack/{item}/{locale}` | Shipped proposals, and taking one as a private draft. Replacing an own text needs its version |
| `PUT /metrics` | Releases or hides one public count |
| `GET /places/{id}` | One place: proof of visit, rating key, text, labels and facts |
| `PUT /places/{id}/marks` | Sets or confirms one label, with its month and detail |
| `POST /places/{id}/facts`, `POST /facts/{id}/revoke` | Adds or withdraws a checked fact |
| `POST /subjects` | Creates a place text, journey, collection or story |
| `PUT /subjects/{id}/draft`, `PUT /subjects/{id}/stops` | Saves a draft. A stale row version returns 409 |
| `PUT /subjects/{id}/featured` | Chooses the one journey shown first |
| `POST /subjects/{id}/withdraw` | Hides the live edition |
| `POST /revisions/{id}/approve`, `POST /revisions/{id}/publish`, `DELETE /revisions/{id}` | Approves, publishes or discards a draft. A page with places needs the `stopsVersion` that was read |
