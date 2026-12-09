package io.tripventory.shared.domain

import kotlin.math.roundToInt

/** Deterministic, stable rule identifiers surfaced by the flight data quality inbox (TV-040). */
enum class FlightQualityRuleId {
    MISSING_AIRPORT,
    IMPOSSIBLE_DURATION,
    AMBIGUOUS_ZONE,
    UNCONFIRMED_IMPORT
}

enum class FlightQualitySeverity {
    HIGH,
    MEDIUM
}

enum class FlightQualityIssueStatus {
    OPEN,
    RESOLVED,
    DISMISSED
}

enum class FlightQualityTargetKind {
    FLIGHT,
    CSV_IMPORT_ROW
}

/** Deterministic sub-reason codes used for localized inbox explanations. */
object FlightQualityDetailCode {
    const val AIRPORT_MISSING_COORDINATES = "AIRPORT_MISSING_COORDINATES"
    const val AIRPORT_MISSING_IATA = "AIRPORT_MISSING_IATA"
    const val AIRPORT_DEPRECATED = "AIRPORT_DEPRECATED"
    const val CSV_UNKNOWN_AIRPORT = "CSV_UNKNOWN_AIRPORT"
    const val DURATION_TOO_SHORT = "DURATION_TOO_SHORT"
    const val DURATION_TOO_LONG = "DURATION_TOO_LONG"
    const val SPEED_IMPLAUSIBLE = "SPEED_IMPLAUSIBLE"
    const val CSV_INVALID_ROUTE_TIME = "CSV_INVALID_ROUTE_TIME"
    const val GENERIC_UTC_ZONE = "GENERIC_UTC_ZONE"
    const val ZONE_MISMATCH = "ZONE_MISMATCH"
    const val DST_OVERLAP = "DST_OVERLAP"
    const val CSV_INVALID_TIME_ZONE = "CSV_INVALID_TIME_ZONE"
    const val UNCONFIRMED_CSV_FLIGHT = "UNCONFIRMED_CSV_FLIGHT"
}

/** Deterministic proposed-correction summary codes. Proposals stay separate until the user confirms. */
object FlightQualityProposalCode {
    const val CONFIRM_AS_COMPLETED = "CONFIRM_AS_COMPLETED"
    const val CONFIRM_AS_PLANNED = "CONFIRM_AS_PLANNED"
    const val ALIGN_AIRPORT_TIME_ZONE = "ALIGN_AIRPORT_TIME_ZONE"
}

/** Deterministic resolution actions stored when an issue leaves OPEN. */
object FlightQualityResolutionAction {
    const val APPLIED_PROPOSED_CORRECTION = "APPLIED_PROPOSED_CORRECTION"
    const val MARKED_RESOLVED = "MARKED_RESOLVED"
    const val FIXED_EXTERNALLY = "FIXED_EXTERNALLY"
    const val REMOVED_FROM_IMPORT = "REMOVED_FROM_IMPORT"
}

data class QualityMomentSnapshot(
    val localDateTime: String,
    val timeZoneId: String,
    val utcOffset: String,
    val epochMillis: Long
)

data class QualityAirportSnapshot(
    val iataCode: String?,
    val timeZoneId: String?,
    val coordinates: GeoCoordinate?,
    val lifecycleStatus: String = "ACTIVE"
)

/** Proposed correction kept separate from the flight record until explicitly confirmed by the user. */
data class ProposedFlightCorrectionSpec(
    val summaryCode: String,
    val targetStatus: String? = null,
    val actualDeparture: QualityMomentSnapshot? = null,
    val actualArrival: QualityMomentSnapshot? = null,
    val scheduledDeparture: QualityMomentSnapshot? = null,
    val scheduledArrival: QualityMomentSnapshot? = null
)

data class FlightQualityFlightInput(
    val flightId: String,
    val flightNumber: String,
    val status: String,
    val origin: QualityAirportSnapshot,
    val destination: QualityAirportSnapshot,
    val actualDestination: QualityAirportSnapshot? = null,
    val scheduledDeparture: QualityMomentSnapshot,
    val scheduledArrival: QualityMomentSnapshot,
    val actualDeparture: QualityMomentSnapshot? = null,
    val actualArrival: QualityMomentSnapshot? = null,
    val departureDstAmbiguous: Boolean = false,
    val arrivalDstAmbiguous: Boolean = false,
    /** True when the effective departure/arrival zone id is only an alias of the airport's zone (identical rules, e.g. Europe/Kiev vs Europe/Kyiv). */
    val departureZoneIsAirportAlias: Boolean = false,
    val arrivalZoneIsAirportAlias: Boolean = false,
    /** Deterministic zone-alignment proposal computed when local wall-clock time resolves unambiguously in the airport's IANA zone. */
    val proposedAlignedDeparture: QualityMomentSnapshot? = null,
    val proposedAlignedArrival: QualityMomentSnapshot? = null
)

