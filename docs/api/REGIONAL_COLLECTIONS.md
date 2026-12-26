# Regional collection progress

`GET /api/v1/collections/regional/{code}` reads the signed-in owner's progress. The server
accepts one collection code of 1–64 ASCII letters, digits, underscores or hyphens. The
session supplies the owner. Clients cannot supply a roster, geographic targets or an
account. HTTP responses use `Cache-Control: no-store`.

A published response contains `code`, an immutable `edition` identifier, `collected`,
`total`, `state` (`UNVISITED`, `PARTIAL` or `COMPLETE`), ordered `members` and
`missingCriterionIds`. Each member has a stable `criterionId`, a `collected` flag and
up to three owner-only evidence links. Each link identifies the matched entity,
the footprint reason, typed source, canonical path and an existing flight, trip or
visit navigation target. Alternatives share a single slot. Completion requires all slots.

An unknown or withheld collection, or a match with no resolvable private source, returns
`UNAVAILABLE` without progress counts. No production edition ships with TV-601.
The reviewed resolver supplies the fixed roster of up to 32 slots, eligible canonical
targets, visible cities and fixed ISO identities. TV-600 reviews the pilot and TV-602
integrates publication and presentation.

On refresh call `cache.refreshRegionalCollection(code) { api.regionalPresence(code) }`
with the active account's read cache. Ignore a null result from a superseded request.
For offline display, `cachedRegionalCollection(code, edition)` returns only the matching
last-synced progress, without private evidence. History and country preference refreshes
invalidate the copy. Never infer a missing criterion from an unavailable response.
