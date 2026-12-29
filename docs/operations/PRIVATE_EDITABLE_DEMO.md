# Private browser demo

TV-1288 adds a second web sign-in method to a Google-configured welcome screen. The demo has its own editable history and profile. Deployment and import are owner operations after merge.

## Provision a restricted revision

1. Keep the existing public revision serving traffic while preparing the demo. Restrict the import service to authenticated operators with Cloud Run Invoker. Configure the public Google web client ID. For a dedicated host set the web document meta tag `<meta name="tripventory-api-mode" content="same-origin">`. Use HTTPS at a dedicated origin and the same database as the intended demo revision. The reverse proxy must overwrite Host and forwarded protocol, and reach the backend on loopback. Keep the backend port private. The test topology is in `deploy/test/nginx.conf`.
2. Generate a random code from at least 32 bytes of operating-system randomness. Keep the pasteable code only with the owner. For an existing code, hash its exact UTF-8 bytes after dropping the file's terminal newline. Pipe the lowercase SHA-256 hexadecimal digest into a new Google Cloud Secret Manager secret version on standard input. For example, with `CODE_FILE` and `DEMO_SECRET` set in a private operator shell, run the command below with shell tracing off. Grant the Cloud Run service account access to this single secret.
3. Mount the Secret Manager volume at a read-only file and set `TRIPVENTORY_DEMO_VERIFIER_FILE` to that file and `TRIPVENTORY_DEMO_ORIGIN` to the canonical external HTTPS origin. Mount the latest version for rotation. Include the exact import origin in the service’s allowed web origins. Set TV-1006's existing abuse-limit HMAC secret consistently across replicas and trust only the actual proxy addresses. With the default empty demo configuration the browser offers Google alone.
4. In a single database transaction create a fresh UUID and profile with immutable `account_kind = 'DEMO'`, using the approved display name as a bound parameter, then insert that UUID into `private_demo_account`. Never reuse an existing user ID or convert a standard account. Leave the Google identity table untouched. Prepare the owner-only import revision. Only that restricted revision may set `TRIPVENTORY_DEMO_IMPORT_ENABLED=true` once the canonical import path is qualified. The public revision must leave it false (default). Keep the singleton disabled until the owner explicitly approves access. The public revision must still lack the verifier and origin configuration.

```sh
python3 -c 'import hashlib,os,pathlib; print(hashlib.sha256(pathlib.Path(os.environ["CODE_FILE"]).read_bytes().rstrip(b"\r\n")).hexdigest(), end="")' |
  gcloud secrets versions add "$DEMO_SECRET" --data-file=-
```

The account can be provisioned with the following parameterized statement. Retain the returned UUID privately for the import.

```sql
WITH fresh AS (
  INSERT INTO app_user(id, first_name, first_name_source, account_kind)
  VALUES (gen_random_uuid(), $1, 'USER', 'DEMO') RETURNING id
)
INSERT INTO private_demo_account(user_id) SELECT id FROM fresh RETURNING user_id;
```

## Import and reconcile

**Qualification gate:** do not enable operator import or use personal files until the canonical Past Trips TVX, endpoint identity and typed helicopter dependencies have been integrated and verified. The canonical story importer writes only journey-leg time_meta. The forward migration preserves earlier leg_dates, and the old column must remain until all legacy writers are drained. Do not treat this compatibility backfill as qualification for real personal files.

Run `python3 scripts/private-demo-import.py --help` from the reviewed checkout. Use the private owner-provided exports and expected demo UUID. Supply the ingress identity token in a mode-0600 file if Cloud Run requires IAM authentication. Enter the demo code at the masked prompt. All network calls target the configured HTTPS origin. The operator must confirm the passenger before importing flights.

```sh
python3 scripts/private-demo-import.py --origin "$IMPORT_ORIGIN" --account "$DEMO_UUID" \
  --byair "$FLIGHTS_FILE" --tvx "$JOURNEYS_FILE" --identity-token-file "$IAM_FILE" \
  --confirm-passenger --check-only
```

The check resolves structured TVX places and prepares the complete batch before writes. An ambiguous visit blocks the batch. Resolve it privately against the catalogue and provide `--place-map` with a JSON object mapping `type|countryCode|name|catalogueId` to a reviewed canonical UUID. Empty fields remain empty. Leg endpoints can keep explicit labels without crediting a visit. Leg dates, windows and transport modes survive the journey save. Booking identifiers, source notes and raw exports are excluded.

After a clean check, repeat without `--check-only`. The output contains aggregate accepted, duplicate and rejected counts and row numbers for corrections. byAir date-only facts stay date-only. Cancelled flights use the ordinary planned-to-cancelled transition. TVX uses the story commit operation and preserves order edges. Correct rejected rows before release, rerun with the original operation identities, and run once more. Reconcile source counts against accepted plus duplicate counts for both datasets, require zero rejects and zero new items on replay, and check a representative history in the restricted browser. Keep the reports private.

## Enable, rotate and roll back

After verification, configure the intended public revision with its own canonical origin and the mounted verifier, then direct traffic to that revision. Verify Google and demo separately. The demo code never enters a URL, browser storage or a Google session. Browser access uses a 30-minute Secure, HttpOnly, SameSite=Strict cookie. The authenticated status returns a random `sessionBinding` UUID, a nonsecret channel selector. The browser sends `Authorization: Bearer tripventory-demo-browser.<sessionBinding>` on account API calls, and its logout request must carry the matching `X-Tripventory-Demo-Binding`. The cookie remains the authority; the binding prevents a stale tab from acting with a replacement cookie. The backend checks both, active verifier generation, immutable isolated demo account, HTTPS origin on writes and exact permitted method/route before ordinary account-scoped services run. Demo viewers may edit the isolated history, but provider-backed reads, account administration, location/microphone collection, app-generated sharing/export, and public import are not authorized. This is not a guarantee against manually copying information already displayed.

To revoke access immediately, run `UPDATE private_demo_account SET enabled = false`. This revokes all current demo sessions across replicas. For rotation, disable access first and verify zero retained rows in `private_demo_session` for that account, generate a fresh random code, publish its verifier as a new secret version, and confirm the mounted version across running revisions before enabling again. Do not rotate or roll back a verifier while access remains enabled. Never reuse an old verifier. For rollback, disable the singleton, remove the demo configuration or return traffic to the earlier revision, and confirm the demo action disappears. Retain the separate account history for the owner. The Google account and its credentials require no migration.
