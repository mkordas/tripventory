# Past Trips file exchange

Open **Past Trips → Travel files**. Choosing a file sends it to the signed-in backend for a read-only preview. Resolve candidate places, clear unwanted visits, check the other journeys and confirm all flights belong to you before saving. The confirmation applies to the whole selection. The importer calls the same transactional story commit as Travel Story. It does not send files to a language model.

## Formats

| File | Input | Output |
|---|---|---|
| TVX 1.0 and 1.1 JSON | Trips, individual visits, transport, dated flights and ordering constraints | Same travel facts, including notes, without GPS samples or booking references |
| CSV | UTF-8 comma, semicolon or tab separated visits | Visit rows only; blank journey ID for independent visits |
| ZIP | Named tables or an archive of supported files; explicit standalone flag preserves independent records | Five CSV tables plus a Data Package descriptor |
| OpenFlights / FlightMemory CSV | Date, From, To and optional Flight Number, including common German labels | Flight log columns for dates and airport pairs, without times |
| GPX | Waypoints, route points or track endpoints | Labelled visit destination markers plus recorded tracks |
| GeoJSON | Point, MultiPoint, LineString and MultiLineString features | WGS84 points in longitude, latitude order |
| KML / KMZ | Placemark points and LineString endpoints | Point placemarks, optionally compressed |
| iCalendar | Current non-recurring VEVENT locations and local dates; latest UID/SEQUENCE, cancelled events omitted | Known visit days and duration ranges, exclusive DTEND |
| Google Timeline | JSON visits from semanticSegments, timelineObjects or on-device lists, endpoints for raw locations. A `.json` file over 8 MiB opens the [Google Timeline page](../implementation/timeline-film.md), which reads it on the device | — |
| Polarsteps | JSON steps with location coordinates | — |
| Garmin FIT / TCX | First and last recorded positions | — |

These adapters cover the listed fields. They do not reconstruct travel from calendar descriptions, geocode addresses externally, or infer visits between track endpoints. Calendar files support local dates and non-recurring events. Recurrence, UTC-only event instants without an established local date, DURATION-based entries and conflicting same-revision events need explicit conversion before import. Cancelled events do not become visits. A GPX destination marker may use catalogue geometry and is not evidence of a recorded GPS sample. Only the recorded track contains actual track samples. Use the existing dedicated GPX flow for route analysis. For files containing both GPX waypoints and tracks the exchange preview uses the waypoints. GPS exports can disclose private locations. Track endpoints are unselected coordinate candidates, not confirmed visits; explicitly select and resolve a place only if you actually visited it. Location files preserve explicit calendar dates and the local day of a non-zero source offset, but UTC/epoch instants or floating clocks without local-date evidence leave the visit date unknown. Older ZIP tables without an explicit standalone flag keep their existing grouping; no new grouping is inferred from filenames or titles. Legacy flight rows without an arrival date remain unresolved. Choose the recorded date from the departure day or the following two days, with airport identity resolved independently for each date, or exclude the flight. Earlier local dates and longer unknown arrival spans are not inferred; this DATE_ONLY import cannot represent them without a complete supported record.

## TVX

See [JSON Schema](tvx.schema.json) and [the Italy example](../../backend/src/test/resources/exchange/italy.tvx.json). Visit, leg and flight IDs must be unique within a journey. Each reference in orderEdges must resolve in that journey. Repeated places use separate IDs. Array order carries no meaning. UNORDERED has no edges or ranks. PARTIAL contains known precedence. ORDERED requires unique explicit ranks for multiple visits. Contradictions fail preview. Each portable journey supports at most 10,000 explicit order relations, and CSV ZIP supports at most 10,000 across the entire file. If preserving precedence through omitted records would exceed these limits, export refuses rather than lose known ordering or create a file that cannot be imported. A standalone wrapper represents a single independent record, committed without a parent journey.

A time can carry value (YYYY, YYYY-MM, YYYY-MM-DD or --MM), month with optional year, or explicit precision, semantics and bounds. A missing year remains unknown with the month preserved in rawExpression. WINDOW bounds describe when a visit might have happened. DURATION describes an actual stay. Only TVX carries all ordering constraints, date semantics and the full set of supported precisions. Map and spreadsheet formats omit unsupported details. TVX is a portable history, not an account backup. Road trips become journeys with non-transit stops and a transport leg. Use the account archive for the original records.

Place resolution uses the target catalogue, names, country, type and optional geometry. External IDs in place.externalIds can disambiguate matches using geonames, unesco_whc and wikidata when present in the catalogue. Unknown or conflicting locations need review. Flights need supported airport codes and dates. Vendor formats vary by version. Unsupported input may require conversion to the documented CSV columns.

### TVX 1.1 place references

Exports use 1.1. Import also accepts 1.0 and its country-only or plain text endpoints.
Use the same reference object in `visits[].place`, `legs[].origin` and `legs[].destination`.
The event ID links ordering edges within a journey. It never identifies a place.

```json
{
  "id": "transfer",
  "travelMode": "BUS",
  "time": {"value": "2021-08-03"},
  "origin": {"name": "Rome", "countryCode": "IT", "type": "CITY"},
  "destination": {"name": "FCO", "countryCode": "IT", "type": "AIRPORT", "iata": "FCO"}
}
```

Choose at most one identity field per reference.

- `catalogueId` accepts a curated attraction key such as `curated:jungfraujoch`. Airport endpoints can use a stable airport source identifier such as `airport:LIRF`.
- `externalIds` can combine GeoNames, UNESCO WHC and Wikidata IDs only when they identify the same canonical entity.
- `geoEntityId` carries a catalogue UUID when portable IDs are unavailable.
- `iata` requires `AIRPORT` and a dated leg or journey. The airport must resolve uniquely across the date span. Export prefers the airport source identifier to avoid code reuse.

An explicit reference must resolve and agree with type, country and any supplied point. Localized display names may differ.
Endpoints also support `TRANSPORT_HUB`. Facilities do not become visits, flights or arrivals by virtue of appearing on a leg.
A name and country can bind an endpoint on an exact unique match. A label with no verified match stays text and may lose unbound hints on export.
Do not use flat DTO identity fields in a file. The importer ignores them. For transport identity use TVX instead of the CSV tables.

## Test environments

Use a dedicated test account. Set TRIPVENTORY_URL to the HTTPS origin and TRIPVENTORY_TOKEN to its bearer token through your secret manager. Loopback HTTP works locally. The script needs Bash, jq, curl and base64.

```bash
file=backend/src/test/resources/exchange/italy.tvx.json
scripts/past-trips.sh "$file"
scripts/past-trips.sh "$file" --commit
```

The first command prints counts. The second stops on unmatched places. Flight fixtures additionally require --confirm-passenger. The same bytes and user yield the same operation ID. Replaying the same selections returns the receipt. Changed selections for a committed file conflict. Changing file contents, even whitespace, starts a new operation and may create repeats. There is no destructive reset or cross-file upsert.

Clients POST an ExchangeFile (name, base64) to /api/v1/stories/exchange/preview. Commit selected drafts to /api/v1/stories/commit using the returned operationId. GET /api/v1/stories/exchange/{format} returns name, mime and base64 for tvx, csv, zip, gpx, geojson, kml, kmz, openflights, flightmemory or ics. Limits are 8 MiB per file including expanded archive contents, 128 archive entries, 1000 journeys and 2000 events per import. Visit-only CSV counts only emitted visit rows and their journey groups against these same limits; standalone visits remain independent. KMZ also checks the uncompressed KML size before export. Split larger datasets before import. Keep file contents and tokens out of logs.
