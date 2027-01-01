package io.tripventory.aviation.pulse

import io.micrometer.core.instrument.MeterRegistry
import io.tripventory.aviation.infrastructure.aerodatabox.AeroDataBoxClient
import io.tripventory.aviation.infrastructure.aerodatabox.movements
import io.tripventory.aviation.infrastructure.aerodatabox.rotation
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.shared.api.*
import io.tripventory.shared.flight.*
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.random.Random

@Service
class PulseRadar(
    private val jdbc: JdbcTemplate, private val config: PulseConfig,
    private val metrics: MeterRegistry, private val client: AeroDataBoxClient? = null,
) {
    private fun count(outcome: String) = metrics.counter("tripventory.pulse.radar", "result", outcome).increment()

    internal fun enrich(job: PulseLease, data: FlightDetailTimesDto, manual: Boolean, now: Instant): FlightDetailTimesDto {
        if (!config.radarEnabled || client == null || data.segmentVersion != job.version ||
            data.rotations.isNotEmpty() || data.radar != null || data.runwayDeparture != null ||
            data.operationalStatus !in setOf(null, "SCHEDULED", "BOARDING") ||
            job.departure <= now || job.departure > now.plusSeconds(21600) ||
            data.radarMatch != "MATCH" ||
            data.receivedAtUtc?.let { Instant.parse(it) > now.minusSeconds(300) } != true) return data
        val tail = registrationKey(data.registration) ?: return data.also { count("unknown") }
        val origin = job.origin ?: return data
        val date = data.scheduledDeparture?.take(10)?.let(LocalDate::parse) ?: return data
        val prior = jdbc.query("""SELECT reading::text FROM pulse_occurrence WHERE occurrence_id=? AND lease_id=?
            AND leased_until>now()""", { rs, _ -> rs.getString(1)?.let { pulseJson.decodeFromString<FlightDetailTimesDto>(it) } },
            job.occurrence, job.lease).singleOrNull()
        val previous = prior?.radar?.takeIf {
            registrationKey(prior.registration) == tail && now.toEpochMilli() < it.retentionDeadline(config.retentionHours)
        }
        if (previous != null) {
            val age = now.toEpochMilli() - previous.observed
            if (previous.source == "PULSE" && prior.rotations.isNotEmpty() && age in 0 until 300000L) {
                return data.copy(radar = previous, rotations = prior.rotations,
                    forecast = prior.forecast?.takeIf { data.revisedDepartureUtc == prior.revisedDepartureUtc })
            }
            val arrived = previous.inbound && previous.inboundLeg()?.let {
                it.status == "ARRIVED" && it.stand != null
            } == true
            if (arrived || age < 300000 || (previous.source != "PULSE" && !manual && age < 3600000))
                return data.withRotation(previous, job.departure, origin, now, config.turns)
        }
        // One initial automatic lookup and one final check. Swaps still share the lifetime ceiling.
        if (!manual && previous != null && previous.source != "PULSE" && job.departure > now.plusSeconds(5400)) return data.copy(radar = previous)
        var abandoned = false
        val current = read(job, client, tail, date) { abandoned = true }
            ?: return if (abandoned) data.copy(radarPending = true) else data
        // The matched provider time may precede the imported departure after a timetable correction.
        val cutoff = minOf(job.departure, data.providerDepartureUtc?.let(Instant::parse) ?: job.departure)
        var result = rotation(current.second, origin, cutoff, current.first)
        if (job.originZone != null && result.needsPreviousDate(date, java.time.ZoneId.of(job.originZone),
                (data.observedAtUtc ?: data.receivedAtUtc)?.let(Instant::parse) ?: now)) {
            read(job, client, tail, date.minusDays(1)) { abandoned = true }?.let {
                result = rotation(it.second + current.second, origin, cutoff, maxOf(it.first, current.first))
            }
        }
        if (abandoned) return data.copy(radarPending = true)
        count(result.reason ?: "matched")
        return data.withRotation(result, job.departure, origin, maxOf(now, Instant.ofEpochMilli(result.observed)), config.turns)
    }

    private fun read(job: PulseLease, api: AeroDataBoxClient, tail: String, date: LocalDate, abandoned: () -> Unit = {}): Pair<Long, List<RadarLegDto>>? {
        val key = "adb:${config.scope}:$tail:$date:both:location"
        val token = UUID.randomUUID()
        // The conflict predicate checks expiry under the row lock, including a concurrent publication.
        val claimed = jdbc.update("""INSERT INTO pulse_radar_cache(cache_key,lease,expires_at)
            VALUES(?,?,now()+interval '150 seconds') ON CONFLICT(cache_key) DO UPDATE SET
            lease=excluded.lease,expires_at=excluded.expires_at,movements=NULL,fetched_at=NULL
            WHERE pulse_radar_cache.expires_at<=clock_timestamp()""", key, token)
        if (claimed == 0) {
            // One statement, one snapshot. A concurrent commit is either visible in full
            // or still leased, in which case the existing batch reader will see it.
            val hit = jdbc.query("""SELECT fetched_at,movements::text,lease FROM pulse_radar_cache
                WHERE cache_key=? AND expires_at>clock_timestamp()""", { rs, _ ->
                rs.getString(2)?.let { rs.getTimestamp(1).time to pulseJson.decodeFromString<List<RadarLegDto>>(it) }
            }, key).singleOrNull()
            if (hit == null) abandoned()
            count(if (hit == null) "coalesced_or_backoff" else "hit")
            return hit
        }
        var denied = false
        val items = try {
            api.movements(tail, date) { denied = true }
        } catch (_: ServiceUnavailableException) {
            if (denied) {
                jdbc.update("DELETE FROM pulse_radar_cache WHERE cache_key=? AND lease=?", key, token)
                count("denied")
                return null
            }
            jdbc.update("""UPDATE pulse_radar_cache SET expires_at=now()+? * interval '1 second',lease=NULL
                WHERE cache_key=? AND lease=?""", Random.nextInt(300, 421), key, token)
            count("unavailable")
            return null
        }
        return jdbc.query("""UPDATE pulse_radar_cache SET movements=?::jsonb,fetched_at=clock_timestamp(),
            expires_at=clock_timestamp()+? * interval '1 second',lease=NULL
            WHERE cache_key=? AND lease=? AND expires_at>clock_timestamp()
            AND EXISTS (SELECT 1 FROM pulse_occurrence o WHERE o.occurrence_id=? AND o.lease_id=?
                AND o.leased_until>clock_timestamp() AND EXISTS(SELECT 1 $ACTIVE AND w.user_id=?
                AND w.flight_id=? AND w.revision=? AND w.segment_version=?)) RETURNING fetched_at""",
            { rs, _ -> rs.getTimestamp(1).time to items }, pulseJson.encodeToString(items),
            if (items.isEmpty()) 600 else 300, key, token, job.occurrence, job.lease, job.owner, job.flight, job.watch, job.version).singleOrNull()
    }
}

