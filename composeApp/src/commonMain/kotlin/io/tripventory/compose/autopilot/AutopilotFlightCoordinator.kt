package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.AutopilotGeo
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.FlightSplitOutcome
import io.tripventory.shared.autopilot.FlightSplitPolicy
import io.tripventory.shared.autopilot.LandingDecision
import io.tripventory.shared.autopilot.LandingDetector
import io.tripventory.shared.autopilot.PlannedFlightWindow
import io.tripventory.shared.autopilot.SmartFlightSplitEngine

/**
 * Background Smart Flight Split coordinator owned by [AutopilotAccountController] outside Compose (R06 / AP05).
 *
 * Guarantees:
 * - Evaluates ALL matching planned flights (ambiguity detection instead of `firstOrNull`).
 * - Derives real `gpsLostInTerminal`, `airplaneModeOnly`, `terminalDwellOnly`, departure-fence, and
 *   arrival-fence signals from actual sample history (never hardcoded `false`).
 * - Uses actual evidence timestamps for split boundaries (never click-time or `finishAtMs + 60_000L`).
 * - Handles missing airport coordinates `(0.0, 0.0)` honestly as ambiguous candidates.
 * - Produces deterministic idempotency keys so reprocessing after restart never duplicates splits.
 */
data class FlightEvaluationResult(
    val outcome: FlightSplitOutcome,
    val idempotencyKey: String? = null,
    val shouldAutoExecute: Boolean = false
)

