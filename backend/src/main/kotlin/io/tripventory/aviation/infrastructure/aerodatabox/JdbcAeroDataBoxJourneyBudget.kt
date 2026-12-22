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
    fun reserve(): Boolean = jdbc.query(
        """INSERT INTO aerodatabox_journey_budget AS budget(scope, attempts)
                VALUES (?, ARRAY[statement_timestamp()])
           ON CONFLICT (scope) DO UPDATE SET attempts = array_append(ARRAY(
               SELECT attempt FROM unnest(budget.attempts) AS a(attempt)
                WHERE attempt > statement_timestamp() - interval '744 hours'
           ), statement_timestamp())
           WHERE (SELECT count(*) FROM unnest(budget.attempts) AS a(attempt)
                   WHERE attempt > statement_timestamp() - interval '24 hours') < ?
             AND (SELECT count(*) FROM unnest(budget.attempts) AS a(attempt)
                   WHERE attempt > statement_timestamp() - interval '744 hours') < ?
           RETURNING scope""",
        { rs, _ -> rs.getString(1) },
        scope, dailyRequests, windowRequests
    ).isNotEmpty()
}
