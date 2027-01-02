package io.tripventory.deals.infrastructure

import io.tripventory.shared.deals.Deal
import io.tripventory.calendar.disabledCalendarStatus
import io.tripventory.shared.deals.CalendarStatus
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

private object WorkDays {
    private val cache = java.util.concurrent.ConcurrentHashMap<String,io.tripventory.shared.deals.Holidays>()
    private fun load(name: String) = javaClass.getResourceAsStream("/workdays/$name.tsv")
        ?.bufferedReader()?.use { it.readText() }.orEmpty()
    fun read(key: String?) = if (key==null) io.tripventory.shared.deals.Holidays() else cache.computeIfAbsent(key) {
        io.tripventory.shared.deals.Holidays.read(it,load(it.take(2)),load("official"))
    }
}

fun matchesAlert(offer: Deal, prefs: DealPreferences, history: DealHistory, policy: RadarPolicy,
    zone: String?, now: Instant, calendar: CalendarStatus = CalendarStatus()): Boolean {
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
    if (!calendar.current(now) || !offer.eligible(now)) return false
    val index = if (prefs.availability != null || filter.wholeTrip || calendar.selected)
        io.tripventory.shared.deals.availabilityFor(listOf(offer),prefs.availability ?: io.tripventory.shared.deals.Availability(),
                WorkDays.read(prefs.availability?.schedule?.market),calendar=calendar,now=now)
            ?: return false
    else null
    if (calendar.selected) {
        val window = calendar.window ?: return false
        val trip = index?.evaluate(offer)?.trip ?: return false
        if (trip.start < Instant.parse(window.from) || trip.end > Instant.parse(window.to)) return false
    }
    return filter.select(listOf(offer), now, history.copy(hidden = history.hidden + prefs.hidden,
        saved = prefs.saved), index, policy.limits).isNotEmpty()
}

/** Test-only delivery ledger. Nothing in this service opens a network connection. */
@Service
@Profile("local")
class DealTestChannel(private val jdbc: JdbcTemplate, private val radar: DealRadar, private val clock: java.time.Clock = java.time.Clock.systemUTC()) {
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    internal var calendars: io.tripventory.calendar.CalendarConnection? = null

    @Transactional
    fun deliver(user: UUID, variant: UUID, history: DealHistory): Boolean {
        val settings = jdbc.query("SELECT settings_json FROM user_traveller_settings WHERE user_id=? FOR UPDATE",
            { rs, _ -> rs.getString(1) },user).singleOrNull() ?: return false
        val profile = Json { ignoreUnknownKeys = true }.decodeFromString<io.tripventory.shared.countryprofile.TravellerSettingsDto>(settings)
        jdbc.queryForList("SELECT pg_advisory_xact_lock(1291,2)")
        val offer = Publication(jdbc,radar.policy(),true,clock.instant()).rows(variant=variant).singleOrNull() ?: return false
        if (!matchesAlert(offer, profile.dealPreferences, history, radar.policy(), profile.homeTimeZoneId,
                kotlin.time.Instant.parse(clock.instant().toString()),
                calendars?.snapshot(user)?.let { Json.decodeFromString<CalendarStatus>(it) } ?: disabledCalendarStatus(jdbc,user))) return false
        val hours = if (profile.dealPreferences.digest) 24 else 3
        return jdbc.update(
            """INSERT INTO deal_delivery(user_id,variant_id,channel)
               SELECT ?,?,'TEST' WHERE NOT EXISTS (SELECT 1 FROM deal_delivery WHERE user_id=?
               AND delivered_at > now() - (? * interval '1 hour')) ON CONFLICT DO NOTHING""",
            user,variant,user,hours) == 1
    }
}
