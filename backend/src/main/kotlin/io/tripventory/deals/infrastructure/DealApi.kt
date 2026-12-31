package io.tripventory.deals.infrastructure

import io.tripventory.deals.Batch
import io.tripventory.deals.Research
import io.tripventory.deals.authentic
import io.tripventory.shared.deals.Deal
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
        if (batch.version != 1 || batch.results.size > 20 || batch.test != env.matchesProfiles("local")) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        }
        return transaction.execute { store(nonce, batch, request.getHeader("X-Deal-Time").toLong()) }!!
    }

    private fun store(nonce: String, batch: Batch, signedAt: Long): Map<String, Int> {
        // Serialize the short critical section across instances. Keep receipts past both skew windows.
        jdbc.queryForList("SELECT pg_advisory_xact_lock(1291, 1)")
        val now = Instant.now()
        if (signedAt !in now.epochSecond - 300..now.epochSecond + 300) throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        jdbc.update("DELETE FROM deal_receipt WHERE received_at < now() - interval '20 minutes'")
        if (jdbc.queryForObject("SELECT count(*) FROM deal_receipt WHERE received_at > now() - interval '1 minute'",
                Int::class.java)!! >= 12) throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS)
        if (jdbc.update("INSERT INTO deal_receipt(nonce) VALUES (?) ON CONFLICT DO NOTHING", UUID.fromString(nonce)) == 0) {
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
                   origin,destination,departure,return_date,region,link_host,test)
                   VALUES (?,'TASKS',?,?,?,1,?,?,?,?,?,?,?) ON CONFLICT (source,external_id) DO NOTHING""",
                id, lead.id, observed, observed.plusDays(1), lead.origin, lead.destination,
                LocalDate.parse(lead.departure), lead.returnDate?.let(LocalDate::parse), lead.region,
                URI(lead.url).host, batch.test,
            )
            if (inserted == 1) {
                jdbc.update("INSERT INTO deal_price VALUES (?,?,?,'PLN',?)", id, observed, lead.amountMinor, lead.fare)
                added++
            }
        }
        return mapOf("new" to added, "repeated" to batch.results.size - added - rejected, "rejected" to rejected)
    }
}

@RestController
@Profile("!local & !geonames-import")
@PreAuthorize("hasAuthority('SCOPE_tripventory.catalogue.write')")
class DealAdmin(private val jdbc: JdbcTemplate) {
    @GetMapping("/api/v1/admin/deals")
    fun review() = mapOf(
        "prompt" to Research.prompt(), "scanning" to false, "balance" to null,
        "leads" to jdbc.queryForList(
            """SELECT l.id, origin, destination, departure, return_date, region, link_host,
               amount_minor, currency, fare, l.observed_at, expires_at
               FROM deal_lead l JOIN deal_price p ON p.lead_id=l.id
               WHERE NOT test ORDER BY received_at DESC LIMIT 100"""
        ),
    )
}

@RestController
class DealFeed(private val jdbc: JdbcTemplate, private val env: Environment) {
    @GetMapping("/api/v1/deals", produces = ["application/json"])
    fun list(): String {
        val now = kotlin.time.Clock.System.now()
        val rows = jdbc.query(
            """SELECT itinerary::text, least(expires_at,rights_until,link_checked_until,publish_until,
                   now() + interval '60 seconds') AS cutoff FROM deal_variant v JOIN deal_lead l ON v.lead_id=l.id
               WHERE NOT withdrawn AND test=? AND verified_at <= now() AND expires_at > now()
               AND rights_until > now() AND link_checked_until > now() AND publish_until > now()
               ORDER BY publish_until DESC LIMIT 500""", { rs, _ ->
                val row = rs.getString(1)
                val cutoff = kotlin.time.Instant.parse(rs.getTimestamp(2).toInstant().toString())
                runCatching { Json.decodeFromString<Deal>(row) }.getOrNull()?.takeIf { it.eligible(now) }?.let {
                    it.copy(expires = minOf(kotlin.time.Instant.parse(it.expires), cutoff).toString())
                }
            }, env.matchesProfiles("local"),
        )
        // Use the shared wire contract without Jackson's computed properties.
        return Json.encodeToString(rows.filterNotNull())
    }
}
