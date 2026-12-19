# Live moments ("Notify My People") and the Live Odyssey page

Status: architecture contract from the TV-1000 reset (2026-12-19), approved on merge. Implementation tickets are TV-1050 to TV-1057 and TV-1060 to TV-1063. TV-1058, TV-1059 and TV-1064 are deferred. Every decision below is pinned, so the tickets are implementation work, not design work.

## Purpose

A traveller can let chosen people follow a trip as it happens: "Landed at Lisbon Airport", "At the Acropolis", "Country #44 of 193: Portugal". Nothing about past travel is ever announced. Recipients use a light, mobile-first page that needs no account.

## Architecture

There is one backend (Spring Boot plus PostGIS) and one shared Kotlin module. There is no Kafka, no microservices and no separate notification service.

The data flow:

1. A **live capture source** writes a confirmed fact through its existing service (visit, flight or automatic-visit receipt). The server sets the event's origin from the endpoint that was called. A client never asserts its own origin.
2. In the same transaction, the writer calls `LiveMomentRecorder.record(event)`. The recorder runs the pure eligibility policy (`shared`, TV-1050). It inserts the moment, or one suppression count, plus one outbox row (TV-1061).
3. Collectible moments come from the TV-331 confirmed-change diff of that same write (TV-1062). A live write can therefore produce a place moment and a collectible moment together.
4. Holders of a valid link read a place-level projection, authorised at read time (TV-1052).
5. A `@Scheduled` poller drains the outbox to Web Push subscriptions of authorised links (TV-1056). It retries with backoff and never sends twice for one moment and subscription.

## Moment kinds

| Kind | Produced by | Template variables | Consent kind |
|---|---|---|---|
| `AT_ATTRACTION` | live check-in or confirmed automatic visit at an attraction | attraction name; city name only when the attraction is `WITHIN_CITY_BOUNDARY`; local time | `PLACES` |
| `ARRIVED_CITY` | live check-in or confirmed automatic visit at a visible city (a capital or one of the Top Cities 250) | city name, local time | `PLACES` |
| `LANDED` | "I've landed" on one of today's own flights | arrival airport name and IATA code, local time. An airport never credits a city, so the text never says "in <city>". | `FLIGHTS` |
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

The server assigns the origin from the endpoint. Each source is the existing write path plus one optional `live` block.

| Origin | Endpoint and condition | Facts written |
|---|---|---|
| `LIVE_CHECK_IN` | `POST /api/v1/visits` with `when = TODAY` and `live = {observedAt, deviceZone}` (TV-1060). The "Mark visited" sheet sends it only when the user picked "Today" now. A visit of another day, or one without `live`, is an ordinary visit. | The ordinary EXACT_DAY visit, unchanged |
| `LIVE_FLIGHT_STATE` | `POST /api/v1/flights/{id}/live-state` with `{state: DEPARTED or LANDED, observedAt, clientMutationId}` for an own segment whose scheduled departure is in `[now − 12 h, now + 3 h]` (TV-1060) | `DEPARTED`: none. `LANDED`: a PLANNED segment becomes COMPLETED through `FlightCorrectionService` with actual arrival = `observedAt` rounded to the minute, provenance `USER_LIVE_LANDED`. A segment that already has an actual arrival keeps it. |
| `AUTO_VISIT_CONFIRMED` | a TV-821 `GPS_AUTOMATIC` receipt, accepted by the visit service, that is not a suggestion (TV-1063) | The automatic visit, unchanged |

GPS stays on the device. The automatic-visit detector (TV-820) and the receipts (TV-821) send place IDs, never coordinates. A live check-in may rank nearby places from one foreground location fix, but only when the user has granted foreground location in TV-824. The fix never leaves the device.

Every other write path calls the recorder with origin `IMPORT`, `EDIT`, `RECALCULATION`, `MIGRATION`, `RESTORE`, `BACKFILL` or `SYNC_REPLAY`, or does not call it at all. Those origins are always suppressed.

## Eligibility

`LiveMomentPolicy.decide(event, state)` is a pure function in `shared` (TV-1050). Its input is `LiveEvent(kind, origin, placeId, sourceRef, occurredAt, observedAt, processedAt, confidence, localDate)` plus `state = (announcedDedupKeys, consentedKinds)`. It returns `Eligible(dedupKey)` or `Suppressed(reason)`.

An event becomes a moment only if **all** of these hold:

1. **Live origin.** The origin is `LIVE_CHECK_IN`, `LIVE_FLIGHT_STATE` or `AUTO_VISIT_CONFIRMED`. Otherwise the reason is `NOT_LIVE_ORIGIN`. The storage boundary enforces the same rule a second time.
2. **Honest clock.** `observedAt ≤ processedAt + 2 min`, otherwise `CLOCK_SKEW`.
3. **Fresh occurrence.** `observedAt − occurredAt` is within the kind's window: check-in 2 h, flight state 1 h, automatic visit 6 h. Otherwise `STALE_OCCURRENCE`.
4. **Prompt processing.** `processedAt − observedAt ≤ 15 min`. An offline outbox replay that arrives later is suppressed with `SYNC_REPLAY`. It is not delayed.
5. **Confident.** Automatic visits need the AUTO confidence of TV-820; a suggestion the user later confirmed counts as `LIVE_CHECK_IN` only if confirmed within the check-in window. Unknown confidence gives `LOW_CONFIDENCE`.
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

Suppressions are counted per user, kind and reason per day, with no content, and kept for 30 days. A moment never has a retroactive effect: editing the source fact later neither creates nor re-sends a moment. Deleting the source fact soft-deletes its moments, which disappear from link projections on the next read.

## Storage

Each ticket owns its Flyway migration and tables:

