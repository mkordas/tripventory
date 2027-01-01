package io.tripventory.shared.domain.briefing

import io.tripventory.shared.api.AirportBriefingDto
import io.tripventory.shared.api.BriefingJourneyDto
import io.tripventory.shared.api.BriefingOfferDto
import io.tripventory.shared.api.BriefingPlaceDto
import io.tripventory.shared.api.BriefingServiceDto
import io.tripventory.shared.api.LoungeProfileDto
import io.tripventory.shared.api.SecurityRuleDto
import io.tripventory.shared.api.TerminalTransferDto
import io.tripventory.shared.api.UserLoungeAccessDto
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

enum class FlightBorderZone { SCHENGEN, NON_SCHENGEN, DOMESTIC, NOT_APPLICABLE, UNKNOWN }
enum class FlightScope { DOMESTIC, INTERNATIONAL, UNKNOWN }
enum class BriefingContextKind { CITY_ARRIVAL, OVERNIGHT_ARRIVAL, TRANSIT, DEPARTURE }
enum class BriefingPhase { OVER_7D, D7_TO_24H, H24_TO_4H, UNDER_4H, AT_AIRPORT, BOARDING, TRANSFER, ARRIVED, POST_FLIGHT }
enum class DecisionCertainty { CONFIRMED, CONDITIONAL, UNKNOWN, CONFLICT }
enum class LoungeMatchStatus { ELIGIBLE, EXCLUDED, UNKNOWN_ZONE, PAID_ONLY, NO_ACCESS_CONFIGURED, CLOSED }

data class FlightContext(
    val segmentId: String,
    val originIata: String,
    val destinationIata: String,
    val originCountryIso: String?,
    val destinationCountryIso: String?,
    val operatingAirline: String?,
    val scheduledDepartureUtc: Instant,
    val estimatedDepartureUtc: Instant? = null,
    val departureTimeZone: TimeZone = TimeZone.UTC,
    val checkInTerminal: String? = null,
    val departureTerminal: String? = null,
    val gate: String? = null,
    val arrivalTerminal: String? = null,
    val isCancelled: Boolean = false,
    val isDeleted: Boolean = false,
    val isArrived: Boolean = false,
    val isTransitNextLeg: Boolean = false,
    val pendingCorrection: Boolean = false,
    val queueType: String = "STANDARD",
)

data class ResolvedFlightZones(
    val scope: FlightScope,
    val borderZone: FlightBorderZone,
)

data class BriefingDecision(
    val decisionId: String,
    val priority: Int,
    val reasonCode: String,
    val args: Map<String, String> = emptyMap(),
    val certainty: DecisionCertainty,
    val phase: BriefingPhase,
    val actionTarget: String? = null,
    val validUntilUtc: Instant? = null,
)

data class TerminalTransferSummary(
    val targetTerminal: String,
    val maxOtherTerminalMinutes: Int?,
    val perOriginMaxMinutes: Map<String, Int?>,
    val unavailableOrigins: List<String>,
    val alertTextKey: String?,
)

data class LiquidsResolution(
    val status: String, // RESOLVED | VARIANT_SELECTION_NEEDED | CONFLICT | EXPIRED | UNKNOWN
    val containerLimitMl: Int?,
    val totalLimitMl: Int?,
    val requiresTransparentBag: Boolean?,
    val removeLiquids: Boolean?,
    val removeElectronics: Boolean?,
    val ruleId: String? = null,
    val candidateRuleIds: List<String> = emptyList(),
)

data class LoungeMatch(
    val branchId: String,
    val name: String,
    val terminal: String,
    val status: LoungeMatchStatus,
    val reasonCode: String,
    val accessId: String? = null,
    val estimatedCostAmount: Double? = null,
    val estimatedCostCurrency: String? = null,
    val usesLimitedVisit: Boolean = false,
)

data class PilotSelectionResult(
    val includedIds: List<String>,
    val excludedIds: List<String>,
)

