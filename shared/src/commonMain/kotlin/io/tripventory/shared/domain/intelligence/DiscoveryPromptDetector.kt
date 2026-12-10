package io.tripventory.shared.domain.intelligence

import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.RarityTier
import kotlinx.datetime.LocalDate
import kotlin.math.roundToInt

/** What a Discovery Inbox prompt asks about (TV-256). Every prompt is Epistemic Tier C: a dismissible suggestion, never a fact. */
enum class DiscoveryPromptKind {
    /** A same-airport connection of at least the transit threshold but under 12 hours: was it a stay or a transit? */
    BORDERLINE_LAYOVER,

    /** A same-airport connection on one calendar day where at least one flight has no clock time. Defaults to transit. */
    DATE_ONLY_LAYOVER,

    /** Landed at one airport, next flew from another: how did you get between them? */
    OPEN_JAW_GAP,

    /** A rare or UNESCO sight close to a multi-day stay: did you visit? */
    NEARBY_WONDER
}

data class DiscoveryAirport(val id: String, val iata: String?, val coordinates: GeoCoordinate?)

/**
 * One completed flight segment. [departureAtMillis] / [arrivalAtMillis] are `null` for `DATE_ONLY` flights (RV-02):
 * a clock time is never invented. The local calendar days are always present.
 */
data class DiscoveryFlight(
    val flightId: String,
    val origin: DiscoveryAirport,
    val destination: DiscoveryAirport,
    val departureDay: Long,
    val arrivalDay: Long,
    val departureAtMillis: Long? = null,
    val arrivalAtMillis: Long? = null,
    /** The user already chose COUNT or TRANSIT for the landing of this flight: nothing is left to ask. */
    val stayDecided: Boolean = false
)

/** A catalogue sight near a stay. [tier] is the place rarity (`null` when unknown, never guessed). */
data class DiscoverySight(
    val id: String,
    val name: String,
    val coordinates: GeoCoordinate,
    val tier: RarityTier?,
    val unesco: Boolean,
    val alreadyVisited: Boolean = false
)

data class DiscoveryPrompt(
    val key: String,
    val kind: DiscoveryPromptKind,
    /** The flight whose landing the prompt is about. */
    val flightId: String,
    /** The next flight in the user's history, when the prompt compares two flights. */
    val nextFlightId: String? = null,
    val sightId: String? = null,
    val args: List<String> = emptyList()
)

/**
 * Pure, deterministic detector for Discovery Inbox prompts. It reads flights only, never changes them, and never
 * decides for the user: the answer to every prompt is a user action (an existing stay override, or a dismissal).
 */
object DiscoveryPromptDetector {
    const val DEFAULT_TRANSIT_THRESHOLD_MINUTES = 360
    const val BORDERLINE_UPPER_MINUTES = 720
    const val OPEN_JAW_MAX_GAP_DAYS = 30L
    const val OPEN_JAW_MAX_DISTANCE_KM = 1_500.0
    const val WONDER_RADIUS_KM = 80.0
    const val MULTI_DAY_STAY_DAYS = 2L
    const val MAX_WONDERS_PER_STAY = 3
    private const val MILLIS_PER_DAY = 86_400_000L

    fun detect(
        flights: List<DiscoveryFlight>,
        transitThresholdMinutes: Int = DEFAULT_TRANSIT_THRESHOLD_MINUTES,
        sightsNear: (DiscoveryAirport) -> List<DiscoverySight> = { emptyList() }
    ): List<DiscoveryPrompt> {
        val ordered = chronological(flights)
        val prompts = mutableListOf<DiscoveryPrompt>()
        for (index in 0 until ordered.size - 1) {
            val arriving = ordered[index]
            val departing = ordered[index + 1]
            val connection = layoverPrompt(arriving, departing, transitThresholdMinutes)
                ?: openJawPrompt(arriving, departing)
            if (connection != null) prompts += connection
            prompts += wonderPrompts(arriving, departing, sightsNear)
        }
        return prompts.sortedBy { it.kind.ordinal }
    }

    /**
     * Orders flights by local departure day. Within a day, timed flights keep their real order; when the day also holds a
     * `DATE_ONLY` flight (no clock time to compare), the day's flights are chained by airport: each departs where the last landed.
     */
    private fun chronological(flights: List<DiscoveryFlight>): List<DiscoveryFlight> =
        flights.groupBy { it.departureDay }.entries.sortedBy { it.key }.flatMap { (_, day) ->
            if (day.size < 2) day
            else if (day.all { it.departureAtMillis != null }) day.sortedWith(compareBy({ it.departureAtMillis }, { it.flightId }))
            else chainOrder(day)
        }

    private fun chainOrder(group: List<DiscoveryFlight>): List<DiscoveryFlight> {
        val remaining = group.sortedWith(compareBy({ sortKey(it) }, { it.flightId })).toMutableList()
        val chain = mutableListOf<DiscoveryFlight>()
        while (remaining.isNotEmpty()) {
            val next = if (chain.isEmpty()) {
                remaining.firstOrNull { f -> remaining.none { it !== f && it.destination.id == f.origin.id } }
            } else {
                remaining.firstOrNull { it.origin.id == chain.last().destination.id }
            } ?: remaining.first()
            remaining.remove(next)
            chain += next
        }
        return chain
    }

