package io.tripventory.deals.infrastructure

import io.tripventory.shared.deals.*
import kotlinx.serialization.json.Json
import org.springframework.jdbc.core.JdbcTemplate
import java.net.URI
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/** Provider identity is independent of operating carrier. No browser-supplied host grants. */
internal fun linkAllowed(offer: Deal, test: Boolean): Boolean {
    val host = when (offer.source) {
        "Ryanair" -> "www.ryanair.com"
        "Wizz Air" -> "wizzair.com"
        "Rainbow" -> "r.pl"
        "Fixture" -> if (test) "example.invalid" else return false
        else -> return false
    }
    val link = runCatching { URI(offer.bookingUrl ?: return false) }.getOrNull() ?: return false
    return link.scheme == "https" && link.rawAuthority == host && link.query == null && link.fragment == null &&
        link.rawPath.matches(Regex("/[a-zA-Z0-9/_-]{0,300}")) && !link.rawPath.startsWith("//")
}

internal fun dependencies(origin: String, provider: String): Set<String> = buildSet {
    add(provider)
    if (origin == "TASKS") add("Gemini Apps") else {
        add(origin)
        add("API.SH")
    }
    if (provider in setOf("Ryanair","Wizz Air")) add("API.SH")
}

/** A snapshot for one read/transaction only. Never cache rights between requests. */
internal class Publication(private val jdbc: JdbcTemplate, private val policy: RadarPolicy,
    private val test: Boolean, private val now: Instant = Instant.now()) {
    private val instant = kotlin.time.Instant.parse(now.toString())
    private val grants = jdbc.query(
        """SELECT source,until_at,ttl_seconds FROM deal_grant
           WHERE retrieval AND commercial AND history AND prices AND links AND checked_at<=? AND until_at>?""",
        { rs, _ -> rs.getString(1) to (rs.getTimestamp(2).toInstant() to rs.getLong(3)) },
        now.atOffset(ZoneOffset.UTC),now.atOffset(ZoneOffset.UTC)).toMap()

    fun deadline(origin: String, offer: Deal): Instant? {
        if (!linkAllowed(offer,test) || !offer.eligible(instant)) return null
        val checked = Instant.parse(offer.checked)
        var until = minOf(checked.plusSeconds(3600),Instant.parse(offer.expires))
        for (source in dependencies(origin,offer.source)) {
            if (source in policy.disabled) return null
            val grant = grants[source] ?: return null
            until = minOf(until,grant.first,checked.plusSeconds(grant.second))
        }
        return until.takeIf { it > now }
    }

    /** Keyset scan. The caller limits only qualified, merged offers. */
    fun rows(lead: UUID? = null, variant: UUID? = null, manual: Boolean = false,
             after: String = "", limit: Int = 501): List<Deal> {
        val result = linkedMapOf<String,Deal>()
        var cursor = after
        var last = ""
        val stamp = now.atOffset(ZoneOffset.UTC)
        do {
            val chunk = jdbc.query(
                """SELECT itinerary::text,l.source,v.provider,v.id::text,v.itinerary->>'id',
                   least(l.expires_at,v.rights_until,v.link_checked_until,
                     CASE WHEN ? THEN l.expires_at ELSE v.publish_until END) AS cutoff
                   FROM deal_variant v JOIN deal_lead l ON v.lead_id=l.id
                   WHERE l.test=? AND $retainedLead AND (?::uuid IS NULL OR l.id=?) AND (?::uuid IS NULL OR v.id=?)
                   AND (v.itinerary->>'id',v.id::text) > (?,?)
                   AND (NOT ? OR NOT EXISTS (SELECT 1 FROM deal_variant newer
                       WHERE newer.lead_id=v.lead_id AND newer.itinerary->>'id'=v.itinerary->>'id'
                       AND (newer.itinerary->>'club' IS NOT NULL)=(v.itinerary->>'club' IS NOT NULL)
                       AND newer.verified_at>v.verified_at))
                   AND (? OR (NOT v.withdrawn AND l.state='PUBLISHED' AND v.publish_until>?))
                   AND l.expires_at>? AND v.rights_until>? AND v.link_checked_until>? AND v.verified_at<=?
                   ORDER BY v.itinerary->>'id',v.id::text LIMIT 256""",
                { rs,_ -> listOf(rs.getString(1),rs.getString(2),rs.getString(3).orEmpty(),rs.getString(4),
                    rs.getTimestamp(6).toInstant().toString(),rs.getString(5)) },
                manual,test,lead,lead,variant,variant,cursor,last,manual,manual,stamp,stamp,stamp,stamp,stamp)
            for (record in chunk) {
                val (raw,origin,provider,id,end) = record
                cursor = record[5]
                last = id
                val row = runCatching { Json.decodeFromString<Deal>(raw) }.getOrNull() ?: continue
                if (row.id <= after || !row.eligible(instant)) continue
                val demo = test && origin == "DEMO" && row.source == "DEMO"
                val qualified = if (demo) row else row.qualifyingFares(policy) ?: continue
                if (!demo && provider != row.source) continue
                val validity = if (demo) Instant.parse(row.expires) else deadline(origin,row) ?: continue
                val expires = minOf(Instant.parse(end),validity,now.plusSeconds(60)).toString()
                val next = qualified.copy(expires=expires,clubEvidence=null)
                val previous = result[row.id]
                if (previous == null) result[row.id] = next
                else if (!demo) result[row.id] = mergeFares(previous,next)
                if (result.size >= limit) return result.values.toList()
            }
        } while (chunk.size == 256)
        return result.values.toList()
    }
}

/** Only validated single-fare receipts with the same itinerary fingerprint reach this projection. */
internal fun mergeFares(first: Deal, second: Deal): Deal {
    val candidates = listOf(first,second)
    val standard = candidates.filter { it.regular != null }.minByOrNull { it.regular!! }
    val member = candidates.filter { it.club != null }.minByOrNull { it.club!! }?.forMember(true)
    if (standard == null) return requireNotNull(member)
    if (member == null || member.club!! >= standard.regular!!) return standard.copy(club=null,clubEvidence=null)
    return standard.copy(club=member.club,
        clubEvidence=ClubEvidence(member.source,requireNotNull(member.bookingUrl),member.checked,member.genericLink),
        expires=minOf(Instant.parse(standard.expires),Instant.parse(member.expires)).toString())
}
