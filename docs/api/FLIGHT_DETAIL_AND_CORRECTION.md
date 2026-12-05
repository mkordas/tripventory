# Flight detail and correction API

## `GET /api/v1/flights/{flightId}`

Returns one flight of the authenticated user. Another user's flight, a soft-deleted flight and an unknown id all answer `404` (no existence leak).

Fields:

| Field | Meaning |
| --- | --- |
| `status` | `PLANNED`, `UNCONFIRMED`, `COMPLETED`, `DIVERTED` or `CANCELLED`. |
| `flight.scheduledDeparture` / `scheduledArrival` | Scheduled values from the selected provider candidate. Local time, IANA zone, UTC offset and UTC instant are all kept. |
| `actualDeparture` / `actualArrival` | Actual values; `null` until recorded. Same four-part time shape as scheduled values. |
| `actualAircraftRegistration`, `actualDestinationIata` | Actual aircraft and diversion airport; `null` when not recorded. |
| `provenance.*` | Source of each actual value: `PROVIDER`, `CSV_IMPORT` or `MANUAL_USER`. `null` means no actual value exists for that field. |
| `manualCorrectionAt` | UTC instant of the latest manual correction, or `null`. |
| `rowVersion` | Optimistic version; send it back as `expectedVersion`. |

The same `provenance`, `manualCorrectionAt` and `rowVersion` fields are present on each item of `GET /api/v1/flights`.

## UI

Each saved-flight card shows `FlightDetailSummary`: scheduled and actual values side by side for departure, arrival, aircraft and destination, the source label of every recorded actual value, and the last manual correction (UTC). A value that is not recorded is shown as "not recorded", never inferred. A provenance label is shown only when its actual value exists.

## `PATCH /api/v1/flights/{flightId}` (correction)

`expectedVersion` is mandatory. If it does not equal the stored `rowVersion` the request fails with `409` and nothing changes, so a correction made on a stale copy never overwrites a newer edit. Corrections are serialized with all other writes to the user's timeline; two concurrent corrections with the same `expectedVersion` result in exactly one `200` and one `409`. Every accepted correction writes one row to the audit trail returned by `GET /api/v1/flights/{flightId}/history`.

Manual values take precedence over imported ones and are recorded as `MANUAL_USER` provenance. Times are never shifted automatically; a correction that would create an unexplained overlap fails with `409`.

### Time zone of a diverted arrival

For a `DIVERTED` flight the actual arrival is labelled with the IANA zone of the airport where the flight landed, taken from the airport catalogue; the `timeZoneId` sent in `actualArrival` is ignored. The `utcOffset` must be valid in that zone at the given local time, otherwise the request fails with `400` and nothing changes. The UTC instant is always computed from the local time and the explicit offset. If the catalogue has no zone for that airport, the zone sent by the client is stored without this check. Departure and non-diverted arrivals keep the client-sent zone.