data class FlightQualityCsvRowInput(
    val batchId: String,
    val rowNumber: Int,
    val rowState: String,
    val flightNumber: String?,
    val originIata: String?,
    val destinationIata: String?,
    val issueCodes: Set<String>
)

data class EvaluatedFlightQualityIssue(
    val ruleId: FlightQualityRuleId,
    val severity: FlightQualitySeverity,
    val targetKind: FlightQualityTargetKind,
    val targetKey: String,
    val flightId: String? = null,
    val csvBatchId: String? = null,
    val csvRowNumber: Int? = null,
    val fingerprint: String,
    val detailCode: String,
    val detailArgs: List<String> = emptyList(),
    val proposedCorrection: ProposedFlightCorrectionSpec? = null
)

/**
 * Pure deterministic evaluator for TV-040 flight data quality rules.
 * Never mutates flight records or shifts timestamps automatically.
 */
object FlightQualityRuleEvaluator {
    const val MIN_PLAUSIBLE_DURATION_MINUTES: Long = 10L
    const val MAX_PLAUSIBLE_DURATION_MINUTES: Long = 1_440L
    const val MIN_SPEED_CHECK_DISTANCE_KM: Double = 200.0
    const val MAX_PLAUSIBLE_SPEED_KMH: Double = 1_300.0

    private val GENERIC_ZONES = setOf("UTC", "Z", "GMT", "ETC/UTC", "ETC/GMT", "ETC/GMT+0", "ETC/GMT-0", "UT", "UCT")
    private val AIRPORT_ISSUE_CODES = setOf("UNKNOWN_ORIGIN", "UNKNOWN_DESTINATION", "INVALID_ORIGIN", "INVALID_DESTINATION")
    private val TIME_ZONE_ISSUE_CODES = setOf("INVALID_DEPARTURE_TIME", "INVALID_ARRIVAL_TIME")

    fun isGenericOrOffsetZone(zoneId: String): Boolean {
        val normalized = zoneId.trim().uppercase()
        if (normalized in GENERIC_ZONES) return true
        if (normalized.startsWith("+") || normalized.startsWith("-")) return true
        if (normalized.startsWith("UTC+") || normalized.startsWith("UTC-")) return true
        if (normalized.startsWith("GMT+") || normalized.startsWith("GMT-")) return true
        if (normalized.startsWith("ETC/GMT+") || normalized.startsWith("ETC/GMT-")) return true
        return false
    }

