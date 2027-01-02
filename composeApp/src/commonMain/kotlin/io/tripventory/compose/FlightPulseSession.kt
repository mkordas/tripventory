package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import io.tripventory.shared.api.PulseStateDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow
import io.tripventory.shared.api.PulseBatchDto
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import io.tripventory.shared.api.FlightDetailTimesDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.parseInstantMillis

/** Private, memory-only projection. Drop the whole projection when the account or saved history changes. */
internal class FlightPulseSession(val history: List<SavedFlightOption>, val api: FlightApi? = null,
    private val timeSource: kotlin.time.TimeSource = kotlin.time.TimeSource.Monotonic,
) {
    // Keep the display preference across narrow/wide recomposition and fullscreen.
    var radarUtc by mutableStateOf(false)
    var saved by mutableStateOf(0)
    var accessEpoch by mutableStateOf(0)
        private set
    var hydrated by mutableStateOf(false)
    val states = mutableStateMapOf<String, PulseStateDto>()

    var batchFailed by mutableStateOf(false)
        private set

    fun retryBatch() {
        if (batchFailed) {
            saved++
        }
    }

    private fun stopBatch(denied: Boolean) {
        accessEpoch++
        states.clear()
        waiting.clear()
        deadlines.value = emptyMap()
        byFlight.clear()
        errors.clear()
        batchFailed = !denied
        hydrated = true
    }

    private val waiting = mutableStateMapOf<String, Wait>()
    private data class Wait(val start: kotlin.time.TimeMark, val confirmed: kotlin.time.TimeMark? = null) {
        fun remaining(): Long {
            val elapsed = start.elapsedNow().inWholeMilliseconds
            val remaining = confirmed?.let { 15000L - it.elapsedNow().inWholeMilliseconds } ?: 0L
            return maxOf(15000L - elapsed, minOf(remaining, 30000L - elapsed))
        }
    }
    private val deadlines = MutableStateFlow<Map<String, Wait>>(emptyMap())
    private val errors = mutableStateMapOf<String, Boolean>()

    fun pending(id: String) = errors[id] != true && waiting[id]?.let { it.remaining() > 0 } == true
    fun failed(id: String) = batchFailed || errors[id] == true || (id in waiting && !pending(id))
    fun retrySoon(): Boolean {
        waiting.keys.filterNot(::pending).forEach { errors[it] = true }
        return waiting.keys.any(::pending)
    }

    // A separate deadline invalidates Compose even if the request is still suspended.
    internal suspend fun monitor(
        jitter: (Long) -> Long = { kotlin.random.Random.nextLong(it / 4 + 1) },
        read: suspend () -> PulseBatchDto?,
    ) = coroutineScope {
        val timer = launch {
            deadlines.collectLatest { marks ->
                for ((id, mark) in marks.entries.sortedBy { it.value.remaining() }) {
                    kotlinx.coroutines.delay(mark.remaining().coerceAtLeast(0))
                    if (waiting[id] == mark) errors[id] = true
                }
            }
        }
        try {
            var backoff = 1000L
            var pause = 400L
            val flights = history.associateBy { it.id }
            while (true) {
                val revisions = states.mapValues { it.value.revision }
                val before = flights.mapValues { this@FlightPulseSession[it.value] }
                val batch = try {
                    val response = kotlinx.coroutines.withTimeoutOrNull(10000L) { Result.success(read()) }
                        ?: error("Pulse batch timeout")
                    val result = response.getOrNull()
                    if (result == null) {
                        stopBatch(denied = false)
                        break
                    }
                    result
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val status = (e as? ApiCallException)?.statusCode
                    if (status != null && status in 400..499 && status !in setOf(408, 429)) {
                        stopBatch(denied = status == 401 || status == 403)
                        break
                    }
                    val retry = (e as? ApiCallException)?.retryAfterMillis ?: 0L
                    kotlinx.coroutines.delay(maxOf(retry, backoff + jitter(backoff)))
                    backoff = minOf(backoff * 2, 48000L)
                    continue
                }
                batchFailed = false
                backoff = 1000L
                val rows = batch.flights.associateBy { it.flightId }
                for ((id, revision) in revisions) {
                    if (rows[id] == null && states[id]?.revision == revision && states[id]?.preferences?.enabled == true) {
                        states.remove(id)
                        flights[id]?.let { record(it, null) }
                    }
                }
                batch.flights.forEach { state ->
                    flights[state.flightId]?.let { applyBatchRow(it, state, before[it.id]) }
                }
                hydrated = true
                if (retrySoon()) {
                    kotlinx.coroutines.delay(pause)
                    pause = minOf(pause * 2, 2000L)
                } else {
                    if (rows.values.none { it.preferences.enabled && it.monitoringAvailable }) break
                    kotlinx.coroutines.delay(60000L)
                    pause = 400L
                }
            }
        } finally {
            timer.cancel()
        }
    }

    fun manualPending(flight: SavedFlightOption, data: FlightDetailTimesDto) {
        waiting.remove(flight.id)
        errors.remove(flight.id)
        record(flight, data)
        saved++
    }
    fun fail(id: String) {
        waiting.remove(id)
        errors[id] = true
    }

    fun applyBatchRow(flight: SavedFlightOption, state: PulseStateDto, atRequest: PulseReading?) {
        // An empty response has no observation clock. Never let it erase a later manual refresh.
        if (state.preferences.enabled && (state.reading == null || state.reading?.radarPending == true) && get(flight) !== atRequest) return
        applyState(flight, state)
    }

    fun applyState(flight: SavedFlightOption, state: PulseStateDto) {
        if (state.flightId != flight.id || versions[flight.id] != state.segmentVersion ||
            (states[flight.id]?.revision ?: 0) > state.revision) return
        val prior = states[flight.id]
        val current = get(flight)
        val incoming = state.reading
        if (state.preferences.enabled && incoming != null && current != null &&
            incoming.assignmentRevision < (current.detail?.assignmentRevision ?: 0)) return
        if (state.preferences.enabled && state.revision == prior?.revision && incoming == null && flight.id in waiting) {
            fail(flight.id)
        } else if (!state.preferences.enabled || prior != null && state.revision != prior.revision) {
            waiting.remove(flight.id)
            errors.remove(flight.id)
        }
        states[flight.id] = state
        if (!state.preferences.enabled) {
            if (prior?.preferences?.enabled == true) byFlight.remove(flight.id)
        } else if (incoming == null) {
            if (current?.detail?.segmentVersion == flight.rowVersion) byFlight.remove(flight.id)
        } else {
            // A retention projection can remove data without changing the observation clock.
            val stamp = (incoming.observedAtUtc ?: incoming.receivedAtUtc)?.let(::parseInstantMillis)
            if (current != null && stamp == current.received && current.detail?.assignmentRevision == incoming.assignmentRevision &&
                (current.registration != null && incoming.registration == null ||
                    current.detail?.radar != null && (incoming.radar == null || incoming.radar?.reason == "HISTORY"))) {
                byFlight[flight.id] = current.copy(detail = incoming, registration = incoming.registration,
                    gate = incoming.departure?.gate, revisedArrival = incoming.revisedArrivalUtc?.let(::parseInstantMillis))
            }
            record(flight, incoming)
        }
    }

    private val versions = history.associate { it.id to it.rowVersion }
    private val byFlight = mutableStateMapOf<String, PulseReading>()

    fun impactDeadlines() = byFlight.values.flatMap { reading ->
        listOfNotNull(reading.received, reading.detail?.assignedAt, reading.detail?.forecast?.issued)
            .map { it + 300000L } + listOfNotNull(reading.detail?.radar?.historyUntil)
    }.distinct().sorted()

    fun arrivals(history: List<SavedFlightOption>, now: Long): Map<String, Long> {
        if (byFlight.isEmpty()) return emptyMap()
        return history.mapNotNull { flight ->
            get(flight)?.takeIf { it.fresh(now) && flight.actualArrivalLocal == null }
                ?.arrivalForImpact(now)?.let { flight.id to it }
        }.toMap()
    }

    operator fun get(flight: SavedFlightOption): PulseReading? =
        byFlight[flight.id]?.takeIf { it.rowVersion == flight.rowVersion && flight.status == "PLANNED" }

    fun record(flight: SavedFlightOption, data: FlightDetailTimesDto?) {
        if (flight.status != "PLANNED" || versions[flight.id] != flight.rowVersion) return
        val version = data?.segmentVersion
        if (version != null && version != flight.rowVersion) {
            // A newer server version invalidates this screen even before history reloads.
            if (version > flight.rowVersion) {
                waiting.remove(flight.id)
                errors.remove(flight.id)
                byFlight.remove(flight.id)
            }
            return
        }
        val received = (data?.observedAtUtc ?: data?.receivedAtUtc)?.let(::parseInstantMillis)
        val prior = get(flight)
        if (received != null && prior != null && received < prior.received) return
        if (data?.radarPending == true) {
            val wait = waiting.getOrPut(flight.id) { Wait(timeSource.markNow()) }
            // Only a successful pending response confirms progress. A suspended or
            // failing read cannot move the 15 s deadline. Cap the two dates at 30 s.
            if (received != null && wait.remaining() > 0 && wait.start.elapsedNow().inWholeMilliseconds > 0) {
                waiting[flight.id] = wait.copy(confirmed = timeSource.markNow())
            }
            deadlines.value = waiting.toMap()
            if (received == null) return
        } else {
            waiting.remove(flight.id)
            errors.remove(flight.id)
        }
        if (data == null || received == null) {
            byFlight.remove(flight.id)
            return
        }
        if (prior != null && (received == prior.received && !(prior.detail?.radarPending == true && !data.radarPending) ||
                (prior.detail?.assignmentRevision ?: 0) > data.assignmentRevision)) return
        if (data.departure?.let { it.iata != flight.originIata } == true ||
            data.arrival?.let { it.iata != flight.destinationIata } == true) return
        val before = prior?.gate
        val after = data.departure?.gate
        val changes = prior?.changes.orEmpty()
        val changed = before != null && after != null && before != after
        val history = if (changed) {
            val label = data.receivedAtUtc.orEmpty().take(16).replace('T', ' ')
            (listOf(GateChange(received, label, "$before → $after")) + changes).take(12)
        } else changes
        byFlight[flight.id] = PulseReading(flight.rowVersion, received, after, data.registration,
            data.revisedArrivalUtc?.let(::parseInstantMillis), history,
            if (changed) received else prior?.changedAt?.takeIf { after != null && before == after }, data)
    }
}