    private fun sortKey(flight: DiscoveryFlight): Long = flight.departureAtMillis ?: (flight.departureDay * MILLIS_PER_DAY)

    private fun layoverPrompt(arriving: DiscoveryFlight, departing: DiscoveryFlight, threshold: Int): DiscoveryPrompt? {
        if (arriving.destination.id != departing.origin.id || arriving.stayDecided) return null
        val iata = arriving.destination.iata ?: return null
        val arrival = arriving.arrivalAtMillis
        val departure = departing.departureAtMillis
        if (arrival != null && departure != null) {
            val stayMinutes = (departure - arrival) / 60_000L
            if (stayMinutes < threshold || stayMinutes >= BORDERLINE_UPPER_MINUTES) return null
            return DiscoveryPrompt(
                key = key(DiscoveryPromptKind.BORDERLINE_LAYOVER, arriving.flightId, departing.flightId),
                kind = DiscoveryPromptKind.BORDERLINE_LAYOVER,
                flightId = arriving.flightId,
                nextFlightId = departing.flightId,
                args = listOf(iata, stayMinutes.toString())
            )
        }
        // At least one side has no clock time: only a same-day connection is a question; it defaults to transit.
        if (arriving.arrivalDay != departing.departureDay) return null
        return DiscoveryPrompt(
            key = key(DiscoveryPromptKind.DATE_ONLY_LAYOVER, arriving.flightId, departing.flightId),
            kind = DiscoveryPromptKind.DATE_ONLY_LAYOVER,
            flightId = arriving.flightId,
            nextFlightId = departing.flightId,
            args = listOf(iata, LocalDate.fromEpochDays(arriving.arrivalDay.toInt()).toString())
        )
    }

    private fun openJawPrompt(arriving: DiscoveryFlight, departing: DiscoveryFlight): DiscoveryPrompt? {
        if (arriving.destination.id == departing.origin.id) return null
        val arrivalIata = arriving.destination.iata ?: return null
        val departureIata = departing.origin.iata ?: return null
        val gapDays = departing.departureDay - arriving.arrivalDay
        if (gapDays < 0 || gapDays > OPEN_JAW_MAX_GAP_DAYS) return null
        val from = arriving.destination.coordinates ?: return null
        val to = departing.origin.coordinates ?: return null
        val distanceKm = FlightDistanceCalculator.greatCircleKm(from, to)
        // A longer gap is far more likely a missing flight than an overland leg, which is a different question.
        if (distanceKm > OPEN_JAW_MAX_DISTANCE_KM) return null
        return DiscoveryPrompt(
            key = key(DiscoveryPromptKind.OPEN_JAW_GAP, arriving.flightId, departing.flightId),
            kind = DiscoveryPromptKind.OPEN_JAW_GAP,
            flightId = arriving.flightId,
            nextFlightId = departing.flightId,
            args = listOf(arrivalIata, departureIata, distanceKm.roundToInt().toString())
        )
    }

    private fun wonderPrompts(
        arriving: DiscoveryFlight,
        departing: DiscoveryFlight,
        sightsNear: (DiscoveryAirport) -> List<DiscoverySight>
    ): List<DiscoveryPrompt> {
        val stayDays = departing.departureDay - arriving.arrivalDay
        if (stayDays < MULTI_DAY_STAY_DAYS) return emptyList()
        val anchor = arriving.destination
        val anchorCoordinates = anchor.coordinates ?: return emptyList()
        val iata = anchor.iata ?: return emptyList()
        return sightsNear(anchor)
            .asSequence()
            .filter { !it.alreadyVisited && (it.unesco || (it.tier != null && it.tier >= RarityTier.RARE)) }
            .map { it to FlightDistanceCalculator.greatCircleKm(anchorCoordinates, it.coordinates) }
            .filter { (_, km) -> km <= WONDER_RADIUS_KM }
            .sortedWith(compareByDescending<Pair<DiscoverySight, Double>> { it.first.tier?.ordinal ?: -1 }.thenBy { it.second }.thenBy { it.first.id })
            .take(MAX_WONDERS_PER_STAY)
            .map { (sight, km) ->
                DiscoveryPrompt(
                    key = key(DiscoveryPromptKind.NEARBY_WONDER, arriving.flightId, sight.id),
                    kind = DiscoveryPromptKind.NEARBY_WONDER,
                    flightId = arriving.flightId,
                    nextFlightId = departing.flightId,
                    sightId = sight.id,
                    args = listOf(sight.name, iata, km.roundToInt().toString(), stayDays.toString())
                )
            }
            .toList()
    }

    private fun key(kind: DiscoveryPromptKind, first: String, second: String) = "${kind.name}|$first|$second"
}
