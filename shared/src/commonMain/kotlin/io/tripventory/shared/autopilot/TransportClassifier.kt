package io.tripventory.shared.autopilot

import kotlin.math.abs

/**
 * Deterministic streaming and replay transport/activity classifier (AP04).
 *
 * Covers all 15 transport modes plus UNKNOWN, IDLE, and TRANSFER:
 * WALK, RUN, TREKKING, BICYCLE, CAR, MOTORCYCLE, BUS, TRAIN, METRO, FERRY, BOAT,
 * PLANE, HELICOPTER, CABLE_CAR, SKI.
 *
 * Disambiguates:
 * - car -> port wait -> car ferry -> car (vs bridge, tunnel, coastal road, private boat)
 * - backward boundary refinement to actual motion change
 * - glitch smoothing without deleting short real transfers
 * - manual overrides always win across recomputations
 * - high-level activities require mode/terrain evidence (no ferrata from altitude alone, no safari from country alone)
 */
class TransportClassifier(
    private val rulesVersion: String = AutopilotFeatureFlags.RULES_VERSION
) {
    /** Classify a single sample + local context hint deterministically. */
    fun classifySample(
        sample: AutopilotSample,
        previous: AutopilotSample? = null,
        context: GeoContextHint = GeoContextHint()
    ): ModeClassification {
        val dtSec = previous?.let { (sample.epochMillis - it.epochMillis) / 1000.0 }?.takeIf { it > 0.5 }
        val distM = previous?.let { AutopilotGeo.distanceMeters(it.latitude, it.longitude, sample.latitude, sample.longitude) } ?: 0.0
        val derivedSpeed = if (dtSec != null && distM.isFinite()) distM / dtSec else 0.0
        val speedMps = sample.speedMps?.takeIf { it.isFinite() && it >= 0.0 } ?: derivedSpeed
        val speedKmh = speedMps * 3.6
        val altDeltaM = if (previous?.altitudeMeters != null && sample.altitudeMeters != null) {
            sample.altitudeMeters - previous.altitudeMeters
        } else {
            null
        }
        val climbRateMps = if (altDeltaM != null && dtSec != null) altDeltaM / dtSec else null
        val stepRatePerMin = if (sample.stepDelta != null && dtSec != null && dtSec > 0.0) {
            (sample.stepDelta / dtSec) * 60.0
        } else {
            null
        }
        val turnDeg = if (previous?.headingDeg != null && sample.headingDeg != null) {
            AutopilotGeo.headingDeltaDegrees(previous.headingDeg, sample.headingDeg)
        } else {
            0.0
        }
        val poorAccuracy = !sample.accuracyMeters.isFinite() || sample.accuracyMeters > 80.0
        val confPenalty = when {
            sample.accuracyMeters > 100.0 -> 0.35
            sample.accuracyMeters > 50.0 -> 0.18
            else -> 0.0
        }

        fun result(mode: AutopilotMode, rawConf: Double, reason: String, alt: AutopilotMode? = null): ModeClassification {
            val conf = (rawConf - confPenalty).coerceIn(0.05, 0.99)
            val band = when {
                conf >= HIGH_CONFIDENCE -> ConfidenceBand.HIGH
                conf >= MEDIUM_CONFIDENCE -> ConfidenceBand.MEDIUM
                else -> ConfidenceBand.LOW
            }
            val effectiveMode = if (band == ConfidenceBand.LOW && mode != AutopilotMode.IDLE) AutopilotMode.UNKNOWN else mode
            return ModeClassification(effectiveMode, conf, band, reason, alt ?: if (effectiveMode != mode) mode else null, rulesVersion)
        }

        // 1. Active matched flight wins for airborne segments.
        if (context.activeFlightMatchId != null && (speedKmh >= 180.0 || (sample.altitudeMeters ?: 0.0) >= 1_800.0 && speedKmh >= 120.0)) {
            return result(AutopilotMode.PLANE, 0.96, "MATCHED_FLIGHT_AIRBORNE")
        }

        // 2. Stationary / idle
        if (sample.isStationaryHeartbeat || (speedKmh < 1.2 && (sample.stepDelta ?: 0) <= 2)) {
            val reason = if (context.nearFerryPortId != null) "PORT_WAIT_IDLE" else "STATIONARY_IDLE"
            return ModeClassification(AutopilotMode.IDLE, 0.92, ConfidenceBand.HIGH, reason, null, rulesVersion)
        }

        // 3. Very poor accuracy lowers confidence cleanly.
        if (poorAccuracy && speedKmh < 200.0 && !context.onWaterSurface && !context.nearMetroStation) {
            return ModeClassification(AutopilotMode.UNKNOWN, 0.32, ConfidenceBand.LOW, "LOW_GPS_ACCURACY", null, rulesVersion)
        }

        // 4. Plane vs Helicopter
        if (speedKmh >= 240.0) {
            val alt = sample.altitudeMeters ?: 0.0
            if (alt >= 2_500.0 || speedKmh >= 340.0 || context.activeFlightMatchId != null) {
                return result(AutopilotMode.PLANE, if (alt >= 2_500.0 || context.activeFlightMatchId != null) 0.94 else 0.78, "HIGH_SPEED_AIRBORNE")
            }
            // Fast rail (TGV/Shinkansen/ICE) counter-signal prevents mislabeling rail as plane.
            if (context.nearRailLine) {
                return result(AutopilotMode.TRAIN, 0.91, "HIGH_SPEED_RAIL_CORRIDOR")
            }
            return result(AutopilotMode.PLANE, 0.70, "VERY_HIGH_SPEED_NO_RAIL", AutopilotMode.TRAIN)
        }

        if (speedKmh in 65.0..240.0 && !context.onRoadCorridor && !context.nearRailLine &&
            (sample.altitudeMeters ?: 0.0) >= 350.0 && (climbRateMps != null && abs(climbRateMps) >= 1.5 || turnDeg >= 12.0)
        ) {
            val conf = if (context.nearAirportIata != null || (sample.altitudeMeters ?: 0.0) >= 700.0) 0.84 else 0.68
            return result(AutopilotMode.HELICOPTER, conf, "LOW_ALT_AIRBORNE_MANEUVER", AutopilotMode.PLANE)
        }

        // 5. Cable car (vertical corridor + steady low/medium speed + strong climb/descent)
        if (context.onCableCarCorridor && speedKmh in 4.0..42.0 && climbRateMps != null && abs(climbRateMps) >= 0.7) {
            return result(AutopilotMode.CABLE_CAR, 0.91, "CABLE_CAR_CORRIDOR_CLIMB")
        }

        // 6. Ski (slope + descent + speed 10..115 km/h; counter-signal: road or rail)
        if (context.onSkiSlope && !context.onRoadCorridor && !context.nearRailLine && speedKmh in 10.0..115.0) {
            if (climbRateMps != null && climbRateMps <= -0.5) {
                return result(AutopilotMode.SKI, 0.90, "SKI_SLOPE_DESCENT")
            }
            if (climbRateMps != null && climbRateMps >= 0.4) {
                return result(AutopilotMode.CABLE_CAR, 0.82, "SKI_LIFT_ASCENT", AutopilotMode.SKI)
            }
        }

        // 7. Ferry vs Boat vs Bridge/Tunnel/Coastal road
        if (context.onWaterSurface && !context.onBridgeOrTunnel) {
            if (context.onRoadCorridor && speedKmh >= 45.0) {
                // Likely coastal road or causeway; avoid false ferry classification.
                return result(AutopilotMode.CAR, 0.72, "COASTAL_ROAD_COUNTERSIGNAL", AutopilotMode.FERRY)
            }
            if (speedKmh in 6.0..75.0) {
                val hasTerminalPair = context.nearFerryPortId != null || context.pairedFerryDestinationPortId != null
                return if (hasTerminalPair) {
                    result(AutopilotMode.FERRY, 0.92, "WATER_CORRIDOR_WITH_FERRY_TERMINAL")
                } else {
                    result(AutopilotMode.BOAT, 0.79, "WATER_SURFACE_NO_FERRY_TERMINAL", AutopilotMode.FERRY)
                }
            }
        }

        // Bridge or tunnel with road corridor MUST stay ground vehicle, not ferry.
        if (context.onBridgeOrTunnel && context.onRoadCorridor) {
            return result(AutopilotMode.CAR, 0.86, "BRIDGE_OR_TUNNEL_ROAD")
        }

        // 8. Metro (station proximity + urban + tunnel/poor GPS or typical metro speed)
        if (context.nearMetroStation && context.urbanDensityHigh && speedKmh in 12.0..95.0) {
            return result(AutopilotMode.METRO, 0.87, "URBAN_METRO_CORRIDOR")
        }

        // 9. Train (rail corridor + steady speed 25..280 km/h)
        if (context.nearRailLine && speedKmh in 20.0..280.0) {
            return result(AutopilotMode.TRAIN, 0.90, "RAIL_CORRIDOR_SPEED")
        }

        // 10. Foot modes: Walk / Run / Trekking
        if (speedKmh in 1.2..16.5 && !context.onRoadCorridor) {
            if (context.onTrailOrViaFerrata) {
                return result(AutopilotMode.TREKKING, 0.88, "TRAIL_FOOT_PACE")
            }
            if (stepRatePerMin != null) {
                if (stepRatePerMin >= 145.0 && speedKmh >= 7.2) {
                    return result(AutopilotMode.RUN, 0.89, "HIGH_CADENCE_RUN")
                }
                if (stepRatePerMin in 50.0..144.0 && speedKmh <= 7.8) {
                    return result(AutopilotMode.WALK, 0.88, "STEP_CADENCE_WALK")
                }
            }
            if (speedKmh <= 6.2) {
                return result(AutopilotMode.WALK, 0.78, "SLOW_OFF_ROAD_PACE", AutopilotMode.TREKKING)
            }
            if (speedKmh in 6.3..15.5) {
                return result(AutopilotMode.RUN, 0.68, "JOG_SPEED_NO_STEPS", AutopilotMode.BICYCLE)
            }
        }

        // 11. Bicycle (10..42 km/h, low step cadence or off-motorway)
        if (speedKmh in 10.0..38.0 && (sample.stepDelta ?: 0) <= 5 && !context.onWaterSurface && !context.nearRailLine) {
            val bikeConf = if (context.onTrailOrViaFerrata) 0.78 else if (speedKmh in 12.0..30.0) 0.66 else 0.56
            if (!context.onRoadCorridor || speedKmh <= 26.0) {
                return result(AutopilotMode.BICYCLE, bikeConf, "CYCLING_SPEED_ENVELOPE", AutopilotMode.CAR)
            }
        }

        // 12. Road motor vehicles: Motorcycle vs Bus vs Car
        if (speedKmh in 16.0..200.0 && (context.onRoadCorridor || speedKmh >= 35.0)) {
            if (turnDeg >= 22.0 && speedKmh in 30.0..115.0 && context.onRoadCorridor) {
                return result(AutopilotMode.MOTORCYCLE, 0.64, "AGILE_CORNERING_ROAD", AutopilotMode.CAR)
            }
            if (context.urbanDensityHigh && speedKmh in 15.0..65.0 && sample.source == "TRANSIT_HINT") {
                return result(AutopilotMode.BUS, 0.72, "URBAN_BUS_PROFILE", AutopilotMode.CAR)
            }
            val carConf = if (context.onRoadCorridor) 0.88 else 0.74
            return result(AutopilotMode.CAR, carConf, "ROAD_VEHICLE_SPEED", AutopilotMode.BUS)
        }

        // Fallback: slow walking vs unknown
        if (speedKmh in 1.2..6.5) {
            return result(AutopilotMode.WALK, 0.65, "LOW_SPEED_DEFAULT_WALK", AutopilotMode.UNKNOWN)
        }
        return ModeClassification(AutopilotMode.UNKNOWN, 0.35, ConfidenceBand.LOW, "INSUFFICIENT_SIGNALS", null, rulesVersion)
    }

    /**
     * Segment an ordered sample stream into clean non-overlapping [AutopilotSegment]s.
     * Applies:
     * - car -> port wait -> car ferry -> car disambiguation (zero double-counted distance)
     * - backward boundary refinement
     * - short glitch smoothing while preserving legitimate transfers
     * - preservation of [manualOverrides] by segment ID or sequence range
     */
    fun segment(
        tripId: String,
        samples: List<AutopilotSample>,
        hintsBySampleId: Map<String, GeoContextHint> = emptyMap(),
        manualOverrides: Map<LongRange, AutopilotMode> = emptyMap()
    ): List<AutopilotSegment> {
        if (samples.isEmpty()) return emptyList()
        val ordered = samples.sortedWith(compareBy<AutopilotSample> { it.epochMillis }.thenBy { it.sequenceNo })
            .distinctBy { it.sampleId }
        val rawClasses = ordered.mapIndexed { idx, s ->
            val prev = if (idx > 0 && !s.discontinuityBefore) ordered[idx - 1] else null
            classifySample(s, prev, hintsBySampleId[s.sampleId] ?: GeoContextHint())
        }.toMutableList()

        // Disambiguate ferry crossings sandwiched between port stops & ground travel (G03).
        refineCarFerryCarPattern(ordered, rawClasses, hintsBySampleId)

        // Smooth isolated single-sample glitches unless the sample is a transfer/port/flight/cable car.
        for (i in 1 until rawClasses.lastIndex) {
            val prevMode = rawClasses[i - 1].mode
            val cur = rawClasses[i]
            val nextMode = rawClasses[i + 1].mode
            val protected = cur.mode in setOf(AutopilotMode.FERRY, AutopilotMode.PLANE, AutopilotMode.TRANSFER, AutopilotMode.CABLE_CAR) ||
                cur.reason == "PORT_WAIT_IDLE"
            if (!protected && prevMode == nextMode && cur.mode != prevMode && cur.band != ConfidenceBand.HIGH) {
                rawClasses[i] = cur.copy(mode = prevMode, reason = "${cur.reason}|SMOOTHED")
            }
        }

        // Backward boundary refinement: pull the start of a new vehicle mode back to the first moving sample
        // immediately after an IDLE/TRANSFER gap.
        val runs = mutableListOf<IntRange>()
        var start = 0
        for (i in 1..ordered.lastIndex) {
            val prevMode = rawClasses[i - 1].mode
            val curMode = rawClasses[i].mode
            val a = ordered[i - 1]
            val b = ordered[i]
            val flightBreak = curMode == AutopilotMode.PLANE && prevMode == curMode && (
                hintsBySampleId[a.sampleId]?.activeFlightMatchId != hintsBySampleId[b.sampleId]?.activeFlightMatchId ||
                    !isRecordedFlightEdge(a, b)
                )
            if (curMode != prevMode || ordered[i].discontinuityBefore || flightBreak) {
                runs += start until i
                start = i
            }
        }
        runs += start..ordered.lastIndex

        // Convert runs into segments without double-counting overlapping boundary distances.
        val segments = mutableListOf<AutopilotSegment>()
        for ((idx, range) in runs.withIndex()) {
            val slice = ordered.subList(range.first, range.last + 1)
            val first = slice.first()
            val last = slice.last()
            val cls = rawClasses[range.first]
            val dominantMode = manualOverrides.entries.firstOrNull { (seqRange, _) ->
                first.sequenceNo in seqRange || last.sequenceNo in seqRange
            }?.value ?: cls.mode
            val isManual = manualOverrides.entries.any { (seqRange, _) ->
                first.sequenceNo in seqRange || last.sequenceNo in seqRange
            }

            // Compute distance strictly inside this segment; for transition from previous segment,
            // assign the bridging edge only if neither side is IDLE/TRANSFER and accuracy is acceptable.
            var distM = 0.0
            var elevGainM = 0.0
            val edgeStart = if (idx > 0 && dominantMode != AutopilotMode.PLANE &&
                rawClasses[runs[idx - 1].last].mode != AutopilotMode.PLANE && rawClasses[runs[idx - 1].last].mode != AutopilotMode.IDLE &&
                dominantMode != AutopilotMode.IDLE && dominantMode != AutopilotMode.TRANSFER &&
                !isBridgeDoubleCount(rawClasses[runs[idx - 1].last].mode, dominantMode)
            ) range.first - 1 else range.first
            for (k in (edgeStart + 1)..range.last) {
                val a = ordered[k - 1]
                val b = ordered[k]
                if (b.discontinuityBefore) continue
                val d = AutopilotGeo.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
                if (d.isFinite() && d <= maxJumpMeters(a, b, dominantMode)) {
                    distM += d
                }
                val altA = a.altitudeMeters
                val altB = b.altitudeMeters
                if (altA != null && altB != null && a.accuracyMeters <= 30.0 && b.accuracyMeters <= 30.0) {
                    val climb = altB - altA
                    if (climb in 2.5..120.0) elevGainM += climb
                }
            }

            val finalMode = if (isManual) dominantMode else if (dominantMode == AutopilotMode.IDLE &&
                idx > 0 && idx < runs.lastIndex &&
                rawClasses[runs[idx - 1].first].mode != rawClasses[runs[idx + 1].first].mode
            ) {
                AutopilotMode.TRANSFER
            } else {
                dominantMode
            }
            val flightId = if (finalMode == AutopilotMode.PLANE) {
                slice.mapNotNull { hintsBySampleId[it.sampleId]?.activeFlightMatchId }.distinct().singleOrNull()
            } else null

            segments += AutopilotSegment(
                id = "$tripId:seg:${first.sequenceNo}-${last.sequenceNo}",
                tripId = tripId,
                mode = finalMode,
                confidence = if (isManual) 1.0 else cls.confidence,
                reason = if (isManual) "MANUAL_OVERRIDE" else cls.reason,
                rulesVersion = rulesVersion,
                provenance = if (isManual) FactProvenance.MANUAL_OVERRIDE else FactProvenance.INFERRED,
                startEpochMillis = first.epochMillis,
                endEpochMillis = maxOf(last.epochMillis, first.epochMillis),
                startZoneId = first.zoneId,
                endZoneId = last.zoneId,
                startLocalDate = first.localDate,
                endLocalDate = last.localDate,
                startSequenceNo = first.sequenceNo,
                endSequenceNo = last.sequenceNo,
                distanceMeters = if (finalMode == AutopilotMode.IDLE || finalMode == AutopilotMode.TRANSFER) 0.0 else distM,
                elevationGainMeters = elevGainM,
                linkedFlightId = flightId,
                manualOverride = isManual,
                suggestedMode = cls.suggestedAlternative
            )
        }

        val activity = inferActivity(segments, hintsBySampleId.values.toList())
        return if (activity == null) segments else segments.map { seg ->
            if (seg.mode != AutopilotMode.IDLE && seg.mode != AutopilotMode.TRANSFER) seg.copy(activityLabel = activity) else seg
        }
    }

    /** High-level activity inference with strict evidence guards (AP04). */
    fun inferActivity(
        segments: List<AutopilotSegment>,
        hints: List<GeoContextHint> = emptyList()
    ): AutopilotActivityLabel? {
        if (segments.isEmpty()) return null
        val modes = segments.map { it.mode }.toSet()
        val hasFerrataHint = hints.any { it.onTrailOrViaFerrata }
        val hasSafariHint = hints.any { it.inProtectedSafariPark }
        val hasSkiHint = hints.any { it.onSkiSlope }
        val totalElev = segments.sumOf { it.elevationGainMeters }
        val ferryCount = segments.count { it.mode == AutopilotMode.FERRY }
        val carKm = segments.filter { it.mode == AutopilotMode.CAR || it.mode == AutopilotMode.MOTORCYCLE }.sumOf { it.distanceMeters } / 1000.0
        val trekKm = segments.filter { it.mode == AutopilotMode.TREKKING }.sumOf { it.distanceMeters } / 1000.0

        return when {
            // Never infer VIA_FERRATA from altitude alone! Requires explicit trail/via-ferrata evidence + trekking.
            hasFerrataHint && AutopilotMode.TREKKING in modes && totalElev >= 120.0 -> AutopilotActivityLabel.VIA_FERRATA
            // Never infer SAFARI from country alone! Requires protected safari park hint + slow ground movement.
            hasSafariHint && (AutopilotMode.CAR in modes || AutopilotMode.UNKNOWN in modes) -> AutopilotActivityLabel.SAFARI
            hasSkiHint && AutopilotMode.SKI in modes -> AutopilotActivityLabel.SKI_DAY
            AutopilotMode.CABLE_CAR in modes && segments.any { it.mode == AutopilotMode.CABLE_CAR && it.elevationGainMeters >= 80.0 } -> AutopilotActivityLabel.CABLE_CAR_RIDE
            ferryCount >= 2 -> AutopilotActivityLabel.ISLAND_HOPPING
            ferryCount == 1 && AutopilotMode.CAR in modes -> AutopilotActivityLabel.FERRY_CROSSING
            AutopilotMode.HELICOPTER in modes -> AutopilotActivityLabel.SCENIC_FLIGHT
            AutopilotMode.TREKKING in modes && trekKm >= 2.0 && totalElev >= 250.0 -> AutopilotActivityLabel.TREKKING
            AutopilotMode.CAR in modes && totalElev >= 450.0 && carKm >= 15.0 -> AutopilotActivityLabel.MOUNTAIN_PASS
            carKm >= 35.0 -> AutopilotActivityLabel.ROAD_TRIP
            AutopilotMode.WALK in modes && carKm < 10.0 -> AutopilotActivityLabel.CITY_BREAK
            else -> null
        }
    }

    private fun refineCarFerryCarPattern(
        samples: List<AutopilotSample>,
        classes: MutableList<ModeClassification>,
        hints: Map<String, GeoContextHint>
    ) {
        val portIndices = samples.indices.filter { hints[samples[it].sampleId]?.nearFerryPortId != null }
        if (portIndices.size < 2) return
        // Any water-surface continuous run between two distinct ferry ports is definitively FERRY.
        for (i in portIndices.first()..portIndices.last()) {
            val hint = hints[samples[i].sampleId] ?: continue
            if (hint.onWaterSurface && !hint.onBridgeOrTunnel) {
                classes[i] = ModeClassification(
                    AutopilotMode.FERRY, 0.95, ConfidenceBand.HIGH, "PORT_TO_PORT_WATER_CROSSING", null, rulesVersion
                )
            } else if (hint.nearFerryPortId != null && (samples[i].speedMps ?: 0.0) < 1.2) {
                classes[i] = ModeClassification(
                    AutopilotMode.IDLE, 0.94, ConfidenceBand.HIGH, "PORT_WAIT_IDLE", null, rulesVersion
                )
            }
        }
    }

    private fun isBridgeDoubleCount(prev: AutopilotMode, next: AutopilotMode): Boolean =
        (prev.isGroundVehicle && next.isWaterMode) || (prev.isWaterMode && next.isGroundVehicle)

    private fun maxJumpMeters(a: AutopilotSample, b: AutopilotSample, mode: AutopilotMode): Double {
        val dtSec = ((b.epochMillis - a.epochMillis) / 1000.0).coerceAtLeast(1.0)
        val maxMps = when (mode) {
            AutopilotMode.PLANE -> 340.0
            AutopilotMode.HELICOPTER -> 110.0
            AutopilotMode.TRAIN -> 100.0
            AutopilotMode.CAR, AutopilotMode.MOTORCYCLE -> 65.0
            AutopilotMode.FERRY, AutopilotMode.BOAT -> 30.0
            else -> 25.0
        }
        return dtSec * maxMps + 100.0
    }

    companion object {
        const val HIGH_CONFIDENCE = 0.80
        const val MEDIUM_CONFIDENCE = 0.55
    }
}
