# Country memories

Open **Explore → Collections → Countries → Country memories** or `#/explore/country-memories`. Flight import accepts CSV and calendar files.

The web distribution installs a worker over HTTPS or localhost. Before going offline, let the first online load finish installing the static files. An active worker serves only the generated list of application resources. The app keeps personal drafts, cached proposals and queued writes in the signed-in account's own storage. Clearing site data removes those copies, including unsent changes.

## Local review

The public directory supplies translated names and codes. A local match creates a proposal for review. A user must explicitly enable manual marking and confirm specific rows. Unknown dates remain unknown. Server proposals use the existing country history API. Offline proposals use a canonical country ID when available, otherwise the public map key. The server checks availability, current country definitions, duplicate visits and permission again before committing.

## Synchronization

Deploy the backend and migration `V1267_1` before the new client. Both commands use `POST /api/v1/sync/mutations` and a stable UUID in `clientMutationId`. They run in the same FIFO stream as country preferences. A successful retry returns the saved response.

* `COUNTRY_MANUAL_MARKING` accepts a boolean `manualMarking`. It changes only the manual marking option.
* `COUNTRY_MEMORY` accepts a `countryMemory` object with an `action` and `rows`. Each row includes a `date` with `precision` and optional `startsOn` and `endsOn`. For an existing suggestion supply its `proposalId` and `countryId`. These fields and its reviewed date must match the locked suggestion owned by the caller.
* `EDIT` takes one existing row and an `edit` date object. `DISMISS` takes one existing row. `CONFIRM` takes 1–250 reviewed rows. A local row omits `proposalId` and provides a `countryId` or `mapKey`. Local staging and confirmation run in one transaction. A conflict rolls back the batch and requires review.
* The client keeps recovery rows on the device. It excludes those copies and the pasted text from sync requests.

Online authentication, fresh provider data, access to other devices' changes and final server validation still require a connection.
