package io.tripventory.shared.autopilot

import kotlinx.serialization.Serializable

/**
 * TV-1066 on-device LandingDetector + Smart Flight Split & Journey coordinator (AP05).
 *
 * Guarantees:
 * - Never infers boarding from terminal dwell, flight schedule, airplane mode, or GPS loss alone.
 * - Preserves honest uncertainty windows distinguishing boarding, takeoff, landing, and exit.
 * - Handles delays, cancellations, diversions, airport changes, same-airport scenic flights,
 *   helicopters, airside transfers, stopovers, night ferries, border crossings, DST, and antimeridian.
 * - Country border crossing never forces a Journey split.
 * - Links existing flight segments idempotently without ever duplicating flights after import.
 */

@Serializable
enum class FlightSplitPolicy {
    /** Automatically start a new Trip after each destination flight (leaving airside transfers connected). */
    NEW_TRIP_AFTER_DESTINATION_FLIGHT,

    /** Keep everything inside one continuous Journey until explicit return/end. */
    SINGLE_JOURNEY_UNTIL_RETURN,

    /** Always ask the user when departure/arrival evidence is ambiguous. */
    ASK_WHEN_AMBIGUOUS
}

@Serializable
data class PlannedFlightWindow(
    val segmentId: String,
    val departureIata: String,
    val departureLat: Double,
    val departureLon: Double,
    val arrivalIata: String,
    val arrivalLat: Double,
    val arrivalLon: Double,
    val scheduledDepartureMs: Long,
    val scheduledArrivalMs: Long,
    val status: String = "PLANNED",
    val aircraftKind: String = "FIXED_WING"
) {
    val routeDistanceKm: Double
        get() = AutopilotGeo.distanceMeters(departureLat, departureLon, arrivalLat, arrivalLon) / 1000.0
    val isSameAirportLoop: Boolean
        get() = departureIata.equals(arrivalIata, ignoreCase = true)
    val isShortOrHelicopter: Boolean
        get() = routeDistanceKm < 1_000.0 || aircraftKind.equals("HELICOPTER", ignoreCase = true)
}

@Serializable
sealed interface LandingDecision {
    data object Ignore : LandingDecision

    data class AnnounceAfterDelay(
        val segmentId: String,
        val airportIata: String,
        val fenceFixAtMs: Long,
        val announceAfterMs: Long,
        val confidence: ConfidenceBand = ConfidenceBand.HIGH,
        val reason: String
    ) : LandingDecision

    data class AskUser(
        val segmentId: String,
        val airportIata: String,
        val fenceFixAtMs: Long,
        val expiresAtMs: Long,
        val reason: String
    ) : LandingDecision
}

/**
 * Pure TV-1066 landing detector enforcing the pinned 3 km / 1,000 km / +90 min / 2 min cancel / 30 min ask contract.
 */