object FlightZoneResolver {
    private val SCHENGEN_ISO = setOf(
        "AT", "BE", "BG", "HR", "CZ", "DK", "EE", "FI", "FR", "DE",
        "GR", "HU", "IS", "IT", "LV", "LI", "LT", "LU", "MT", "NL",
        "NO", "PL", "PT", "RO", "SK", "SI", "ES", "SE", "CH",
    )

    fun resolve(originCountryIso: String?, destinationCountryIso: String?): ResolvedFlightZones {
        val o = originCountryIso?.uppercase()?.trim().takeUnless { it.isNullOrEmpty() }
        val d = destinationCountryIso?.uppercase()?.trim().takeUnless { it.isNullOrEmpty() }
        if (o == null || d == null) return ResolvedFlightZones(FlightScope.UNKNOWN, FlightBorderZone.UNKNOWN)
        if (o == d) return ResolvedFlightZones(FlightScope.DOMESTIC, FlightBorderZone.DOMESTIC)
        val border = when {
            o in SCHENGEN_ISO && d in SCHENGEN_ISO -> FlightBorderZone.SCHENGEN
            o in SCHENGEN_ISO || d in SCHENGEN_ISO -> FlightBorderZone.NON_SCHENGEN
            else -> FlightBorderZone.NOT_APPLICABLE
        }
        return ResolvedFlightZones(FlightScope.INTERNATIONAL, border)
    }
}

object LiquidsSecurityResolver {
    fun resolve(
        rules: List<SecurityRuleDto>,
        terminal: String?,
        queue: String?,
        direction: String,
        asOfDate: LocalDate,
    ): LiquidsResolution {
        val active = rules.filter { r ->
            val fromOk = r.validFrom?.let { runCatching { LocalDate.parse(it) <= asOfDate }.getOrDefault(false) } ?: true
            val toOk = r.validTo?.let { runCatching { LocalDate.parse(it) >= asOfDate }.getOrDefault(false) } ?: true
            val dirOk = r.direction == "ALL" || r.direction == direction
            fromOk && toOk && dirOk
        }
        if (active.isEmpty()) {
            val hadExpired = rules.any { r -> r.validTo?.let { runCatching { LocalDate.parse(it) < asOfDate }.getOrDefault(false) } == true }
            return LiquidsResolution(if (hadExpired) "EXPIRED" else "UNKNOWN", null, null, null, null, null)
        }
        if (terminal == null) {
            return LiquidsResolution("VARIANT_SELECTION_NEEDED", null, null, null, null, null, candidateRuleIds = active.map { it.id }.sorted())
        }
        val termMatches = active.filter { it.terminal.equals(terminal, ignoreCase = true) || it.terminal == "all" }
        if (termMatches.isEmpty()) {
            return LiquidsResolution("UNKNOWN", null, null, null, null, null)
        }
        val queueMatches = if (!queue.isNullOrBlank()) {
            val exactQ = termMatches.filter { it.queue.equals(queue, ignoreCase = true) }
            if (exactQ.isNotEmpty()) exactQ else termMatches.filter { it.queue == "STANDARD" }
        } else {
            val distinctLimits = termMatches.map { it.containerLimitMl }.distinct()
            if (distinctLimits.size > 1) {
                return LiquidsResolution("VARIANT_SELECTION_NEEDED", null, null, null, null, null, candidateRuleIds = termMatches.map { it.id }.sorted())
            }
            termMatches
        }
        if (queueMatches.isEmpty()) {
            return LiquidsResolution("UNKNOWN", null, null, null, null, null)
        }
        val mostSpecific = queueMatches.maxByOrNull { r ->
            (if (!r.terminal.equals("all", true)) 2 else 0) + (if (!r.queue.equals("STANDARD", true)) 1 else 0)
        }!!
        val sameSpecificity = queueMatches.filter {
            it.terminal.equals(mostSpecific.terminal, true) && it.queue.equals(mostSpecific.queue, true)
        }
        if (sameSpecificity.map { it.containerLimitMl }.distinct().size > 1) {
            return LiquidsResolution("CONFLICT", null, null, null, null, null, candidateRuleIds = sameSpecificity.map { it.id }.sorted())
        }
        return LiquidsResolution(
            status = "RESOLVED",
            containerLimitMl = mostSpecific.containerLimitMl,
            totalLimitMl = mostSpecific.totalLimitMl,
            requiresTransparentBag = mostSpecific.requiresTransparentBag,
            removeLiquids = mostSpecific.removeLiquids,
            removeElectronics = mostSpecific.removeElectronics,
            ruleId = mostSpecific.id,
        )
    }
}

