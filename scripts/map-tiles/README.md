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

Each country is one immutable TVP1 `.pack` with an ordered header (address, lengths, SHA-256 per image). The bundled catalogue pins the exact HTTPS GCS bucket, edition, total byte length, header SHA-256 and full object SHA-256. Clients use bounded tile-aligned HTTP Range requests (at most 3 MiB), require exact 206 Content-Range and verify every returned tile; a 200 full-object response is rejected without consuming its body. Individual headers and images stay below 2 MiB. No provider API, credentials, referrer, or redirected download.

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

## Approved Google Cloud hosting (owner decision, configuration pending)

One dedicated public **Google Cloud Storage** bucket in project `tripventory-test`, region `europe-west3`, Standard storage and uniform bucket-level access. Existing GitHub Workload Identity Federation only, no JSON keys. No Cloudflare, R2, dynamic worker, DNS change or additional paid service.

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

1. After this PR is merged and exact-main workflow is available, run **Publish our map tiles** with a recent source build, `countries=MCO SGP`, `publish=false`. One runner builds two packs and validates exact bytes/metadata; no auth, upload, or active index. Dry result deliberately has `baseUrl=null`.
2. After actual two-country dry success and verified bucket/WIF/CORS, run the same workflow with empty countries and `publish=true`. An authenticated read-only preflight must pass before any of the eight expensive render shards runs (no upload, bounded object metadata only). Eight parts build 254 packs; no giant GitHub artifacts. Each pack validates locally (including the WebP structure and all SHA-256 digests; the renderer has already decoded every image), uploads create-only and verifies anonymous HEAD (size + GCS computed MD5 + recorded SHA metadata) and exact 206 header and first tile with real CORS/bytes. Object creation and separate active index are never conflated.
3. Only the successful complete run emits a publication index pinned to `https://storage.googleapis.com/<approved-bucket>/countries/<edition>`. Verify exactly 254 objects and the full storage size. A later reviewed, separate index-only PR replaces the empty bundled file; application source stays unactivated until that decision. Keep the prior index and object paths unchanged—no overwrite, automatic eviction or lifecycle removal.
4. Actual Chrome/browser CORS, cold offline restart, physical Android/iOS airplane mode, automatic unmetered download and account erasure must still be exercised before declaring the feature qualified. A new app edition deliberately retires old local map copies, but the prior hosted files remain available to old clients. Automatic downloads need a durable choice receipt matching a separately persisted device intent token and an explicitly known unmetered route before each request. When the device cannot confirm that intent, the current session disables downloads and the traveller sees a localized warning and direct OFF confirmation action; do not infer persistence across a restart if the warning is present. A route change may allow an already-issued bounded range to finish; later automatic requests fail closed. Do not treat synthetic tests, a dry render or the browser worker allowlist as physical handover or cold-start evidence.

Sources for GCS exact range, CORS and upload integrity: https://cloud.google.com/storage/docs/xml-api/reference-headers ; https://cloud.google.com/storage/docs/cross-origin ; https://cloud.google.com/storage/docs/data-validation ; https://cloud.google.com/storage/docs/request-preconditions .

## WIF troubleshooting

If publication preflight fails with an attribute-condition rejection, keep publication disabled and diagnose only the dedicated map-tiles identity predicates. Never print tokens or raw claims, broaden the provider's conditions, or reuse production deployment credentials. The app index remains inactive until a complete verified publication.

For the diagnostic dispatch, use a recent build date, leave `countries` empty, set `diagnose_only=true`, and leave `publish` and `bucket_verified` false. It requests a short-lived GitHub OIDC token for exactly the default auth@v3 audience, decodes only in memory and prints fixed `match`/`missing`/`mismatch` labels plus the subject-format classification. The token is not exchanged with STS or stored. The output is not authorization: actual Google STS remains the required publication gate.
