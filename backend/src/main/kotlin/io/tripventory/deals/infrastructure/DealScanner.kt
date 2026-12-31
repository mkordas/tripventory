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
    private val clock: Clock,
    @Value("\${tripventory.deals.api-key:}") private val key: String,
    @Value("\${tripventory.deals.replace-ow-with-kiwi:false}") private val kiwi: Boolean,
) {
    @Scheduled(cron = "0 0 * * * *", zone = "UTC")
    fun tick() {
        val at = clock.instant()
        jdbc.update("DELETE FROM deal_hint WHERE expires_at<=now()")
        if (key.isBlank()) return
        discovery(at, kiwi).forEach { run(it,at) }
        val rules = radar.policy()
        if (rules.paused || rules.verification == 0 || "Gemini Apps" in rules.disabled) return
        val candidates = jdbc.queryForList(
            """SELECT l.id,origin,destination,departure,carrier,region,amount_minor
               FROM deal_lead l JOIN deal_price p ON l.id=p.lead_id
               WHERE NOT test AND source='TASKS' AND EXISTS (SELECT 1 FROM deal_grant WHERE source='Gemini Apps'
                   AND retrieval AND history AND commercial AND checked_at<=now() AND until_at>now())
               AND state IN ('VERIFY','REVIEW') AND expires_at>now() AND departure>=current_date
               AND return_date IS NULL AND carrier IN ('FR','W6') AND currency='PLN' AND charter IS NOT TRUE
               AND coalesce(stops,0)=0 AND NOT EXISTS (SELECT 1 FROM deal_confirmation c WHERE c.lead_id=l.id)
               ORDER BY (state='VERIFY') DESC,amount_minor,received_at DESC LIMIT 50""")
        val lead = candidates.firstOrNull {
            (it["amount_minor"] as Long) <= (rules.limits[it["region"]]?.ow ?: 0L)
        } ?: return
        val checks = verification(lead["origin"] as String,lead["destination"] as String,
            (lead["departure"] as java.sql.Date).toLocalDate(), lead["carrier"] == "W6")
        checks.forEach { run(it.copy(slot=it.slot + "-" + at.epochSecond/3600),at,lead["id"] as UUID) }
    }

    fun run(scan: Scan, at: Instant, lead: UUID? = null) {
        val policy = radar.policy()
        val provider = scan.provider()
        if (policy.paused || provider in policy.disabled || key.isBlank()) return
        val origin = scan.params["origin"] ?: scan.params["from"] ?: return
        if (origin !in io.tripventory.shared.deals.pilotOrigins) return
        val evidence = jdbc.queryForList(
            """SELECT b.period_start,b.remaining,m.max_cost FROM deal_budget b JOIN deal_method m ON m.path=?
               WHERE NOT b.paused AND b.hard_free_cap AND b.remaining IS NOT NULL AND b.period_start<=now()
               AND b.reset_at>now()+interval '2 minutes' AND m.confirmed_until>now()+interval '2 minutes'
               AND b.confirmed_at BETWEEN now()-interval '5 minutes' AND now()
               AND (b.retry_at IS NULL OR b.retry_at<=now())""", scan.path).singleOrNull() ?: return
        val period = (evidence["period_start"] as java.sql.Timestamp).toInstant().atOffset(ZoneOffset.UTC)
        val remaining = evidence["remaining"] as Int
        val maximum = evidence["max_cost"] as Int
        val expiry = jdbc.query(
            """SELECT least(until_at,now()+ttl_seconds*interval '1 second') FROM deal_grant
               WHERE source IN ('API.SH',?) AND retrieval AND commercial AND history AND checked_at<=now()
               AND until_at>now()+interval '2 minutes'""",
            { rs, _ -> rs.getTimestamp(1).toInstant() },provider)
        if (expiry.size != 2 || expiry.min() <= at.plusSeconds(60)) return
        val hints = try {
            ApiSh(budget,key).execute(scan,period,maximum,remaining,true)
        } catch (_: NoReservation) {
            return
        } catch (failure: Exception) {
            val status = (failure as? ScanFailure)?.status ?: 0
            val delay = retryDelaySeconds(status,(failure as? ScanFailure)?.retry,Random.nextLong(61))
            jdbc.update("""UPDATE deal_budget SET retry_at=now()+?*interval '1 second',
                paused=paused OR ? WHERE period_start=?""",delay,status in setOf(401,402,403),period)
            jdbc.update("UPDATE deal_run SET outcome=? WHERE slot=?",if (status == 0) "UNKNOWN" else "HTTP_$status",scan.slot)
            if (failure is InterruptedException) Thread.currentThread().interrupt()
            return
        }
        val today = at.atZone(java.time.ZoneId.of("Europe/Warsaw")).toLocalDate()
        hints.take(500).forEachIndexed { index, hint ->
            if (hint.destination.length !in 2..100 || hint.departure?.let { it !in today..today.plusDays(365) } == true ||
                hint.returnDate?.let { it !in (hint.departure ?: today)..today.plusDays(365) } == true) return@forEachIndexed
            if (lead != null && hint.departure?.toString() == scan.params["date_from"]) {
                jdbc.update("""INSERT INTO deal_confirmation(lead_id,checked_at,kind,currency,amount_minor,club)
                    VALUES (?,now(),'CALENDAR',?,NULL,?) ON CONFLICT DO NOTHING""",
                    lead,hint.currency,hint.club)
            }
            jdbc.update("""INSERT INTO deal_hint(slot,position,origin,target,provider,departure,return_date,
                currency,minor,club,expires_at) VALUES (?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING""",
                scan.slot,index,origin,hint.destination,provider,hint.departure,hint.returnDate,hint.currency,
                hint.minor,hint.club,expiry.min().atOffset(ZoneOffset.UTC))
        }
    }
}

internal class NoReservation : RuntimeException()
