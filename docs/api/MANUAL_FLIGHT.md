# Manual flight creation (TV-097 stage 3)

Adds a flight the user typed in, with no provider and no auto-filled times. It is the server side of offline flight capture: the client knows the airports from the offline snapshot (`AIRPORT_SNAPSHOT.md`) and sends the flight when it is online again.

## `POST /api/v1/flights/manual`

```json
{
  "clientMutationId": "7b0c…-uuid",
  "flight": {
    "flightNumber": "LO 3912",
    "originIata": "KRK",
    "destinationIata": "FRA",
    "departure": { "localDateTime": "2026-06-10T06:30" },
    "arrival":   { "localDateTime": "2026-06-10T08:05", "utcOffset": "+02:00" },
    "status": "COMPLETED"
  }
}
```

Response: the usual `FlightActivityResponse`. `201` when created, `200` when the same `clientMutationId` is replayed.

| Field | Rule |
| --- | --- |
| `clientMutationId` | Idempotency key (UUID). Stored as the flight's candidate id under provider `MANUAL`, so the existing per-user unique constraint also guards it. |
| `flightNumber` | Whitespace removed, upper-cased; must look like `LO123` (2-3 alphanumerics, 1-4 digits, optional letter). Required for now. |
| `originIata`, `destinationIata` | Catalogue airports with a current IATA code; must differ. Unknown airport: `404`. |
| `departure`, `arrival` | Local airport time `YYYY-MM-DDTHH:mm`. The **time zone comes from the airport catalogue**, never from the client. `utcOffset` is only needed when the local time occurs twice (clock change); a time that does not exist, or an offset that is not valid there, is `400`. Times are never shifted. An airport with no catalogue time zone is `400`. |
| `status` | `PLANNED` or `COMPLETED` only. The client derives it from its clock when the flight is entered (landing in the past = completed) and sends it explicitly. The server refuses `COMPLETED` that lands more than 24 h in the future (clock-skew tolerance); `PLANNED` in the past is allowed. |

Other rules: departure must be before arrival in real time and a flight cannot last more than 30 h (typo guard); the flight must not overlap another activity unless an explicit relation explains it (`409`, the user reviews the times; the server never moves them). The check runs under the user's timeline row lock, so two concurrent overlapping requests produce exactly one `201` and one `409`.

## Idempotency

- Same `clientMutationId`, same flight (number, airports, both instants): returns the stored flight with `200`, even if it was corrected afterwards.
- Same id, different flight: `409`.

## Offline sync mutation

`POST /api/v1/sync/mutations` accepts `mutationType: "FLIGHT_MANUAL_CREATE"` with a `manualFlight` object (the `flight` body above); the request's `clientMutationId` is used for both layers of idempotency. Migration `V25` extends the `sync_mutation` type constraint.

## Data model notes

- Stored like any other flight (`activity` + `flight_activity`); `provider_code = 'MANUAL'`, `dataQualityLabel = 'MANUAL_ENTRY'`. The entered times are the flight's scheduled fields; no `actual_*` values or provenance are written, because the user supplied the only times known. A later correction records actuals with `MANUAL_USER` provenance as usual.
- An airport visit is not created and nothing counts as a city or country visit (domain rule 7).

## Known limitations

- Flight number is required (the table and domain require it). Allowing flights without a number is a follow-up that needs a migration and UI wording.
- Integration tests (PostGIS) run in CI only; locally only the unit tests ran.
