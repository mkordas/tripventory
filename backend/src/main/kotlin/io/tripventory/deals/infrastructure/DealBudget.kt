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
    fun reserve(period: OffsetDateTime, slot: String, maximum: Int, remaining: Int?, scan: io.tripventory.deals.Scan? = null): Boolean {
        if (maximum !in 1..1000 || remaining == null || remaining !in maximum..1000) return false
        val policy = if (scan != null) {
            jdbc.queryForList("SELECT pg_advisory_xact_lock(1291,2)")
            DealRadar(jdbc).policy()
        } else null
        val budget = jdbc.queryForList(
            """SELECT spent, cap FROM deal_budget WHERE period_start=? AND period_start<=now()
               AND reset_at>now() AND hard_free_cap AND NOT paused FOR UPDATE""", period
        ).singleOrNull() ?: return false
        val spent = maxOf(budget["spent"] as Int, 1000 - remaining)
        if (spent + maximum > budget["cap"] as Int) return false
        val verify = slot.startsWith("verify-")
        val purpose = if (verify) "VERIFY" else "DISCOVERY"
        if (policy != null && scan != null) {
            if (policy.paused || "API.SH" in policy.disabled || scan.provider() in policy.disabled || spent + maximum > policy.cap) return false
            val limit = if (verify) policy.verification else policy.cap - policy.verification
            val used = jdbc.queryForObject("""SELECT coalesce(sum(coalesce(actual,reserved)),0) FROM deal_run
                WHERE period_start=? AND purpose=?""",Long::class.java,period,purpose) ?: return false
            if (used + maximum > limit) return false
            val ok = jdbc.queryForObject("""SELECT count(*) FROM deal_method m JOIN deal_budget b ON b.period_start=?
                WHERE path=? AND max_cost=? AND confirmed_until>now()+interval '2 minutes'
                AND confirmed_at BETWEEN now()-interval '5 minutes' AND now()
                AND remaining=? AND reset_at>now()+interval '2 minutes' AND (retry_at IS NULL OR retry_at<=now())""",Int::class.java,period,scan.path,maximum,remaining)
            if (ok != 1) return false
        }
        if (jdbc.update("INSERT INTO deal_run(slot,period_start,reserved,purpose) VALUES (?,?,?,?) ON CONFLICT DO NOTHING",
                slot, period, maximum, purpose) == 0) return false
        jdbc.update("UPDATE deal_budget SET spent=? WHERE period_start=?", spent + maximum, period)
        return true
    }

    @Transactional
    fun settle(slot: String, actual: Int, remaining: Int? = null) {
        require(actual in 0..1000)
        jdbc.update(
            """WITH settled AS (UPDATE deal_run SET actual=?,outcome='OK' WHERE slot=? AND actual IS NULL
               RETURNING period_start, reserved, actual)
               UPDATE deal_budget b SET spent=b.spent+s.actual-s.reserved, paused=b.paused OR s.actual>s.reserved OR (b.remaining IS NOT NULL AND ?),
               remaining=CASE WHEN b.remaining IS NULL THEN NULL ELSE least(b.remaining,?) END
               FROM settled s WHERE b.period_start=s.period_start""", actual, slot, remaining == null || remaining !in 0..1000, remaining?.coerceIn(0,1000) ?: 0
        )
    }
}
