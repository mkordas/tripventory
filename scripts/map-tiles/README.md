# Our own map tiles

`render.py` draws map images from OpenStreetMap data, for areas people save to use offline. Only Poland for now ([OD-66](../../docs/architecture/OWNER_DECISIONS.md)). The live map still uses CARTO.

## Source and licence

The data is OpenStreetMap, under the Open Database License (ODbL). We copy Poland out of a [Protomaps daily build](https://docs.protomaps.com/basemaps/downloads), which is OpenStreetMap data already cut into map tiles, and draw our own images from it. Protomaps asks people to copy what they need and not to link to its files from an app, which is what this does.

- The app must show "© OpenStreetMap contributors". Every saved area stores that credit.
- The images are ours to host and to let people save. If we ever publish a changed copy of the data itself, that copy must stay open.
- The style is our own. Labels use the bundled Inter font (OFL). Mapnik (LGPL) runs only here and is not part of the app.
- Do not draw the `landcover` layer without checking its credit first. It does not come from OpenStreetMap.
- Never copy tiles from OpenStreetMap's public servers. Their usage policy forbids it.

## Try it locally

```sh
go install github.com/protomaps/go-pmtiles@v1.31.2
go-pmtiles extract https://build.protomaps.com/<yyyymmdd>.pmtiles poland.pmtiles --bbox="$(python3 scripts/map-tiles/render.py --print-box)" --maxzoom=13
pip install -r scripts/map-tiles/requirements.txt
python3 scripts/map-tiles/render.py poland.pmtiles out --min-zoom 8 --max-zoom 12 --box 20.85,52.1,21.2,52.35   # Warsaw only
```

Do not commit data or tiles.

## Set up hosting once

This needs the owner, because it creates a public bucket that costs money. Estimate from the first render and list prices, to be confirmed on the bill:

- About 68,000 images, 1.8 GB. Storage: about $0.04 a month. Uploading an edition: about $0.35.
- Downloads: about $0.12 per GB, so less than one cent for the largest area a phone can save. The bucket is public, so keep a budget alert on the project.

```sh
gcloud storage buckets create gs://$BUCKET --project=$PROJECT --location=europe-west3 --uniform-bucket-level-access
gcloud storage buckets add-iam-policy-binding gs://$BUCKET --member=allUsers --role=roles/storage.objectViewer
echo '[{"origin":["*"],"method":["GET"],"responseHeader":["Content-Type"],"maxAgeSeconds":86400}]' > cors.json
gcloud storage buckets update gs://$BUCKET --cors-file=cors.json
gcloud storage buckets add-iam-policy-binding gs://$BUCKET --member=serviceAccount:$PUBLISHER --role=roles/storage.objectUser
```

In the GitHub environment `map-tiles`, set the variables `MAP_TILES_BUCKET`, `MAP_TILES_SERVICE_ACCOUNT` and `GCP_WORKLOAD_IDENTITY_PROVIDER`.

## Publish an edition

1. Run the workflow **Publish our map tiles** with a recent build date and `publish` on.
2. Put the address it prints into `PolandTiles.BASE_URL` in `OfflineRegionSource.kt` and open a pull request. That switches the feature on.

A new edition retires areas saved from the old one, so people download them again.
