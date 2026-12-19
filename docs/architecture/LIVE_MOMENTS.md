# Live moments ("Notify My People") and the Live Odyssey page

Status: architecture contract from the TV-1000 reset (2026-12-19), approved on merge. Implementation tickets are TV-1050 to TV-1057, TV-1060 to TV-1063, TV-1065 and TV-1066. TV-1058, TV-1059 and TV-1064 are deferred. Every decision below is pinned, so the tickets are implementation work, not design work.

## Purpose

A traveller can let chosen people follow a trip as it happens: "Landed at Lisbon Airport", "At the Acropolis", "Country #44 of 193: Portugal". Nothing about past travel is ever announced. Recipients use a light, mobile-first page with a private map that needs no account and no app.

**Only three things announce anything:**

1. the explicit "I'm here now" action;
2. a fresh, GPS-confirmed automatic visit;
3. a genuine live flight event: the traveller's own "Departed" or "I've landed" tap inside the flight window, or a landing the device itself detects (TV-1066).

Marking a place visited never announces it, even with "Today" picked. Neither do any edit, import, correction, restore or recalculation.

## Architecture

There is one backend (Spring Boot plus PostGIS) and one shared Kotlin module. There is no Kafka, no microservices and no separate notification service.

The data flow:

1. A **live capture source** writes a confirmed fact through its existing service (visit, flight or automatic-visit receipt). The server sets the event's origin from the endpoint that was called. A client never asserts its own origin, and the ordinary create, edit and import endpoints never record a moment.
2. In the same transaction, the writer calls `LiveMomentRecorder.record(event)`. The recorder runs the pure eligibility policy (`shared`, TV-1050). It inserts the moment, or one suppression count, plus one outbox row (TV-1061).
3. Collectible moments come from the TV-331 confirmed-change diff of that same write (TV-1062). A live write can therefore produce a place moment and a collectible moment together.
4. Holders of a valid link read a place-level projection, authorised at read time (TV-1052).
5. A `@Scheduled` poller drains the outbox to Web Push subscriptions of authorised links (TV-1056). An outbox row becomes due 30 seconds after it is written, so an Undo in that window sends nothing. The poller retries with backoff and never sends twice for one moment and subscription.

## Moment kinds

| Kind | Produced by | Template variables | Consent kind |
|---|---|---|---|
| `AT_ATTRACTION` | "I'm here now" or a confirmed automatic visit at an attraction | attraction name; city name only when the attraction is `WITHIN_CITY_BOUNDARY`; local time | `PLACES` |
| `ARRIVED_CITY` | "I'm here now" or a confirmed automatic visit at a visible city (a capital or one of the Top Cities 250) | city name, local time | `PLACES` |
| `LANDED` | "I've landed" on one of today's own flights, or a device-detected landing (TV-1066) | arrival airport name and IATA code, local time. An airport never credits a city, so the text never says "in <city>". | `FLIGHTS` |
| `UPCOMING_COUNTRY` | "Departed" on one of today's own flights whose arrival country is not yet in the user's counted set | country name | `UPCOMING` (separate opt-in, off by default) |
| `NEW_COUNTRY` | a live write whose confirmed-change diff adds a country to the user's counted set | country name, ordinal `n`, denominator `d` | `COLLECTIBLES` |
| `COLLECTION_MILESTONE` | a live write whose diff crosses a milestone (below) | milestone label, count | `COLLECTIBLES` |

`NEW_COUNTRY` uses the user's effective counted set. `n` is the size of that set after the change, and `d` is the size of the counting universe under the user's counting rules: 193 by default, more when the user includes territories. A country outside the counting universe produces no `NEW_COUNTRY` moment. The text is "Country #44 of 193: Portugal".

`COLLECTION_MILESTONE` fires for:

- counted-country totals 10, 25, 50, 75, 100, 150 and the full denominator
- every `SET_COMPLETED` discovery of the diff, for example "Completed: Nordic countries"

Trophy tiers and new airports never produce moments; they are too frequent to be worth a notification.

