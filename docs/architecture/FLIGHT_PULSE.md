# Flight Pulse

From Overview or Flights, open the saved segment. Preserve FlightHeaderCard and its airport actions. Below the route, prioritize an operational change and action, then evidence and uncertainty. Keep the existing FlightConnectionNotice with the onward segment. Aircraft history belongs below urgent changes. Use the same reading order on wide screens.

| Need | Existing owner | Extension | Reason |
|---|---|---|---|
| Schedule and facts | FlightActivityRepository → FlightApi → SavedFlightOption | read-time comparison | keep manual edits, row versions and audit authoritative |
| Station | FlightDetailTimes and FlightProviderTimes | observation on explicit refresh | private display without copying the board |
| Connections | ConnectionAnalyzer and FlightConnectionNotice | deadline margins | distinguish available time from transfer effort |
| Monitoring | AeroDataBoxClient | isolate simulated demand | durable Journey reservation only applies in journeyOnly mode, ordinary detail admission is local |
| Personal history | completed saved segments | private projection | no country, TP or Live Moments writes |

The reverse path stays in the existing correction editor and flight service. Never feed an estimate into DEPARTED or LANDED. Do not copy GPS, booking references or device identifiers into shared flight observations. Board and radar remain no-store.