/** Approved cohorts only. Never infer the operator from a marketing designator. */
class RadarTurn {
    var airport = ""
    var operatorCode = ""
    var model = ""
    var source = ""
    var sample = 0
    var validUntil = Instant.EPOCH
    var low = 0
    var typical = 0
    var high = 0
}

internal fun FlightDetailTimesDto.withRotation(
    result: AircraftRadarDto, start: Instant, origin: String, now: Instant, cohorts: List<RadarTurn>,
): FlightDetailTimesDto {
    val leg = result.inboundLeg()
    val stand = leg?.stand
    if (assignedAt?.let { now.toEpochMilli() - it !in 0 until 300000L } == true)
        return copy(radar = result.copy(inbound = false, active = null, predecessor = null, reason = "HISTORY"),
            forecast = null, rotations = emptyList())
    if (!result.usableForForecast(now.toEpochMilli()) || !result.inbound || stand == null || registration == null || leg.to != origin ||
        now.toEpochMilli() - result.observed !in 0 until 300000L) return copy(radar = result)
    val cohort = cohorts.singleOrNull {
        it.airport == origin && it.operatorCode == confirmedOperator && it.model == aircraftModel &&
            it.source.isNotBlank() && it.sample >= 30 && it.validUntil > now &&
            it.low in 1..it.typical && it.typical <= it.high && it.high <= 1800
    } ?: return copy(radar = result)
    val turn = PulseDuration(cohort.low..cohort.high, cohort.typical)
    val inbound = InboundRotation(requireNotNull(registration), origin, PulseWindow.exact(stand), turn, result.observed + 300000)
    val predicted = predictRotation(now.toEpochMilli(), registration, origin, inbound, start.toEpochMilli(),
        revisedDepartureUtc?.let { PulseWindow.exact(Instant.parse(it).toEpochMilli()) }, null)
    // Keep scheduled buffer semantics for older clients. No schedule means no legacy projection.
    val scheduled = leg.scheduledArrival
    val legacy = scheduled?.let { PulseRotationDto(leg.number, leg.from, leg.to, requireNotNull(registration),
        it, stand, stand, stand) }
    return copy(radar = result.copy(turnLow = cohort.low, turnTypical = cohort.typical, turnHigh = cohort.high),
        rotations = listOfNotNull(legacy), forecast = predicted?.let {
            if (scheduled == null) null else PulseForecastDto(it.issued, it.version, it.departure.typical, null,
                it.departure.earliest, it.departure.latest, cohort.typical,
                (start.toEpochMilli() - scheduled) / 60000 - cohort.typical)
        })
}