object TerminalTransferResolver {
    /**
     * Computes directional worst-case transfer time X to [targetTerminal] from all other active terminals.
     * Only an explicitly verified all-in [TerminalTransferDto.maxMinutes] is an upper bound.
     * A typical ride duration or service frequency is not a worst-case passenger transfer time.
     * Never infers symmetry or invents missing upper bounds.
     */
    fun computeToTarget(
        transfers: List<TerminalTransferDto>,
        activeTerminals: List<String>,
        targetTerminal: String,
        scenario: String = "PRE_CHECKIN",
    ): TerminalTransferSummary {
        val others = activeTerminals.filter { !it.equals(targetTerminal, ignoreCase = true) }
        if (others.isEmpty()) {
            return TerminalTransferSummary(targetTerminal, null, emptyMap(), emptyList(), null)
        }
        val perOrigin = linkedMapOf<String, Int?>()
        val unavailable = mutableListOf<String>()
        for (origin in others.sorted()) {
            val candidates = transfers.filter {
                it.fromTerminal.equals(origin, ignoreCase = true) &&
                    it.toTerminal.equals(targetTerminal, ignoreCase = true) &&
                    it.scenario == scenario
            }
            val active = candidates.filter { it.status == "ACTIVE" }
            if (active.isEmpty()) {
                perOrigin[origin] = null
                unavailable.add(origin)
                continue
            }
            val bestUpper = active.mapNotNull { it.maxMinutes }.minOrNull()
            perOrigin[origin] = bestUpper
            if (bestUpper == null) unavailable.add(origin)
        }
        val knownAll = unavailable.isEmpty() && perOrigin.values.all { it != null }
        val maxMinutes = if (knownAll) perOrigin.values.filterNotNull().maxOrNull() else null
        val key = when {
            unavailable.isNotEmpty() -> "transfer.warning.unavailable"
            maxMinutes != null -> "transfer.to_target.max_minutes"
            else -> null
        }
        return TerminalTransferSummary(targetTerminal, maxMinutes, perOrigin, unavailable, key)
    }
}

