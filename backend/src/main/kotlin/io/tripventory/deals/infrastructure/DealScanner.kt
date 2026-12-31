package io.tripventory.deals.infrastructure

import io.tripventory.deals.Scan
import io.tripventory.deals.discovery
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Instant
import java.util.UUID
import java.time.ZoneOffset

import kotlin.random.Random

internal fun Scan.provider() = when (path) {
    "skyscanner/v1/everywhere" -> "Skyscanner"
    "google-flights/v1/deals" -> "Google Flights"
    "kiwi/v1/deals" -> "Kiwi"
    "wizzair/v1/fares" -> "Wizz Air"
    "ryanair/v1/fares" -> "Ryanair"
    else -> error("Unsupported route")
}

internal fun retryDelaySeconds(status: Int, retryAfter: Long?, jitter: Long): Long {
    val backoff = when (status) { 429 -> 3600L; in 500..599 -> 900L; else -> 1800L }
    return maxOf(backoff, retryAfter?.coerceIn(0,604800) ?: 0) + jitter.coerceIn(0,60)
}

internal class ScanFailure(val status: Int, val retry: Long?) : RuntimeException()

/** Off unless the deployment has both the operator switch and independently checked free-only account evidence. */
@Component
@ConditionalOnProperty("tripventory.deals.scanner-enabled", havingValue = "true")
internal class DealScanner(
    private val jdbc: JdbcTemplate, private val radar: DealRadar, private val budget: DealBudget,
    private val clock: Clock, private val jobs: DealJobs, private val balances: List<FreeBalancePort>,
    @Value("\${tripventory.deals.api-key:}") private val key: String,
    @Value("\${tripventory.deals.replace-ow-with-kiwi:false}") private val kiwi: Boolean,
) {
    @Scheduled(cron = "0 0 * * * *", zone = "UTC")
    fun tick() { start(clock.instant().epochSecond/3600) }

    fun start(hour: Long): String {
        val at = clock.instant()
        require(hour == at.epochSecond/3600)
        val token = UUID.randomUUID()
        val claimed = jdbc.update("""INSERT INTO deal_slot(hour_utc,lease,retry_at) VALUES (?,?,now()+interval '10 minutes')
            ON CONFLICT(hour_utc) DO UPDATE SET lease=excluded.lease,retry_at=excluded.retry_at
            WHERE deal_slot.outcome='RUNNING' AND deal_slot.retry_at<now()""",hour,token)
        if (claimed==0) return "DUPLICATE"
        val policy = radar.policy()
        val outcome = when {
            policy.paused -> "PAUSED"
            "API.SH" in policy.disabled -> "DISABLED"
            key.isBlank() -> "NO_KEY"
            balances.size != 1 -> "NO_FREE_BALANCE_READER"
            else -> {
                val slots = discovery(at,kiwi)
                val success = slots.map { run(it,at) }.count { it }
                if (policy.verification>0) jobs.drain(false) { scan,id -> run(scan,at,id) }
                if (success==slots.size) "OK" else "PARTIAL_OR_BLOCKED"
            }
        }
        if (!policy.paused) jobs.drain(false)
        jdbc.update("UPDATE deal_slot SET outcome=?,updated_at=now() WHERE lease=?",outcome,token)
        return outcome
    }

    fun run(scan: Scan, at: Instant, lead: UUID? = null): Boolean {
        val policy = radar.policy()
        val provider = scan.provider()
        if (policy.paused || "API.SH" in policy.disabled || provider in policy.disabled || key.isBlank()) return false
        val origin = scan.params["origin"] ?: scan.params["from"] ?: return false
        if (origin !in io.tripventory.shared.deals.pilotOrigins) return false
        val reader = balances.singleOrNull() ?: return false
        reader.let { port ->
            val snapshot = runCatching { port.read() }.getOrNull() ?: return false
            if (snapshot.remaining !in 0..1000 || !snapshot.hardCap || snapshot.observed !in at.minusSeconds(300)..clock.instant()) return false
            jdbc.update("""UPDATE deal_budget SET remaining=?,confirmed_at=? WHERE period_start=? AND reset_at=?
                AND hard_free_cap AND (confirmed_at IS NULL OR confirmed_at<?)""",snapshot.remaining,
                snapshot.observed.atOffset(ZoneOffset.UTC),snapshot.start.atOffset(ZoneOffset.UTC),
                snapshot.end.atOffset(ZoneOffset.UTC),snapshot.observed.atOffset(ZoneOffset.UTC))
        }
        val evidence = jdbc.queryForList(
            """SELECT b.period_start,b.remaining,m.max_cost FROM deal_budget b JOIN deal_method m ON m.path=?
               WHERE NOT b.paused AND b.hard_free_cap AND b.remaining IS NOT NULL AND b.period_start<=now()
               AND b.reset_at>now()+interval '2 minutes' AND m.confirmed_until>now()+interval '2 minutes'
               AND b.confirmed_at BETWEEN now()-interval '5 minutes' AND now()
               AND (b.retry_at IS NULL OR b.retry_at<=now())""", scan.path).singleOrNull() ?: return false
        val period = (evidence["period_start"] as java.sql.Timestamp).toInstant().atOffset(ZoneOffset.UTC)
        val remaining = evidence["remaining"] as Int
        val maximum = evidence["max_cost"] as Int
        val expiry = jdbc.query(
            """SELECT least(until_at,now()+ttl_seconds*interval '1 second') FROM deal_grant
               WHERE source IN ('API.SH',?) AND retrieval AND commercial AND history AND checked_at<=now()
               AND until_at>now()+interval '2 minutes'""",
            { rs, _ -> rs.getTimestamp(1).toInstant() },provider)
        if (expiry.size != 2 || expiry.min() <= at.plusSeconds(60)) return false
        val hints = try {
            ApiSh(budget,key).execute(scan,period,maximum,remaining,true)
        } catch (_: NoReservation) {
            return false
        } catch (failure: Exception) {
            val status = (failure as? ScanFailure)?.status ?: 0
            val delay = retryDelaySeconds(status,(failure as? ScanFailure)?.retry,Random.nextLong(61))
            jdbc.update("""UPDATE deal_budget SET retry_at=now()+?*interval '1 second',
                paused=paused OR ? WHERE period_start=?""",delay,status in setOf(0,401,402,403),period)
            jdbc.update("UPDATE deal_run SET outcome=? WHERE slot=?",if (failure is SchemaChanged) "SCHEMA" else if (status == 0) "UNKNOWN" else "HTTP_$status",scan.slot)
            if (failure is InterruptedException) Thread.currentThread().interrupt()
            return false
        }
        if (lead==null) {
            jobs.ingest(scan,hints,expiry.min(),false)
            return true
        }
        val match = hints.firstOrNull { it.departure?.toString()==scan.params["date_from"] } ?: return false
        jdbc.update("""INSERT INTO deal_confirmation(lead_id,checked_at,kind,currency,amount_minor,club)
            VALUES (?,now(),'CALENDAR',?,NULL,?) ON CONFLICT DO NOTHING""",lead,match.currency,match.club)
        return true
    }
}

