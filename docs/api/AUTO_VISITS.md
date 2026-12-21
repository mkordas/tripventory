# Automatic visits API (TV-821)

GPS automatic visits are committed through the existing visit endpoints. The server stores a **coordinate-free receipt** with each `GPS_AUTOMATIC` episode and never accepts latitude or longitude.

## Consent epochs

`POST /api/v1/visits/auto/consent-epochs` (204)

Registers or updates the device consent epoch referenced by receipts. Separate standing foreground consent from background Travel Mode intervals (`backgroundStartedAt` / `backgroundEndsAt`). Set `revokedAt` to cancel all unsynced awards for that epoch. At the same revision, an identical replay or an earlier background end with unchanged permissions is accepted; a change to standing permission, the start, or a longer interval requires a newer revision. A revoked epoch ID cannot regain consent.

Offline: sync mutation type `AUTO_VISIT_CONSENT_UPSERT` with the same JSON body under `autoVisitConsent`.

## Creating a visit

`POST /api/v1/visits` with `source: "GPS_AUTOMATIC"` and `autoVisitReceipt`:

| Field | Meaning |
|---|---|
| `profileVersion` | Bundle version from Explore metadata (`visitProfileVersion`) |
| `consentEpochId` / `consentEpochRevision` | Consent epoch active for the whole capture interval |
| `firstFixAt` / `lastFixAt` | UTC bounds of qualifying fixes (dwell validated server-side) |
| `localDate` / `zoneId` | Local calendar day of the first inside fix |
| `independentFixCount` | ≥ 3 |
| `worstAccuracyM` | Worst reported accuracy (m), within profile cap |
| `trigger` | `FOREGROUND`, `GEOFENCE`, or `TRIP_RECORDING` |
| `detectionId` | Stable idempotency key |
| `deviceCreatedAt` | When the device sealed the receipt |

Day precision is always `EXACT_DAY` using `localDate`.

`VISIT_CREATE` offline mutations accept the same fields on the `visit` payload (`source`, `autoVisitReceipt`).

## Validation summary

- Receipt age ≤ 14 days; explicitly revoked epochs reject all unsynced awards, including a capture before revocation.
- Profile version must match the approved catalogue bundle; place must resolve to `AUTO` mode.
- Reset consent (`epochRevision` superseded) rejects older receipts.
- A tombstone rejects its detection through the highest recorded reset revision.
- Suppression after undo blocks new automatic awards until settings reset.
- An existing manual visit wins; duplicate `detectionId` retries return the same episode.

## Undo

`DELETE /api/v1/visits/{id}` on a `GPS_AUTOMATIC` episode soft-deletes as usual and records an `auto_visit_suppression` row atomically.

## Privacy

Receipts and consent epochs are included in personal archive export and removed during account erasure.