| Ticket | Migration | Tables |
|---|---|---|
| TV-1051 | `V1051__sharing_circles.sql` | `sharing_circle(id, user_id, name, created_at, deleted_at)`; `circle_consent(id, circle_id, consent_kind, granted_at, expires_at, revoked_at)` with one active row per circle and consent kind |
| TV-1052 | `V1052__live_links.sql` | `live_link(id, circle_id, token_hash, token_prefix, created_at, expires_at, revoked_at)` |
| TV-1061 | `V1061__live_moments.sql` | `live_moment(id, user_id, kind, origin, place_entity_id, source_ref, occurred_at, observed_at, processed_at, local_date, zone_id, dedup_key, payload jsonb, revision, deleted_at)`, unique on `(user_id, dedup_key)`; `live_moment_suppression(user_id, day, kind, reason, count)`; `live_moment_outbox(id, moment_id, created_at, drained_at)` |
| TV-1056 | `V1056__live_push.sql` | `live_push_subscription(id, link_id, endpoint, p256dh, auth, created_at)`; `live_delivery(moment_id, subscription_id, status, attempts, next_attempt_at, sent_at)`, unique on `(moment_id, subscription_id)` |

`payload` holds the template variables only: names as canonical IDs, the ordinal and the denominator. It never holds coordinates, addresses or flight numbers. The insert uses `ON CONFLICT (user_id, dedup_key) DO NOTHING`, so concurrent retries and double taps store one moment. All foreign keys to the user cascade on account erasure, which hard-deletes circles, consents, links, moments, suppressions, subscriptions and deliveries.

## Circles and consent

- Circles are named recipient groups. A link belongs to exactly one circle.
- Consent is per circle and per consent kind: `PLACES`, `FLIGHTS`, `COLLECTIBLES` and `UPCOMING`. `UPCOMING` is off by default even when the others are on.
- Expiry is mandatory. It defaults to 14 days and can be at most 30 days.
- Revoke-all is one action. It revokes every consent and every link.
- The default is ONLY_ME and fails closed: a user with no circle has no live moments delivered, though suppression counts still record `NO_CONSENT`.
- Circles are soft-deleted and restorable. A deleted circle's links stop working immediately.

## Links and authorised reads

- Links reuse the `PrivacyService` token design: a SHA-256 hash plus a prefix is stored, never the token.
- Expiry is mandatory, at most 30 days. Links are revocable.
- `GET /api/v1/live/{token}` authorises at read time. The token must resolve to a link that is neither revoked nor expired, and the link's circle must not be deleted. It then returns the owner's moments that meet all of these:
  - not deleted
  - their kind's consent is active for that circle
  - `occurred_at` falls inside that consent's granted-to-expiry window
  It returns the 50 most recent.
- Responses send `Cache-Control: no-store` and `X-Robots-Tag: noindex`.
- An unknown, expired or revoked token returns the same 404 body and timing class, so no oracle exists.
- The web route is `#/live/<token>`. The fragment keeps the token out of server logs and `Referer` headers.
- The projection is place-level: a localized place name, the local time and the template key. It never includes coordinates, addresses, flight numbers or anything about the home location.
- Requests are rate-limited by TV-1006.

## Delivery

TV-1056 delivers through Web Push only: RFC 8030 for the protocol, RFC 8291 for `aes128gcm` message encryption and RFC 8292 for VAPID. It uses JDK cryptography (ECDH P-256, HKDF-SHA-256, AES-GCM, ES256) and adds no dependency.

The VAPID key pair comes from configuration (`TRIPVENTORY_VAPID_PUBLIC_KEY` and `TRIPVENTORY_VAPID_PRIVATE_KEY`). Push is off when the keys are not set. Push services charge nothing, so this needs no owner cost decision.

- A recipient subscribes from the Live Odyssey page. `POST /api/v1/live/{token}/push` stores the subscription against the link.
- The poller sends one push per moment and subscription. Before sending, it re-checks the read-time authorisation above, so a revoked link never receives anything.
- Pushes to one subscription within 30 minutes coalesce into one ("3 new updates from Maria"). The page still shows every moment.
- Retries: three attempts with backoff of 1, 5 and 30 minutes. A `404` or `410` from the push service deletes the subscription.
- The payload is the template key and variables only. The service worker renders the text locally, so the push service never sees place names.

Email and SMS need an owner cost and provider decision. They are deferred (TV-1064).

## Live Odyssey page

The page is mobile-first and has one column:

- the latest moment first, with the place's art miniature and local time
- a compact trail of earlier moments in this link's scope
- "last updated" and expiry notices
- an optional "Notify me" button that subscribes to Web Push

It works without sign-in and has no tracking or third-party scripts. Its initial payload beyond the shared bundle is at most 250 KB. It uses the sole dark theme and is verified at 200 % text and with reduced motion.

## Templates

- Text comes from deterministic templates per moment kind in all seven locales (TV-1055). The keys are `live.<kind>` and `live.digest`.
- Variables are limited to the place name, local time, traveller display name, ordinal and denominator.
- Forms are gender-neutral and plural-correct. Ordinals use the locale's number format ("Country #44 of 193" in EN, "Kraj nr 44 z 193" in PL).
- No paid LLM generates or rewrites notification text.

## Later

- **Live Flight Companion (TV-1058).** It polls the flight provider only inside the active flight window. It depends on the TV-720 provider configuration and an owner cost decision. Until then, `LIVE_FLIGHT_STATE` comes only from the user's own taps.
- **Smart Connection Assistant (TV-1059).** A placeholder only. Route planning and booking remain out of scope under AGENTS.md.
- **Email delivery (TV-1064).** Needs an owner decision on provider and cost.