internal data class FreeBalance(val remaining: Int,val hardCap: Boolean,val observed: Instant,
    val start: Instant,val end: Instant)
internal fun interface FreeBalancePort { fun read(): FreeBalance? }

@org.springframework.web.bind.annotation.RestController
@ConditionalOnProperty("tripventory.deals.scanner-enabled", havingValue = "true")
internal class DealWake(private val scanner: DealScanner) {
    @org.springframework.web.bind.annotation.PostMapping("/api/internal/deals/slots/{hour}")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('SCOPE_tripventory.catalogue.write')")
    fun run(@org.springframework.web.bind.annotation.PathVariable hour: Long) = scanner.start(hour)
}

// Source permissions can be shortened or withdrawn after ingestion.
internal const val retainedLead = """(l.test OR (
    SELECT count(*) FROM deal_grant g WHERE
    ((l.source='TASKS' AND g.source='Gemini Apps') OR (l.source<>'TASKS' AND g.source IN ('API.SH',l.source)))
    AND g.retrieval AND g.commercial AND g.history AND g.checked_at<=now() AND g.until_at>now()
    AND l.observed_at + g.ttl_seconds*interval '1 second'>now()
    )=CASE WHEN l.source='TASKS' THEN 1 ELSE 2 END)"""

@Component
internal class DealExpiry(private val jdbc: JdbcTemplate) {
    @Scheduled(fixedDelay = 60000)
    @org.springframework.transaction.annotation.Transactional
    fun clean() {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(1291,2)")
        jdbc.update("""DELETE FROM deal_hint h WHERE expires_at<=now() OR (NOT test AND
            (SELECT count(*) FROM deal_grant g WHERE g.source IN ('API.SH',h.provider)
            AND g.retrieval AND g.history AND g.commercial AND g.checked_at<=now() AND g.until_at>now()
            AND h.fetched_at+g.ttl_seconds*interval '1 second'>now())<>2)""")
        jdbc.update("""DELETE FROM deal_variant v USING deal_lead l WHERE l.id=v.lead_id AND
            (v.rights_until<=now() OR (NOT l.test AND NOT $retainedLead) OR
            (NOT l.test AND (SELECT count(*) FROM deal_grant g WHERE
            (g.source=v.provider OR (v.provider IN ('Ryanair','Wizz Air') AND g.source='API.SH'))
            AND g.retrieval AND g.history AND g.commercial AND g.checked_at<=now() AND g.until_at>now()
            AND v.verified_at+g.ttl_seconds*interval '1 second'>now())
            <>CASE WHEN v.provider IN ('Ryanair','Wizz Air') THEN 2 ELSE 1 END))""")
        jdbc.update("""DELETE FROM deal_confirmation c USING deal_lead l WHERE c.lead_id=l.id AND
            ((c.kind='ITINERARY' AND NOT EXISTS (SELECT 1 FROM deal_variant v WHERE
                v.lead_id=l.id AND v.verified_at=c.checked_at AND (v.itinerary->>'club' IS NOT NULL)=c.club))
            OR (NOT l.test AND c.kind='CALENDAR' AND (SELECT count(*) FROM deal_grant g WHERE
                g.source IN ('API.SH',CASE l.carrier WHEN 'W6' THEN 'Wizz Air' ELSE 'Ryanair' END)
                AND g.retrieval AND g.history AND g.commercial AND g.checked_at<=now() AND g.until_at>now()
                AND c.checked_at+g.ttl_seconds*interval '1 second'>now())<>2))""")
        jdbc.update("DELETE FROM deal_lead l WHERE expires_at<=now() OR NOT $retainedLead")
        jdbc.update("DELETE FROM deal_receipt WHERE received_at<now()-interval '7 days'")
    }
}

internal class NoReservation : RuntimeException()
