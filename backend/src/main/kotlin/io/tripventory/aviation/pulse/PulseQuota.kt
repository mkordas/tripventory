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
    private val confirmed = ThreadLocal<String>()

    internal fun confirmSchedule(data: io.tripventory.shared.api.FlightDetailTimesDto) {
        val id = leg.get() ?: return
        if (!config.radarEnabled || data.radarMatch != "MATCH" || data.providerDepartureUtc == null || data.scheduledArrival == null) return
        val schedule = "${data.providerDepartureUtc}|${data.scheduledArrival}"
        // Record a correction even on a public cache hit, before the next import.
        // Confirm only a direct provider identity. Never follow a chain of approximate matches.
        jdbc.update("""INSERT INTO pulse_schedule_match(scope,occurrence_id,schedule)
            VALUES(?,?,hashtextextended(?,2)) ON CONFLICT(scope,occurrence_id,schedule)
            DO UPDATE SET matched_at=now()""", config.scope, id, schedule)
        confirmed.set(schedule)
    }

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
        return try { read() } finally { leg.remove(); confirmed.remove(); consent.remove(); automatic.remove() }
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
                val schedule = confirmed.get()
                // Cohort matching affects admission only. It never joins passengers or provider data.
                val related = if (id == null) emptyList() else jdbc.query(
                    """SELECT DISTINCT a.occurrence_id FROM pulse_attempt a JOIN pulse_occurrence o ON o.occurrence_id=?
                       WHERE a.scope=? AND a.attempted_at>now()-interval '744 hours'
                       AND a.schedule_group=hashtextextended(split_part(o.leg_key,'|',1)||'|'||
                           split_part(o.leg_key,'|',2)||'|'||split_part(o.leg_key,'|',3),1)
                       AND (EXISTS (SELECT 1 FROM pulse_schedule_match m
                           WHERE m.scope=a.scope AND m.occurrence_id=a.occurrence_id
                           AND m.schedule=hashtextextended(?,2) AND m.matched_at>now()-interval '744 hours') OR
                       (a.planned_out BETWEEN o.departure_at-interval '10 minutes' AND o.departure_at+interval '10 minutes'
                       AND a.planned_in BETWEEN o.arrival_at-interval '10 minutes' AND o.arrival_at+interval '10 minutes'))""",
                    { rs, _ -> rs.getObject(1, UUID::class.java) }, id, config.scope, schedule)
                val cohort = (related + listOfNotNull(id)).distinct().joinToString(",")
                if (radar && jdbc.queryForObject(
                    """SELECT count(*) FILTER(WHERE occurrence_id=ANY(string_to_array(?,',')::uuid[])) < ?
                       AND coalesce(sum(units),0)+?<=? FROM pulse_attempt
                       WHERE scope=? AND operation='RADAR' AND attempted_at>now()-interval '744 hours'""",
                    Boolean::class.java, cohort, if (automatic.get() == true) minOf(2, config.radarLimit) else config.radarLimit, charge, config.radarBudget, config.scope) != true
                ) return@execute false
                val allowed = jdbc.queryForObject(
                    """SELECT coalesce(sum(units),0)+?<=?
                       AND coalesce(sum(units) FILTER(WHERE attempted_at>now()-interval '24 hours'),0)+?<=?
                       AND coalesce(sum(units) FILTER(WHERE operation=?),0)+?<=?
                       AND coalesce(sum(units) FILTER(WHERE occurrence_id IS NOT NULL),0)+?<=?
                       AND coalesce(sum(units) FILTER(WHERE occurrence_id IS NOT DISTINCT FROM ?::uuid
                           OR occurrence_id=ANY(string_to_array(?,',')::uuid[])),0)+?<=?
                       FROM pulse_attempt WHERE scope=? AND attempted_at>now()-interval '744 hours'""",
                    Boolean::class.java, charge, config.billing, charge, config.daily, operation, charge, config.perEndpoint,
                    if (id == null) 0 else charge, config.background, id, cohort, charge, if (id == null) config.manual else config.perFlight, config.scope)
                if (allowed == true) jdbc.update(
                    """INSERT INTO pulse_attempt(scope,operation,occurrence_id,units,schedule_group,planned_out,planned_in)
                       SELECT ?,?,?,?,hashtextextended(split_part(o.leg_key,'|',1)||'|'||
                           split_part(o.leg_key,'|',2)||'|'||split_part(o.leg_key,'|',3),1),o.departure_at,o.arrival_at
                       FROM (SELECT 1) dummy LEFT JOIN pulse_occurrence o ON o.occurrence_id=?""",
                    config.scope, operation, id, charge, id)
                allowed
            } == true
        } catch (_: org.springframework.dao.DataAccessException) {
            false
        } catch (_: org.springframework.transaction.TransactionException) {
            false
        }
    }
}
