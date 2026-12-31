package io.tripventory.deals.infrastructure

import io.tripventory.deals.Batch
import io.tripventory.deals.Research
import io.tripventory.deals.authentic
import io.tripventory.shared.deals.Deal
import io.tripventory.shared.deals.DealLeg
import java.time.ZoneId
import jakarta.servlet.http.HttpServletRequest
import kotlinx.serialization.json.Json
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Profile
import org.springframework.core.env.Environment
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@RestController
class DealIngress(
    private val jdbc: JdbcTemplate,
    private val env: Environment,
    private val transaction: TransactionTemplate,
    @Value("\${tripventory.deals.ingest-secret:}") private val secret: String,
) {
    @PostMapping("/api/internal/deals/observations", consumes = ["application/json"])
    fun accept(request: HttpServletRequest): Map<String, Int> {
        if (secret.isBlank()) throw ResponseStatusException(HttpStatus.NOT_FOUND)
        val body = request.inputStream.readNBytes(32769)
        if (body.size > 32768) throw ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE)
        val now = Instant.now()
        val nonce = request.getHeader("X-Deal-Nonce").orEmpty()
        if (!authentic(secret, request.getHeader("X-Deal-Time").orEmpty(), nonce, body,
                request.getHeader("X-Deal-Signature").orEmpty(), now)) {
            throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        }
        val batch = runCatching { Json.decodeFromString<Batch>(body.decodeToString(throwOnInvalidSequence = true)) }
            .getOrNull() ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        if (batch.version != 1 || batch.ruleVersion < 1 ||
            batch.status !in setOf("OK","NONE","NO_ACCESS") || (batch.status == "OK") != batch.results.isNotEmpty() || batch.results.size > 20 || batch.test != env.matchesProfiles("local")) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        }
        return transaction.execute { store(nonce, batch, request.getHeader("X-Deal-Time").toLong()) }!!
    }

    private fun store(nonce: String, batch: Batch, signedAt: Long): Map<String, Int> {
        // Serialize the short critical section across instances. Keep receipts past both skew windows.
        jdbc.queryForList("SELECT pg_advisory_xact_lock(1291, 1)")
        val now = Instant.now()
        if (signedAt !in now.epochSecond - 300..now.epochSecond + 300) throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        if (!batch.test) {
            val policy = DealRadar(jdbc).policy()
            val allowed = jdbc.queryForObject("""SELECT count(*) FROM deal_grant
                WHERE source='Gemini Apps' AND retrieval AND commercial AND history
                AND checked_at<=now() AND until_at>=now()+interval '1 day' AND ttl_seconds=86400""", Int::class.java)
            if (policy.paused || "Gemini Apps" in policy.disabled || allowed != 1) {
                throw ResponseStatusException(HttpStatus.FORBIDDEN)
            }
        }
        jdbc.update("DELETE FROM deal_receipt WHERE received_at < now() - interval '20 minutes'")
        if (jdbc.queryForObject("SELECT count(*) FROM deal_receipt WHERE received_at > now() - interval '1 minute'",
                Int::class.java)!! >= 12) throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS)
        if (jdbc.update("INSERT INTO deal_receipt(nonce,outcome) VALUES (?,?) ON CONFLICT DO NOTHING", UUID.fromString(nonce),batch.status) == 0) {
            throw ResponseStatusException(HttpStatus.CONFLICT)
        }
        var added = 0
        var rejected = 0
        for (lead in batch.results) {
            if (!lead.valid(now)) {
                rejected++
                continue
            }
            val id = UUID.randomUUID()
            val observed = OffsetDateTime.parse(lead.observed)
            val inserted = jdbc.update(
                """INSERT INTO deal_lead(id,source,external_id,observed_at,expires_at,rule_version,
                   origin,destination,departure,return_date,region,link_host,test,country_iso2,carrier,charter,stops,self_transfer,bag_kg,published_at)
                   VALUES (?,'TASKS',?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT (source,external_id) DO NOTHING""",
                id, lead.id, observed, observed.plusDays(1), batch.ruleVersion, lead.origin, lead.destination,
                LocalDate.parse(lead.departure), lead.returnDate?.let(LocalDate::parse), lead.region,
                URI(lead.url).host, batch.test, lead.countryIso2,lead.carrier,lead.charter,
                lead.stops,lead.selfTransfer,lead.baggage,lead.publishedAt?.let(OffsetDateTime::parse),
            )
            if (inserted == 1) {
                jdbc.update("INSERT INTO deal_price VALUES (?,?,?,'PLN',?)", id, observed, lead.amountMinor, lead.fare)
                added++
            }
        }
        return mapOf("new" to added, "repeated" to batch.results.size - added - rejected, "rejected" to rejected)
    }
}

// Wasm lacks the IANA database. Keep named zones in storage, resolve each
// endpoint at its own instant for presentation (including flights across DST).
internal fun DealLeg.forDisplay(): DealLeg {
    fun zone(name: String, instant: String): String {
        val offset = ZoneId.of(name).rules.getOffset(Instant.parse(instant))
        return if (offset.totalSeconds == 0) "UTC" else "UTC${offset.id}"
    }
    return copy(fromZone = zone(fromZone, departure), toZone = zone(toZone, arrival))
}

@RestController
class DealFeed(private val jdbc: JdbcTemplate, private val env: Environment) {
    @GetMapping("/api/v1/deals", produces = ["application/json"])
    fun list(): String {
        val now = kotlin.time.Clock.System.now()
        val local = env.matchesProfiles("local")
        val policy = DealRadar(jdbc).policy()
        if (!local && (policy.paused || policy.observeOnly)) return "[]"
        val rows = jdbc.query(
            """SELECT itinerary::text, least(expires_at,rights_until,link_checked_until,publish_until,
                   now() + interval '60 seconds') AS cutoff, v.provider FROM deal_variant v JOIN deal_lead l ON v.lead_id=l.id
               WHERE NOT withdrawn AND l.state='PUBLISHED' AND test=? AND verified_at <= now() AND expires_at > now()
               AND rights_until > now() AND link_checked_until > now() AND publish_until > now()
               AND (l.test OR (v.provider IS NOT NULL AND verified_at>now()-interval '1 hour' AND
                 (SELECT count(*) FROM deal_grant g WHERE
                  (g.source=v.provider OR (v.provider<>'Rainbow' AND g.source='API.SH'))
                  AND g.checked_at<=now() AND g.until_at>now() AND g.prices AND g.links AND g.commercial
                  AND g.retrieval AND g.history)=CASE WHEN v.provider='Rainbow' THEN 1 ELSE 2 END))
               ORDER BY verified_at DESC LIMIT 500""", { rs, _ ->
                val row = rs.getString(1)
                val cutoff = kotlin.time.Instant.parse(rs.getTimestamp(2).toInstant().toString())
                runCatching { Json.decodeFromString<Deal>(row) }.getOrNull()?.takeIf {
                    it.eligible(now) && (local || rs.getString(3) !in policy.disabled)
                }?.let {
                    it.copy(
                        expires = minOf(kotlin.time.Instant.parse(it.expires), cutoff).toString(),
                        outbound = it.outbound.map(DealLeg::forDisplay),
                        inbound = it.inbound.map(DealLeg::forDisplay),
                    )
                }
            }, env.matchesProfiles("local"),
        )
        // Use the shared wire contract without Jackson's computed properties.
        return Json.encodeToString(rows.filterNotNull().distinctBy { it.id })
    }
}
