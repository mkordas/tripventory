package io.tripventory.aviation.infrastructure.aerodatabox

import org.springframework.jdbc.core.JdbcTemplate

/**
 * Paid admission for one stable environment scope, shared by every process using that database.
 * Each admitted attempt is charged before its network request, even on timeout or uncertainty.
 */
internal class JdbcAeroDataBoxJourneyBudget(
    private val jdbc: JdbcTemplate,
    private val scope: String,
    private val dailyRequests: Int,
    private val windowRequests: Int
) {
    fun reserve(legKey: String): Boolean = jdbc.query(
        """INSERT INTO aerodatabox_journey_budget AS budget(scope, attempts, recent_legs)
                VALUES (?, ARRAY[statement_timestamp()], jsonb_build_object(CAST(? AS text), statement_timestamp()))
           ON CONFLICT (scope) DO UPDATE SET attempts = array_append(ARRAY(
               SELECT attempt FROM unnest(budget.attempts) AS a(attempt)
                WHERE attempt > statement_timestamp() - interval '744 hours'
           ), statement_timestamp()),
               recent_legs = COALESCE((
                   SELECT jsonb_object_agg(k, v) FROM jsonb_each_text(budget.recent_legs) AS leg(k, v)
                    WHERE CAST(v AS timestamptz) > statement_timestamp() - interval '30 minutes'
               ), '{}'::jsonb) || EXCLUDED.recent_legs
           WHERE (SELECT count(*) FROM unnest(budget.attempts) AS a(attempt)
                   WHERE attempt > statement_timestamp() - interval '24 hours') < ?
             AND (SELECT count(*) FROM unnest(budget.attempts) AS a(attempt)
                   WHERE attempt > statement_timestamp() - interval '744 hours') < ?
             AND COALESCE(CAST(budget.recent_legs ->> CAST(? AS text) AS timestamptz), '-infinity'::timestamptz)
                 <= statement_timestamp() - interval '30 minutes'
           RETURNING scope""",
        { rs, _ -> rs.getString(1) },
        scope, legKey, dailyRequests, windowRequests, legKey
    ).isNotEmpty()
}