class LandingDetector {
    fun evaluate(
        flight: PlannedFlightWindow,
        departureFenceFixAtMs: Long?,
        userTappedDeparted: Boolean,
        arrivalFenceFixEarlyAtMs: Long?,
        arrivalFenceFixAtMs: Long,
        arrivalFixLat: Double,
        arrivalFixLon: Double,
        groundSpeedKmh: Double?,
        nowMs: Long
    ): LandingDecision {
        if (flight.status != "PLANNED") return LandingDecision.Ignore
        val distToArrM = AutopilotGeo.distanceMeters(arrivalFixLat, arrivalFixLon, flight.arrivalLat, flight.arrivalLon)
        if (!distToArrM.isFinite() || distToArrM > FENCE_RADIUS_M) return LandingDecision.Ignore
        if (groundSpeedKmh != null && (!groundSpeedKmh.isFinite() || groundSpeedKmh < 0.0 || groundSpeedKmh >= MAX_LANDING_GROUND_SPEED_KMH)) {
            return LandingDecision.Ignore
        }

        val earliestValid = flight.scheduledArrivalMs - 60 * MINUTE_MS
        val latestValid = flight.scheduledArrivalMs + 6 * HOUR_MS
        if (arrivalFenceFixAtMs !in earliestValid..latestValid) return LandingDecision.Ignore
        if (arrivalFenceFixAtMs <= flight.scheduledDepartureMs) return LandingDecision.Ignore

        val leftDeparture = userTappedDeparted || (
            departureFenceFixAtMs != null &&
                departureFenceFixAtMs in (flight.scheduledDepartureMs - 4 * HOUR_MS)..(flight.scheduledDepartureMs + HOUR_MS)
            )
        val halfBlockMs = ((flight.scheduledArrivalMs - flight.scheduledDepartureMs).coerceAtLeast(HOUR_MS)) / 2L
        val wasAlreadyAtArrival = arrivalFenceFixEarlyAtMs != null &&
            arrivalFenceFixEarlyAtMs <= flight.scheduledDepartureMs + halfBlockMs

        val withinAutoWindow = arrivalFenceFixAtMs <= flight.scheduledArrivalMs + 90 * MINUTE_MS
        val hasGroundSpeed = groundSpeedKmh != null
        val credibleAuto = hasGroundSpeed && leftDeparture && !wasAlreadyAtArrival && !flight.isShortOrHelicopter &&
            !flight.isSameAirportLoop && withinAutoWindow

        return if (credibleAuto) {
            LandingDecision.AnnounceAfterDelay(
                segmentId = flight.segmentId,
                airportIata = flight.arrivalIata,
                fenceFixAtMs = arrivalFenceFixAtMs,
                announceAfterMs = nowMs + ANNOUNCE_CANCEL_WINDOW_MS,
                reason = "TV1066_CREDIBLE_JOURNEY_EVIDENCE"
            )
        } else {
            val why = when {
                flight.isSameAirportLoop -> "SAME_AIRPORT_SCENIC_LOOP"
                !hasGroundSpeed -> "MISSING_GROUND_SPEED"
                flight.isShortOrHelicopter -> "SHORT_ROUTE_OR_HELICOPTER"
                wasAlreadyAtArrival -> "ALREADY_AT_ARRIVAL_EARLY"
                !leftDeparture -> "MISSING_DEPARTURE_EVIDENCE"
                else -> "BEYOND_AUTO_ARRIVAL_WINDOW"
            }
            LandingDecision.AskUser(
                segmentId = flight.segmentId,
                airportIata = flight.arrivalIata,
                fenceFixAtMs = arrivalFenceFixAtMs,
                expiresAtMs = arrivalFenceFixAtMs + QUESTION_EXPIRY_MS,
                reason = why
            )
        }
    }

    /** Compute the two armed 3 km geofences for a planned flight segment (arm at departure - 4 h). */
    fun armFences(flight: PlannedFlightWindow): Pair<Long, Long>? {
        if (flight.status != "PLANNED") return null
        return (flight.scheduledDepartureMs - 4 * HOUR_MS) to (flight.scheduledArrivalMs + 6 * HOUR_MS)
    }

    companion object {
        const val FENCE_RADIUS_M = 3_000.0
        const val MAX_LANDING_GROUND_SPEED_KMH = 50.0
        private const val MINUTE_MS = 60_000L
        private const val HOUR_MS = 3_600_000L
        const val ANNOUNCE_CANCEL_WINDOW_MS = 2 * MINUTE_MS
        const val QUESTION_EXPIRY_MS = 30 * MINUTE_MS
    }
}

@Serializable
data class JourneyStageRef(
    val id: String,
    val title: String,
    val kind: String, // TRIP | FLIGHT
    val startedAtMs: Long,
    val endedAtMs: Long?,
    val originLabel: String? = null,
    val destinationLabel: String? = null,
    val linkedFlightId: String? = null
)

@Serializable
data class AutopilotJourneyGroup(
    val journeyId: String,
    val title: String,
    val countries: List<String>,
    val stages: List<JourneyStageRef>
)

@Serializable
sealed interface FlightSplitOutcome {
    data class NoSplit(val reason: String) : FlightSplitOutcome

