# Personal Motion export facts

`GET /api/v1/motion/export-facts` returns the authenticated account’s redacted Wrapped facts with `Cache-Control: no-store`. Use `year` for one calendar year from 1900 through 2200. Omit it for lifetime Wrapped. `locale` defaults to `en` and accepts the seven Motion locale codes.

The response contains the canonical `MotionFactSnapshot`, `privacySnapshotHash`, `timeZonePolicy`, `rulesVersion` and `catalogueVersion`. The time zone policy uses each flight’s scheduled departure local year. Timed completed and diverted flights count. Distance is a great-circle estimate using the canonical endpoints and the actual destination when recorded. A missing endpoint makes the distance unknown for the period. Lifetime Wrapped also includes the saved country-list progress and current resolved set and trophy figures.

This endpoint supplies the export preview input. Use the returned facts for that preview. After explicit confirmation, revision and export handlers should call `MotionExportFactsService.requireConfirmed` with the authenticated owner, the same selector, the approved hash and the scene’s referenced fact IDs. It rebuilds the facts from a coherent database read and refuses stale approvals and unknown or disallowed references. On a conflict, fetch and show the new preview and obtain a new approval. When resolving within an outer transaction, use repeatable-read isolation there as well.

Set `tripventory.motion.catalogue-version` to the catalogue release code (`catalogue-YYYY.MM`) when publishing a new baseline. The hash also binds the canonical redacted figures and applicable country rules, so changes to the information shown or the selected country definition invalidate earlier approvals.
