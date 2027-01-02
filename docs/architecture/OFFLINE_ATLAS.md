# Offline atlas

The world map that is always on the device. `AtlasBasemap` draws it in Explore, in the sight map, in flight and below every online map. Its packaged resources need no network on native devices; a browser reads same-origin resources when connected and never requests them while offline. The owner asked for it on 2027-01-01 with a budget of 15–20 MB and a premium dark look.

## What is in it

`composeApp/src/commonMain/composeResources/files/atlas` holds 17.8 MB in 696 small tiles, none above 512 KB. Only tiles in view are read.

| Part | Contents | Size |
| :--- | :--- | ---: |
| `relief/m1` `m2` `m4` `m8` | Painted land and sea together, 1,024 to 8,192 px around the world | 4.1 MB |
| `relief/s4` | Sea floor alone, continued under the land | 0.9 MB |
| `relief/l16` | Land alone, 16,384 px around the world, continued under the sea | 5.3 MB |
| `vector/v4`, `v16` | Coasts, lakes, rivers, glaciers, towns, borders, first-level regions, roads, railways, reefs | 4.6 MB |
| `vector/p16` | 103,090 cities, 48,102 airports, 17,307 runways, 632 peaks | 2.4 MB |
| `vector/labels.bin` | Names of seas, ranges, deserts and islands in seven languages | 0.1 MB |
| `vector/waters.bin` | Courses and shores of the river and lake collections | 0.3 MB |

## How it stays small

- **Two pictures and a knife.** Land is painted on under the sea and sea under the land. The vector coast cuts them apart on the device, so the shore is sharp at every zoom although the relief is soft. Sea tiles are four times coarser because depth is smooth.
- **One theme.** The app is dark only, so the relief is painted dark: moonlit mountains, a deep sea floor and fine warm city lights from Black Marble. Each light loses a share of its surroundings, which parts neighbouring towns, and the brightest centres are bent down so that names stay readable. Above zoom 7 the picture sinks into graphite, because two kilometres a pixel would look like fog there, and the lines carry the map.
- **Visited countries end at the coast.** The tint is drawn only onto land that is already there (`SrcAtop`), so the coarse country shapes of `world_territories.bin` do not stick out into the sea.
- **Lines** are whole steps of 1/16,384 tile, stored as differences in variable-length numbers. A tile edge is recognised by its coordinates and is not drawn as a coast.
- **Names** are stored once, plus only those languages that differ.
- **Flat country** gets its valleys from the height compared with its own neighbourhood, measured in its own roughness.

## Look

A quiet night atlas. First the eye finds the country, its main cities and the traveller's own things, then the ridges and rivers.

- `AtlasInk` is a night version of the app colours: the sea lies below `background`, lines and quiet names are greys of `outline`, names are near `onSurface`. The atlas is darker and bluer than the app surfaces, because pins, names and routes need the contrast. The painted part has its colours in `STYLE` of `scripts/atlas/build-relief.py`.
- Green, amber, gold and indigo belong to the traveller. Nothing on the ground uses them at full strength. City lights are the one warm exception.
- A river at rest is calm water with a hint of its own colour and no glow. It comes up over most of a zoom step (`riverPresence`). That is about attention only and does not change its width.
- A visited river is a band of its own colour with a fine bright thread, a dark seam and a narrow glow. A GPS track is a plain line, a flight a golden or dashed one. Both are drawn above it.
- The shore is one fine line without a halo. The shelf is in the painted sea floor.
- Order of names: countries, seas, capitals and big cities, airports, towns, landscapes. Each landscape name appears once.
- Airports are a small grey aircraft from zoom 6.2. From zoom 9 their runways stand for them.
- Three versions were compared with the same data and cameras (Poland, Alps, Cyclades, Tokyo): one with flat relief and faint lights, one with strong relief and broad lights, and this one. The first lost the cities, the second covered Silesia and Lombardy with a yellow stain.

## Rules

