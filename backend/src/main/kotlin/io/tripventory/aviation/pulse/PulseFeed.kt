package io.tripventory.aviation.pulse

import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.shared.api.*
import io.tripventory.shared.flight.*
import kotlinx.serialization.Serializable
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Serializable
data class PulseMinutes(val low: Int, val typical: Int, val high: Int) {
    fun duration(): PulseDuration {
        require(low in 1..typical && typical <= high && high <= 1800)
        return PulseDuration(low..high, typical)
    }
}

/** Normalized, licensed operational feed. An absent field preserves a value. 'clear' withdraws it. */
@Serializable
data class PulseSignal(
    val leg: String, val observed: Long, val status: String? = null,
    val gate: String? = null, val terminal: String? = null, val registration: String? = null,
    val departure: Long? = null, val arrival: Long? = null,
    val rotations: List<PulseRotationDto>? = null, val turn: PulseMinutes? = null, val block: PulseMinutes? = null,
    val clear: Set<String> = emptySet(),
)

internal fun PulseSignal.merge(
    prior: FlightDetailTimesDto?, start: Instant, end: Instant, origin: String, destination: String,
    fromZone: ZoneId, toZone: ZoneId, now: Instant, retentionHours: Int = 1,
): FlightDetailTimesDto {
    fun local(at: Instant, zone: ZoneId) = at.atZone(zone).toLocalDateTime().toString()
    require(status == null || status in setOf("SCHEDULED","BOARDING","CANCELLED","DIVERTED","RETURNED","DEPARTED","ARRIVED"))
    require(listOfNotNull(gate, terminal, registration).all { it.matches(Regex("[A-Za-z0-9 .-]{1,20}")) })
    val state = status ?: prior?.operationalStatus
    val stopped = state in setOf("CANCELLED","DIVERTED","RETURNED","ARRIVED")
    fun field(key: String, value: String?, old: String?) = if (stopped || key in clear) null else value ?: old
    val oldStamp = prior?.assignedAt ?: prior?.observedAtUtc?.let { Instant.parse(it).toEpochMilli() }
    val oldTail = prior?.registration?.takeIf { oldStamp != null && now.toEpochMilli() - oldStamp in 0 until retentionHours * 3600000L }
    val tail = field("TAIL", registration, oldTail)
    val assignedAt = if (registration != null) observed else oldStamp
    val tailFresh = assignedAt != null && now.toEpochMilli() - assignedAt in 0 until 300000L
    val keepRotation = rotations == null && "ROTATION" !in clear && tail != null && registrationKey(oldTail) == registrationKey(tail) &&
        registrationKey(tail) != null && state != "DEPARTED"
    val legs = (rotations ?: prior?.rotations?.takeIf { keepRotation }).orEmpty().takeIf { tailFresh && !stopped && state != "DEPARTED" && "ROTATION" !in clear && registrationKey(tail) != null && it.size <= 5 && it.all { segment ->
        registrationKey(segment.registration) == registrationKey(tail) && segment.number.matches(Regex("[A-Z0-9]{3,9}")) &&
            segment.from != segment.to && segment.from.matches(Regex("[A-Z]{3}")) && segment.to.matches(Regex("[A-Z]{3}")) &&
            segment.earliestStand <= segment.expectedStand && segment.expectedStand <= segment.latestStand &&
            segment.earliestStand > start.minusSeconds(172800).toEpochMilli() &&
            segment.latestStand < end.plusSeconds(86400).toEpochMilli()
    } && it.zipWithNext().all { (a,b) -> a.to == b.from && a.expectedStand < b.expectedStand } &&
        it.lastOrNull()?.to == origin }.orEmpty()
    val radar = if (keepRotation) prior?.radar else if (legs.isNotEmpty()) AircraftRadarDto(
        "PULSE", observed, legs = legs.map {
            RadarLegDto(it.number, it.from, it.to, null, it.scheduledStand, it.expectedStand)
        }, decisionVersion = 1, predecessor = legs.lastIndex, inbound = true, turnLow = turn?.low, turnTypical = turn?.typical, turnHigh = turn?.high,
    ) else null
    val previous = legs.lastOrNull()?.takeIf { it.expectedStand >= now.minusSeconds(21600).toEpochMilli() }
    fun time(key: String, at: Long?, old: String?): Instant? {
        val value = field(key, at?.let { Instant.ofEpochMilli(it).toString() }, old)?.let(Instant::parse)
        require(value == null || value in start.minusSeconds(86400)..end.plusSeconds(172800))
        return value
    }
    val out = time("DEPARTURE", departure, prior?.revisedDepartureUtc)
    val into = time("ARRIVAL", arrival, prior?.revisedArrivalUtc)
    require(out == null || into == null || into > out)
    val forecast = if (previous != null && rotations != null && turn != null && state != "DEPARTED") {
        val inbound = InboundRotation(requireNotNull(tail), previous.to,
            PulseWindow(previous.earliestStand, previous.expectedStand, previous.latestStand), turn.duration(), observed + 300000)
        predictRotation(now.toEpochMilli(), tail, origin, inbound, start.toEpochMilli(),
            out?.let { PulseWindow.exact(it.toEpochMilli()) }, block?.duration())?.let {
            PulseForecastDto(it.issued, it.version, it.departure.typical, it.arrival?.typical, it.departure.earliest,
                it.departure.latest, turn.typical, (start.toEpochMilli() - previous.scheduledStand) / 60000 - turn.typical)
        }
    } else prior?.forecast?.takeIf { tailFresh && keepRotation && departure == null && "DEPARTURE" !in clear &&
        now.toEpochMilli() - it.issued in 0 until 300000L }
    return FlightDetailTimesDto(scheduledDeparture = local(start, fromZone), scheduledArrival = local(end, toZone),
        departure = FlightStationDto(origin, field("TERMINAL", terminal, prior?.departure?.terminal),
            field("GATE", gate, prior?.departure?.gate)), arrival = FlightStationDto(destination),
        radar = radar, assignedAt = assignedAt?.takeIf { tail != null },
        aircraftModel = prior?.aircraftModel?.takeIf { registrationKey(tail) == registrationKey(oldTail) },
        registration = tail, revisedDepartureUtc = out?.toString(), revisedArrivalUtc = into?.toString(),
        revisedDeparture = out?.let { local(it, fromZone) }, revisedArrival = into?.let { local(it, toZone) },
        operationalStatus = state, rotations = legs, forecast = forecast, observedAtUtc = Instant.ofEpochMilli(observed).toString(),
        receivedAtUtc = now.toString())
}

