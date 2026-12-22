# One real flight in a live preview

A trusted private preview can opt into exactly one scheduled test flight. Its server-created record belongs to the configured authenticated local preview owner. Opening any other journey must not query or read the factual provider cache in this mode, even for an otherwise identical manually entered flight. Generated local fixture IDs are filtered out of factual tracking independently of preview mode. No lookup is performed during boot or seed.

Configure the guarded backend (not the Web build or repository secrets):

- `TRIPVENTORY_LIVE_PREVIEW_ENABLED=true`
- `TRIPVENTORY_LIVE_PREVIEW_OWNER_ID`: exact UUID of the configured local preview owner.
- `TRIPVENTORY_LIVE_PREVIEW_FLIGHT_NUMBER`: the exact scheduled number.
- `TRIPVENTORY_LIVE_PREVIEW_ORIGIN_IATA` and `TRIPVENTORY_LIVE_PREVIEW_DESTINATION_IATA`: the exact IATA route.
- `TRIPVENTORY_LIVE_PREVIEW_DEPARTURE` and `TRIPVENTORY_LIVE_PREVIEW_ARRIVAL`: offset-bearing ISO 8601 timestamps.

There are no built-in flight values. Verify the dated flight against the airline or departure airport. Supply the published airport-local timestamps with numeric UTC offsets, including the correct local arrival date. A replacement changes the single admitted identity; it cannot add a second. If there is no verified current schedule, keep the real provider off. The paid window is from three hours before scheduled departure to 90 minutes after published arrival; earlier/later opens do not query. A manually entered duplicate, another owner, changed schedule, different flight, fixture, cancelled or date-only flight cannot consume a paid call. Real automatic polling stays disabled in journey-only mode. The protected runtime must activate the local profile and use budget scope `preview`, journey-only mode, one process quota request over at least the 15-minute session, and one persisted request per rolling 24 hours. An ordinary local backend not using this preview scope retains its independent budget.

This feature does not launch a hosted preview, deliver credentials or remove quota limits. The trusted control must still enforce private forwarding, approved runtime and its durable account budget. A seeded schedule is not evidence that the aircraft departed, arrived or supplied telemetry. If the timeline already overlaps the configured fixture, seeding stops rather than replacing an existing entry.