`UPCOMING_COUNTRY` never promises credit, because a transit does not count a country. The text is "On the way to Japan, a new country". It is never produced from planning edits, imports or a flight's scheduled time passing.

## Capture sources

The server assigns the origin from the endpoint. Each live source has its own endpoint; the ordinary write paths have none.

| Origin | Endpoint and condition | Facts written |
|---|---|---|
| `LIVE_HERE_NOW` | `POST /api/v1/live/here-now` with `{placeId, observedAt, deviceZone, clientMutationId}` (TV-1060). The client sends it only from the "I'm here now" button on the detail of an attraction or a visible city, never from the "Mark visited" sheet. | Today's EXACT_DAY visit through `VisitEpisodeService`. An existing visit of that place on that local day is reused, not duplicated. |
| `LIVE_FLIGHT_STATE` | `POST /api/v1/flights/{id}/live-state` with `{state: DEPARTED or LANDED, observedAt, clientMutationId}` for an own segment whose scheduled departure is in `[now − 12 h, now + 3 h]` (TV-1060) | `DEPARTED`: none. `LANDED`: a PLANNED segment becomes COMPLETED through `FlightCorrectionService` with actual arrival = `observedAt` rounded to the minute, provenance `USER_LIVE_LANDED`. A segment that already has an actual arrival keeps it. |
| `LIVE_LANDING_DETECTED` | `POST /api/v1/flights/{id}/live-state` with `state = LANDED` and `detected = true`, sent by the device detector of TV-1066 only when the user turned on "Announce my landings" | As `LANDED` above, with provenance `DEVICE_LIVE_LANDED` |
| `AUTO_VISIT_CONFIRMED` | a TV-821 `GPS_AUTOMATIC` receipt, accepted by the visit service, that is not a suggestion (TV-1063) | The automatic visit, unchanged |

`POST /api/v1/visits`, its `when = TODAY` choice, visit edits and every import endpoint never call the recorder. Picking "Today" in "Mark visited" records an ordinary visit and nothing else; a regression test pins that.

"I'm here now" appears only when at least one circle has active consent for `PLACES`. Otherwise the same place offers "Set up live sharing", which opens Settings. After a tap, a snackbar says who will see it ("Shared with Family") and offers Undo for 30 seconds. Undo soft-deletes the moment and its outbox row, so nothing is sent; the visit stays, because the user asked for it.

GPS stays on the device. The automatic-visit detector (TV-820), the receipts (TV-821) and the landing detector (TV-1066) send place or segment IDs, never coordinates. "I'm here now" may rank nearby places from one foreground location fix, but only when the user has granted foreground location in TV-824. The fix never leaves the device.

Every other write path calls the recorder with origin `IMPORT`, `EDIT`, `RECALCULATION`, `MIGRATION`, `RESTORE`, `BACKFILL` or `SYNC_REPLAY`, or does not call it at all. Those origins are always suppressed.

### Path to automatic arrival moments

Automatic arrival moments come in cost order. Each step adds no server polling and no paid provider:

1. **Explicit actions (TV-1060).** "I'm here now", "Departed" and "I've landed". There is no running cost.
2. **On-device automatic visits (TV-820 to TV-824, TV-1063).** The existing detector confirms a dwell from location fixes on the phone, and only the place ID reaches the server.
3. **On-device landing detection (TV-1066).** For an own PLANNED flight, the phone registers one geofence of radius 3 km around the arrival airport. The geofence is active from the scheduled arrival − 1 h to + 6 h. It uses Android geofencing and iOS region monitoring from TV-822 and TV-823. A fix inside the fence while the device reports no flight-speed motion, after the scheduled departure, sends `LIVE_LANDING_DETECTED`. It is off unless the user turns on "Announce my landings". It is never inferred from the schedule alone.
4. **Provider flight status (TV-1058, deferred).** It needs an owner cost decision. Until then, no server-side flight polling exists.

## Eligibility

`LiveMomentPolicy.decide(event, state)` is a pure function in `shared` (TV-1050). Its input is `LiveEvent(kind, origin, placeId, sourceRef, occurredAt, observedAt, processedAt, confidence, localDate)` plus `state = (announcedDedupKeys, consentedKinds)`. It returns `Eligible(dedupKey)` or `Suppressed(reason)`.

