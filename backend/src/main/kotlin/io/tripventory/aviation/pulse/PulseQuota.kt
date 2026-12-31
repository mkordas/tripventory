package io.tripventory.aviation.pulse

import org.springframework.core.env.Environment
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

@Service
class PulseQuota(
    private val config: PulseConfig, private val jdbc: JdbcTemplate,
    transactions: PlatformTransactionManager, private val environment: Environment,
) {
    private val debit = TransactionTemplate(transactions).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }
    private val leg = ThreadLocal<UUID>()
    private val automatic = ThreadLocal<Boolean>()
    private val consent = ThreadLocal<() -> Boolean>()
    val available get() = config.enabled &&
        environment.getProperty("tripventory.flight.aerodatabox.enabled", Boolean::class.java, false) &&
        !environment.getProperty("tripventory.flight.aerodatabox.journey-only", Boolean::class.java, false)

    // The existing client and cache are synchronous. Never propagate the marker to another request.
    internal fun <T> monitor(id: UUID, stillAllowed: () -> Boolean = { true }, background: Boolean = false, read: () -> T): T {
        check(available && leg.get() == null)
        consent.set(stillAllowed)
        leg.set(id)
        automatic.set(background)
        return try { read() } finally { leg.remove(); consent.remove(); automatic.remove() }
    }

    /** Serialize across replicas for the billing account, committing even when the subsequent request times out. */
    fun reserve(operation: String, units: Int): Boolean {
        val radar = operation == "RADAR"
        if (radar && (!config.radarEnabled || leg.get() == null)) return false
        if (units !in 1..3) return false
        if (config.tierTwoUnits !in 1..100) return false
        val charge = if (radar) config.radarUnits else units * config.tierTwoUnits
        if (!config.monitoring) return leg.get() == null
        if (!available || units <= 0) return false
        val id = leg.get()
        return try {
            debit.execute {
                jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))", { _, _ -> true }, config.scope)
                if (id != null && consent.get()?.invoke() != true) return@execute false
                if (radar && jdbc.queryForObject(
                    """SELECT count(*) FILTER(WHERE occurrence_id=?) < ?
                       AND coalesce(sum(units),0)+?<=? FROM pulse_attempt
                       WHERE scope=? AND operation='RADAR' AND attempted_at>now()-interval '744 hours'""",
                    Boolean::class.java, id, if (automatic.get() == true) minOf(2, config.radarLimit) else config.radarLimit, charge, config.radarBudget, config.scope) != true
                ) return@execute false
                val allowed = jdbc.queryForObject(
                    """SELECT coalesce(sum(units),0)+?<=?
                       AND coalesce(sum(units) FILTER(WHERE attempted_at>now()-interval '24 hours'),0)+?<=?
                       AND coalesce(sum(units) FILTER(WHERE operation=?),0)+?<=?
                       AND coalesce(sum(units) FILTER(WHERE occurrence_id IS NOT NULL),0)+?<=?
                       AND coalesce(sum(units) FILTER(WHERE occurrence_id IS NOT DISTINCT FROM ?::uuid),0)+?<=?
                       FROM pulse_attempt WHERE scope=? AND attempted_at>now()-interval '744 hours'""",
                    Boolean::class.java, charge, config.billing, charge, config.daily, operation, charge, config.perEndpoint,
                    if (id == null) 0 else charge, config.background, id, charge, if (id == null) config.manual else config.perFlight, config.scope)
                if (allowed == true) jdbc.update(
                    "INSERT INTO pulse_attempt(scope,operation,occurrence_id,units) VALUES(?,?,?,?)",
                    config.scope, operation, id, charge)
                allowed
            } == true
        } catch (_: org.springframework.dao.DataAccessException) {
            false
        } catch (_: org.springframework.transaction.TransactionException) {
            false
        }
    }
}
