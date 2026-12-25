# Flight route estimates

The overview, flights and flight detail maps draw offline estimates. Stored tracks, journey playback, statistics, distance credit and visits are independent of this model. Never use these estimates for navigation or to establish permission to fly.

## Coverage and sources

Snapshot for the ten years ending 25 December 2026. The model includes restrictions already in effect at the start of the period. Some published end dates fall beyond it.

* [EASA conflict zone bulletins](https://www.easa.europa.eu/en/domains/air-operations/czibs) supplied the 34 active and withdrawn entries listed at review. Append the identifier after `EASA/` to that URL with a slash to open a bulletin. The list includes [Ukraine](https://www.easa.europa.eu/en/domains/air-operations/czibs/czib-2022-01r14), [Russia](https://www.easa.europa.eu/en/domains/air-operations/czibs/2025-01-r3) and [the Middle East](https://www.easa.europa.eu/en/domains/air-operations/czibs/2026-03-r14). Use the issue and validity dates as approximate windows. A published revision can change the recommendation within the window. A withdrawn notice without an end date has no routing effect.
* [FAA international notices](https://www.faa.gov/air_traffic/publications/us_restrictions) supply US-specific SFAR and KICZ references. The stored periods may cover only the confirmed portion of a longer prohibition. Examples include [Tehran](https://www.faa.gov/air_traffic/publications/us_restrictions/doc/Special-Federal-Aviation-Regulation-SFAR-117.pdf) and [Baghdad](https://www.faa.gov/air_traffic/publications/us_restrictions/doc/SFAR_77.pdf). Baghdad's flight-level restriction alone does not justify a detour.
* Other entries identify national events and model assumptions, including the Gulf blockade, South Asian closures, Niger and the full closure of Ukrainian airspace. Distinguish prohibitions on specific aircraft from restrictions on overflight of a territory. For example [EU 2022/334](https://eur-lex.europa.eu/eli/reg/2022/334/oj/eng) does not by itself establish which non-Russian aircraft may enter Russia.

This is a selective visual model. It lacks a complete historical NOTAM archive, revision-by-revision history, changing exemptions, exact airspace boundaries, altitude, aircraft registration, current bilateral permissions and operator dispatch decisions. The static data does not update itself.

## Updating the model

The three TSVs live under `composeApp/src/commonMain/composeResources/files/catalogue`.

* `flight-operators.tsv` pairs IATA and ICAO designators with a policy scope and first assumed Russian avoidance date. The dates approximate reciprocal restrictions and subsequent airline suspensions. `open` means Russian transit is plausible. The EU group includes participating EASA operators. France also has national rules. No carrier is inferred from an airport. Prefer the actual operator. A manual or imported number prefix is a proxy that may be wrong for codeshares. Provider marketing codes alone are insufficient.
* `flight-restrictions.tsv` uses inclusive local departure dates, `-` for ongoing assumptions and `?` for unknown dates. The source column distinguishes bulletin identifiers from named events. Only `avoid` rows become routing obstacles. Other rows record partial, selective, cautionary or altitude-dependent measures. An all-level recommendation can inform the display without being a legal ban. Require the rule to cover the full recorded month or year. An uncertain rule may veto a correction but cannot trigger one. Ukraine's national closure remains separate from the expiry of a particular EASA bulletin.
* `flight-airspace.tsv` contains illustrative spherical caps. Coordinates are degrees north and east, radii are surface kilometres. An inner radius measures evidence for a correction. The outer radius shapes it. Adjacent caps should overlap where a gap would allow an implausible shortcut. Check the Bering Strait, Caucasus and Russia–North Korea border after edits. Belarus and North Korea can shape Russian detours with zero trigger radius unless a separate dated rule applies.

The shared spherical solver minimizes distance along visible common tangents and exposed circular arcs. The maximum extra distance is the smaller of half the direct distance and the union length inside applicable cores. Ambiguous geometry and excessive detours preserve the original drawing. The detail map recentres split paths and the land together. The world overview retains the usual map seam.

Run `./gradlew -Ptripventory.jvmOnly=true :shared:jvmTest --tests '*FlightAirspaceTest' --tests '*FlightRouteGeometryTest' :composeApp:jvmTest --tests '*AntimeridianUnwrapTest'` after editing. Expected distances are regression checks for these shapes. Compare both directions and the direct and detoured versions of the same pair.
