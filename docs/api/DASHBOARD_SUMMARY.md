# Dashboard summary API

**Endpoint:** `GET /api/v1/dashboard/summary?timeZone=<IANA zone>&year=<YYYY>`
**Authentication:** required; every metric is scoped to the authenticated Tripventory account.
**Parameters:** `timeZone` (default `UTC`) and `year` (default: current year in that zone) mirror `GET /api/v1/flights/statistics`. Invalid values return `400`. The endpoint does not use `Accept-Language`.

## Response

- `referenceYear`, `timeZoneId`: the year/zone used for the "this year" figures.
- `totalFlights`, `completedFlights` (`COMPLETED` + `DIVERTED`), `plannedFlights`, `unconfirmedFlights`, `cancelledFlights`: non-deleted flight records by lifecycle state.
- `airDistanceThisYearKm`, `airDistanceAllTimeKm`: kilometres from `FlightStatisticsService`.
- `flightsMissingDistanceThisYear`, `flightsMissingDistance`, `partialAirDistance`: eligible flights lacking endpoint coordinates; the totals are then partial, never silently zero.
- `visitedPlaces`: distinct canonical places from explicit visit episodes and completed retrospective city stops. Airports/transport hubs and soft-deleted activities are excluded (airport visits are not city/country visits).
- `visitedCountries`: the same distinct-union count as the country catalogue, respecting the account's counting preferences.
- `totalRoadTrips`, `completedRoadTrips`, `activeRecordings`: secondary land-trip counts (soft-deleted excluded).
- `gpsRecordedRoadDistanceKm`: Haversine sum over consecutive persisted GPS track points of GPS-recorded trips, including in-progress recordings. Retrospective city-to-city estimates are not included.

## Air-distance methodology

The dashboard composes `FlightStatisticsService`; it does not reimplement eligibility, year attribution or Haversine. See [Flight distance methodology](../architecture/FLIGHT_DISTANCE_METHODOLOGY.md).

## Product boundaries

Road-trip metrics are supporting context, separate from air distance. The API does not infer visits from airports or GPS, and zero road-trip distance says nothing about how much the user has travelled.

## Related endpoint

[Rarest finds](RAREST_FINDS.md) is a separate, authenticated all-time list of
individual collected places; it does not use this summary's year or time zone.