    fun evaluateFlight(input: FlightQualityFlightInput, nowEpochMillis: Long): List<EvaluatedFlightQualityIssue> {
        if (input.status == "CANCELLED") return emptyList()
        val issues = mutableListOf<EvaluatedFlightQualityIssue>()
        val targetKey = "flight:${input.flightId}"
        val effectiveDestination = if (input.status == "DIVERTED" && input.actualDestination != null) {
            input.actualDestination
        } else {
            input.destination
        }
        val effectiveDeparture = input.actualDeparture ?: input.scheduledDeparture
        val effectiveArrival = input.actualArrival ?: input.scheduledArrival

        // 1. Unconfirmed import
        if (input.status == "UNCONFIRMED") {
            val inPast = effectiveArrival.epochMillis <= nowEpochMillis
            val proposal = if (inPast) {
                ProposedFlightCorrectionSpec(
                    summaryCode = FlightQualityProposalCode.CONFIRM_AS_COMPLETED,
                    targetStatus = "COMPLETED",
                    actualDeparture = input.actualDeparture ?: input.scheduledDeparture,
                    actualArrival = input.actualArrival ?: input.scheduledArrival
                )
            } else {
                ProposedFlightCorrectionSpec(
                    summaryCode = FlightQualityProposalCode.CONFIRM_AS_PLANNED,
                    targetStatus = "PLANNED"
                )
            }
            issues += EvaluatedFlightQualityIssue(
                ruleId = FlightQualityRuleId.UNCONFIRMED_IMPORT,
                severity = FlightQualitySeverity.MEDIUM,
                targetKind = FlightQualityTargetKind.FLIGHT,
                targetKey = targetKey,
                flightId = input.flightId,
                fingerprint = "UNCONFIRMED|${input.status}|${effectiveDeparture.epochMillis}|${effectiveArrival.epochMillis}",
                detailCode = FlightQualityDetailCode.UNCONFIRMED_CSV_FLIGHT,
                detailArgs = listOf(input.flightNumber),
                proposedCorrection = proposal
            )
        }

        // 2. Missing / incomplete airport metadata
        evaluateAirportCompleteness(input.origin, effectiveDestination)?.let { (detailCode, args) ->
            issues += EvaluatedFlightQualityIssue(
                ruleId = FlightQualityRuleId.MISSING_AIRPORT,
                severity = FlightQualitySeverity.HIGH,
                targetKind = FlightQualityTargetKind.FLIGHT,
                targetKey = targetKey,
                flightId = input.flightId,
                fingerprint = "MISSING_AIRPORT|$detailCode|${args.joinToString(",")}",
                detailCode = detailCode,
                detailArgs = args,
                proposedCorrection = null
            )
        }

        // 3. Impossible duration or implausible implied ground speed
        evaluateDuration(effectiveDeparture, effectiveArrival, input.origin.coordinates, effectiveDestination.coordinates)
            ?.let { (detailCode, args) ->
                issues += EvaluatedFlightQualityIssue(
                    ruleId = FlightQualityRuleId.IMPOSSIBLE_DURATION,
                    severity = FlightQualitySeverity.HIGH,
                    targetKind = FlightQualityTargetKind.FLIGHT,
                    targetKey = targetKey,
                    flightId = input.flightId,
                    fingerprint = "IMPOSSIBLE_DURATION|$detailCode|${effectiveDeparture.epochMillis}|${effectiveArrival.epochMillis}",
                    detailCode = detailCode,
                    detailArgs = args,
                    proposedCorrection = null
                )
            }

        // 4. Ambiguous or mismatched time zones
        evaluateZoneAmbiguity(input, effectiveDeparture, effectiveArrival, effectiveDestination)?.let { issues += it }

        // Never offer one-click confirmation of a flight that still has blocking (HIGH) data problems.
        if (issues.any { it.severity == FlightQualitySeverity.HIGH }) {
            for (i in issues.indices) {
                if (issues[i].ruleId == FlightQualityRuleId.UNCONFIRMED_IMPORT) issues[i] = issues[i].copy(proposedCorrection = null)
            }
        }
        return issues
    }

    fun evaluateCsvImportRow(input: FlightQualityCsvRowInput): List<EvaluatedFlightQualityIssue> {
        if (input.rowState != "INVALID") return emptyList()
        val issues = mutableListOf<EvaluatedFlightQualityIssue>()
        val targetKey = "csv:${input.batchId}:${input.rowNumber}"

        val airportCodes = input.issueCodes.intersect(AIRPORT_ISSUE_CODES).sorted()
        if (airportCodes.isNotEmpty()) {
            val missingCodes = buildList {
                if ("UNKNOWN_ORIGIN" in airportCodes || "INVALID_ORIGIN" in airportCodes) {
                    add(input.originIata?.takeIf(String::isNotBlank) ?: "?")
                }
                if ("UNKNOWN_DESTINATION" in airportCodes || "INVALID_DESTINATION" in airportCodes) {
                    add(input.destinationIata?.takeIf(String::isNotBlank) ?: "?")
                }
            }
            issues += EvaluatedFlightQualityIssue(
                ruleId = FlightQualityRuleId.MISSING_AIRPORT,
                severity = FlightQualitySeverity.HIGH,
                targetKind = FlightQualityTargetKind.CSV_IMPORT_ROW,
                targetKey = targetKey,
                csvBatchId = input.batchId,
                csvRowNumber = input.rowNumber,
                fingerprint = "CSV_AIRPORT|${airportCodes.joinToString(",")}|${missingCodes.joinToString(",")}",
                detailCode = FlightQualityDetailCode.CSV_UNKNOWN_AIRPORT,
                detailArgs = listOf(input.rowNumber.toString(), missingCodes.joinToString(", ")),
                proposedCorrection = null
            )
        }

        if ("INVALID_ROUTE_TIME" in input.issueCodes) {
            issues += EvaluatedFlightQualityIssue(
                ruleId = FlightQualityRuleId.IMPOSSIBLE_DURATION,
                severity = FlightQualitySeverity.HIGH,
                targetKind = FlightQualityTargetKind.CSV_IMPORT_ROW,
                targetKey = targetKey,
                csvBatchId = input.batchId,
                csvRowNumber = input.rowNumber,
                fingerprint = "CSV_DURATION|INVALID_ROUTE_TIME|${input.rowNumber}",
                detailCode = FlightQualityDetailCode.CSV_INVALID_ROUTE_TIME,
                detailArgs = listOf(input.rowNumber.toString()),
                proposedCorrection = null
            )
        }

        val tzCodes = input.issueCodes.intersect(TIME_ZONE_ISSUE_CODES).sorted()
        if (tzCodes.isNotEmpty()) {
            issues += EvaluatedFlightQualityIssue(
                ruleId = FlightQualityRuleId.AMBIGUOUS_ZONE,
                severity = FlightQualitySeverity.MEDIUM,
                targetKind = FlightQualityTargetKind.CSV_IMPORT_ROW,
                targetKey = targetKey,
                csvBatchId = input.batchId,
                csvRowNumber = input.rowNumber,
                fingerprint = "CSV_TZ|${tzCodes.joinToString(",")}|${input.rowNumber}",
                detailCode = FlightQualityDetailCode.CSV_INVALID_TIME_ZONE,
                detailArgs = listOf(input.rowNumber.toString()),
                proposedCorrection = null
            )
        }

        return issues
    }