An event becomes a moment only if **all** of these hold:

1. **Live origin.** The origin is `LIVE_HERE_NOW`, `LIVE_FLIGHT_STATE`, `LIVE_LANDING_DETECTED` or `AUTO_VISIT_CONFIRMED`. Otherwise the reason is `NOT_LIVE_ORIGIN`. The storage boundary enforces the same rule a second time.
2. **Honest clock.** `observedAt ≤ processedAt + 2 min`, otherwise `CLOCK_SKEW`.
3. **Fresh occurrence.** `observedAt − occurredAt` is within the origin's window: "I'm here now" 30 min, flight state and detected landing 1 h, automatic visit 2 h. Otherwise `STALE_OCCURRENCE`.
4. **Prompt processing.** `processedAt − observedAt ≤ 15 min`. An offline outbox replay that arrives later is suppressed with `SYNC_REPLAY`. It is not delayed.
5. **Confident.** Automatic visits need the AUTO confidence of TV-820. A suggestion the user later confirms counts as `LIVE_HERE_NOW` only if it is confirmed from the suggestion's "I'm here now" action within 30 min. Unknown confidence gives `LOW_CONFIDENCE`.
6. **New.** The dedup key is not in `announcedDedupKeys`, otherwise `DUPLICATE`.
7. **Consented.** At least one circle has active consent for the kind's consent kind, otherwise `NO_CONSENT`.

Dedup keys:

| Kind | Key | Lifetime |
|---|---|---|
| `AT_ATTRACTION` | `AT_ATTRACTION:<placeId>:<localDate>` | per local day |
| `ARRIVED_CITY` | `ARRIVED_CITY:<placeId>:<localDate>` | per local day |
| `LANDED` | `LANDED:<segmentId>` | once per segment |
| `UPCOMING_COUNTRY` | `UPCOMING_COUNTRY:<segmentId>` | once per segment |
| `NEW_COUNTRY` | `NEW_COUNTRY:<countryId>` | permanent |
| `COLLECTION_MILESTONE` | `MILESTONE:COUNTRIES:<threshold>` or `MILESTONE:SET:<setId>` | permanent |

A permanent key survives soft deletion of the moment and of the source fact. Deleting a visit and adding it again never announces the same country twice. Only account erasure removes it.

Suppressions are counted per user, kind and reason per day, with no content, and kept for 30 days.

Historical edits stay silent:

- A moment never has a retroactive effect: editing the source fact later neither creates nor re-sends a moment.
- An edit that changes the source fact's place, local date or flight soft-deletes its moments, without any push, so a recipient never reads "At the Acropolis" for a visit that was moved to another day.
- Deleting the source fact soft-deletes its moments, which disappear from link projections on the next read.

## Storage

Each ticket owns its Flyway migration and tables:

| Ticket | Migration | Tables |
|---|---|---|
| TV-1051 | `V1051__sharing_circles.sql` | `sharing_circle(id, user_id, name, created_at, deleted_at)`; `circle_consent(id, circle_id, consent_kind, granted_at, expires_at, revoked_at)` with one active row per circle and consent kind |
| TV-1052 | `V1052__live_links.sql` | `live_link(id, circle_id, token_hash, token_prefix, created_at, expires_at, revoked_at)` |
| TV-1061 | `V1061__live_moments.sql` | `live_moment(id, user_id, kind, origin, place_entity_id, source_ref, occurred_at, observed_at, processed_at, local_date, zone_id, dedup_key, payload jsonb, revision, deleted_at)`, unique on `(user_id, dedup_key)`; `live_moment_suppression(user_id, day, kind, reason, count)`; `live_moment_outbox(id, moment_id, created_at, due_at, drained_at)` |
| TV-1056 | `V1056__live_push.sql` | `live_push_subscription(id, link_id, endpoint, endpoint_host, created_at, last_success_at)`, unique on `(link_id, endpoint)`; `live_delivery(moment_id, subscription_id, status, attempts, next_attempt_at, sent_at)`, unique on `(moment_id, subscription_id)` |