- `AtlasPlan` chooses the tiles. Pictures share the memory budget of all maps (`mapImages`). When live map tiles cover the whole view, `MapCameraState.covered` is set and the atlas keeps only a coarse picture.
- The map is painted once in square pieces of 192 dp (`AtlasSheet`). While it moves, the pieces only change place; while the zoom changes, they are stretched until new ones cover them. When both do not fit into the budget, the old ones go one by one: unseen ones first, then those under the next new piece. Names are drawn in every frame.
- All painting runs on one background lane. A Compose `Path` must not be drawn by two threads, even read-only: it can crash the app.
- The picture of the whole world is always kept and stands in for what is not painted yet. The store asks only for the tiles of unfinished pieces, so large screens stay within the picture budget. Painted pieces reserve up to a quarter of the same shared image budget, including the previous zoom and the piece being painted. Large or high-density views sample the pieces more coarsely instead of exceeding that limit. Source bitmaps reserve their maximum dimensions before decoding; a painting snapshot keeps its source reservations until the graphics lane returns, even if a cached tile was evicted meanwhile.
- Lines are kept in small parts (`AtlasPart`). Only parts in view are drawn, without points closer than about 0.8 dp.
- In a browser the tiles come over the network. A tile that could not be fetched is asked for again after 15 seconds or when the connection returns. A broken one is read once. Without a connection nothing is asked for; up to 8 MB of files already fetched are kept for that, and places never seen before show the outlines of the countries.
- Until the atlas is read, or if it cannot be read, the flat drawing of the countries is shown.
- Rivers and lakes have the colour people know them by: clear blue, lowland green, alpine emerald, milky rock flour, silt, loess yellow, blackwater brown or the rose of salt lakes. `scripts/data/water-tones.json` lists them. It is a painter's choice after the commonly known look, not a measurement, and waters that are not listed are blue. Borders are cool grey so that no silty river looks like one.
- Rivers have a natural width that grows from source to mouth: `w = 7.2 * sqrt(Q)` (Andreadis, Schumann and Pavelsky 2013) with the natural mean discharge of RiverATLAS. It is an estimate, not a survey, and is stored in half octaves of metres. Close by the map draws that width. From afar, where a true river would be thinner than a hair, it draws a power of it (`riverWidth`).
- Poland, the United Kingdom, Italy and Germany have a finer network from RiverATLAS: 2,114 more rivers that drain at least 150 km². Nobody listed their colours, so a rule of thumb gives them: brown in the Scottish Highlands, emerald out of high mountains, else green.
- Visited rivers and lakes light up along their course in their own colour. 21 places without a course in the source get a glowing point at their catalogue position, never an invented line.
- Runways are drawn only where both ends are known in OurAirports: 17,307. Airports without them keep their sign. No direction is guessed from the runway number.
- Names of landscapes that the source has only in English are left out.
- Agreed borders are drawn in full, other lines fainter. Both come from Natural Earth and show its view. Country counting does not use them.
- This is a map for orientation. It is not for navigation.

## Known limits

- The density of motorways differs by country in Natural Earth and is thin in Poland.
- The relief has a resolution of about 2 km, so it fades out from zoom 7.
- City names come from GeoNames. About 7,000 have names in all languages.

## File format

Every file starts with `TVA1`. Numbers are unsigned LEB128, steps are zigzag. `v` files hold one byte with the number of groups, then for each group its layer, its class (for rivers and lakes the rank in the lower and the colour in the upper four bits), the number of shapes and the shapes. A group of rivers has its width code after the class. `p` files have the same groups with points. `AtlasTiles.kt` is the reader and `scripts/atlas/build-vectors.py` the writer.

## Rebuild