object LoungeMatcher {
    fun match(
        lounges: List<LoungeProfileDto>,
        userAccess: List<UserLoungeAccessDto>,
        flightTerminal: String?,
        zone: FlightBorderZone,
        asOfDate: LocalDate,
        visitLocalTime: String? = null,
    ): List<LoungeMatch> {
        val activeCards = userAccess.filter { card ->
            card.active && (card.validTo?.let { runCatching { LocalDate.parse(it) >= asOfDate }.getOrDefault(false) } ?: true)
        }
        return lounges.sortedBy { it.branchId }.map { lounge ->
            // Terminal check
            if (!flightTerminal.isNullOrBlank() && !lounge.terminal.equals(flightTerminal, ignoreCase = true)) {
                return@map LoungeMatch(lounge.branchId, lounge.name, lounge.terminal, LoungeMatchStatus.EXCLUDED, "WRONG_TERMINAL")
            }
            // Zone check (e.g., Pergolesi Classic Lounge non-Schengen)
            when (lounge.borderZone.uppercase()) {
                "NON_SCHENGEN" -> if (zone == FlightBorderZone.SCHENGEN || zone == FlightBorderZone.DOMESTIC) {
                    return@map LoungeMatch(lounge.branchId, lounge.name, lounge.terminal, LoungeMatchStatus.EXCLUDED, "WRONG_ZONE_NON_SCHENGEN")
                } else if (zone == FlightBorderZone.UNKNOWN) {
                    return@map LoungeMatch(lounge.branchId, lounge.name, lounge.terminal, LoungeMatchStatus.UNKNOWN_ZONE, "CHECK_ZONE")
                }
                "SCHENGEN" -> if (zone == FlightBorderZone.NON_SCHENGEN) {
                    return@map LoungeMatch(lounge.branchId, lounge.name, lounge.terminal, LoungeMatchStatus.EXCLUDED, "WRONG_ZONE_SCHENGEN")
                } else if (zone == FlightBorderZone.UNKNOWN) {
                    return@map LoungeMatch(lounge.branchId, lounge.name, lounge.terminal, LoungeMatchStatus.UNKNOWN_ZONE, "CHECK_ZONE")
                }
            }
            // Hours check (supports overnight ranges crossing midnight, e.g. 20:00-02:00)
            if (!visitLocalTime.isNullOrBlank() && !lounge.hoursLocal.isNullOrBlank()) {
                if (!isOpenAt(lounge.hoursLocal, visitLocalTime)) {
                    return@map LoungeMatch(lounge.branchId, lounge.name, lounge.terminal, LoungeMatchStatus.CLOSED, "CLOSED_AT_VISIT")
                }
            }
            if (activeCards.isEmpty()) {
                val hasPay = lounge.programs.any { it.program == "PAY_PER_USE" }
                return@map LoungeMatch(
                    lounge.branchId,
                    lounge.name,
                    lounge.terminal,
                    if (hasPay) LoungeMatchStatus.PAID_ONLY else LoungeMatchStatus.NO_ACCESS_CONFIGURED,
                    if (hasPay) "PAY_PER_USE_ONLY" else "NO_ACCESS_CONFIGURED",
                    estimatedCostAmount = lounge.walkupPriceAmount?.toDoubleOrNull(),
                    estimatedCostCurrency = lounge.walkupPriceCurrency,
                )
            }
            // Match best eligible card: prefer unlimited or lower cost over consuming limited visits
            val acceptedPrograms = lounge.programs.map { it.program.uppercase() }.toSet()
            val usableCards = activeCards.filter { card ->
                card.program.uppercase() in acceptedPrograms &&
                    (card.visitsLimit == null || card.visitsLimit < 0 || card.visitsUsed < card.visitsLimit)
            }
            if (usableCards.isNotEmpty()) {
                val best = usableCards.sortedWith(
                    compareBy<UserLoungeAccessDto> { if (it.visitsLimit != null && it.visitsLimit > 0) 1 else 0 }
                        .thenBy { it.alias }
                ).first()
                return@map LoungeMatch(
                    lounge.branchId,
                    lounge.name,
                    lounge.terminal,
                    LoungeMatchStatus.ELIGIBLE,
                    "ELIGIBLE_BY_CARD",
                    accessId = best.id,
                    estimatedCostAmount = 0.0,
                    usesLimitedVisit = best.visitsLimit != null && best.visitsLimit > 0,
                )
            }
            val exhausted = activeCards.any { it.program.uppercase() in acceptedPrograms }
            if (exhausted) {
                return@map LoungeMatch(lounge.branchId, lounge.name, lounge.terminal, LoungeMatchStatus.EXCLUDED, "NO_VISITS_LEFT")
            }
            val hasPay = lounge.programs.any { it.program == "PAY_PER_USE" }
            LoungeMatch(
                lounge.branchId,
                lounge.name,
                lounge.terminal,
                if (hasPay) LoungeMatchStatus.PAID_ONLY else LoungeMatchStatus.EXCLUDED,
                if (hasPay) "PAY_PER_USE_ONLY" else "PROGRAM_NOT_ACCEPTED",
                estimatedCostAmount = lounge.walkupPriceAmount?.toDoubleOrNull(),
                estimatedCostCurrency = lounge.walkupPriceCurrency,
            )
        }
    }

