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
        val previous = prior?.radar?.takeIf { registrationKey(prior.registration) == tail }
        if (previous != null) {
            val age = now.toEpochMilli() - previous.observed
            if (previous.source == "PULSE" && prior.rotations.isNotEmpty() && age in 0 until 300000L) {
                return data.copy(radar = previous, rotations = prior.rotations,
                    forecast = prior.forecast?.takeIf { data.revisedDepartureUtc == prior.revisedDepartureUtc })
            }
            val arrived = previous.inbound && previous.legs.lastOrNull()?.let {
                it.status == "ARRIVED" && it.stand != null
            } == true
            if (arrived || age < 300000 || (previous.source != "PULSE" && !manual && age < 3600000))
                return data.withRotation(previous, job.departure, origin, now, config.turns)
        }
        // One initial automatic lookup and one final check. Swaps still share the lifetime ceiling.
        if (!manual && previous != null && previous.source != "PULSE" && job.departure > now.plusSeconds(5400)) return data.copy(radar = previous)
        var abandoned = false
        val current = read(job, client, tail, date) { abandoned = true }
            ?: return if (abandoned) FlightDetailTimesDto(radarPending = true) else data
        // The matched provider time may precede the imported departure after a timetable correction.
        val cutoff = minOf(job.departure, data.providerDepartureUtc?.let(Instant::parse) ?: job.departure)
        var result = rotation(current.second, origin, cutoff, current.first)
        if (result.reason in setOf("EMPTY", "GAP", "STATUS") && data.scheduledDeparture!!.substring(11, 13).toInt() < 6) {
            read(job, client, tail, date.minusDays(1))?.let {
                result = rotation(it.second + current.second, origin, cutoff, maxOf(it.first, current.first))
            }
        }
        count(result.reason ?: "matched")
        return data.withRotation(result, job.departure, origin, Instant.now(), config.turns)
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
            // Wait outside any transaction. Cache and consent are checked again on every pass.
            for (retry in 1..301) {
                val waiting = jdbc.queryForObject("""SELECT EXISTS(SELECT 1 FROM pulse_radar_cache
                    WHERE cache_key=? AND lease IS NOT NULL AND expires_at>now())""", Boolean::class.java, key)
                if (waiting != true) break
                if (jdbc.queryForObject("""SELECT EXISTS(SELECT 1 FROM pulse_occurrence o WHERE
                        o.occurrence_id=? AND o.lease_id=? AND o.leased_until>now() AND EXISTS(SELECT 1 $ACTIVE
                        AND w.user_id=? AND w.flight_id=? AND w.revision=? AND w.segment_version=?))""",
                        Boolean::class.java, job.occurrence, job.lease, job.owner, job.flight, job.watch, job.version) != true) return null
                Thread.sleep(500)
            }
            val hit = jdbc.query("""SELECT fetched_at,movements::text FROM pulse_radar_cache
                WHERE cache_key=? AND lease IS NULL AND movements IS NOT NULL AND expires_at>now()""",
                { rs, _ -> rs.getTimestamp(1).time to pulseJson.decodeFromString<List<RadarLegDto>>(rs.getString(2)) },
                key).singleOrNull()
            // A vanished or expired lease is not a negative provider answer. Avoid publishing
            // a number-only success for five minutes. Leave normal worker backoff in control.
            if (hit == null && jdbc.queryForObject("""SELECT EXISTS(SELECT 1 FROM pulse_radar_cache
                WHERE cache_key=? AND lease IS NULL AND expires_at>now())""", Boolean::class.java, key) != true) abandoned()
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
    val leg = result.predecessor?.let(result.legs::getOrNull) ?: result.legs.lastOrNull()
    val stand = leg?.stand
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
        now.toEpochMilli() - evidence.observed !in 0 until retentionHours * 3600000L) return this
    val history = evidence.legs.ifEmpty {
        prior.rotations.map { RadarLegDto(it.number, it.from, it.to, null, it.scheduledStand, it.expectedStand) }
    }
    if (history.isEmpty()) return this
    return copy(radar = evidence.copy(legs = history, inbound = false, reason = "HISTORY", turnLow = null, turnTypical = null, turnHigh = null, predecessor = null))
}

private fun AircraftRadarDto.usableForForecast(now: Long) = legs.none { leg ->
    leg.status == "DEPARTED" && listOfNotNull(leg.updated, leg.position?.reportedAt).any { now - it !in 0 until 300000L }
}

/** Never give a previous client expired operational fields in a freshly stamped reading. */
internal fun FlightDetailTimesDto.project(now: Long, hours: Int, valid: Boolean): FlightDetailTimesDto? {
    if (assignedAt?.let { now - it >= hours * 3600000L } == true) {
        return if (!valid) null else copy(registration = null, aircraftModel = null, radar = null,
            assignedAt = null, rotations = emptyList(), forecast = null)
    }
    val evidence = radar?.takeIf { now < (it.historyUntil ?: (it.observed + hours * 3600000L)) &&
        now - it.observed in 0 until hours * 3600000L }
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
    val recent = evidence == null && radar == null || evidence != null && evidence.usableForForecast(now) && now - evidence.observed in 0 until 300000L
    return copy(radar = evidence, rotations = if (recent) rotations else emptyList(),
        forecast = forecast?.takeIf { recent && now - it.issued in 0 until 300000L })
}
