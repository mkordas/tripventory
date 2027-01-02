package io.tripventory.aviation.pulse

import io.tripventory.aviation.application.FlightDetailTimes
import io.tripventory.shared.api.FlightDetailTimesDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.*
import io.tripventory.shared.flight.registrationKey

internal data class PulseLease(
    val occurrence: UUID, val lease: UUID, val owner: UUID, val flight: UUID, val version: Long,
    val watch: Long, val departure: Instant, val arrival: Instant, val failures: Int,
    val origin: String? = null, val originZone: String? = null,
)

internal fun nextPulseCheck(now: Instant, departure: Instant, arrival: Instant, gate: String?, failures: Int): Instant? {
    if (now >= arrival.plusSeconds(1800)) return null
    val left = Duration.between(now, departure).seconds
    val seconds = when {
        left > 86400 -> left - 86400
        left > 21600 -> 21600L
        left > 7200 -> 3600L
        left > 1800 -> if (gate == null) 900L else 1800L
        left > 0 -> if (gate == null) 600L else left + 900
        else -> maxOf(1800L, Duration.between(now, arrival).seconds - 1800)
    }
    return now.plusSeconds(maxOf(seconds, if (failures > 0) 300L shl failures.coerceAtMost(6) else 300L))
}

internal const val ACTIVE = """ FROM pulse_watch w JOIN activity a ON a.id=w.flight_id AND a.user_id=w.user_id
    JOIN flight_activity f ON f.activity_id=a.id WHERE w.enabled AND a.deleted_at IS NULL
    AND a.row_version=w.segment_version AND f.flight_status='PLANNED' AND w.occurrence_id=o.occurrence_id """

