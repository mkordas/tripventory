# Dashboard rarest finds API

`GET /api/v1/dashboard/rarest-finds` is an authenticated, all-time read with
no query parameters and `Cache-Control: no-store`. The current account comes
from the session, not a request ID. `Accept-Language` is optional and is used
for catalogue names where localized values are available.

## Response

Returns `{ "items": [...] }` with zero to three confirmed, canonical
collectibles. An empty successful response is an empty list, not a transport
error or a stale result. Each item includes `geoEntityId`, `kind`
(`COUNTRY`, `AIRPORT`, or `SIGHT`), `name`, and `tier`. Optional,
kind-specific fields can be absent or null:

- **Country:** flag metadata and annual visitor volume.
- **Airport:** airport code, rarity explanation, vaulted status, and annual
  passenger volume/measurement year if available.
- **Sight:** optional category, art, UNESCO, visitor and other catalogue metadata.

`annualVolume` is a catalogue statistic, not a count of the user's visits.
Unknown volume is not zero. Keep server ordering: it compares rarity tier
first, uses vaulted status as a tie-breaker within that tier, and interleaves
equal-tier kinds rather than comparing airport passengers to country or sight
visitors. The result excludes unknown rarity and non-vaulted finds below Epic,
deduplicates by canonical entity ID, and respects the account's selected
country-counting preferences. This auxiliary list does not change trophies,
Travel Points or the visit ledger.

Sources: [controller](../../backend/src/main/kotlin/io/tripventory/dashboard/api/RarestFindsController.kt),
[wire models](../../shared/src/commonMain/kotlin/io/tripventory/shared/api/RarestFindsModels.kt),
[ranking tests](../../shared/src/commonTest/kotlin/io/tripventory/shared/domain/RarestFindRankingTest.kt).