Put the originals into one folder. `scripts/atlas/fetch-rivers.py <folder>` reads the discharge from [RiverATLAS](https://ndownloader.figshare.com/files/20087486) and `scripts/atlas/build-rivers.py <folder>` turns it into widths. `scripts/atlas/build-relief.py <folder> <out>/relief` and `scripts/atlas/build-vectors.py <folder> <out>/vector` take about four minutes on four cores. Then write the sorted list of files to `index.txt`. They never run in a build or CI. Retrieved 2027-01-01. GeoNames and OurAirports change daily, so a later download gives other checksums.

| Original | SHA-256 |
| :--- | :--- |
| [`cities1000.zip`](https://download.geonames.org/export/dump/cities1000.zip) | `e1227da9eed140b2f44b92a7a800747310866d2f8d2d08a0ee19d25789f64337` |
| [`ne_10m_admin_0_countries.zip`](https://naturalearth.s3.amazonaws.com/10m_cultural/ne_10m_admin_0_countries.zip) | `ce1ac7036499a0edd641fbc093cd209a98f96a49d2eca8480aaacad35138a7f6` |
| [`ne_10m_admin_0_boundary_lines_land.zip`](https://naturalearth.s3.amazonaws.com/10m_cultural/ne_10m_admin_0_boundary_lines_land.zip) | `16ead035f539c8b6c23650c5845d86ad3556553e7456bdf9b4730210f26aacbe` |
| [`ne_10m_admin_1_states_provinces_lines.zip`](https://naturalearth.s3.amazonaws.com/10m_cultural/ne_10m_admin_1_states_provinces_lines.zip) | `86acd56ce6c0e47f5fa79725591533b5766f26d6ed1437b086f2b8d4028fe456` |
| [`ne_10m_geography_marine_polys.zip`](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_geography_marine_polys.zip) | `a2d3395904c41e718e02c3ec5bc988712164c524c236fad32d95d282ca303b2a` |
| [`ne_10m_geography_regions_elevation_points.zip`](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_geography_regions_elevation_points.zip) | `c7465b5df43045c3b639ab26ce61128273c2391b597074077a55f06fe63e1c99` |
| [`ne_10m_geography_regions_polys.zip`](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_geography_regions_polys.zip) | `cb7b9db200284ed1551f20eacc7f3333e9b5f311c19f7cb2670694529f688682` |
| [`ne_10m_glaciated_areas.zip`](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_glaciated_areas.zip) | `de6ff396ab7eee8cbe2146030cc29278ef67c468e5675c748b1372e241ecbbff` |
| [`ne_10m_lakes.zip`](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_lakes.zip) | `0803a06f9c3cb4671d89b68c48b142aad9366ba40f665245e12a913fbc61722a` |
| [`ne_10m_lakes_europe.zip`](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_lakes_europe.zip) | `c0b1f0da4dce6af3b27c49b3ed11a664d801ff3d140ca5b9814e7e85a35c1de1` |
| [`ne_10m_lakes_north_america.zip`](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_lakes_north_america.zip) | `96c824a2f2646ea8b16fe6711f7906ba690788a547f51e391654c8e94271ffba` |
| [`ne_10m_land.zip`](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_land.zip) | `e547d749445eaa0964aba76738090ec88f5e63c4585122170f98c67a7ea922dc` |
| [`ne_10m_populated_places.zip`](https://naturalearth.s3.amazonaws.com/10m_cultural/ne_10m_populated_places.zip) | `cd149186f03d2603e0410da399b980a4357d0ac32d3a2305a49ed3dffcc41d7b` |
| [`ne_10m_railroads.zip`](https://naturalearth.s3.amazonaws.com/10m_cultural/ne_10m_railroads.zip) | `0bce64d1bb7ce1178810f0a341322b0459acb0689a61016259ef38f75abed0a4` |
| [`ne_10m_reefs.zip`](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_reefs.zip) | `b29cce160628a9aa243ab9c88d2234d79af97aded495137248059230e36f508c` |
| [`ne_10m_rivers_europe.zip`](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_rivers_europe.zip) | `c730ccb4cbe21c1f03d006de4032a0dc69ade342de941d10aa1facab59019dbf` |
| [`ne_10m_rivers_lake_centerlines.zip`](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_rivers_lake_centerlines.zip) | `ded71b01870855ccfe19b51f2ec14c9bb48fae23c0e9f3c11974d426433b5c38` |
| [`ne_10m_rivers_north_america.zip`](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_rivers_north_america.zip) | `7fbe85a2acbf1f3ef4361a16bb39677ad1ea86f888be1689f7a4caeafc7529e8` |
| [`ne_10m_roads.zip`](https://naturalearth.s3.amazonaws.com/10m_cultural/ne_10m_roads.zip) | `880b235383a1e1ccf33f4ea6f82b6755a2ffbce07e3974e412b43e88fe954ae9` |
| [`ne_10m_urban_areas.zip`](https://naturalearth.s3.amazonaws.com/10m_cultural/ne_10m_urban_areas.zip) | `2c593114e954ce1adb297ddee5465f05d9e81fa0a26deb13f8500d58a00d7051` |
| [`airports.csv`](https://davidmegginson.github.io/ourairports-data/airports.csv) | `bf8933bd6a70797f04dd34ca8561f8381b061cf209ddbcabade0bac25552f565` |
| [`runways.csv`](https://davidmegginson.github.io/ourairports-data/runways.csv) | `7784b0c2a70de324c79cc2d9f7a3a7f3702984c740d37f49e0ef2f38dbf2c6fb` |
| [`world.200407.3x21600x10800.jpg`](https://assets.science.nasa.gov/content/dam/science/esd/eo/images/bmng/bmng-base/july/world.200407.3x21600x10800.jpg) | `dea8b4dc8a4f93f5f8bce0c8c85a508a178e7901e9ed8e6bf86e6ce7ef6d61e2` |
| [`BlackMarble_2016_3km.jpg`](https://assets.science.nasa.gov/content/dam/science/esd/eo/images/imagerecords/144000/144898/BlackMarble_2016_3km.jpg) | `230aac448ae68c358be433dd518888cccb3a85ccf66f7b44326441c324ad6725` |
| [`ETOPO_2022_v1_60s_N90W180_surface.tif`](https://www.ngdc.noaa.gov/mgg/global/relief/ETOPO2022/data/60s/60s_surface_elev_gtif/ETOPO_2022_v1_60s_N90W180_surface.tif) | `9d27d4b8ea8e76977e2988bca667d7c8fa68b927355feffcddd6b4875a7fd08e` |

Terms are in the [register](../legal/DATA_SOURCES.md): Natural Earth and OurAirports are public domain, ETOPO 2022 is a work of the United States government, GeoNames and HydroATLAS are CC BY 4.0, NASA asks for credit.