@Service
class PulseWorker(
    private val jdbc: JdbcTemplate, private val tx: TransactionTemplate, private val config: PulseConfig,
    private val budget: PulseQuota, private val times: FlightDetailTimes, private val radar: PulseRadar,
) {
    internal fun claim(owner: UUID? = null, flight: UUID? = null): PulseLease? = jdbc.query(
        """WITH job AS (SELECT o.occurrence_id, pick.* FROM pulse_occurrence o CROSS JOIN LATERAL
           (SELECT w.user_id,w.flight_id,w.segment_version,w.revision AS watch,f.scheduled_departure_zone AS zone $ACTIVE AND (?::uuid IS NULL OR (w.user_id=? AND w.flight_id=?)) LIMIT 1) pick
           WHERE (?::uuid IS NOT NULL OR (NOT o.suspended AND o.due_at<=now())) AND (o.leased_until IS NULL OR o.leased_until<=now())
           AND o.departure_at<=now()+interval '24 hours' AND o.arrival_at>now()-interval '30 minutes'
           AND (o.valid_until IS NULL OR o.valid_until<=now())
           ORDER BY o.due_at LIMIT 1 FOR UPDATE OF o SKIP LOCKED)
           UPDATE pulse_occurrence o SET lease_id=?,leased_until=now()+interval '3 minutes' FROM job
           WHERE o.occurrence_id=job.occurrence_id RETURNING o.*,job.user_id,job.flight_id,job.segment_version,job.watch,job.zone""",
        { rs, _ -> PulseLease(rs.getObject("occurrence_id", UUID::class.java), rs.getObject("lease_id", UUID::class.java),
            rs.getObject("user_id", UUID::class.java), rs.getObject("flight_id", UUID::class.java),
            rs.getLong("segment_version"), rs.getLong("watch"), rs.getTimestamp("departure_at").toInstant(),
            rs.getTimestamp("arrival_at").toInstant(), rs.getInt("failures"), rs.getString("leg_key").substringAfter("|").substringBefore("|"),
            rs.getString("zone")) }, owner, owner, flight, owner, UUID.randomUUID()).singleOrNull()

    private val followers = ConcurrentHashMap<UUID, CompletableFuture<Unit>>()

    // At most one short, connection-free wait between probes per replica and occurrence.
    // The future carries no passenger data. Every waiter rechecks its own access on return.
    private fun awaitPublication(id: UUID, deadline: Long) {
        val signal = CompletableFuture<Unit>()
        val existing = followers.putIfAbsent(id, signal)
        try {
            if (existing != null) {
                existing.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
            } else {
                while (deadline - System.nanoTime() > 75000000L) {
                    Thread.sleep(75)
                    if (jdbc.queryForObject("""SELECT EXISTS(SELECT 1 FROM pulse_occurrence
                        WHERE occurrence_id=? AND leased_until>now())""", Boolean::class.java, id) != true) break
                }
            }
        } catch (_: TimeoutException) {
            // The batch projection will pick up a later publication.
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            if (existing == null) {
                signal.complete(Unit)
                followers.remove(id, signal)
            }
        }
    }

    private data class Snapshot(val value: FlightDetailTimesDto?, val valid: Boolean, val busy: Boolean, val id: UUID)

    fun manual(owner: UUID, flight: UUID): FlightDetailTimesDto {
        if (!config.storageAllowed) return times.refresh(owner, flight)
        val deadline = System.nanoTime() + 750000000L
        fun snapshot() = jdbc.query("""SELECT o.reading, w.segment_version, o.valid_until>statement_timestamp() AS current_reading,
            o.occurrence_id, $RADAR_COLUMNS, statement_timestamp() AS db_now
            FROM pulse_occurrence o JOIN pulse_watch w USING(occurrence_id)
            JOIN activity a ON a.id=w.flight_id AND a.user_id=w.user_id
            JOIN flight_activity f ON f.activity_id=a.id
            $RADAR_JOIN
            WHERE w.enabled AND w.user_id=? AND w.flight_id=? AND w.segment_version=a.row_version
            AND a.deleted_at IS NULL AND f.flight_status='PLANNED' AND o.departure_at<=now()+interval '24 hours'
            AND o.arrival_at>now()-interval '30 minutes'""", { rs, _ ->
            Snapshot(rs.authorizedReading(config, rs.getLong(2)), rs.getBoolean("current_reading"),
                rs.getBoolean("busy"), rs.getObject("occurrence_id", UUID::class.java))
        }, config.scope, owner, flight).singleOrNull()
        val state = snapshot() ?: return times.refresh(owner, flight)
        if (state.valid && state.value != null) return state.value
        val job = if (state.busy) null else claim(owner, flight)
        if (job == null) {
            awaitPublication(state.id, deadline)
            return snapshot()?.value ?: FlightDetailTimesDto()
        }
        val data = if (budget.available) refresh(job, true) else times.refresh(owner, flight)
        return finish(job, data) ?: snapshot()?.value ?: FlightDetailTimesDto()
    }

    private fun refresh(job: PulseLease, manual: Boolean): FlightDetailTimesDto? =
        budget.monitor(job.occurrence, { current(job) }, background = !manual) {
            if (!current(job)) return@monitor null
            val data = times.refresh(job.owner, job.flight)
            if (!current(job)) return@monitor null
            budget.confirmSchedule(data)
            radar.enrich(job, data, manual, Instant.now())
        }

    internal fun current(job: PulseLease) = jdbc.queryForObject(
        """SELECT EXISTS(SELECT 1 FROM pulse_occurrence o WHERE o.occurrence_id=? AND o.lease_id=?
           AND o.leased_until>now() AND EXISTS(SELECT 1 $ACTIVE AND w.user_id=? AND w.flight_id=?
           AND w.revision=? AND w.segment_version=?))""", Boolean::class.java, job.occurrence, job.lease,
        job.owner, job.flight, job.watch, job.version) == true

    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    fun poll() {
        if (!budget.available) return
        if (config.radarEnabled) settlePending()
        repeat(4) {
            val job = claim() ?: return
            val result = try {
                refresh(job, false)
            } catch (_: io.tripventory.common.NotFoundException) { null }
            finish(job, result)
        }
    }

    // Retain a completed cross-occurrence lookup for history after the public cache expires.
    // The existing worker scans only pending rows. Publication is fenced by revision and access.
    @Volatile private var afterPending: UUID? = null

    internal fun settlePending() {
        data class Pending(val id: UUID, val revision: Long, val lease: UUID?, val raw: String,
            val resolved: FlightDetailTimesDto?, val history: FlightDetailTimesDto?)
        val completed = jdbc.query("""SELECT o.occurrence_id, o.revision, o.lease_id, o.reading,
            o.valid_until>statement_timestamp() AS current_reading,
            statement_timestamp() AS db_now, $RADAR_COLUMNS FROM pulse_occurrence o $RADAR_JOIN
            WHERE o.reading->>'radarPending'='true' AND (o.lease_id IS NULL OR o.leased_until<=statement_timestamp())
            AND (r.lease IS NULL OR o.valid_until IS NULL OR o.valid_until<=statement_timestamp())
            AND EXISTS (SELECT 1 $ACTIVE)
            ORDER BY (o.occurrence_id <= ?::uuid), o.occurrence_id LIMIT 128""", { rs, _ ->
            val raw = rs.getString("reading")
            val prior = pulseJson.decodeFromString<FlightDetailTimesDto>(raw)
            Pending(rs.getObject("occurrence_id", UUID::class.java), rs.getLong("revision"),
                rs.getObject("lease_id", UUID::class.java), raw, rs.authorizedReading(config, 0),
                prior.project(rs.getTimestamp("db_now").time, config.retentionHours, false))
        }, config.scope, afterPending)
        afterPending = completed.lastOrNull()?.id
        for (row in completed) {
            val value = row.resolved
            if (value?.radarPending == true) continue
            val stored = value?.copy(segmentVersion = null, radar = value.radar?.retained(config.retentionHours))
            // A lease, correction or second worker may have changed the snapshot. At expiry
            // only previously authorized history survives, never the late cache publication.
            val historyUntil = row.history?.let { history ->
                listOfNotNull(history.radar?.retentionDeadline(config.retentionHours),
                    history.assignedAt?.plus(config.retentionHours * 3600000L)).minOrNull()?.let(::Timestamp)
            }
            jdbc.update("""UPDATE pulse_occurrence o SET reading=CASE
                WHEN valid_until>clock_timestamp() THEN ?::jsonb
                WHEN ?::timestamptz>clock_timestamp() THEN ?::jsonb END
                WHERE occurrence_id=? AND revision=? AND lease_id IS NOT DISTINCT FROM ?::uuid
                AND (o.lease_id IS NULL OR o.leased_until<=clock_timestamp()) AND reading=?::jsonb
                AND EXISTS (SELECT 1 $ACTIVE)""", stored?.let { pulseJson.encodeToString(it) },
                historyUntil, row.history?.let { pulseJson.encodeToString(it) }, row.id, row.revision, row.lease, row.raw)
        }
    }

    internal fun finish(job: PulseLease, data: FlightDetailTimesDto?): FlightDetailTimesDto? =
        tx.execute {
            val row = jdbc.queryForList("""SELECT o.reading::text AS prior,o.observed_at,o.revision,clock_timestamp() AS stamp
                FROM pulse_occurrence o WHERE o.occurrence_id=? AND o.lease_id=? AND o.leased_until>now()
                AND EXISTS (SELECT 1 $ACTIVE AND w.user_id=? AND w.flight_id=? AND w.revision=? AND w.segment_version=?)
                FOR UPDATE""", job.occurrence, job.lease, job.owner, job.flight, job.watch, job.version).singleOrNull()
                ?: return@execute null
            val now = (row["stamp"] as Timestamp).toInstant()
            val received = (data?.observedAtUtc ?: data?.receivedAtUtc)?.let { Instant.parse(it) }
            val older = (row["observed_at"] as? Timestamp)?.toInstant()
            val fresh = config.storageAllowed && data?.segmentVersion == job.version && received != null &&
                received > now.minusSeconds(300) && received <= now && (older == null || received > older)
            val failures = if (fresh) 0 else job.failures + 1
            val suspended = fresh && data.operationalStatus in setOf("CANCELLED","DIVERTED","RETURNED","ARRIVED")
            val next = if (suspended) null else nextPulseCheck(now, job.departure, job.arrival, data?.departure?.gate, failures)
            jdbc.update("""UPDATE pulse_occurrence SET lease_id=NULL,leased_until=NULL,failures=?,due_at=?
                WHERE occurrence_id=?""", failures, next?.plusSeconds(kotlin.random.Random.nextLong(31))?.let(Timestamp::from),
                job.occurrence)
            if (!fresh) return@execute data?.takeIf { it.radarPending }
            val prior = (row["prior"] as? String)?.let { pulseJson.decodeFromString<FlightDetailTimesDto>(it) }
            val revision = (row["revision"] as Long) + 1
            val oldKey = registrationKey(prior?.registration)?.takeUnless {
                prior?.assignedAt?.let { now.toEpochMilli() - it >= config.retentionHours * 3600000L } == true
            }
            val patch = if (data.providerDepartureUtc != null && data.registration == null &&
                data.operationalStatus in setOf(null, "SCHEDULED", "BOARDING") && prior?.assignedAt?.let {
                    now.toEpochMilli() - it in 0 until config.retentionHours * 3600000L
                } == true) data.copy(registration = prior.registration, assignedAt = prior.assignedAt, aircraftModel = prior.aircraftModel)
                else data
            val newKey = registrationKey(patch.registration)
            val swapped = oldKey != null && newKey != null && oldKey != newKey
            val merged = patch.keepFeedHistory(prior, now, config.retentionHours)
            val retainedRadar = merged.radar?.retained(config.retentionHours)
            val expiredRadar = retainedRadar?.historyUntil?.let { now.toEpochMilli() >= it } == true
            val accepted = merged.copy(
                radar = retainedRadar.takeUnless { expiredRadar },
                forecast = merged.forecast.takeUnless { swapped || expiredRadar },
                rotations = if (swapped || expiredRadar) emptyList() else merged.rotations,
                assignmentRevision = if (oldKey != newKey) revision else prior?.assignmentRevision ?: revision,
                assignmentChanged = swapped,
                assignedAt = patch.assignedAt ?: received.toEpochMilli().takeIf { newKey != null },
            )
            val value = accepted.copy(segmentVersion = null, photo = null, filedRoute = null, modeS = null, delays = emptyList())
            jdbc.update("""UPDATE pulse_occurrence SET observed_at=?,valid_until=?,reading=?::jsonb,revision=?,suspended=?
                WHERE occurrence_id=?""", Timestamp.from(received), Timestamp.from(received.plusSeconds(300)),
                pulseJson.encodeToString(value), revision, suspended, job.occurrence)
            fun change(field: String, before: String?, after: String?) {
                if (before == after) return
                val id = jdbc.queryForObject("""INSERT INTO pulse_change(occurrence_id,revision,occurred_at,field,previous_value,next_value)
                    VALUES(?,?,?,?,?,?) RETURNING change_id""", Long::class.java, job.occurrence, revision,
                    Timestamp.from(received), field, before, after)!!
                if (config.sends && field != "FORECAST" && (!suspended || field == "STATUS")) enqueue(id, job.occurrence, field, before)
            }
            change("FORECAST", prior?.forecast?.departure?.toString(), value.forecast?.departure?.toString())
            if (suspended) change("STATUS", prior?.operationalStatus, value.operationalStatus)
            change("GATE", prior?.departure?.gate, value.departure?.gate)
            change("TERMINAL", prior?.departure?.terminal, value.departure?.terminal)
            if (!suspended) change("STATUS", prior?.operationalStatus, value.operationalStatus)
            if (oldKey != newKey) {
                jdbc.update("""DELETE FROM pulse_delivery d USING pulse_change c WHERE d.change_id=c.change_id
                    AND c.occurrence_id=? AND c.field='TAIL'""", job.occurrence)
                if (swapped) change("TAIL", prior?.registration, value.registration)
            }
            change("DEPARTURE", prior?.revisedDeparture, value.revisedDeparture)
            change("ARRIVAL", prior?.revisedArrival, value.revisedArrival)
            change("BELT", prior?.arrival?.belt, value.arrival?.belt)
            // Collapse only rows eligible for this actual recipient, after quiet hours and preferences.
            if (config.sends) jdbc.update("""WITH ranked AS (
                SELECT d.change_id,d.device_id,row_number() OVER (PARTITION BY d.device_id,d.flight_id ORDER BY
                CASE WHEN c.field='STATUS' AND c.next_value IN ('CANCELLED','DIVERTED','RETURNED','ARRIVED') THEN 0
                     WHEN c.field='GATE' AND c.previous_value IS NOT NULL THEN 1
                     WHEN c.field='TERMINAL' AND c.previous_value IS NOT NULL THEN 2
                     WHEN c.field='STATUS' THEN 3 WHEN c.field='GATE' THEN 4 WHEN c.field='TAIL' THEN 6 ELSE 5 END,
                c.change_id) AS position
                FROM pulse_delivery d JOIN pulse_change c USING(change_id)
                WHERE c.occurrence_id=? AND c.revision=?)
                DELETE FROM pulse_delivery d USING ranked r
                WHERE r.position>1 AND r.change_id=d.change_id AND r.device_id=d.device_id""", job.occurrence, revision)
            accepted.project(now.toEpochMilli(), config.retentionHours, true)
        }

    private fun enqueue(id: Long, occurrence: UUID, field: String, before: String?) {
        val urgent = field == "STATUS" || before != null && field in setOf("GATE", "TERMINAL")
        jdbc.update("""INSERT INTO pulse_delivery(change_id,device_id,user_id,flight_id,watch_version,due_at,expires_at)
            SELECT ?,d.device_id,w.user_id,w.flight_id,w.revision,now(),now()+interval '5 minutes'
            FROM pulse_watch w JOIN pulse_device d USING(user_id) JOIN activity a ON a.id=w.flight_id AND a.user_id=w.user_id
            JOIN flight_activity f ON f.activity_id=a.id
            WHERE w.occurrence_id=? AND a.row_version=w.segment_version AND a.deleted_at IS NULL
            AND f.flight_status='PLANNED' AND w.enabled AND d.expires_at>now() AND w.preferences->>'alerts'='true'
            AND (d.activity_flight_id IS NULL OR d.activity_flight_id=w.flight_id)
            AND (? OR w.preferences->>'baggage' IN ('CHECKED','RECHECK'))
            AND (? OR w.preferences->>'collection'='true')
            AND (? OR w.preferences->>'quietStart' IS NULL OR
              mod(extract(hour FROM now() AT TIME ZONE f.scheduled_departure_zone)::int -
              (w.preferences->>'quietStart')::int + 24,24) >=
              mod((w.preferences->>'quietEnd')::int-(w.preferences->>'quietStart')::int+24,24))
            ON CONFLICT DO NOTHING""", id, occurrence, field != "BELT", field != "TAIL", urgent)
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 30000)
    fun expire() {
        jdbc.update("DELETE FROM pulse_radar_cache WHERE expires_at<=now()")
        jdbc.update("DELETE FROM pulse_delivery WHERE expires_at<=now()")
        jdbc.update("DELETE FROM pulse_device WHERE expires_at<=now() OR session_id IN (SELECT id FROM auth_session WHERE revoked_at IS NOT NULL)")
        jdbc.update("DELETE FROM pulse_schedule_match WHERE matched_at<now()-interval '745 hours'")
        jdbc.update("DELETE FROM pulse_attempt WHERE attempted_at<now()-interval '745 hours'")
        val hours = if (config.storageAllowed) config.retentionHours else 0
        jdbc.update("DELETE FROM pulse_change WHERE occurred_at<=now()-? * interval '1 hour'", hours)
        jdbc.update("UPDATE pulse_occurrence SET reading=NULL WHERE reading IS NOT NULL AND observed_at<=now()-? * interval '1 hour'", hours)
        jdbc.update("""UPDATE pulse_occurrence SET reading=reading-'radar'-'rotations'-'forecast'-'assignedAt'-'registration'-'aircraftModel'
            WHERE (reading->>'assignedAt')::bigint <= extract(epoch FROM now()-? * interval '1 hour') * 1000""", hours)
        // A subsequent status update never extends retention of older movement facts.
        jdbc.update("""UPDATE pulse_occurrence SET reading=reading-'radar'-'rotations'-'forecast'
            WHERE (reading->'radar'->>'historyUntil')::bigint <= extract(epoch FROM now()) * 1000 OR reading->'radar'->>'observed' IS NOT NULL AND
            (reading->'radar'->>'observed')::bigint <= extract(epoch FROM now()-? * interval '1 hour') * 1000 OR EXISTS (
                SELECT 1 FROM jsonb_array_elements(CASE WHEN jsonb_typeof(reading->'radar'->'legs')='array'
                    THEN reading->'radar'->'legs' ELSE '[]'::jsonb END) leg
                WHERE (leg->>'fetchedAt')::bigint <= extract(epoch FROM now()-? * interval '1 hour') * 1000
            )""", hours, hours)
        jdbc.update("""DELETE FROM pulse_occurrence o WHERE arrival_at<=now()-? * interval '1 hour'
            OR NOT EXISTS (SELECT 1 $ACTIVE)""", hours)
    }
}