`payload` holds the template variables only: names as canonical IDs, the ordinal and the denominator. It never holds coordinates, addresses or flight numbers. The insert uses `ON CONFLICT (user_id, dedup_key) DO NOTHING`, so concurrent retries and double taps store one moment. All foreign keys to the user cascade on account erasure, which hard-deletes circles, consents, links, moments, suppressions, subscriptions and deliveries.

## Circles and consent

- Circles are named recipient groups. A link belongs to exactly one circle.
- Consent is per circle and per consent kind: `PLACES`, `FLIGHTS`, `COLLECTIBLES` and `UPCOMING`. `UPCOMING` is off by default even when the others are on.
- Expiry is mandatory. It defaults to 14 days and can be at most 30 days.
- Revoke-all is one action. It revokes every consent and every link.
- The default is ONLY_ME and fails closed: a user with no circle has no live moments delivered, though suppression counts still record `NO_CONSENT`.
- Circles are soft-deleted and restorable. A deleted circle's links stop working immediately.

## Links and authorised reads

- Links reuse the `PrivacyService` share-token design: 256 random bits from `SecureRandom`, encoded base64url, with a SHA-256 hash plus a short prefix stored, never the token. Lookup is by hash, so a timing difference never reveals a valid prefix.
- Expiry is mandatory, at most 30 days. Links are revocable.
- The token never travels in a URL that a server sees:
  - The web route is `#/live/<token>`. The fragment never reaches the server or a `Referer` header.
  - The page sends it as `Authorization: Bearer <token>` to `GET /api/v1/live`. No API path or query string carries a token.
  - The structured logs of TV-1007 never record the `Authorization` header. A test asserts that a request carrying a token leaves no token or prefix in any log line.
- `GET /api/v1/live` authorises at read time. The token must resolve to a link that is neither revoked nor expired, and the link's circle must not be deleted. It then returns the owner's moments that meet all of these:
  - not deleted
  - their kind's consent is active for that circle
  - `occurred_at` falls inside that consent's granted-to-expiry window
  It returns the 50 most recent.
- Responses send `Cache-Control: no-store`, `X-Robots-Tag: noindex`, `Referrer-Policy: no-referrer` and a CSP of `default-src 'self'`.
- An unknown, expired or revoked token returns the same 404 body and timing class, so no oracle exists.
- The projection is place-level: a localized place name, the canonical place point, the local time and the template key. It never includes the user's coordinates, addresses, flight numbers or anything about the home location. The place point is the public catalogue coordinate of the attraction, city or airport, never a GPS fix.
- Requests are rate-limited by TV-1006, per IP and per link.

## Delivery

TV-1056 delivers through Web Push (RFC 8030) with VAPID (RFC 8292). **The push message carries no payload.** Without a payload, RFC 8291 message encryption is not needed, and the push service never sees a place, a name or a moment ID.

- **No custom cryptography.** VAPID signing uses a maintained open-source library, recorded under OD-51 with its licence, version, notices and transitive dependencies. The first candidate is `com.interaso:webpush`: MIT, with no external runtime dependencies. If no candidate qualifies, push stays off; nobody hand-writes ES256 or ECE code.
- **Keys.** The VAPID key pair comes from configuration (`TRIPVENTORY_VAPID_PUBLIC_KEY` and `TRIPVENTORY_VAPID_PRIVATE_KEY`). Push is off when the keys are not set. The runbook (TV-1071) covers key rotation. Push services charge nothing, so this needs no owner cost decision.
- **Subscribing.** A recipient subscribes from the Live Odyssey page. `POST /api/v1/live/push` (token in the `Authorization` header) stores the subscription against the link. The service worker keeps the link's display name locally to word the notification.
- **SSRF guard.** The server accepts a subscription endpoint only when all of these hold:
  - its scheme is `https`, with port 443 or none
  - its host is in a fixed allowlist of push services: `fcm.googleapis.com`, `updates.push.services.mozilla.com`, `web.push.apple.com`, and hosts ending in `.notify.windows.com`
  - it is at most 1,024 characters
  The send-time HTTP client:
  - re-resolves the host and refuses loopback, private, link-local and multicast addresses
  - never follows a redirect
  - has 5 s connect and read timeouts
  - discards the response body
