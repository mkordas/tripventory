# Live moments ("Notify My People") and the Live Odyssey page

Status: architecture contract from the TV-1000 reset (2026-12-19), approved on merge. Implementation tickets are TV-1050 to TV-1057. TV-1058 and TV-1059 are deferred.

## Purpose

A traveller can let chosen people follow a trip as it happens: "Landed in Lisbon", "At the Acropolis". Nothing about past travel is ever announced. Recipients use a light, mobile-first page that needs no account.

## Architecture

There is one backend (Spring Boot plus PostGIS) and one shared Kotlin module. There is no Kafka, no microservices and no separate notification service.

The data flow:

1. A confirmed **event** comes from a capture source: a manual check-in, a confirmed live flight state, or a confirmed automatic visit.
2. The pure eligibility policy (`shared`, TV-1050) decides whether the event becomes a **moment**.
3. Moments are stored per user with a dedup key.
4. Each moment is projected at place level for circles with active consent.
5. Holders of a valid link read the projection (TV-1052). A delivery channel may nudge them (TV-1056).

## Eligibility

An event becomes a moment only if **all** of these hold:

1. **Live origin.** Its origin is one of `LIVE_CHECK_IN`, `LIVE_FLIGHT_STATE` or `AUTO_VISIT_CONFIRMED`.
   - Origins that never qualify: `IMPORT`, `EDIT`, `RECALCULATION`, `MIGRATION`, `RESTORE`, `BACKFILL`, `SYNC_REPLAY`.
   - The rule is enforced in the pure policy and again at the storage boundary.
2. **Fresh.**
   - `occurredAt` is within the kind's freshness window of `observedAt`: check-in 2 h, flight state 1 h, auto-visit 6 h.
   - `processedAt` is within 15 min of `observedAt`. Late processing is suppressed, not delayed.
3. **Confident.** Automatic sources need the confidence level their feature already requires. Unknown confidence is not eligible.
4. **Not a duplicate.** The dedup key is `(user, kind, place, local date)`. Moments of the same kind within 30 min coalesce into one.
5. **Consented.** At least one circle has active, unexpired consent for that kind.

Suppression reasons are recorded for diagnostics, without content. A moment never has a retroactive effect: editing the source event later neither creates nor re-sends a moment.

## Circles and consent

- Circles are named recipient groups.
- Consent is per circle and per moment kind. It has a mandatory expiry, which defaults to the trip end or 14 days.
- Revoke-all is one action.
- The default is ONLY_ME and fails closed.
- Account erasure hard-deletes circles, moments and links. Otherwise deletion is soft and restorable, like all history.

## Links

- Links reuse the `PrivacyService` token design: SHA-256 hash plus prefix stored, never the token.
- Expiry is mandatory, at most 30 days. Links are revocable and scoped to one circle.
- Responses send `Cache-Control: no-store` and `X-Robots-Tag: noindex`.
- An unknown, expired or revoked token returns the same response, so no oracle exists.
- The web route is `#/live/<token>`. The fragment keeps the token out of server logs and `Referer` headers.
- The projection is place-level: a city or attraction name with its local time. It never includes coordinates, addresses, flight numbers before landing, or anything about the home location.
- Requests are rate-limited by TV-1006.

## Live Odyssey page

The page is mobile-first and has one column:

- the latest moment first, with the place's art miniature and local time
- a compact trail of earlier moments in this link's scope
- "last updated" and expiry notices

It works without sign-in and has no tracking or third-party scripts. Its initial payload beyond the shared bundle is at most 250 KB. It uses the sole dark theme and is verified at 200 % text and with reduced motion.

## Templates

- Text comes from deterministic templates per moment kind in all seven locales.
- Variables are limited to the place name, local time and traveller display name.
- Forms are gender-neutral and plural-correct.
- No paid LLM generates or rewrites notification text.

## Later

- **Live Flight Companion (TV-1058).** It polls the flight provider only inside the active flight window. It depends on TV-720 provider configuration and an owner cost decision.
- **Smart Connection Assistant (TV-1059).** A placeholder only. Route planning and booking remain out of scope under AGENTS.md.
