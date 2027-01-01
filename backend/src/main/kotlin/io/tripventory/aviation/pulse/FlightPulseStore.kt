package io.tripventory.aviation.pulse

import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.shared.api.*
import io.tripventory.shared.flight.PulseDeadline
import kotlinx.serialization.json.Json
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.time.LocalDateTime
import java.util.UUID

@Component
@ConfigurationProperties("tripventory.pulse")
class PulseConfig {
    var monitoring = false
    var radar = false
    var radarLimit = 5
    var radarUnits = 0
    var tierTwoUnits = 1
    var radarBudget = 0
    var turns: List<RadarTurn> = emptyList()
    val radarEnabled get() = enabled && radar && radarLimit in 1..5 && radarUnits in 1..100 && tierTwoUnits == radarUnits && radarBudget in 1 until background
    var retentionHours = 0
    var sharedUseApproved = false
    var entitlement = false
    var scope = ""
    var daily = 0
    var billing = 0
    var perFlight = 0
    var perEndpoint = 0
    var manual = 0
    var delivery = false
    var fcmProject = ""
    var appleTopic = ""
    var appleKeyId = ""
    var appleTeam = ""
    var applePkcs8 = ""
    var appleSandbox = true
    var vapidSubject = ""
    var vapidPublic = ""
    var vapidPkcs8 = ""
    var background = 0
    var feedKey = ""
    val storageAllowed get() = sharedUseApproved && retentionHours in 1..167
    val feedAvailable get() = storageAllowed && feedKey.length >= 32
    val enabled get() = storageAllowed && monitoring && entitlement &&
        scope.matches(Regex("[a-z][a-z0-9-]{0,31}")) && daily in 1..billing && billing <= 1_000_000 &&
        perFlight in 1 until daily && perEndpoint in 1..billing && manual in 1..billing && background in 1 until billing
    val sends get() = storageAllowed && delivery && listOf("WEB","IOS","ANDROID").any(::supports)
    fun supports(platform: String) = when (platform) {
        "WEB" -> vapidSubject.startsWith("mailto:") && vapidPublic.length == 87 && vapidPkcs8.isNotBlank()
        "IOS", "ACTIVITY" -> appleTopic.isNotBlank() && appleKeyId.isNotBlank() && appleTeam.isNotBlank() && applePkcs8.isNotBlank()
        "ANDROID" -> fcmProject.matches(Regex("[a-z][a-z0-9-]{4,28}[a-z0-9]"))
        else -> false
    }
}

internal val pulseJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