    internal fun isOpenAt(range: String, hhmm: String): Boolean {
        val m = Regex("""(\d{2}):(\d{2})\s*-\s*(\d{2}):(\d{2})""").find(range) ?: return true
        val start = m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
        val end = m.groupValues[3].toInt() * 60 + m.groupValues[4].toInt()
        val tm = Regex("""(\d{2}):(\d{2})""").find(hhmm) ?: return true
        val cur = tm.groupValues[1].toInt() * 60 + tm.groupValues[2].toInt()
        return if (start <= end) cur in start..end else (cur >= start || cur <= end)
    }
}

object NextFlightSelector {
    /** Selects the nearest upcoming unflown flight segment using confirmed ETA fallback to STD, stable tie-break by segmentId. */
    fun selectNext(flights: List<FlightContext>, nowUtc: Instant): FlightContext? {
        val seen = mutableSetOf<String>()
        return flights.asSequence()
            .filter { !it.isCancelled && !it.isDeleted && !it.isArrived }
            .filter { seen.add(it.segmentId) }
            .filter { f ->
                val effective = f.estimatedDepartureUtc ?: f.scheduledDepartureUtc
                // Keep delayed flights whose confirmed ETA is still ahead; drop stale unconfirmed past flights (>2h grace).
                if (f.estimatedDepartureUtc != null) f.estimatedDepartureUtc >= nowUtc
                else effective.toEpochMilliseconds() >= nowUtc.toEpochMilliseconds()
            }
            .minWithOrNull(
                compareBy<FlightContext> { (it.estimatedDepartureUtc ?: it.scheduledDepartureUtc).toEpochMilliseconds() }
                    .thenBy { it.segmentId }
            )
    }
}

object SpeedtestUrlParser {
    private val URL_RE = Regex("""https://www\.speedtest\.net/(?:my-result|result)/a/(\d+)""")

    data class ParsedResult(val provider: String, val platform: String, val resultId: String, val canonicalUrl: String)

    /** Pure URL parser preserving resultId as String (real IDs exceed 32-bit Int). Zero network calls. */
    fun parseFromSharedText(sharedText: String): List<ParsedResult> {
        return URL_RE.findAll(sharedText).map { m ->
            val id = m.groupValues[1]
            ParsedResult("speedtest", "a", id, "https://www.speedtest.net/result/a/$id")
        }.distinctBy { it.resultId }.toList()
    }
}