    private fun evaluateAirportCompleteness(
        origin: QualityAirportSnapshot,
        destination: QualityAirportSnapshot
    ): Pair<String, List<String>>? {
        val airports = listOf(origin, destination)
        val missingIata = airports.filter { it.iataCode.isNullOrBlank() }
        if (missingIata.isNotEmpty()) {
            return FlightQualityDetailCode.AIRPORT_MISSING_IATA to listOf(
                airports.mapNotNull { it.iataCode?.takeIf(String::isNotBlank) }.ifEmpty { listOf("?") }.joinToString(" / ")
            )
        }
        val deprecated = airports.filter { it.lifecycleStatus in setOf("DEPRECATED", "MERGED") }
        if (deprecated.isNotEmpty()) {
            return FlightQualityDetailCode.AIRPORT_DEPRECATED to listOf(
                deprecated.mapNotNull { it.iataCode }.joinToString(", ")
            )
        }
        val missingCoords = airports.filter { it.coordinates == null }
        if (missingCoords.isNotEmpty()) {
            return FlightQualityDetailCode.AIRPORT_MISSING_COORDINATES to listOf(
                missingCoords.mapNotNull { it.iataCode }.joinToString(", ")
            )
        }
        return null
    }

    /** Detail code when a flight's duration or implied speed is impossible, else null. Shared by the inbox and CSV preview. */
    fun durationProblem(
        departureEpochMillis: Long,
        arrivalEpochMillis: Long,
        originCoords: GeoCoordinate?,
        destinationCoords: GeoCoordinate?
    ): String? = evaluateDuration(
        QualityMomentSnapshot("", "", "", departureEpochMillis),
        QualityMomentSnapshot("", "", "", arrivalEpochMillis),
        originCoords,
        destinationCoords
    )?.first

    private fun evaluateDuration(
        departure: QualityMomentSnapshot,
        arrival: QualityMomentSnapshot,
        originCoords: GeoCoordinate?,
        destinationCoords: GeoCoordinate?
    ): Pair<String, List<String>>? {
        val durationMillis = arrival.epochMillis - departure.epochMillis
        val durationMinutes = durationMillis / 60_000L
        if (durationMinutes < MIN_PLAUSIBLE_DURATION_MINUTES) {
            return FlightQualityDetailCode.DURATION_TOO_SHORT to listOf(durationMinutes.toString())
        }
        if (durationMinutes > MAX_PLAUSIBLE_DURATION_MINUTES) {
            return FlightQualityDetailCode.DURATION_TOO_LONG to listOf(durationMinutes.toString())
        }
        if (originCoords != null && destinationCoords != null) {
            val distanceKm = FlightDistanceCalculator.greatCircleKm(originCoords, destinationCoords)
            if (distanceKm >= MIN_SPEED_CHECK_DISTANCE_KM) {
                val hours = durationMillis.toDouble() / 3_600_000.0
                if (hours > 0.0) {
                    val speedKmh = distanceKm / hours
                    if (speedKmh > MAX_PLAUSIBLE_SPEED_KMH) {
                        return FlightQualityDetailCode.SPEED_IMPLAUSIBLE to listOf(
                            distanceKm.roundToInt().toString(),
                            durationMinutes.toString(),
                            speedKmh.roundToInt().toString()
                        )
                    }
                }
            }
        }
        return null
    }