internal data class GateChange(val at: Long, val utc: String, val description: String)

internal data class PulseReading(
    val rowVersion: Long, val received: Long, val gate: String?, val registration: String?, val revisedArrival: Long?,
    val changes: List<GateChange>, val changedAt: Long?,
    val detail: FlightDetailTimesDto? = null,
) {
    fun arrivalForImpact(now: Long): Long? {
        if (!fresh(now)) return null
        return revisedArrival ?: detail?.takeIf { data ->
            data.assignedAt?.let { now - it in 0 until 300000L } != false &&
                data.radar?.historyUntil?.let { now < it } != false && !data.assignmentChanged && !data.radarPending
        }?.forecast?.takeIf { it.version == 1 && now - it.issued in 0 until 300000L }?.arrival
    }

    fun accepts(data: FlightDetailTimesDto): Boolean {
        val stamp = (data.observedAtUtc ?: data.receivedAtUtc)?.let(::parseInstantMillis) ?: return false
        if ((detail?.assignmentRevision ?: 0) > data.assignmentRevision) return false
        return stamp > received || stamp == received && gate == data.departure?.gate && registration == data.registration &&
            revisedArrival == data.revisedArrivalUtc?.let(::parseInstantMillis)
    }

    fun fresh(now: Long) = now - received in 0L until 300_000L
    fun alert(now: Long) = changes.firstOrNull()?.takeIf {
        it.at == changedAt && fresh(now) && now - it.at in 0L until 300_000L
    }
}