@RestController
class PulseFeed(private val config: PulseConfig, private val jdbc: JdbcTemplate,
    private val flights: FlightActivityRepository, private val worker: PulseWorker) {
    @PostMapping("/internal/flight-pulse/signal")
    @Transactional
    fun accept(@RequestHeader("X-Pulse-Signature") signature: String, @RequestBody body: ByteArray) {
        if (!config.storageAllowed || config.feedKey.length < 32 || body.size > 16384)
            throw ResponseStatusException(HttpStatus.NOT_FOUND)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(config.feedKey.toByteArray(), "HmacSHA256")) }
        val expected = java.util.Base64.getEncoder().encode(mac.doFinal(body))
        if (!MessageDigest.isEqual(expected, signature.toByteArray())) throw ResponseStatusException(HttpStatus.FORBIDDEN)
        val event = pulseJson.decodeFromString<PulseSignal>(body.decodeToString())
        val at = Instant.ofEpochMilli(event.observed)
        val now = Instant.now()
        require(!at.isAfter(now) && at > now.minusSeconds(300))
        val lease = UUID.randomUUID()
        val (job, prior) = jdbc.query("""SELECT o.*,w.flight_id,w.user_id,w.segment_version,w.revision AS watch
            FROM pulse_occurrence o JOIN pulse_watch w USING(occurrence_id) JOIN activity a ON a.id=w.flight_id
            AND a.user_id=w.user_id AND a.row_version=w.segment_version JOIN flight_activity f ON f.activity_id=a.id
            WHERE o.leg_key=? AND w.enabled AND a.deleted_at IS NULL AND f.flight_status='PLANNED'
            AND (o.observed_at IS NULL OR o.observed_at<?) AND o.arrival_at>now()-interval '30 minutes'
            LIMIT 1 FOR UPDATE OF o""", { rs, _ ->
            PulseLease(rs.getObject("occurrence_id",UUID::class.java), lease, rs.getObject("user_id",UUID::class.java),
                rs.getObject("flight_id",UUID::class.java), rs.getLong("segment_version"), rs.getLong("watch"),
                rs.getTimestamp("departure_at").toInstant(),rs.getTimestamp("arrival_at").toInstant(),0) to
                rs.getString("reading")?.let { pulseJson.decodeFromString<FlightDetailTimesDto>(it) }
        }, event.leg, java.sql.Timestamp.from(at)).singleOrNull() ?: return
        val candidate = flights.findByIdForUser(job.owner, job.flight)?.candidate ?: return
        val data = event.merge(prior, job.departure, job.arrival, candidate.originIata, candidate.destinationIata,
            candidate.scheduledDeparture.zoneId, candidate.scheduledArrival.zoneId, now, config.retentionHours)
        jdbc.update("UPDATE pulse_occurrence SET lease_id=?,leased_until=now()+interval '1 minute' WHERE occurrence_id=?",
            lease,job.occurrence)
        worker.finish(job, data.copy(segmentVersion = job.version))
    }
}