- **Abuse limits.** A link holds at most 10 subscriptions and a user at most 50 across links; the oldest is replaced. A repeated endpoint for the same link is an upsert. Subscribing is rate-limited per IP and per link (TV-1006). Revoking or deleting a link, circle or account deletes its subscriptions in the same transaction, and a daily job deletes subscriptions of expired links.
- **Sending.** The poller sends at most one push per subscription per 30 minutes; later moments in that window ride on the same notification. Before each send it re-checks the read-time authorisation above, so a revoked link never receives anything. Every push carries `TTL: 1800`, `Urgency: normal` and a `Topic` derived from the link ID, so the push service replaces an undelivered older push instead of queueing a stale one.
- **Showing.** On a push, the service worker shows one localized notification, "New live update from Maria", with the link ID as its `tag`, which replaces any earlier one. A click opens `#/live/<token>`, where the page reads the current projection. A notification therefore never shows a stale or revoked moment's content.
- **Retries.** Three attempts with backoff of 1, 5 and 30 minutes, then the delivery is dropped. A `404` or `410` from the push service deletes the subscription.

Email and SMS need an owner cost and provider decision. They are deferred (TV-1064).

### Security tests

TV-1052 and TV-1056 must include these negative tests:

- an endpoint with `http`, an IP literal, a host outside the allowlist, a redirecting host, a host that resolves to `127.0.0.1` or `10.0.0.0/8`, or a length over the limit is rejected or never contacted
- an expired, revoked or deleted-circle link reads 404 and receives no push, including a push already queued
- the 11th subscription on a link replaces the oldest
- a burst over the rate limit returns 429
- no request line, log line, push body or error response contains a token, a token prefix or a place name
- a moment soft-deleted by Undo or by an edit is never sent

## Live Odyssey page

The page is the shared web app's `#/live/<token>` route. It needs no sign-in and no app install. It is mobile-first and has one column:

- the latest moment first, with the place's art miniature and local time
- **a private trail map** (TV-1065)
- a compact list of earlier moments in this link's scope
- "last updated" and expiry notices
- an optional "Notify me" button that subscribes to Web Push

The trail map:

- **It makes no third-party request.** It draws the bundled ATLAS base layer (`files/map/world_territories.bin`), which the app already ships. It never loads remote tiles, fonts or scripts, so a recipient's IP reaches no map provider.
- **Only canonical places.** There is one pin per moment at the attraction, city or airport point from the projection. Flights are a great-circle arc between the departure and arrival airports. There is never a live position dot or a GPS-derived point.
- **It fits the link's own moments.** The viewport fits the pins of the link's scope, with a 1 : 2,000,000 minimum scale. Recipients cannot browse beyond the moments they may see.
- **Accessible.** The list remains the accessible equivalent, and the map has a text summary ("3 places in Portugal").

There is no tracking or third-party script. The page's payload beyond the shared bundle and the bundled map layer is at most 250 KB. It uses the sole dark theme and is verified at 200 % text and with reduced motion.

## Templates

- Text comes from deterministic templates per moment kind in all seven locales (TV-1055). The keys are `live.<kind>` and `live.digest`.
- Variables are limited to the place name, local time, traveller display name, ordinal and denominator.
- Forms are gender-neutral and plural-correct. Ordinals use the locale's number format ("Country #44 of 193" in EN, "Kraj nr 44 z 193" in PL).
- No paid LLM generates or rewrites notification text.

## Later

- **Live Flight Companion (TV-1058).** It polls the flight provider only inside the active flight window. It depends on the TV-720 provider configuration and an owner cost decision. Until then, live flight events come only from the user's own taps and the device detector of TV-1066.
- **Smart Connection Assistant (TV-1059).** A placeholder only. Route planning and booking remain out of scope under AGENTS.md.
- **Email delivery (TV-1064).** Needs an owner decision on provider and cost.