object AirportBriefingResolver {
    /**
     * Evaluates deterministic briefing eligibility for a given [AirportBriefingDto] and [context],
     * powering all 15 TV-1041 pilot scenarios and runtime UI/alert decisions.
     */
    fun selectForContext(
        briefing: AirportBriefingDto,
        context: BriefingContextKind,
        terminal: String?,
        asOfDate: LocalDate,
    ): PilotSelectionResult {
        val placesById = briefing.places.associateBy { it.id }
        val included = linkedSetOf<String>()
        val excluded = linkedSetOf<String>()

        fun matchesTerminal(place: BriefingPlaceDto?): Boolean {
            if (place == null || terminal.isNullOrBlank()) return true
            return place.terminal.equals(terminal, ignoreCase = true) ||
                place.terminal.equals("all", ignoreCase = true) ||
                place.terminal.equals("unspecified", ignoreCase = true)
        }

        fun matchesAirsideConcourse(place: BriefingPlaceDto?): Boolean {
            if (matchesTerminal(place)) return true
            if (place == null || terminal.isNullOrBlank()) return false
            // Concourse sub-id like "t1-mfc" belongs to airside parent terminal "t1".
            return terminal.startsWith("${place.terminal}-", ignoreCase = true)
        }

        for (svc in briefing.services.sortedBy { it.id }) {
            val place = svc.placeId?.let { placesById[it] }
            val isDepOnlyAirsideLounge = svc.category == "LOUNGE" &&
                place?.flow == "DEPARTURES" &&
                place.securitySide == "AIRSIDE"
            val isAirsideTransitOrDepOnly = place?.securitySide == "AIRSIDE" &&
                place.flow in setOf("DEPARTURES", "TRANSIT")
            val isLandsideShower = svc.category == "SHOWER" && place?.securitySide == "LANDSIDE"
            val isLandsidePostImmigration = place?.securitySide == "LANDSIDE" &&
                svc.category in setOf("LOUNGE", "REST", "REST_AREA", "SLEEP", "HOTEL", "ATTRACTION", "TERMINAL_TRANSFER")
            val termOk = matchesTerminal(place)

            when (context) {
                BriefingContextKind.CITY_ARRIVAL -> {
                    if (isDepOnlyAirsideLounge || isAirsideTransitOrDepOnly) excluded.add(svc.id)
                    else if ((termOk && place?.flow in setOf("ARRIVALS", "MIXED", "UNKNOWN")) || isLandsidePostImmigration) {
                        included.add(svc.id)
                    }
                }
                BriefingContextKind.OVERNIGHT_ARRIVAL -> {
                    if (isDepOnlyAirsideLounge || isAirsideTransitOrDepOnly) excluded.add(svc.id)
                    else if (
                        (termOk && svc.category in setOf("LOUNGE", "REST", "REST_AREA", "SLEEP", "HOTEL", "WATER_REFILL")) ||
                        isLandsidePostImmigration
                    ) {
                        included.add(svc.id)
                    }
                }
                BriefingContextKind.TRANSIT -> {
                    if (isLandsideShower || place?.securitySide == "LANDSIDE") excluded.add(svc.id)
                    else if (matchesAirsideConcourse(place) && place?.securitySide != "LANDSIDE") included.add(svc.id)
                }
                BriefingContextKind.DEPARTURE -> {
                    if (termOk) included.add(svc.id)
                }
            }
        }

        val includedDestinations = mutableSetOf<String>()
        for (jrn in briefing.journeys.sortedBy { it.id }) {
            val originPlace = placesById[jrn.origin]
            if (context == BriefingContextKind.CITY_ARRIVAL || context == BriefingContextKind.OVERNIGHT_ARRIVAL) {
                val isLandsideHubOrigin = originPlace?.securitySide == "LANDSIDE"
                if (matchesTerminal(originPlace) || isLandsideHubOrigin) {
                    included.add(jrn.id)
                    includedDestinations.add(jrn.destination.lowercase())
                }
            }
        }

        val journeyById = briefing.journeys.associateBy { it.id }
        for (off in briefing.offers.sortedBy { it.id }) {
            val validToOk = off.validTo?.let { runCatching { LocalDate.parse(it) >= asOfDate }.getOrDefault(false) } ?: true
            val isAdvancePromo = off.conditions?.contains("30 day", ignoreCase = true) == true ||
                off.conditions?.contains("30-day", ignoreCase = true) == true ||
                off.id.contains("advance-30d", ignoreCase = true)
            if (!validToOk) {
                excluded.add(off.id)
            } else if ((context == BriefingContextKind.CITY_ARRIVAL || context == BriefingContextKind.OVERNIGHT_ARRIVAL) && isAdvancePromo) {
                excluded.add(off.id)
            } else {
                val target = off.serviceId ?: off.journeyId
                val sharedDestWalkup = off.journeyId?.let { jid ->
                    journeyById[jid]?.destination?.lowercase() in includedDestinations
                } == true
                if ((target != null && target in included) || sharedDestWalkup) {
                    included.add(off.id)
                }
            }
        }

        return PilotSelectionResult(included.toList(), excluded.toList())
    }

