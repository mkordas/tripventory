package io.tripventory.deals.infrastructure

import io.tripventory.shared.deals.Deal
import io.tripventory.shared.deals.qualifyingFares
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
    fun confirm(input: CheckedItinerary, test: Boolean, membership: Boolean? = null): Boolean {
        val now = clock.instant()
        val offer = input.offer
        val checked = Instant.parse(offer.checked)
        if (!offer.eligible(kotlin.time.Instant.fromEpochMilliseconds(now.toEpochMilli())) ||
            input.adults != 1 || !input.economy || !input.feesIncluded || !input.available || !input.redirectFree ||
            checked < now.minusSeconds(3600) || input.checkedUntil <= now) return false
        jdbc.queryForList("SELECT pg_advisory_xact_lock(1291,2)")
        val policy = radar.policy()
        val row = jdbc.queryForList("""SELECT l.*,p.fare FROM deal_lead l JOIN deal_price p ON l.id=p.lead_id
            WHERE l.id=? AND test=? AND state IN ('REVIEW','VERIFY','PUBLISHED') AND expires_at>? FOR UPDATE""",
            input.lead,test,now.atOffset(ZoneOffset.UTC)).singleOrNull() ?: return false
        if (row["origin"] != offer.origin || row["destination"] != offer.destination || row["region"] != offer.region ||
            row["departure"].toString() != offer.outbound.first().localStart.date.toString() ||
            row["return_date"]?.toString() != offer.inbound.firstOrNull()?.localStart?.date?.toString() ||
            (row["country_iso2"] != null && row["country_iso2"] != offer.country) ||
            (row["carrier"] != null && row["carrier"] != offer.outbound.first().carrier) ||
            (row["stops"] != null && row["stops"] != offer.stops) ||
            (row["bag_kg"] != null && row["bag_kg"] != offer.bagKg) ||
            (row["self_transfer"] != null && row["self_transfer"] != offer.selfTransfer) ||
            (row["charter"] != null && row["charter"] != offer.charter)) return false
        val club = membership ?: (row["fare"] == "WDC")
        val price = (if (club) offer.club else offer.regular) ?: return false
        val deadline = minOf(input.checkedUntil, Publication(jdbc,policy,test,now)
            .deadline(row["source"] as String, offer) ?: return false)
        val allowed = URI(offer.bookingUrl!!).host
        val id = UUID.randomUUID()
        val limit = deadline.atOffset(ZoneOffset.UTC)
        val time = checked.atOffset(ZoneOffset.UTC)
        val canonical = fingerprint(input)
        val prior = jdbc.query("""SELECT itinerary::text FROM deal_variant WHERE lead_id=? AND fingerprint=?
            AND provider=? AND NOT withdrawn AND rights_until>? AND link_checked_until>? ORDER BY verified_at DESC LIMIT 1""",
            { rs,_ -> Json.decodeFromString<Deal>(rs.getString(1)) },input.lead,canonical,offer.source,
            now.atOffset(ZoneOffset.UTC),now.atOffset(ZoneOffset.UTC)).singleOrNull()
            ?.takeIf { it.bookingUrl==offer.bookingUrl && it.eligible(kotlin.time.Instant.parse(now.toString())) }
        val projected = offer.copy(regular=offer.regular ?: prior?.regular,club=offer.club ?: prior?.club,
            checked=prior?.let { minOf(Instant.parse(it.checked),checked).toString() } ?: offer.checked,
            id=UUID.nameUUIDFromBytes((canonical ?: "${input.lead}|${offer.outbound}|${offer.inbound}|${row["fare"]}|${offer.bagKg}|${offer.selfTransfer}").toByteArray()).toString(),
            expires=minOf(deadline,prior?.let { Instant.parse(it.expires) } ?: deadline).toString(),placeId=null,placeName=null,onwardKm=null)
        val publish = projected.qualifyingFares(policy) != null
        jdbc.update("UPDATE deal_variant SET withdrawn=true WHERE lead_id=? AND itinerary->>'id'=?",
            input.lead,projected.id)
        jdbc.update("""INSERT INTO deal_variant(id,lead_id,itinerary,verified_at,link_checked_until,rights_until,
            publish_until,provider,fingerprint,checked_link_host) VALUES (?,?,?::jsonb,?,?,?,?,?,?,?)""",
            id,input.lead,Json.encodeToString(projected),time,limit,limit,if (publish) limit else null,
            offer.source,canonical,allowed)
        jdbc.update("INSERT INTO deal_confirmation VALUES (?,?,'ITINERARY','PLN',?,?) ON CONFLICT DO NOTHING",
            input.lead,time,price,club)
        jdbc.update("UPDATE deal_lead SET state=?,revision=revision+1 WHERE id=?",if (publish || row["state"]=="PUBLISHED") "PUBLISHED" else "VERIFY",input.lead)
        jdbc.update("INSERT INTO deal_audit(action,lead_id,revision) SELECT 'CONFIRMED',id,revision FROM deal_lead WHERE id=?",input.lead)
        return true
    }
}