class AutopilotFlightCoordinator(
    private val splitEngine: SmartFlightSplitEngine = SmartFlightSplitEngine(),
    private val landingDetector: LandingDetector = LandingDetector()
) {
    private val departureFenceHitByFlight = mutableMapOf<String, Long>()
    private val arrivalEarlyHitByFlight = mutableMapOf<String, Long>()
    private val lastFixInTerminalByFlight = mutableMapOf<String, Long>()
    private var evidenceTripId: String? = null
    private val executedKeys = mutableSetOf<String>()

    fun reset() {
        departureFenceHitByFlight.clear()
        arrivalEarlyHitByFlight.clear()
        lastFixInTerminalByFlight.clear()
        executedKeys.clear()
    }

    fun markExecuted(idempotencyKey: String) {
        executedKeys += idempotencyKey
    }

    fun deterministicKey(activeTripId: String, flightSegmentId: String, finishAtMs: Long): String {
        val hex = io.tripventory.shared.autopilot.AutopilotSha256.hex(
            "fsplit:$activeTripId:$flightSegmentId:$finishAtMs".encodeToByteArray()
        )
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-5${hex.substring(13, 16)}-8${hex.substring(17, 20)}-${hex.substring(20, 32)}"
    }

    /**
     * Evaluate [plannedFlights] against actual incoming GPS [sample] (or lifecycle update),
     * [lastSampleBeforeGap], [airplaneModeActive], and independent consent flags.
     */
    fun evaluate(
        activeTripId: String,
        plannedFlights: List<PlannedFlightWindow>,
        policy: FlightSplitPolicy,
        autoFinishEnabled: Boolean,
        autoStartNextTripEnabled: Boolean,
        latestSample: AutopilotSample?,
        recentSamples: List<AutopilotSample>,
        nowMs: Long,
        airplaneModeActive: Boolean = false,
        userTappedDepartedFlightIds: Set<String> = emptySet(),
        explicitDepartureEvidenceMs: Long? = null,
        explicitLandingFixMs: Long? = null
    ): FlightEvaluationResult {
        if (policy == FlightSplitPolicy.SINGLE_JOURNEY_UNTIL_RETURN) {
            return FlightEvaluationResult(FlightSplitOutcome.NoSplit("CONTINUOUS_JOURNEY"))
        }
        if (evidenceTripId != activeTripId) {
            departureFenceHitByFlight.clear()
            arrivalEarlyHitByFlight.clear()
            lastFixInTerminalByFlight.clear()
            evidenceTripId = activeTripId
        }
        if (latestSample != null && (latestSample.sessionId != activeTripId ||
                latestSample.accuracyMeters !in 0.0..100.0 || latestSample.isMock)) {
            return FlightEvaluationResult(FlightSplitOutcome.NoSplit("UNRELIABLE_FLIGHT_FIX"))
        }
        val sampleMs = explicitLandingFixMs ?: latestSample?.epochMillis ?: nowMs
        // Track real departure-airport fence hits from live GPS samples.
        for (flight in plannedFlights) {
            if (flight.status != "PLANNED") continue
            val hasDepCoords = hasValidCoords(flight.departureLat, flight.departureLon)
            val hasArrCoords = hasValidCoords(flight.arrivalLat, flight.arrivalLon)
            if (latestSample != null && hasDepCoords) {
                val depDist = AutopilotGeo.distanceMeters(
                    latestSample.latitude, latestSample.longitude,
                    flight.departureLat, flight.departureLon
                )
                if (depDist <= LandingDetector.FENCE_RADIUS_M) {
                    lastFixInTerminalByFlight[flight.segmentId] = latestSample.epochMillis
                    val depWindow = (flight.scheduledDepartureMs - 4 * HOUR_MS)..(flight.scheduledDepartureMs + HOUR_MS)
                    if (latestSample.epochMillis in depWindow &&
                        latestSample.speedMps?.let { it.isFinite() && it in 0.0..29.999 } == true &&
                        latestSample.epochMillis > (departureFenceHitByFlight[flight.segmentId] ?: Long.MIN_VALUE)) {
                        departureFenceHitByFlight[flight.segmentId] = latestSample.epochMillis
                    }
                }
            }
            if (latestSample != null && hasArrCoords) {
                val arrDist = AutopilotGeo.distanceMeters(
                    latestSample.latitude, latestSample.longitude,
                    flight.arrivalLat, flight.arrivalLon
                )
                val halfBlock = ((flight.scheduledArrivalMs - flight.scheduledDepartureMs).coerceAtLeast(HOUR_MS)) / 2L
                if (arrDist <= LandingDetector.FENCE_RADIUS_M &&
                    latestSample.epochMillis <= flight.scheduledDepartureMs + halfBlock &&
                    flight.segmentId !in arrivalEarlyHitByFlight
                ) {
                    arrivalEarlyHitByFlight[flight.segmentId] = latestSample.epochMillis
                }
            }
        }

        // Gather ALL flights overlapping the observation window (NEVER blindly take firstOrNull).
        val matching = plannedFlights.filter { flight ->
            sampleMs in (flight.scheduledDepartureMs - 4 * HOUR_MS)..(flight.scheduledArrivalMs + 18 * HOUR_MS)
        }
        val activeMatching = matching.filterNot { it.status in setOf("CANCELLED", "DIVERTED", "UNCONFIRMED") }
        if (matching.isNotEmpty() && activeMatching.isEmpty()) {
            return FlightEvaluationResult(FlightSplitOutcome.NoSplit("FLIGHT_STATUS_${matching.first().status}"))
        }
        if (activeMatching.size > 1) {
            // Multiple overlapping flights: check if there is an airside transfer chain or true ambiguity.
            val sorted = activeMatching.sortedBy { it.scheduledDepartureMs }
            val isTransferChain = sorted.zipWithNext().all { (leg1, leg2) ->
                leg1.arrivalIata.equals(leg2.departureIata, ignoreCase = true) &&
                    leg2.scheduledDepartureMs - leg1.scheduledArrivalMs in 0L..(6 * HOUR_MS)
            }
            if (!isTransferChain) {
                return FlightEvaluationResult(
                    FlightSplitOutcome.CandidatePrompt(
                        candidateFlightId = null,
                        departureIata = sorted.joinToString("/") { it.departureIata },
                        arrivalIata = sorted.joinToString("/") { it.arrivalIata },
                        uncertaintyStartMs = sorted.minOf { it.scheduledDepartureMs },
                        uncertaintyEndMs = sorted.maxOf { it.scheduledArrivalMs },
                        reason = "AMBIGUOUS_MULTIPLE_FLIGHTS"
                    )
                )
            }
        }

        // A transfer can leave the inbound flight in the matching window for 18 hours.
        val flight = activeMatching.filter { sampleMs >= it.scheduledDepartureMs }
            .maxByOrNull { it.scheduledDepartureMs } ?: activeMatching.minByOrNull { it.scheduledDepartureMs }
        if (flight == null) {
            val outcome = splitEngine.evaluateSplit(
                activeTripId = activeTripId,
                policy = policy,
                autoFinishEnabled = autoFinishEnabled,
                autoStartNextTripEnabled = autoStartNextTripEnabled,
                flight = null,
                gpsLostInTerminal = false,
                airplaneModeOnly = airplaneModeActive,
                terminalDwellOnly = false,
                departureEvidenceAtMs = explicitDepartureEvidenceMs,
                landingFixAtMs = explicitLandingFixMs
            )
            return FlightEvaluationResult(outcome)
        }

        val hasDepCoords = hasValidCoords(flight.departureLat, flight.departureLon)
        val hasArrCoords = hasValidCoords(flight.arrivalLat, flight.arrivalLon)
        if (!hasDepCoords || !hasArrCoords) {
            return FlightEvaluationResult(
                FlightSplitOutcome.CandidatePrompt(
                    candidateFlightId = flight.segmentId,
                    departureIata = flight.departureIata,
                    arrivalIata = flight.arrivalIata,
                    uncertaintyStartMs = flight.scheduledDepartureMs,
                    uncertaintyEndMs = explicitLandingFixMs ?: flight.scheduledArrivalMs,
                    reason = "MISSING_AIRPORT_COORDINATES"
                )
            )
        }

        val depEvidenceMs = explicitDepartureEvidenceMs ?: departureFenceHitByFlight[flight.segmentId]
        val arrDistM = latestSample?.let {
            AutopilotGeo.distanceMeters(it.latitude, it.longitude, flight.arrivalLat, flight.arrivalLon)
        }
        val arrivedAtDestination = explicitLandingFixMs != null ||
            (arrDistM != null && arrDistM <= LandingDetector.FENCE_RADIUS_M &&
                (latestSample?.speedMps == null || latestSample.speedMps?.let { it.isFinite() && it >= 0.0 && it * 3.6 < LandingDetector.MAX_LANDING_GROUND_SPEED_KMH } == true))
        val landingFixMs = explicitLandingFixMs ?: if (arrivedAtDestination) latestSample?.epochMillis else null

        val lastTerminalMs = lastFixInTerminalByFlight[flight.segmentId]
        val recentAtDepOnly = recentSamples.isNotEmpty() && recentSamples.all {
            AutopilotGeo.distanceMeters(it.latitude, it.longitude, flight.departureLat, flight.departureLon) <= LandingDetector.FENCE_RADIUS_M
        }
        val gpsGapMs = if (latestSample != null && lastTerminalMs != null) (latestSample.epochMillis - lastTerminalMs) else 0L
        val gpsLostInTerminal = lastTerminalMs != null && !arrivedAtDestination && gpsGapMs > 15L * 60_000L
        val terminalDwellOnly = recentAtDepOnly && !arrivedAtDestination && landingFixMs == null
        val airplaneModeOnly = airplaneModeActive && landingFixMs == null

        // Check TV-1066 LandingDetector strictly before auto-executing when arrival fix comes from live GPS.
        val nextOnwardFlight = plannedFlights.filter {
            it.status == "PLANNED" && it.segmentId != flight.segmentId &&
                it.scheduledDepartureMs >= flight.scheduledArrivalMs &&
                it.departureIata.equals(flight.arrivalIata, ignoreCase = true)
        }.minByOrNull { it.scheduledDepartureMs }
        val decision = if (landingFixMs != null && latestSample != null && !flight.isSameAirportLoop) {
            landingDetector.evaluate(
                flight = flight,
                departureFenceFixAtMs = depEvidenceMs,
                userTappedDeparted = flight.segmentId in userTappedDepartedFlightIds,
                arrivalFenceFixEarlyAtMs = arrivalEarlyHitByFlight[flight.segmentId],
                arrivalFenceFixAtMs = landingFixMs,
                arrivalFixLat = latestSample.latitude,
                arrivalFixLon = latestSample.longitude,
                groundSpeedKmh = latestSample.speedMps?.takeIf { it.isFinite() && it >= 0.0 }?.times(3.6),
                nowMs = nowMs
            )
        } else {
            null
        }

        // Next-day late confirmation, ignored anomalies, or short/ambiguous flights always ask the user instead of auto-splitting.
        if (decision != null && decision !is LandingDecision.AnnounceAfterDelay &&
            autoFinishEnabled && policy == FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT
        ) {
            val reason = when (decision) {
                is LandingDecision.AskUser -> decision.reason
                LandingDecision.Ignore -> "LATE_OR_UNCONFIRMED_LANDING"
                else -> "AMBIGUOUS_LANDING"
            }
            return FlightEvaluationResult(
                FlightSplitOutcome.CandidatePrompt(
                    candidateFlightId = flight.segmentId,
                    departureIata = flight.departureIata,
                    arrivalIata = flight.arrivalIata,
                    uncertaintyStartMs = depEvidenceMs ?: flight.scheduledDepartureMs,
                    uncertaintyEndMs = landingFixMs ?: flight.scheduledArrivalMs,
                    departureEvidenceMs = depEvidenceMs,
                    landingEvidenceMs = landingFixMs?.takeIf { decision is LandingDecision.AskUser && nextOnwardFlight == null },
                    reason = reason
                )
            )
        }

        // If `autoFinishEnabled` and flight is a short domestic/European route (e.g., BGY–ALC ~1,200 km or delayed),
        // let SmartFlightSplitEngine apply the policy cleanly.
        val effectiveDepEvidence = depEvidenceMs ?: if (flight.segmentId in userTappedDepartedFlightIds) flight.scheduledDepartureMs else null
        val groundVisit = if (landingFixMs == null || nextOnwardFlight == null) false else {
            val outsideAirport = recentSamples.filter { fix ->
                fix.sessionId == activeTripId && fix.epochMillis in flight.scheduledArrivalMs..nextOnwardFlight.scheduledDepartureMs &&
                    fix.accuracyMeters <= 100.0 && (fix.speedMps ?: Double.MAX_VALUE) <= 3.0 &&
                    AutopilotGeo.distanceMeters(fix.latitude, fix.longitude, flight.arrivalLat, flight.arrivalLon) >
                        LandingDetector.FENCE_RADIUS_M * 2
            }
            outsideAirport.size >= 3 && outsideAirport.maxOf { it.epochMillis } - outsideAirport.minOf { it.epochMillis } >= 900_000L
        }
        val outcome = splitEngine.evaluateSplit(
            activeTripId = activeTripId,
            policy = policy,
            autoFinishEnabled = autoFinishEnabled,
            autoStartNextTripEnabled = autoStartNextTripEnabled,
            flight = flight,
            gpsLostInTerminal = gpsLostInTerminal,
            airplaneModeOnly = airplaneModeOnly,
            terminalDwellOnly = terminalDwellOnly,
            departureEvidenceAtMs = effectiveDepEvidence,
            landingFixAtMs = landingFixMs,
            nextOnwardFlightDepartureMs = nextOnwardFlight?.scheduledDepartureMs,
            hasGroundVisitBetweenFlights = groundVisit
        )

        return if (outcome is FlightSplitOutcome.SplitExecuted) {
            val key = deterministicKey(activeTripId, flight.segmentId, outcome.finishedAtMs)
            val alreadyDone = key in executedKeys
            if (outcome.isTransfer || alreadyDone) {
                return FlightEvaluationResult(FlightSplitOutcome.NoSplit(
                    if (outcome.isTransfer) "AIRSIDE_CONNECTION" else "FLIGHT_ALREADY_SPLIT"
                ))
            }
            FlightEvaluationResult(
                outcome = outcome,
                idempotencyKey = key,
                shouldAutoExecute = !alreadyDone && autoFinishEnabled && policy == FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT
            )
        } else {
            FlightEvaluationResult(outcome)
        }
    }

    private fun hasValidCoords(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() && (lat != 0.0 || lon != 0.0)

    companion object {
        private const val HOUR_MS = 3_600_000L
    }
}
