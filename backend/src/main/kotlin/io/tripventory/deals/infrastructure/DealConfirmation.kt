package io.tripventory.deals.infrastructure

import io.tripventory.shared.deals.Deal
import kotlinx.serialization.json.Json
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.net.URI
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/** Accepted only from trusted provider adapters, never from Tasks or from a browser. */
internal data class CheckedItinerary(
    val lead: UUID, val offer: Deal, val adults: Int, val economy: Boolean, val feesIncluded: Boolean,
    val available: Boolean, val checkedUntil: Instant, val redirectFree: Boolean,
    val flightNumbers: List<String>,
)

internal fun fingerprint(input: CheckedItinerary): String? {
    val row = input.offer
    val legs = row.outbound + row.inbound
    if (row.bagKg == null || row.selfTransfer == null || input.flightNumbers.size != legs.size ||
        input.flightNumbers.any { !it.matches(Regex("[A-Z0-9]{2}[0-9]{1,4}[A-Z]?")) }) return null
    return listOf(row.origin,row.destination,row.roundTrip,row.charter,row.bagKg,row.selfTransfer,
        input.adults,input.economy,legs.mapIndexed { i, leg ->
            listOf(leg.from,leg.to,leg.departure,leg.arrival,leg.carrier,input.flightNumbers[i]).joinToString("/")
        }.joinToString(",")).joinToString("|")
}

@Service
internal class DealConfirmation(private val jdbc: JdbcTemplate, private val radar: DealRadar, private val clock: Clock) {
    @Transactional
    fun confirm(input: CheckedItinerary, test: Boolean): Boolean {
        val now = clock.instant()
        val offer = input.offer
        val checked = Instant.parse(offer.checked)
        if (!offer.eligible(kotlin.time.Instant.fromEpochMilliseconds(now.toEpochMilli())) ||
            input.adults != 1 || !input.economy || !input.feesIncluded || !input.available || !input.redirectFree ||
            checked < now.minusSeconds(3600) || input.checkedUntil <= now || offer.source !in setOf("Ryanair","Wizz Air","Rainbow")) return false
        val link = URI(offer.bookingUrl ?: return false)
        val allowed = when (offer.source) {
            "Ryanair" -> "www.ryanair.com"
            "Wizz Air" -> "wizzair.com"
            else -> "r.pl"
        }
        if (link.scheme != "https" || link.rawAuthority != allowed || link.query != null || link.fragment != null ||
            !link.rawPath.matches(Regex("/[a-zA-Z0-9/_-]{0,300}"))) return false
        val grants = if (offer.source == "Rainbow") listOf("Rainbow") else listOf("API.SH",offer.source)
        val expiry = grants.map { provider ->
            jdbc.query("""SELECT least(until_at,now()+ttl_seconds*interval '1 second') FROM deal_grant
                WHERE source=? AND retrieval AND commercial AND history AND prices AND links
                AND checked_at<=now() AND until_at>now() FOR SHARE""",
                { rs,_ -> rs.getTimestamp(1).toInstant() },provider).singleOrNull() ?: return false
        }.min()
        val deadline = minOf(expiry,input.checkedUntil,Instant.parse(offer.expires),checked.plusSeconds(3600))
        if (deadline <= now) return false
        val row = jdbc.queryForList("""SELECT l.*,p.fare FROM deal_lead l JOIN deal_price p ON l.id=p.lead_id
            WHERE l.id=? AND test=? AND state IN ('REVIEW','VERIFY') AND expires_at>now() FOR UPDATE""",
            input.lead,test).singleOrNull() ?: return false
        if (row["origin"] != offer.origin || row["destination"] != offer.destination || row["region"] != offer.region ||
            row["departure"].toString() != offer.outbound.first().localStart.date.toString() ||
            row["return_date"]?.toString() != offer.inbound.firstOrNull()?.localStart?.date?.toString() ||
            (row["country_iso2"] != null && row["country_iso2"] != offer.country) ||
            (row["charter"] != null && row["charter"] != offer.charter)) return false
        val club = row["fare"] == "WDC"
        val price = (if (club) offer.club else offer.regular) ?: return false
        val policy = radar.policy()
        val threshold = policy.limits[offer.region] ?: return false
        val publish = !policy.paused && !policy.observeOnly && offer.source !in policy.disabled &&
            price <= (if (offer.roundTrip) threshold.rt else threshold.ow)
        val id = UUID.randomUUID()
        val limit = deadline.atOffset(ZoneOffset.UTC)
        val time = checked.atOffset(ZoneOffset.UTC)
        val canonical = fingerprint(input)
        val projected = offer.copy(id=canonical?.let { UUID.nameUUIDFromBytes(it.toByteArray()).toString() } ?: id.toString(),
            expires=deadline.toString(),placeId=null,placeName=null,onwardKm=null)
        jdbc.update("""INSERT INTO deal_variant(id,lead_id,itinerary,verified_at,link_checked_until,rights_until,
            publish_until,provider,fingerprint,checked_link_host) VALUES (?,?,?::jsonb,?,?,?,?,?,?,?)""",
            id,input.lead,Json.encodeToString(projected),time,limit,limit,if (publish) limit else null,
            offer.source,canonical,allowed)
        jdbc.update("INSERT INTO deal_confirmation VALUES (?,?,'ITINERARY','PLN',?,?) ON CONFLICT DO NOTHING",
            input.lead,time,price,club)
        jdbc.update("UPDATE deal_lead SET state=?,revision=revision+1 WHERE id=?",if (publish) "PUBLISHED" else "VERIFY",input.lead)
        jdbc.update("INSERT INTO deal_audit(action,lead_id,revision) SELECT 'CONFIRMED',id,revision FROM deal_lead WHERE id=?",input.lead)
        return true
    }
}
