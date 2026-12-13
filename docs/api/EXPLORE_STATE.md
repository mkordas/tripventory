# Private Explore state and Want

These endpoints use the signed-in account. Successful responses use `Cache-Control: private, no-store`. The current catalogue edition matches `GET /api/v1/places/snapshot`. Use the same edition for the map and its private overlay.

## Read the current state

`GET /api/v1/explore/state` returns the catalogue edition, a revision and a sparse list of places. The revision is also the strong ETag. Send it in `If-None-Match` to revalidate. Untouched places default to `GHOST` and intent revision `"0"`.

Each entry includes its independent evidence count and up to two representative evidence records. Use the count when applying a known local removal, and refresh or show uncertainty if the remaining evidence cannot be identified. The entry also includes the current intent and the evidence that fulfils it, when applicable. A fulfilled intent is still the latest episode until a new action closes it. Status is `GHOST`, `WANT`, `INKED` or `GO_AGAIN`.

Been comes from the existing footprint. Active visits and completed non-transit stops can fulfil Want. Attraction achievement credit can establish Been under the existing footprint rules. Date-only evidence carries inclusive civil dates. If the ordering could vary with the visit time or its unknown timezone, it stays uncertain. A visit with no recorded date stays undated. A stop with no recorded arrival or departure day likewise has no occurrence interval for Want, even when its trip is dated.

## Read history

`GET /api/v1/explore/state/history?revision=<revision>&offset=0&limit=50` returns evidence and intent episodes in stable order. Each intent row can include its derived fulfilment. Follow `nextOffset` until it is absent. Limits run from 1 through 100. The server returns 409 if the revision changed. Fetch current state and restart the read. History reflects the current corrected record.

Approved canonical merges use the canonical place ID. The later intent takes precedence during an overlap. The earlier episode ends at the recorded start of the later one, and surviving evidence references still apply if they qualify for that episode. Retired IDs without a usable canonical mapping stay in history. Existing archives remain valid. New JSON and ZIP archives carry the owner's episode records, including original stored IDs and optional explicit links.

## Change Want

Every mutation takes a JSON body with `operationId` (UUID), `expectedIntentRevision` (the per-place token) and the desired `action`. Send an updated token for a new action. Repeating the same successful command with its original ID returns its original revision. Reusing an operation ID with different content or submitting an old intent revision returns 409.

| Method and path | Action | Additional fields |
| --- | --- | --- |
| `PUT /api/v1/explore/want/{geoEntityId}` | `SET` | Starts a new intent if the previous one was cleared or fulfilled |
| `DELETE /api/v1/explore/want/{geoEntityId}` | `CLEAR` | Closes the current intent |
| `POST /api/v1/explore/want/{geoEntityId}/fulfilment` | `LINK` or `UNLINK` | For `LINK`, supply `evidenceId` from the same account and place |
| `DELETE /api/v1/explore/want/{geoEntityId}/history` | `DELETE_HISTORY` | Supply `episodeId`. Clear a current intent before deleting it |

The response carries `intentRevision`. Clients can optionally send an ISO instant in `clientOccurredAt` for offline actions. The server orders actions by the time it records them and treats the client-reported timing as uncertain. Account export includes history, and account erasure deletes history and mutation receipts. The existing archive import validator checks episode records and reports unavailable linked evidence.