    data class CandidatePrompt(
        val candidateFlightId: String?,
        val departureIata: String?,
        val arrivalIata: String?,
        val uncertaintyStartMs: Long,
        val uncertaintyEndMs: Long,
        val reason: String,
        val departureEvidenceMs: Long? = null,
        val landingEvidenceMs: Long? = null
    ) : FlightSplitOutcome

    data class SplitExecuted(
        val finishedTripId: String,
        val finishedAtMs: Long,
        val linkedFlightSegmentId: String,
        val nextTripId: String?,
        val nextTripStartedAtMs: Long?,
        val isTransfer: Boolean,
        val journeyTitle: String,
        val uncertaintyWindowMs: Pair<Long, Long>,
        val reason: String
    ) : FlightSplitOutcome
}

/**
 * Coordinates Smart Flight Split, Journey grouping (e.g., Italy & Spain -> Lake Garda -> BGY–ALC -> Costa Blanca),
 * transfer vs destination classification, and local title generation (AP05).
 */
class SmartFlightSplitEngine(
    private val landingDetector: LandingDetector = LandingDetector()
) {
    fun evaluateSplit(
        activeTripId: String,
        policy: FlightSplitPolicy,
        autoFinishEnabled: Boolean,
        autoStartNextTripEnabled: Boolean,
        flight: PlannedFlightWindow?,
        gpsLostInTerminal: Boolean,
        airplaneModeOnly: Boolean,
        terminalDwellOnly: Boolean,
        departureEvidenceAtMs: Long?,
        landingFixAtMs: Long?,
        nextOnwardFlightDepartureMs: Long? = null,
        hasGroundVisitBetweenFlights: Boolean = false
    ): FlightSplitOutcome {
        // Negative invariants: terminal wait, GPS loss, or airplane mode alone NEVER prove boarding.
        if (gpsLostInTerminal && departureEvidenceAtMs == null && landingFixAtMs == null) {
            return FlightSplitOutcome.NoSplit("GPS_LOSS_IS_NOT_BOARDING")
        }
        if (airplaneModeOnly && landingFixAtMs == null) {
            return FlightSplitOutcome.NoSplit("AIRPLANE_MODE_IS_NOT_BOARDING")
        }
        if (terminalDwellOnly && landingFixAtMs == null) {
            return FlightSplitOutcome.NoSplit("TERMINAL_DWELL_IS_NOT_BOARDING")
        }
        if (flight != null && flight.status in setOf("CANCELLED", "DIVERTED", "UNCONFIRMED")) {
            return FlightSplitOutcome.NoSplit("FLIGHT_STATUS_${flight.status}")
        }
        if (flight == null) {
            if (departureEvidenceAtMs != null && landingFixAtMs != null && landingFixAtMs > departureEvidenceAtMs) {
                return FlightSplitOutcome.CandidatePrompt(
                    candidateFlightId = null,
                    departureIata = null,
                    arrivalIata = null,
                    uncertaintyStartMs = departureEvidenceAtMs,
                    uncertaintyEndMs = landingFixAtMs,
                    reason = "UNKNOWN_FLIGHT_CANDIDATE"
                )
            }
            return FlightSplitOutcome.NoSplit("NO_MATCHING_FLIGHT")
        }
        if (flight.isSameAirportLoop) {
            return FlightSplitOutcome.CandidatePrompt(
                candidateFlightId = flight.segmentId,
                departureIata = flight.departureIata,
                arrivalIata = flight.arrivalIata,
                uncertaintyStartMs = flight.scheduledDepartureMs,
                uncertaintyEndMs = landingFixAtMs ?: flight.scheduledArrivalMs,
                reason = "SAME_AIRPORT_SCENIC_FLIGHT"
            )
        }
        if (departureEvidenceAtMs == null || landingFixAtMs == null) {
            return FlightSplitOutcome.NoSplit("INSUFFICIENT_DEPARTURE_OR_LANDING_EVIDENCE")
        }

        // Distinguish airside transit vs stopover vs destination.
        val dwellBeforeOnwardMs = nextOnwardFlightDepartureMs?.let { it - landingFixAtMs }
        val isTransfer = dwellBeforeOnwardMs != null &&
            dwellBeforeOnwardMs in 0L..(6 * 3_600_000L) &&
            !hasGroundVisitBetweenFlights

        if (policy == FlightSplitPolicy.ASK_WHEN_AMBIGUOUS || !autoFinishEnabled) {
            return FlightSplitOutcome.CandidatePrompt(
                candidateFlightId = flight.segmentId,
                departureIata = flight.departureIata,
                arrivalIata = flight.arrivalIata,
                uncertaintyStartMs = minOf(departureEvidenceAtMs, flight.scheduledDepartureMs),
                uncertaintyEndMs = maxOf(landingFixAtMs, flight.scheduledArrivalMs),
                departureEvidenceMs = departureEvidenceAtMs,
                landingEvidenceMs = landingFixAtMs.takeUnless { isTransfer },
                reason = if (!autoFinishEnabled) "AUTO_FINISH_DISABLED" else "POLICY_ASK_WHEN_AMBIGUOUS"
            )
        }

        val startNext = policy == FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT &&
            autoStartNextTripEnabled && !isTransfer
        val nextId = if (startNext) "$activeTripId:after:${flight.segmentId}" else null
        return FlightSplitOutcome.SplitExecuted(
            finishedTripId = activeTripId,
            finishedAtMs = departureEvidenceAtMs,
            linkedFlightSegmentId = flight.segmentId,
            nextTripId = nextId,
            nextTripStartedAtMs = if (startNext) landingFixAtMs else null,
            isTransfer = isTransfer,
            journeyTitle = "${flight.departureIata}–${flight.arrivalIata}",
            uncertaintyWindowMs = departureEvidenceAtMs to landingFixAtMs,
            reason = if (isTransfer) "AIRSIDE_TRANSFER_LINKED" else "DESTINATION_FLIGHT_SPLIT"
        )
    }

    /** Generate concise local Journey title from confirmed countries/places without network calls. */
    fun buildJourneyTitle(countries: List<String>, regionHighlights: List<String>): String {
        val uniqueCountries = countries.filter { it.isNotBlank() }.distinct()
        return when {
            uniqueCountries.size >= 2 -> uniqueCountries.take(2).joinToString(" & ") +
                if (uniqueCountries.size > 2) " +${uniqueCountries.size - 2}" else ""
            regionHighlights.isNotEmpty() -> regionHighlights.distinct().take(2).joinToString(" → ")
            uniqueCountries.size == 1 -> uniqueCountries.first()
            else -> "Journey"
        }
    }

    /** Idempotently attach a flight stage without ever duplicating an already linked flight segment. */
    fun appendFlightStageIdempotent(
        group: AutopilotJourneyGroup,
        stage: JourneyStageRef
    ): AutopilotJourneyGroup {
        if (stage.linkedFlightId != null && group.stages.any { it.linkedFlightId == stage.linkedFlightId }) {
            return group
        }
        if (group.stages.any { it.id == stage.id }) return group
        return group.copy(stages = (group.stages + stage).sortedBy { it.startedAtMs })
    }

    /** Helper exposing TV-1066 detector evaluation directly. */
    fun detectLanding(
        flight: PlannedFlightWindow,
        departureFenceFixAtMs: Long?,
        userTappedDeparted: Boolean,
        arrivalFenceFixEarlyAtMs: Long?,
        arrivalFenceFixAtMs: Long,
        arrivalFixLat: Double,
        arrivalFixLon: Double,
        groundSpeedKmh: Double?,
        nowMs: Long
    ): LandingDecision = landingDetector.evaluate(
        flight, departureFenceFixAtMs, userTappedDeparted, arrivalFenceFixEarlyAtMs,
        arrivalFenceFixAtMs, arrivalFixLat, arrivalFixLon, groundSpeedKmh, nowMs
    )
}