/** A failed/empty lookup must neither refresh nor delete separately observed feed history. */
internal fun FlightDetailTimesDto.keepFeedHistory(
    prior: FlightDetailTimesDto?, now: Instant, retentionHours: Int,
): FlightDetailTimesDto {
    val evidence = prior?.radar ?: return this
    if (providerDepartureUtc == null || operationalStatus !in setOf(null, "SCHEDULED", "BOARDING") ||
        runwayDeparture != null || forecast != null || rotations.isNotEmpty() || radar?.legs?.isNotEmpty() == true ||
        registrationKey(registration) == null ||
        registrationKey(registration) != registrationKey(prior.registration) ||
        now.toEpochMilli() - evidence.observed !in 0 until retentionHours * 3600000L ||
        now.toEpochMilli() >= evidence.retentionDeadline(retentionHours)) return this
    val history = evidence.legs.ifEmpty {
        prior.rotations.map { RadarLegDto(it.number, it.from, it.to, null, it.scheduledStand, it.expectedStand) }
    }
    if (history.isEmpty()) return this
    return copy(radar = evidence.copy(legs = history, inbound = false, reason = "HISTORY", turnLow = null, turnTypical = null, turnHigh = null, predecessor = null))
}

private fun AircraftRadarDto.usableForForecast(now: Long) = inboundLeg()?.let { leg ->
    leg.updated?.let { now - it in 0 until 300000L } ?: (decisionVersion == 0 || source == "PULSE")
} ?: (decisionVersion == 0 || source == "PULSE")

/** Never give a previous client expired operational fields in a freshly stamped reading. */
internal fun FlightDetailTimesDto.project(now: Long, hours: Int, valid: Boolean): FlightDetailTimesDto? {
    if (assignedAt?.let { now - it >= hours * 3600000L } == true) {
        return if (!valid) null else copy(registration = null, aircraftModel = null, radar = null,
            assignedAt = null, rotations = emptyList(), forecast = null)
    }
    val evidence = radar?.takeIf { now < it.retentionDeadline(hours) &&
        now - it.observed in 0 until hours * 3600000L }?.retained(hours)
    if (!valid) {
        if (evidence == null || registrationKey(registration) == null) return null
        val history = evidence.legs.ifEmpty {
            rotations.map { RadarLegDto(it.number, it.from, it.to, null, it.scheduledStand, it.expectedStand) }
        }
        if (history.isEmpty()) return null
        return FlightDetailTimesDto(registration = registration, aircraftModel = aircraftModel,
            assignmentRevision = assignmentRevision, assignedAt = assignedAt, segmentVersion = segmentVersion,
            observedAtUtc = observedAtUtc, receivedAtUtc = receivedAtUtc,
            radar = evidence.copy(legs = history, inbound = false, reason = "HISTORY", predecessor = null,
                turnLow = null, turnTypical = null, turnHigh = null))
    }
    val assignment = assignedAt ?: (observedAtUtc ?: receivedAtUtc)?.let { Instant.parse(it).toEpochMilli() }
    val assigned = assignment?.let { now - it in 0 until 300000L } ?: (assignmentRevision == 0L)
    val recent = evidence == null && radar == null || evidence != null && evidence.usableForForecast(now) && now - evidence.observed in 0 until 300000L
    val projected = if (assigned) evidence else evidence?.copy(active = null, inbound = false,
        predecessor = null, reason = "HISTORY", turnLow = null, turnTypical = null, turnHigh = null)
    return copy(radar = projected, rotations = if (recent && assigned) rotations else emptyList(),
        forecast = forecast?.takeIf { assigned && recent && now - it.issued in 0 until 300000L })
}

// Both already covers arrivals on the local departure date. Only fill a missing
// overnight connection inside the operational lookback, never extend a known chain for display.
private fun AircraftRadarDto.missingConnection() = reason in setOf("EMPTY", "STATUS", "GAP") &&
    active == null && legs.none { it.status in setOf("ARRIVED", "DEPARTED", "SCHEDULED") }

internal fun AircraftRadarDto.needsPreviousDate(date: LocalDate, zone: java.time.ZoneId, now: Instant): Boolean =
    missingConnection() && now.minusSeconds(21600) < date.atStartOfDay(zone).toInstant()

/** Never let a fresh constituent or a new status read extend existing movement evidence. */
internal fun AircraftRadarDto.retentionDeadline(hours: Int): Long {
    val oldest = minOf(observed, legs.mapNotNull { it.fetchedAt }.minOrNull() ?: observed)
    return minOf(historyUntil ?: Long.MAX_VALUE, oldest + hours * 3600000L)
}

internal fun AircraftRadarDto.retained(hours: Int): AircraftRadarDto = copy(historyUntil = retentionDeadline(hours))

