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

`POST /api/v1/sync/mutations` accepts `mutationType: "FLIGHT_MANUAL_CREATE"` with a `manualFlight` object (the `flight` body above); the request's `clientMutationId` is used for both layers of idempotency. Migration `V26` extends the `sync_mutation` type constraint.

## Data model notes

- Stored like any other flight (`activity` + `flight_activity`); `provider_code = 'MANUAL'`, `dataQualityLabel = 'MANUAL_ENTRY'`. The entered times are the flight's scheduled fields; no `actual_*` values or provenance are written, because the user supplied the only times known. A later correction records actuals with `MANUAL_USER` provenance as usual.
- An airport visit is not created and nothing counts as a city or country visit (domain rule 7).

## Known limitations

- Flight number is required (the table and domain require it). Allowing flights without a number is a follow-up that needs a migration and UI wording.
- Integration tests (PostGIS) run in CI only; locally only the unit tests ran.

## Client behaviour (stage 4)

- **Where**: Flights screen, "Add a flight by hand" and "Mark an airport as visited". Both need the on-device airport copy (`AIRPORT_SNAPSHOT.md`); without it the card explains that the app must be opened once online.
- **Offline-first**: saving writes the edit to the offline outbox immediately (`FLIGHT_MANUAL_CREATE` / `VISIT_CREATE`, each with a stable client mutation id) and then triggers a background sync. Nothing waits for the network, which keeps it usable on a slow connection. A replay after a lost response is idempotent on the server.
- **Validation without a network** (`ManualFlightPlanner`): zones from the offline airport copy; a skipped local time is rejected; a repeated local time asks for the UTC offset; arrival after departure; at most 30 h; airports must differ and have a time zone. The status shown before saving is derived from the device clock (landed = completed, otherwise planned) and sent explicitly.
- **Conflicts**: if the server answers 409 (overlap) the mutation stays in the queue as a conflict with the server message and blocks later edits until the user resolves it (existing outbox behaviour; currently discard only).
- **Airport visits**: `VISIT_CREATE` for the airport's `geoEntityId`, precision `EXACT_DAY`, no stay group, so nothing propagates to a city or country (domain rule 7).

Not covered yet: a visible list of flights still waiting in the queue, an optional flight number, and browser/device E2E.

## Dated airport codes (`TV-223`)

`originIata` / `destinationIata` are resolved with the flight's local departure / arrival date. Reused or retired codes (`HKG`, `IST`, `TXL`, `THF`, `DEN`, `OSL`, `MUC`, `ATH`) select the airport that held them that day. On a cutover day shared by two airports the request fails with `400` asking for the ICAO code, which is also accepted in these fields (for example `VHHX`). A flight dated after an airport's confirmed closure date is rejected with `400` naming the cited source.
