# Our own offline maps

These scripts draw bounded offline map chunks per country from OpenStreetMap data ([OD-67](../../docs/architecture/OWNER_DECISIONS.md)). The app downloads the file of a country and uses it without a connection. The live map still uses CARTO.

- `pack.py` plans, draws and packs a country.
- `render.py` holds the map style and draws the images.

## What a file holds

The whole country, as detailed as 1,000 map images allow, then its largest cities down to street level (zoom 13) until 1,600 images. Vatican City is street level everywhere; the United States are complete to zoom 7 with 19 cities below that. The parts of the United Kingdom, Bonaire and similar groups share the file of their parent. Antarctica has none.

| Country | Whole country to zoom | Cities at street level | Images | Size |
| --- | --- | --- | --- | --- |
| Vatican City | 13 | – | 11 | 0.1 MB |
| Singapore | 13 | – | 67 | 0.9 MB |
| Fiji | 12 | 19 | 708 | 1.6 MB |
| Cyprus | 13 | – | 595 | 2.6 MB |
| Portugal | 11 | 82 | 1,595 | 14.3 MB |
| Poland | 10 | 15 | 1,598 | 13.3 MB |
| United States | 7 | 19 | 1,588 | 20.5 MB |
| France | 9 | 37 | 1,586 | 22.7 MB |

The images are lossy WebP at quality 50, encoded from the full-colour drawing. The same maps as 64-colour PNG took four to six times as much. Quality 40 would save another tenth, but thin roads start to break up. The app keeps the bytes as they are, so a map takes the same space on the device as in the file.

Each country is one immutable TVP1 `.pack` with an ordered header (address, lengths, SHA-256 per image). The bundled catalogue pins one reviewed HTTPS delivery source (the dedicated GCS bucket or the fixed Tripventory release relay), edition, total byte length, header SHA-256 and full object SHA-256. Clients use bounded tile-aligned HTTP Range requests (at most 3 MiB), require exact 206 Content-Range and verify every returned tile; a 200 full-object response is rejected without consuming its body. Individual headers and images stay below 2 MiB. No provider API credentials, referrer or redirected client download. The release relay alone may follow one explicitly bounded GitHub release-asset redirect; the app never sees its signed URL.

## Source and licence

