# Our own offline maps

These scripts draw one offline map file per country from OpenStreetMap data ([OD-67](../../docs/architecture/OWNER_DECISIONS.md)). The app downloads the file of a country and uses it without a connection. The live map still uses CARTO.

- `pack.py` plans, draws and packs a country.
- `render.py` holds the map style and draws the images.

## What a file holds

The whole country, as detailed as 1,000 map images allow, then its largest cities down to street level (zoom 13) until 1,600 images. Vatican City is street level everywhere; the United States are complete to zoom 7 with 19 cities below that. The parts of the United Kingdom, Bonaire and similar groups share the file of their parent. Antarctica has none.

| Country | Whole country to zoom | Cities at street level | Images | Size |
| --- | --- | --- | --- | --- |
| Vatican City | 13 | – | 11 | 0.5 MB |
| Singapore | 13 | – | 67 | 3.5 MB |
| Fiji | 12 | 19 | 708 | 8.1 MB |
| Cyprus | 13 | – | 595 | 16.3 MB |
| Portugal | 11 | 82 | 1,595 | 64.2 MB |
| Poland | 10 | 15 | 1,598 | 81.1 MB |
| United States | 7 | 19 | 1,588 | 88.8 MB |

A file starts with a list of its images, so the app reads that first and then only the parts it misses. Requests are ordinary HTTP ranges against a storage bucket; there is no server of ours.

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
python3 scripts/map-tiles/pack.py --build <yyyymmdd> --out packs MCO POL
```

Poland takes a little over a minute on 4 cores. Do not commit data or map files.

## Set up hosting once

This needs the owner, because it creates a public bucket that costs money. Estimate from the countries above and list prices, to be confirmed on the bill:

- At most 16 GB for the world, about $0.30 a month.
- Downloads: about $0.12 per GB, so about one cent for a large country. The bucket is public, so keep a budget alert on the project.

```sh
gcloud storage buckets create gs://$BUCKET --project=$PROJECT --location=europe-west3 --uniform-bucket-level-access
gcloud storage buckets add-iam-policy-binding gs://$BUCKET --member=allUsers --role=roles/storage.objectViewer
echo '[{"origin":["*"],"method":["GET"],"responseHeader":["Range","Content-Range","Content-Length","Content-Type"],"maxAgeSeconds":86400}]' > cors.json
gcloud storage buckets update gs://$BUCKET --cors-file=cors.json
gcloud storage buckets add-iam-policy-binding gs://$BUCKET --member=serviceAccount:$PUBLISHER --role=roles/storage.objectUser
```

Browsers need the `Range` headers in that list. In the GitHub environment `map-tiles`, set the variables `MAP_TILES_BUCKET`, `MAP_TILES_SERVICE_ACCOUNT` and `GCP_WORKLOAD_IDENTITY_PROVIDER`.

## Publish an edition

1. Run the workflow **Publish our map tiles** with a recent build date and `publish` on. To try it first, name a few countries and leave `publish` off.
2. Download `offline_countries.json` from the finished run and replace the file of that name in `composeApp/src/commonMain/composeResources/files/map/` in a pull request. That switches the feature on; no code changes.

A new edition retires the countries saved from the old one, so people download them again.