    /** Produces the single canonical decision shared across Overview, Flight List, Flight Details, Passport, and Alerts. */
    fun decide(
        flight: FlightContext,
        briefing: AirportBriefingDto?,
        nowUtc: Instant,
    ): BriefingDecision {
        if (flight.isCancelled) {
            return BriefingDecision("dec-${flight.segmentId}-cancelled", 100, "FLIGHT_CANCELLED", certainty = DecisionCertainty.CONFIRMED, phase = BriefingPhase.ARRIVED)
        }
        if (flight.pendingCorrection) {
            return BriefingDecision("dec-${flight.segmentId}-pending-correction", 95, "PENDING_CORRECTION", certainty = DecisionCertainty.CONDITIONAL, phase = BriefingPhase.H24_TO_4H)
        }
        val effectiveUtc = flight.estimatedDepartureUtc ?: flight.scheduledDepartureUtc
        val minutesUntil = (effectiveUtc.toEpochMilliseconds() - nowUtc.toEpochMilliseconds()) / 60_000L
        val phase = when {
            flight.isArrived -> BriefingPhase.ARRIVED
            flight.isTransitNextLeg -> BriefingPhase.TRANSFER
            minutesUntil <= 45 -> BriefingPhase.BOARDING
            minutesUntil <= 120 -> BriefingPhase.AT_AIRPORT
            minutesUntil <= 240 -> BriefingPhase.UNDER_4H
            minutesUntil <= 1440 -> BriefingPhase.H24_TO_4H
            minutesUntil <= 10080 -> BriefingPhase.D7_TO_24H
            else -> BriefingPhase.OVER_7D
        }
        val term = flight.departureTerminal
        if (term.isNullOrBlank()) {
            return BriefingDecision(
                decisionId = "dec-${flight.segmentId}-confirm-terminal",
                priority = 90,
                reasonCode = "CONFIRM_TERMINAL",
                args = mapOf("iata" to flight.originIata),
                certainty = DecisionCertainty.UNKNOWN,
                phase = phase,
                actionTarget = "terminal_picker",
                validUntilUtc = effectiveUtc,
            )
        }
        val asOfDate = nowUtc.toLocalDateTime(flight.departureTimeZone).date
        val liq = briefing?.let { LiquidsSecurityResolver.resolve(it.securityRules, term, flight.queueType, "DEPARTURES", asOfDate) }
        return when {
            phase == BriefingPhase.BOARDING && !flight.gate.isNullOrBlank() ->
                BriefingDecision("dec-${flight.segmentId}-gate", 92, "GO_TO_GATE", mapOf("gate" to flight.gate, "terminal" to term), DecisionCertainty.CONFIRMED, phase, "gate", effectiveUtc)
            phase == BriefingPhase.UNDER_4H || phase == BriefingPhase.H24_TO_4H ->
                BriefingDecision("dec-${flight.segmentId}-terminal", 85, "HEAD_TO_TERMINAL", mapOf("terminal" to term, "iata" to flight.originIata), DecisionCertainty.CONFIRMED, phase, "terminal", effectiveUtc)
            liq?.status == "RESOLVED" && liq.containerLimitMl != null ->
                BriefingDecision("dec-${flight.segmentId}-liquids", 70, "LIQUIDS_LIMIT", mapOf("limitMl" to liq.containerLimitMl.toString(), "terminal" to term), DecisionCertainty.CONFIRMED, phase, "security", effectiveUtc)
            else ->
                BriefingDecision("dec-${flight.segmentId}-guide", 40, "OPEN_GUIDE", mapOf("terminal" to term, "iata" to flight.originIata), DecisionCertainty.CONFIRMED, phase, "guide", effectiveUtc)
        }
    }
}