internal val LocalPulseSession = compositionLocalOf<FlightPulseSession?> { null }

@Composable
internal fun rememberPulseSession(account: String, allowed: Boolean, history: List<SavedFlightOption>, pending: Boolean,
    api: FlightApi? = null,
): FlightPulseSession? {
    val session = remember(account, allowed, history, pending, api) {
        if (allowed && !pending) FlightPulseSession(history, api) else null
    }
    val offline = LocalOffline.current
    val foreground = io.tripventory.compose.motion.rememberMotionAppLifecycle().current
    LaunchedEffect(session, session?.saved, offline, foreground) {
        if (offline || !foreground.inForeground) return@LaunchedEffect
        if (session != null && history.none { it.status == "PLANNED" }) session.hydrated = true
        else if (session != null && api != null) session.monitor { api.pulseBatch() }
    }
    return session
}

@Composable
internal fun impactClock(session: FlightPulseSession?): Long {
    val deadlines = session?.impactDeadlines().orEmpty()
    val foreground = io.tripventory.compose.motion.rememberMotionAppLifecycle().current
    val clock = LocalPulseNow.current
    var checked by remember(deadlines, foreground) { mutableStateOf(clock()) }
    LaunchedEffect(deadlines, foreground) {
        if (foreground.inForeground) for (at in deadlines) {
            if (at > checked) {
                kotlinx.coroutines.delay((at - clock()).coerceAtLeast(0))
                checked = clock()
            }
        }
    }
    return maxOf(checked, pulseClock())
}

@Composable
internal fun pulseConnections(
    flights: List<SavedFlightOption>,
    airports: Map<String, io.tripventory.shared.api.AirportSnapshotEntryDto>,
): Map<String, FlightConnection> {
    val session = LocalPulseSession.current
    val now = impactClock(session)
    val arrivals = if (LocalOffline.current) emptyMap() else session?.arrivals(flights, now).orEmpty()
    return remember(flights, airports, arrivals) { flightConnections(flights, airports, arrivals) }
}
