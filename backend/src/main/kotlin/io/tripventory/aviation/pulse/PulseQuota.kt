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
    private val consent = ThreadLocal<() -> Boolean>()
    val available get() = config.enabled &&
        environment.getProperty("tripventory.flight.aerodatabox.enabled", Boolean::class.java, false) &&
        !environment.getProperty("tripventory.flight.aerodatabox.journey-only", Boolean::class.java, false)

    // The existing client and cache are synchronous. Never propagate the marker to another request.
    internal fun <T> monitor(id: UUID, stillAllowed: () -> Boolean = { true }, read: () -> T): T {
        check(available && leg.get() == null)
        consent.set(stillAllowed)
        leg.set(id)
        return try { read() } finally { leg.remove(); consent.remove() }
    }

    /** Serialize across replicas for the billing account, committing even when the subsequent request times out. */
    fun reserve(operation: String, units: Int): Boolean {
        if (!config.monitoring) return leg.get() == null
        if (!available || units <= 0) return false
        val id = leg.get()
        return try {
            debit.execute {
                jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))", { _, _ -> true }, config.scope)
                if (id != null && consent.get()?.invoke() != true) return@execute false
                val allowed = jdbc.queryForObject(
                    """SELECT coalesce(sum(units),0)+?<=?
                       AND coalesce(sum(units) FILTER(WHERE attempted_at>now()-interval '24 hours'),0)+?<=?
                       AND coalesce(sum(units) FILTER(WHERE operation=?),0)+?<=?
                       AND coalesce(sum(units) FILTER(WHERE occurrence_id IS NOT NULL),0)+?<=?
                       AND coalesce(sum(units) FILTER(WHERE occurrence_id IS NOT DISTINCT FROM ?::uuid),0)+?<=?
                       FROM pulse_attempt WHERE scope=? AND attempted_at>now()-interval '744 hours'""",
                    Boolean::class.java, units, config.billing, units, config.daily, operation, units, config.perEndpoint,
                    if (id == null) 0 else units, config.background, id, units, if (id == null) config.manual else config.perFlight, config.scope)
                if (allowed == true) jdbc.update(
                    "INSERT INTO pulse_attempt(scope,operation,occurrence_id,units) VALUES(?,?,?,?)",
                    config.scope, operation, id, units)
                allowed
            } == true
        } catch (_: org.springframework.dao.DataAccessException) {
            false
        } catch (_: org.springframework.transaction.TransactionException) {
            false
        }
    }
}