@Service
class FlightPulseStore(
    private val jdbc: JdbcTemplate, private val flights: FlightActivityRepository,
    private val config: PulseConfig, private val budget: PulseQuota,
) {
    private fun owned(user: UUID, id: UUID) = flights.findByIdForUser(user, id)
        ?: throw NotFoundException("Flight was not found")

    private fun check(p: PulsePreferencesDto, flight: FlightActivity) {
        require(p.ticket in setOf("UNKNOWN", "SAME", "SEPARATE", "SELF"))
        require(p.baggage in setOf("UNKNOWN", "CABIN", "CHECKED", "RECHECK"))
        require(p.reminderHours.distinct() == p.reminderHours && p.reminderHours.all { it in setOf(24, 12, 1) })
        require((p.quietStart == null && p.quietEnd == null) ||
            (p.quietStart in 0..23 && p.quietEnd in 0..23 && p.quietStart != p.quietEnd))
        require(p.deadlines.size <= PulseDeadline.entries.size && p.deadlines.distinctBy { it.kind }.size == p.deadlines.size)
        p.deadlines.forEach {
            val kind = PulseDeadline.valueOf(it.kind)
            val zone = when (kind) {
                PulseDeadline.GATE, PulseDeadline.CHECK_IN, PulseDeadline.BAG_DROP -> flight.candidate.scheduledDeparture.zoneId
                else -> flight.candidate.scheduledArrival.zoneId
            }
            require(it.zone == zone.id && it.minimum in 0..it.maximum && it.maximum <= 9999)
            require(it.date.length == 10 && it.time.length == 5)
            val wall = requireNotNull(runCatching { LocalDateTime.parse("${it.date}T${it.time}") }.getOrNull())
            require(zone.rules.getValidOffsets(wall).size == 1)
        }
        p.onwardId?.let {
            val next = owned(flight.userId, UUID.fromString(it))
            require(next.id != flight.id && next.status == FlightStatus.PLANNED &&
                next.candidate.scheduledDeparture.instant > flight.candidate.scheduledDeparture.instant)
        }
    }

    /** Refuse an unproven codeshare. Only public schedule fields form this fallback occurrence key. */
    private fun occurrence(flight: FlightActivity): UUID? = with(flight.candidate) {
        if (!config.storageAllowed) return null
        val number = flightNumber.uppercase().filterNot(Char::isWhitespace)
        if (!number.matches(Regex("(?:[A-Z][A-Z0-9]|[0-9][A-Z]|[A-Z]{3})[0-9]{1,4}[A-Z]?"))) return null
        if (!operatingCarrierCode.isNullOrBlank() && !number.startsWith(operatingCarrierCode, true)) return null
        val key = listOf(number, originIata, destinationIata, localDepartureDate(), scheduledDeparture.instant,
            scheduledArrival.instant).joinToString("|")
        return jdbc.queryForObject(
            """INSERT INTO pulse_occurrence(occurrence_id,leg_key,departure_at,arrival_at,due_at)
               VALUES (?,?,?,?,greatest(now(),?::timestamptz-interval '24 hours'))
               ON CONFLICT(leg_key) DO UPDATE SET due_at=pulse_occurrence.due_at
               RETURNING occurrence_id""", UUID::class.java, UUID.nameUUIDFromBytes(key.toByteArray()), key,
            Timestamp.from(scheduledDeparture.instant), Timestamp.from(scheduledArrival.instant), Timestamp.from(scheduledDeparture.instant))
    }

    @Transactional
    fun save(user: UUID, id: UUID, request: PulseSaveDto): PulseStateDto {
        flights.lockUserTimeline(user)
        val flight = owned(user, id)
        if (flight.rowVersion != request.segmentVersion || flight.status != FlightStatus.PLANNED)
            throw ConflictException("Flight changed")
        val selected = request.preferences.onwardId
        val p = if (selected != null && !request.preferences.enabled &&
            flights.findByIdForUser(user, UUID.fromString(selected))?.let {
                it.status == FlightStatus.PLANNED && it.candidate.scheduledDeparture.instant > flight.candidate.scheduledDeparture.instant
            } != true)
            request.preferences.copy(onwardId = null) else request.preferences
        check(p, flight)
        val existing = jdbc.query("SELECT revision FROM pulse_watch WHERE user_id=? AND flight_id=? FOR UPDATE",
            { rs, _ -> rs.getLong(1) }, user, id).singleOrNull() ?: 0L
        if (existing != request.revision) throw ConflictException("Flight preferences changed")
        val occurrence = if (p.enabled) occurrence(flight) else null
        require(!p.enabled || occurrence != null)
        require(!p.alerts || p.enabled)
        jdbc.update("""INSERT INTO pulse_watch(flight_id,user_id,segment_version,occurrence_id,enabled,preferences)
            VALUES(?,?,?,?,?,?::jsonb) ON CONFLICT(flight_id) DO UPDATE SET
            segment_version=excluded.segment_version, occurrence_id=excluded.occurrence_id,
            enabled=excluded.enabled, preferences=excluded.preferences, revision=pulse_watch.revision+1""",
            id, user, flight.rowVersion, occurrence, p.enabled, pulseJson.encodeToString(p))
        jdbc.update("DELETE FROM pulse_delivery WHERE user_id=? AND flight_id=?", user, id)
        if (!p.alerts) jdbc.update("DELETE FROM pulse_device WHERE user_id=? AND activity_flight_id=?", user, id)
        return detail(user, id, null)
    }

    private fun rows(user: UUID, id: UUID?): List<PulseStateDto> {
        val filter = if (id == null) " AND w.segment_version=a.row_version AND (w.enabled OR w.preferences->>'onwardId' IS NOT NULL OR jsonb_array_length(w.preferences->'reminderHours')>0 OR jsonb_array_length(w.preferences->'deadlines')>0)" else " AND a.id=?"
        val args = if (id == null) arrayOf(user) else arrayOf(user, id)
        return jdbc.query(
            """SELECT a.id, a.row_version, w.revision, w.preferences, w.segment_version,
               o.occurrence_id, o.suspended, o.reading, o.valid_until>now() AS current_reading, clock_timestamp() AS db_now
               FROM pulse_watch w JOIN activity a ON w.flight_id=a.id AND a.user_id=w.user_id
               JOIN flight_activity f ON f.activity_id=a.id
               LEFT JOIN pulse_occurrence o ON w.occurrence_id=o.occurrence_id AND w.segment_version=a.row_version
               WHERE w.user_id=? AND a.deleted_at IS NULL AND f.flight_status='PLANNED' $filter
               ORDER BY f.scheduled_departure_at LIMIT 256""", { rs, _ ->
                val version = rs.getLong("row_version")
                val valid = version == rs.getLong("segment_version")
                val p = if (valid) pulseJson.decodeFromString<PulsePreferencesDto>(rs.getString("preferences")) else PulsePreferencesDto()
                val reading = rs.getString("reading")?.takeIf { valid && config.storageAllowed && p.enabled }
                    ?.let { pulseJson.decodeFromString<FlightDetailTimesDto>(it).copy(segmentVersion = version)
                        .project(rs.getTimestamp("db_now").time, config.retentionHours, rs.getBoolean("current_reading")) }
                PulseStateDto(rs.getString("id"), version, rs.getLong("revision"), p,
                    (budget.available || config.feedAvailable) && (!p.enabled || rs.getObject("occurrence_id") != null), config.sends, reading,
                    suspended = rs.getBoolean("suspended"))
            }, *args)
    }

    fun batch(user: UUID) = PulseBatchDto(rows(user, null))

    @Transactional(readOnly = true)
    fun detail(user: UUID, id: UUID, before: Long?): PulseStateDto {
        val flight = owned(user, id)
        val state = rows(user, id).singleOrNull() ?: return PulseStateDto(id.toString(), flight.rowVersion,
            monitoringAvailable = budget.available || config.feedAvailable, deliveryAvailable = config.sends)
        if (!config.storageAllowed || !state.preferences.enabled) return state
        val changes = jdbc.query("""SELECT c.* FROM pulse_change c JOIN pulse_watch w USING(occurrence_id)
            JOIN activity a ON a.id=w.flight_id AND a.user_id=w.user_id
            WHERE w.user_id=? AND w.flight_id=? AND a.deleted_at IS NULL AND w.segment_version=a.row_version
              AND w.enabled AND w.revision=? AND c.change_id<? AND c.occurred_at > now()-? * interval '1 hour'
            ORDER BY change_id DESC LIMIT 21""", { rs, _ ->
            PulseChangeDto(rs.getLong("change_id"), rs.getTimestamp("occurred_at").toInstant().toString(),
                rs.getString("field"), rs.getString("previous_value"), rs.getString("next_value"))
        }, user, id, state.revision, before ?: Long.MAX_VALUE, config.retentionHours)
        return state.copy(history = changes.take(20), more = changes.size > 20)
    }

    @Transactional
    fun register(user: UUID, device: PulseDeviceDto, session: UUID) {
        require(config.sends && config.supports(device.platform))
        require(device.locale in setOf("en", "pl", "de", "fr", "it", "es", "pt"))
        require(device.token.length in 16..4096 && device.token.none { it.isISOControl() })
        val activity = device.flightId?.let(UUID::fromString)
        require((device.platform == "ACTIVITY") == (activity != null))
        if (activity != null) {
            val state = detail(user, activity, null)
            require(state.preferences.enabled && state.preferences.alerts && !state.suspended)
        }
        val id = UUID.fromString(device.id)
        jdbc.update("""DELETE FROM pulse_device WHERE device_id=? AND (expires_at<=now() OR
            session_id IN (SELECT id FROM auth_session WHERE revoked_at IS NOT NULL))""", id)
        val changed = jdbc.update("""INSERT INTO pulse_device(device_id,user_id,platform,token,locale,expires_at,session_id,activity_flight_id)
            SELECT ?,user_id,?,?,?,least(expires_at,now()+interval '30 days'),id,? FROM auth_session
            WHERE id=? AND user_id=? AND revoked_at IS NULL AND expires_at>now()
            ON CONFLICT(device_id) DO UPDATE SET session_id=excluded.session_id, activity_flight_id=excluded.activity_flight_id,
            token=excluded.token, locale=excluded.locale, platform=excluded.platform, expires_at=excluded.expires_at
            WHERE pulse_device.user_id=excluded.user_id""", id, device.platform, device.token, device.locale, activity, session, user)
        if (changed != 1) throw ConflictException("Device unavailable")
    }

    fun forget(user: UUID, id: UUID) {
        jdbc.update("DELETE FROM pulse_device WHERE user_id=? AND device_id=?", user, id)
    }
}
