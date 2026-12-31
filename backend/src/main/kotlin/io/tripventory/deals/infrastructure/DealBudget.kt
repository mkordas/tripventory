package io.tripventory.deals.infrastructure

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

@Service
class DealBudget(private val jdbc: JdbcTemplate) {
    /** Commit before I/O. A timeout consumes the full maximum. No account evidence means no reservation. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun reserve(period: OffsetDateTime, slot: String, maximum: Int, remaining: Int?): Boolean {
        if (maximum !in 1..1000 || remaining == null || remaining !in maximum..1000) return false
        val budget = jdbc.queryForList(
            """SELECT spent, cap FROM deal_budget WHERE period_start=? AND period_start<=now()
               AND reset_at>now() AND hard_free_cap AND NOT paused FOR UPDATE""", period
        ).singleOrNull() ?: return false
        val spent = maxOf(budget["spent"] as Int, 1000 - remaining)
        if (spent + maximum > budget["cap"] as Int) return false
        if (jdbc.update("INSERT INTO deal_run(slot,period_start,reserved) VALUES (?,?,?) ON CONFLICT DO NOTHING",
                slot, period, maximum) == 0) return false
        jdbc.update("UPDATE deal_budget SET spent=? WHERE period_start=?", spent + maximum, period)
        return true
    }

    @Transactional
    fun settle(slot: String, actual: Int) {
        require(actual in 0..1000)
        jdbc.update(
            """WITH settled AS (UPDATE deal_run SET actual=? WHERE slot=? AND actual IS NULL
               RETURNING period_start, reserved, actual)
               UPDATE deal_budget b SET spent=b.spent+s.actual-s.reserved, paused=b.paused OR s.actual>s.reserved
               FROM settled s WHERE b.period_start=s.period_start""", actual, slot
        )
    }
}
