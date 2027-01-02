package io.tripventory.roadtrips.infrastructure.jdbc

/**
 * Keep a single owner-scoped privacy projection for road-track reads, distance and exports.
 * Private ranges can overlap or have no recorded points. Neither case may create an edge.
 * SQL [predicate] is supplied only by trusted repository code, values are bound separately.
 */
internal fun publicRoadTrackSql(predicate: String): String = """
    WITH visible AS (
        SELECT p.*
        FROM road_trip_track_point p
        WHERE ($predicate)
          AND NOT EXISTS (
              SELECT 1 FROM road_trip_segment s
              WHERE s.user_id = p.user_id AND s.trip_id = p.road_trip_id AND s.is_private
                AND (p.sequence_no BETWEEN s.start_sequence_no AND s.end_sequence_no
                  OR floor(extract(epoch FROM p.recorded_at) * 1000) BETWEEN s.start_epoch_ms AND s.end_epoch_ms)
          )
    ), ordered AS (
        SELECT p.*,
            LAG(sequence_no) OVER w AS prev_seq,
            LAG(recorded_at) OVER w AS prev_time,
            LAG(location) OVER w AS prev_location
        FROM visible p
        WINDOW w AS (PARTITION BY p.user_id, p.road_trip_id ORDER BY p.sequence_no)
    ), public_points AS (
        SELECT p.*,
            (p.discontinuity_before OR EXISTS (
                SELECT 1 FROM road_trip_segment s
                WHERE s.user_id = p.user_id AND s.trip_id = p.road_trip_id AND s.is_private
                  AND (p.prev_seq IS NULL
                    OR (s.start_sequence_no <= p.sequence_no AND s.end_sequence_no >= p.prev_seq)
                    OR (s.start_epoch_ms <= floor(extract(epoch FROM p.recorded_at) * 1000)
                        AND s.end_epoch_ms >= floor(extract(epoch FROM p.prev_time) * 1000)))
            )) AS public_break
        FROM ordered p
    )
""".trimIndent() + "\n"
