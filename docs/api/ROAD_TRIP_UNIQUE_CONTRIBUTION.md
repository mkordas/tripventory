# Road trip unique contribution

`GET /api/v1/road-trips/{tripId}/unique-contribution`

Private, `Cache-Control: no-store`, read-only. One owned trip per request. Nothing is persisted.

The response lists countries and cities whose only current atlas credit is this completed trip's own non-transit stops. Evaluation loads footprint facts once and calls `FootprintPolicy` with and without those stops. Independent visits and qualifying stay flights keep their credit. A trip with no eligible stop returns empty lists.

Unknown or another account's trip returns 404. A non-completed own trip returns empty lists.