The data is OpenStreetMap, under the Open Database License (ODbL). We copy the parts we need out of a [Protomaps daily build](https://docs.protomaps.com/basemaps/downloads), which is OpenStreetMap data already cut into map tiles, and draw our own images from it. Protomaps asks people to copy what they need and not to link to its files from an app, which is what this does.

- The app must show "© OpenStreetMap contributors". Every saved country stores that credit.
- The images are ours to host and to let people save. If we ever publish a changed copy of the data itself, that copy must stay open.
- The style is our own. Labels use the bundled Inter font (OFL). Mapnik (LGPL) runs only here and is not part of the app.
- Do not draw the `landcover` layer without checking its credit first. It does not come from OpenStreetMap.
- Never copy tiles from OpenStreetMap's public servers. Their usage policy forbids it.

## Try it locally

```sh
go install github.com/protomaps/go-pmtiles@v1.31.2      # must be on PATH
pip install -r scripts/map-tiles/requirements.txt
python3 scripts/map-tiles/pack.py --build <yyyymmdd> --out static/countries/<yyyymmdd> <approved country keys>
```

Poland takes a little over a minute on 4 cores. Do not commit data or map files.

## Approved GitHub Release delivery (owner decision, 2027-01-02)

The owner approved an alternate publication to GitHub Releases with a limited Range relay on the existing Tripventory backend after the dedicated GCS workload identity could not authenticate. This is not a new account, Google credential, DNS change or additional service. The bucket and previous GCS objects are kept unchanged. The application still has an empty bundled index until the separate activation PR.

Each edition uses a distinct `map-tiles-YYYYMMDD` release and 254 `<country>.pack` files. Publication starts as a draft prerelease and only becomes public as a prerelease after complete, byte-verified metadata, each pack strictly below 64 MiB, and the existing 8 × 750 MB / 6 GB ceilings pass. Never make a map release the repository's latest release, delete or overwrite an asset, or reuse a tag for different content. The Android `phone-N` releases and Obtainium filter are unaffected. The publisher treats previously published editions as immutable. The only recovery exception is the precisely pinned original 20270102 release classification: a stable release may be changed to prerelease after all original receipts, asset IDs/digests, tag and anonymous ranges match, without modifying any assets or tag. This avoids GitHub treating the only stable release as latest even with make_latest=false. GitHub-enforced immutable releases are not assumed or enabled by this workflow; out-of-band repository-owner edits remain possible and client hashes still reject changed bytes.

GitHub Releases is the storage origin, while the app uses the canonical `https://tripventory.app/api/v1/offline-maps/countries/<edition>` relay. Direct GitHub asset downloads return a redirect and do not provide the required browser CORS, as verified with a public release Range probe. The client therefore never follows such a redirect. The relay uses only the approved index loaded by the current application, accepts a single bounded Range within the declared pack, verifies upstream status and exact Content-Range, accepts at most one restricted HTTPS redirect to `release-assets.githubusercontent.com`, and forwards no identifying client header or credential. The signed redirect URL is never exposed or logged. The local concurrency and rate controls return retryable 503 with bounded Retry-After; a real upstream GitHub 429 remains a terminal source denial. The relay returns no full-object response. Every downloaded header and image is still verified against the pinned client hashes before it is saved.

The current bundled index is the single source of truth for active country identity and pack metadata; the backend receives exactly the same bytes at build time. The reviewed country-key registry is a deterministic derivative of the same bundled world outlines and publisher exclusions; the Python parity regression rejects drift, and the backend requires the exact 254 keys in current and archived proxy editions. An updated activation must retain prior reviewed edition manifests so older clients can read the original immutable files. Empty or invalid authority never enables fetching. The activation PR and physical-device gates below remain mandatory.

GitHub storage/bandwidth has no per-release total quota, but the existing product caps still apply ([GitHub release limits](https://docs.github.com/en/repositories/releasing-projects-on-github/about-releases)). The relay uses the existing Cloud Run service; internet transfer to Europe is approximately USD 0.12/GiB and compute charges may apply ([Google Cloud networking pricing](https://cloud.google.com/vpc/network-pricing), [Cloud Run pricing](https://cloud.google.com/run/pricing)). No claim of zero cost or a billing hard cap is made. Do not activate automatic new editions or additional services without the owner's decision.

## Existing approved Google Cloud hosting (retained; WIF currently blocked)

The original approved alternative is one dedicated public **Google Cloud Storage** bucket in project `tripventory-test`, region `europe-west3`, Standard storage and uniform bucket-level access. Existing GitHub Workload Identity Federation only, no JSON keys. No Cloudflare, R2, dynamic worker, DNS change or additional paid service.

- The owner approved up to about 16 GB per world edition. With WebP we expect 2–3 GB, well under $0.10/month for storage; not measured for the whole world yet, and actual billing must be verified, including old retained editions and request costs. Download estimate ~$0.12/GB. Public objects expose download costs, so set a budget alert and monitor actual usage; alerts are not hard spending caps.
- The eight publication shards independently cap upload bytes at 750 MB each, yielding a strict 6 GB upper cap per edition. If a shard is over budget, stop before uploading that shard; do not silently increase limits. Other already published objects are retained. Uneven shard sizing can conservatively block an edition, requiring an explicit revised partition rather than excess spend.
- No overwrites/deletion/lifecycle expiration of active editions. Retained previous edition URLs stay usable by existing clients. Each upload uses `if-generation-match=0`; an existing object is reused only after exact public metadata and cryptographic range proof. Reruns with different bytes fail rather than replacing files.
- After configuration, verify the bucket is dedicated to these public map objects only. Never upload secrets, account data or application binaries.

Owner configuration (values remain blank until actually verified):
```sh
gcloud storage buckets create gs://$BUCKET --project=tripventory-test --location=europe-west3 --uniform-bucket-level-access
gcloud storage buckets add-iam-policy-binding gs://$BUCKET --member=allUsers --role=roles/storage.objectViewer
printf '%s
' '[{"origin":["*"],"method":["GET","HEAD"],"responseHeader":["Range","Content-Range","Content-Length","Content-Type","x-goog-hash"],"maxAgeSeconds":86400}]' > cors.json
gcloud storage buckets update gs://$BUCKET --cors-file=cors.json
gcloud storage buckets add-iam-policy-binding gs://$BUCKET --member=serviceAccount:$PUBLISHER --role=roles/storage.objectUser
```

Public access prevention must permit the dedicated public bucket; do not weaken another bucket or organization-wide restriction. Grant only the existing main-branch GitHub WIF identity permission to impersonate the dedicated publisher (`roles/iam.workloadIdentityUser`) and restrict its repository/ref conditions to `mkordas/tripventory`, `refs/heads/main`. The owner authorized only the bucket-level Storage Object User role for the publisher. The workflow uses create-only object writes with a generation-match precondition; it never overwrites or deletes. Anonymous read is via the bucket public viewer policy. Before publication an owner must verify the actual project, region, Standard storage, IAM/PAP, CORS, absence of removal/version accumulation, and billing, then explicitly set the workflow input bucket_verified=true. No extra IAM role is required or granted; the preflight tests WIF object get/list/create permissions, authenticates one bounded object-metadata list, and confirms effective anonymous access. Actual bucket-admin metadata is outside the publisher permissions and cannot be inferred merely from that preflight. Project/bucket configuration and actual WIF access remain separate from this code; do not infer them from variables.

In the protected GitHub environment `map-tiles`, set:
- `MAP_TILES_BUCKET` — dedicated bucket name, not a URL
- `MAP_TILES_SERVICE_ACCOUNT` — dedicated publisher service account email
- `GCP_WORKLOAD_IDENTITY_PROVIDER` — existing full provider resource name

## Dry run, full publication, separate activation

1. After the transport PR is merged and exact-main workflow is available, run **Publish our map tiles** with a recent source build, `countries=MCO SGP`, `publish=false`. Set `hosting=github-release`. One runner builds two packs and validates exact bytes/metadata; no auth, upload, or active index. Dry result deliberately has `baseUrl=null`. The full publication must use that verified build and compatible generator inputs (the workflow verifies a successful dry artifact for the same edition and exact generator fingerprint on an ancestor of current main).
2. After actual two-country dry success, dispatch the full edition with empty countries and `publish=true` on the same hosting path. The GitHub Release path performs a dedicated preflight, renders all 254 packs in eight shards, and verifies asset digests/lengths plus exact public byte ranges before writing the activation index. Only the complete release is made public. If using the original GCS path instead, verify bucket identity, WIF, CORS and billing first and require the existing authenticated object permissions preflight. Both paths retain create-only immutable writes and the total size limit. Object creation and separate active index are never conflated.
3. For the original completed failed run 53321970121 only, the explicit `recover_first_edition=true` input with build 20270102, empty countries, publish=true and hosting=github-release reuses the eight pinned unexpired receipt artifacts. It does not render, upload or touch Google Cloud. The existing public map release is classified as a prerelease only once after exact immutable public byte proofs; subsequent recovery verifies it read-only. No other stable release may be reclassified, and the strict latest guard remains mandatory.
4. Only the successful complete run emits a publication index pinned to the exact approved delivery source. Verify exactly 254 objects/assets and the full storage size, and test the actual relay on a build containing that artifact (or the approved GCS range source). For pre-activation verification, use a disposable browser profile with the exact branch-built shell and no production credentials: intercept only canonical pack Range GETs to the loopback candidate backend loaded with the generated index; that server fetches the real public Release bytes. All other production requests are blocked. Confirm downloaded Singapore and Poland, reload offline, map and OpenStreetMap credit, deletion and no network while offline. This branch-local proof is distinct from the actual deployed origin and service-worker cold-start proof. A later reviewed, separate activation PR replaces the empty bundled file with the exact generated index. Keep previous reviewed edition manifests and immutable objects/assets available to older clients—no overwrite, automatic eviction or lifecycle removal.
4. Actual Chrome/browser CORS, cold offline restart, physical Android/iOS airplane mode, automatic unmetered download and account erasure must still be exercised before declaring the feature qualified. A new app edition deliberately retires old local map copies, but the prior hosted files remain available to old clients. Automatic downloads need a durable choice receipt matching a separately persisted device intent token and an explicitly known unmetered route before each request. When the device cannot confirm that intent, the current session disables downloads and the traveller sees a localized warning and direct OFF confirmation action; do not infer persistence across a restart if the warning is present. A route change may allow an already-issued bounded range to finish; later automatic requests fail closed. Do not treat synthetic tests, a dry render or the browser worker allowlist as physical handover or cold-start evidence.

Sources for GCS exact range, CORS and upload integrity: https://cloud.google.com/storage/docs/xml-api/reference-headers ; https://cloud.google.com/storage/docs/cross-origin ; https://cloud.google.com/storage/docs/data-validation ; https://cloud.google.com/storage/docs/request-preconditions .

## WIF troubleshooting

If publication preflight fails with an attribute-condition rejection, keep publication disabled and diagnose only the dedicated map-tiles identity predicates. Never print tokens or raw claims, broaden the provider's conditions, or reuse production deployment credentials. The app index remains inactive until a complete verified publication.

For the diagnostic dispatch, use a recent build date, leave `countries` empty, set `diagnose_only=true`, and leave `publish` and `bucket_verified` false. It requests a short-lived GitHub OIDC token for exactly the default auth@v3 audience, decodes only in memory and prints fixed `match`/`missing`/`mismatch` labels plus the subject-format classification. The token is not exchanged with STS or stored. The output is not authorization: actual Google STS remains the required publication gate.