// Project the shared public cache through the same authorized row as detail/batch.
// Never copy a leader's private DTO, or fetch from the provider on this read path.
internal const val RADAR_COLUMNS = """o.leased_until>now() AS busy, o.departure_at,
    CASE WHEN o.reading->>'radarPending'='true' THEN
        (SELECT f.scheduled_departure_zone $ACTIVE ORDER BY w.flight_id LIMIT 1) END AS radar_zone,
    o.observed_at AS radar_observed, r.cache_key AS radar_key, y.cache_key AS yesterday_key,
    split_part(o.leg_key,'|',2) AS origin, r.fetched_at, r.movements, r.lease AS radar_lease,
    y.fetched_at AS yesterday_at, y.movements AS yesterday, y.lease AS yesterday_lease"""
internal const val RADAR_JOIN = """LEFT JOIN pulse_radar_cache r ON o.reading->>'radarPending'='true'
    AND r.cache_key='adb:'||?||':'||translate(upper(o.reading->>'registration'),' -','')||':'||
        left(o.reading->>'scheduledDeparture',10)||':both:location' AND r.expires_at>now()
    LEFT JOIN pulse_radar_cache y ON r.movements IS NOT NULL AND y.expires_at>now()
    AND y.cache_key=replace(r.cache_key,':'||left(o.reading->>'scheduledDeparture',10)||':both:',
        ':'||to_char(left(o.reading->>'scheduledDeparture',10)::date-1,'YYYY-MM-DD')||':both:')"""

internal fun java.sql.ResultSet.authorizedReading(config: PulseConfig, version: Long): FlightDetailTimesDto? {
    val now = getTimestamp("db_now").toInstant()
    val valid = getBoolean("current_reading")
    val stored = getString("reading")?.let { pulseJson.decodeFromString<FlightDetailTimesDto>(it) }
        ?.copy(segmentVersion = version)
    val reading = stored?.project(now.toEpochMilli(), config.retentionHours, valid)
    if (getBoolean("busy")) return (reading ?: FlightDetailTimesDto(segmentVersion = version)).copy(radarPending = true)
    if (reading?.radarPending != true) return reading
    val cleared = reading.copy(radarPending = false)
    if (!config.radarEnabled || !valid || registrationKey(cleared.registration) == null ||
        stored.assignedAt?.let { now.toEpochMilli() - it >= config.retentionHours * 3600000L } == true)
        return cleared
    if (getObject("radar_lease") != null) return reading
    fun unavailable(reason: String): FlightDetailTimesDto = cleared.copy(
        radar = cleared.radar?.takeIf { it.legs.isNotEmpty() }?.copy(inbound = false, active = null,
            reason = "HISTORY", predecessor = null) ?: AircraftRadarDto("AERODATABOX",
            getTimestamp("radar_observed").time, reason = reason, decisionVersion = 1),
        rotations = emptyList(), forecast = null)
    val fetched = getTimestamp("fetched_at")?.time
        ?: return unavailable(if (getString("radar_key") == null) "EXPIRED" else "UNAVAILABLE")
    val rows = getString("movements")?.let { pulseJson.decodeFromString<List<RadarLegDto>>(it) } ?: return cleared
    val start = getTimestamp("departure_at").toInstant()
    val cutoff = minOf(start, reading.providerDepartureUtc?.let(Instant::parse) ?: start)
    val origin = getString("origin")
    var result = rotation(rows, origin, cutoff, fetched)
    val zone = getString("radar_zone")?.let(java.time.ZoneId::of)
    val date = reading.scheduledDeparture?.take(10)?.let(LocalDate::parse)
    val requestedAt = getTimestamp("radar_observed").toInstant()
    if (date != null && zone != null && result.needsPreviousDate(date, zone, requestedAt)) {
        if (getObject("yesterday_lease") != null) return reading
        // The leader may just have published today and not yet acquired yesterday.
        // Wait inside the existing UI window, never acquire a lease here.
        if (getString("yesterday_key") == null) {
            if (now < Instant.ofEpochMilli(fetched).plusSeconds(15)) return reading
            return unavailable("EXPIRED")
        }
        if (getString("yesterday") == null) return unavailable("UNAVAILABLE")
        getString("yesterday")?.let {
            result = rotation(pulseJson.decodeFromString<List<RadarLegDto>>(it) + rows, origin, cutoff,
                maxOf(getTimestamp("yesterday_at").time, fetched))
        }
    }
    if (result.legs.isEmpty() && cleared.radar != null) return cleared
    if (now.toEpochMilli() >= result.retentionDeadline(config.retentionHours)) return unavailable("EXPIRED")
    return cleared.withRotation(result.retained(config.retentionHours), start, origin, now, if (reading.assignmentChanged) emptyList() else config.turns)
}