    private fun evaluateZoneAmbiguity(
        input: FlightQualityFlightInput,
        effectiveDeparture: QualityMomentSnapshot,
        effectiveArrival: QualityMomentSnapshot,
        effectiveDestination: QualityAirportSnapshot
    ): EvaluatedFlightQualityIssue? {
        val targetKey = "flight:${input.flightId}"
        val depGeneric = isGenericOrOffsetZone(effectiveDeparture.timeZoneId)
        val arrGeneric = isGenericOrOffsetZone(effectiveArrival.timeZoneId)
        val depMismatch = input.origin.timeZoneId != null && effectiveDeparture.timeZoneId != input.origin.timeZoneId && !input.departureZoneIsAirportAlias
        val arrMismatch = effectiveDestination.timeZoneId != null && effectiveArrival.timeZoneId != effectiveDestination.timeZoneId && !input.arrivalZoneIsAirportAlias

        val detail: Pair<String, List<String>>? = when {
            (depGeneric && input.origin.timeZoneId != null) || (arrGeneric && effectiveDestination.timeZoneId != null) -> {
                val badZone = if (depGeneric && input.origin.timeZoneId != null) effectiveDeparture.timeZoneId else effectiveArrival.timeZoneId
                val expectedZone = if (depGeneric && input.origin.timeZoneId != null) input.origin.timeZoneId!! else effectiveDestination.timeZoneId!!
                FlightQualityDetailCode.GENERIC_UTC_ZONE to listOf(badZone, expectedZone)
            }
            depMismatch || arrMismatch -> {
                val actualZone = if (depMismatch) effectiveDeparture.timeZoneId else effectiveArrival.timeZoneId
                val expectedZone = if (depMismatch) input.origin.timeZoneId!! else effectiveDestination.timeZoneId!!
                FlightQualityDetailCode.ZONE_MISMATCH to listOf(actualZone, expectedZone)
            }
            (input.departureDstAmbiguous || input.arrivalDstAmbiguous) && input.status == "UNCONFIRMED" -> {
                val moment = if (input.departureDstAmbiguous) effectiveDeparture else effectiveArrival
                FlightQualityDetailCode.DST_OVERLAP to listOf(moment.localDateTime, moment.timeZoneId)
            }
            else -> null
        }

        if (detail == null) return null

        val proposal = if (
            (detail.first == FlightQualityDetailCode.GENERIC_UTC_ZONE || detail.first == FlightQualityDetailCode.ZONE_MISMATCH) &&
            (input.proposedAlignedDeparture != null || input.proposedAlignedArrival != null)
        ) {
            // Align each side independently: the proposed moment was derived from the effective (actual-else-scheduled)
            // wall-clock, so it must be written back to the same field family it came from.
            ProposedFlightCorrectionSpec(
                summaryCode = FlightQualityProposalCode.ALIGN_AIRPORT_TIME_ZONE,
                actualDeparture = input.proposedAlignedDeparture.takeIf { input.actualDeparture != null },
                scheduledDeparture = input.proposedAlignedDeparture.takeIf { input.actualDeparture == null },
                actualArrival = input.proposedAlignedArrival.takeIf { input.actualArrival != null },
                scheduledArrival = input.proposedAlignedArrival.takeIf { input.actualArrival == null }
            )
        } else {
            null
        }

        return EvaluatedFlightQualityIssue(
            ruleId = FlightQualityRuleId.AMBIGUOUS_ZONE,
            severity = FlightQualitySeverity.MEDIUM,
            targetKind = FlightQualityTargetKind.FLIGHT,
            targetKey = targetKey,
            flightId = input.flightId,
            fingerprint = "AMBIGUOUS_ZONE|${detail.first}|${effectiveDeparture.timeZoneId}|${effectiveDeparture.utcOffset}|${effectiveArrival.timeZoneId}|${effectiveArrival.utcOffset}",
            detailCode = detail.first,
            detailArgs = detail.second,
            proposedCorrection = proposal
        )
    }
}
