# Anonymous product funnels - privacy design dossier (TV-716)

**Status:** PROPOSED for TV-717 (implementation) and the TV-718 owner/security gate. Nothing here is live. Implements `OP-02` / `OD-07` / `OD-31`: no persistent user/device identifier, routes, history, source text, share tracking, fingerprinting or third-party/client analytics SDK. Existing backend-only PII-free technical metrics (`OP-02`) stay independent and are not governed by this document.

## 1. Design in one paragraph
The client may send **anonymous counter increments**: `{event, day}` where `event` is one name from the closed allowlist (section 3) and `day` is the UTC date (the server sets it; the client never sends it). Each increment is its own independent request. There is **no session ID, user ID, device ID, cookie, auth header or sequence number**, so two events can never be joined to one person. A funnel is the *ratio of two counters* (for example `import_commit_succeeded / import_started`) over the same day or week, not a per-user path. Default **off**; enabled only after an explicit in-app opt-in and, in production, only after TV-718.

## 2. Consent, legal basis, opt-out
- **Legal basis:** consent (GDPR Art. 6(1)(a)) for any client-sent increment, which also covers ePrivacy 5(3) because a local consent flag and a network call are initiated by the app for a non-essential purpose. The owner/security review in TV-718 confirms or replaces this; if counts were ever derived server-side from existing account actions that would be a different design and needs a new review.
- **Default off.** No increment is sent and no consent flag defaults to on. Consent is a local-only boolean (never synced to the account, never sent as a field).
- **Opt-out:** a single toggle in Settings (UI is added by TV-717) stops sending immediately. Pending unsent increments are dropped, not flushed. Withdrawal needs no server call.
- **Kill switch:** server config `telemetry.funnels.enabled=false` (default) makes the endpoint reject with `404`/no-op and the client treats any non-2xx as "stop for this run".
- **Signed-in state is irrelevant:** the endpoint is unauthenticated by design. Sign-in (`OD-31`) is mandatory for the atlas, so the funnel stops at "signed in" and never includes account-linked data.

## 3. Exact event allowlist (closed set)
Anything not listed is rejected with `400` and not stored. Each event has no payload besides its name.

| Event | Fires when | Funnel |
|---|---|---|
| `onboarding_shown` | first-run onboarding screen displayed | onboarding |
| `onboarding_first_flight_added` | first flight saved from onboarding path | onboarding |
| `onboarding_first_country_marked` | first manual country marked from onboarding path | onboarding |
| `onboarding_completed` | user leaves onboarding with at least one item | onboarding |
| `import_started` | user opens an import (CSV, ICS or GPX; type is **not** recorded) | import |
| `import_preview_shown` | preview with staged rows displayed | import |
| `import_commit_succeeded` | user confirmed and the commit succeeded | import |
| `import_commit_abandoned` | user left the preview without committing | import |
| `feature_opened_explore` | Explore opened | feature |
| `feature_opened_sets` | Sets opened | feature |
| `feature_opened_flights` | Flights list opened | feature |
| `feature_opened_road_trips` | Road trips opened | feature |
| `feature_opened_wrapped` | Wrapped opened | feature |
| `feature_share_created` | a share link was created (count only, **no** link, target or recipient) | feature |

Notes: "feature opened" counts navigation to a top-level area only. No sub-route, entity, filter, search term or count of items is ever included. The import type is deliberately omitted to avoid low-count cells.

## 4. Prohibited fields and behaviours (the schema must make these unrepresentable)
Request body is `{"event": "<allowlisted name>"}` with `additionalProperties: false`; unknown fields reject the whole request.
Never collected, derived, logged or stored: user/account ID, OIDC `(issuer, sub)`, email, device or install ID, cookie, local-storage ID, session ID, request correlation ID in the metric path, timestamps finer than the UTC day, client time zone/offset, locale, user agent, screen size, platform/version, referrer, IP address, geo-IP, route/path/hash, search or prompt text, place/country/airport/flight/trip identifiers or counts, import filenames/row counts/source text, share URLs/tokens/targets, booking data, error text, A/B bucket, or any value that could act as a fingerprint.
Server/proxy: no access-log retention of the endpoint's source IP or headers beyond what the platform requires for abuse protection; that log is excluded from the metric store, rotated within 24 h and never joined to counters. Log lines contain the event name only on rejection, never request metadata (zero PII logs).

## 5. Storage model
One table of counters, no per-event rows:
`funnel_counter(day date, event text, count bigint, PRIMARY KEY(day, event))`, incremented atomically (`INSERT ... ON CONFLICT DO UPDATE SET count = count + 1`). Because only the sum is kept, individual events cannot be reconstructed or deleted individually, and there is nothing to link.

## 6. Linkage and low-count risk review
| Risk | Assessment | Mitigation |
|---|---|---|
| Joining events into a person path | Impossible: no shared identifier between requests; counters only | No session/sequence field; endpoint unauthenticated; independent requests |
| Timing correlation (single user at low traffic: one event per day) | Real at small scale | Day granularity only; **read-side suppression**: any `(day, event)` cell below `k = 20` is hidden and only reported inside a weekly/all-time rollup with total `>= k`; reports never show a day cell for days below the threshold |
| Differencing (two reports a day apart reveal one user) | Possible for small cells | Reports are generated only for closed weeks; no live or intraday view |
| Rare-event inference (`feature_share_created`, `onboarding_completed`) | Medium | Same `k` rule; rollup to month if weekly total `< k` |
| Abuse/inflation by one client | Distorts ratios, not privacy | Per-IP rate limit held in memory only (not persisted), cap per request rate; counts treated as indicative |
| Fingerprinting via request characteristics | Transport metadata is outside our storage | Nothing from headers is stored; no client SDK; same request shape for every event |
| Re-identification by combining with other datasets | Low (no dimensions) | No segment/cohort breakdown permitted without a new review |

## 7. Retention and deletion
- Daily counters: **35 days**, then rolled into weekly counters (`day` replaced by ISO week start) and daily rows purged by a scheduled job.
- Weekly counters: **13 months**, then deleted.
- Purge is a hard `DELETE`, runs daily, and its last-run time is exposed to the operator (not to users).
- **Account deletion (`DELETE /api/v1/account`, `OD-08`):** no change and no hook is needed, because no record is linked to an account. This is a deliberate property; any future change that adds a linkable key must add erasure there.
- **Consent withdrawal:** stops future increments; past increments cannot be attributed to the person and therefore cannot be (and need not be) removed individually.
- Backups follow the global backup policy; counters carry no personal data.

## 8. Acceptance checklist for TV-717 / TV-718
1. Server schema rejects unknown fields and unknown events (`400`, test per allowlist entry and a negative fuzz set).
2. Static test asserts the DTO and table have no field beyond `event`, `day`, `count`.
3. Client sends nothing while consent is off; opt-out drops queued items (fake-transport test).
4. Read-side `k` suppression and rollup tested with fixtures just below/at/above `k`.
5. Retention job test: 35-day/13-month boundaries.
6. Logging test: no request metadata in logs on success or rejection.
7. TV-718: owner and security sign off the exact allowlist (section 3), `k`, retention (section 7) and legal basis (section 2); production flag stays off until recorded.

## 9. Open decisions for the owner (TV-718)
- Confirm consent as legal basis versus legitimate interest (this design assumes consent).
- Confirm `k = 20` and the 35-day/13-month retention.
- Confirm whether `feature_share_created` is worth its small-cell risk; it may be dropped without affecting other events.
