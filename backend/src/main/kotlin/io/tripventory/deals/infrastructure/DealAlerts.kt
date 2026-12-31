package io.tripventory.deals.infrastructure

import io.tripventory.shared.deals.Deal
import io.tripventory.shared.deals.DealHistory
import io.tripventory.shared.deals.DealPreferences
import io.tripventory.shared.deals.RadarPolicy
import kotlinx.serialization.json.Json
import org.springframework.context.annotation.Profile
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.ZoneId
import java.util.UUID
import kotlin.time.Instant

fun matchesAlert(offer: Deal, prefs: DealPreferences, history: DealHistory, policy: RadarPolicy,
    zone: String?, now: Instant): Boolean {
    if (!prefs.valid() || !prefs.alerts || policy.paused || policy.observeOnly || zone == null) return false
    val localHour = runCatching { java.time.Instant.ofEpochMilli(now.toEpochMilliseconds()).atZone(ZoneId.of(zone)).hour }
        .getOrNull() ?: return false
    val quiet = if (prefs.quietStart > prefs.quietEnd) localHour >= prefs.quietStart || localHour < prefs.quietEnd
        else localHour in prefs.quietStart until prefs.quietEnd
    if (quiet || offer.source in policy.disabled) return false
    val filter = prefs.filter?.atRate(io.tripventory.shared.deals.DealFx.PLN) ?: return false
    val threshold = policy.limits[offer.region] ?: return false
    val amount = offer.price(filter.wdc) ?: return false
    if (amount > (if (offer.roundTrip) threshold.rt else threshold.ow)) return false
    return filter.select(listOf(offer), now, history.copy(hidden = history.hidden + prefs.hidden)).isNotEmpty()
}

/** Test-only delivery ledger. Nothing in this service opens a network connection. */
@Service
@Profile("local")
class DealTestChannel(private val jdbc: JdbcTemplate, private val radar: DealRadar) {
    @Transactional
    fun deliver(user: UUID, variant: UUID, history: DealHistory): Boolean {
        val settings = jdbc.query("SELECT settings_json FROM user_traveller_settings WHERE user_id=? FOR UPDATE",
            { rs, _ -> rs.getString(1) },user).singleOrNull() ?: return false
        val profile = Json { ignoreUnknownKeys = true }.decodeFromString<io.tripventory.shared.countryprofile.TravellerSettingsDto>(settings)
        val offer = jdbc.query(
            """SELECT itinerary::text FROM deal_variant v JOIN deal_lead l ON l.id=v.lead_id
               WHERE v.id=? AND test AND state='PUBLISHED' AND NOT withdrawn AND verified_at<=now()
               AND rights_until>now() AND expires_at>now() AND publish_until>now() AND link_checked_until>now()
               FOR SHARE""",{ rs, _ -> Json.decodeFromString<Deal>(rs.getString(1)) },variant).singleOrNull() ?: return false
        if (!matchesAlert(offer, profile.dealPreferences, history, radar.policy(), profile.homeTimeZoneId,
                kotlin.time.Clock.System.now())) return false
        val hours = if (profile.dealPreferences.digest) 24 else 3
        return jdbc.update(
            """INSERT INTO deal_delivery(user_id,variant_id,channel)
               SELECT ?,?,'TEST' WHERE NOT EXISTS (SELECT 1 FROM deal_delivery WHERE user_id=?
               AND delivered_at > now() - (? * interval '1 hour')) ON CONFLICT DO NOTHING""",
            user,variant,user,hours) == 1
    }
}
