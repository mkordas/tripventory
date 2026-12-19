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
    val stayDecided: Boolean = false,
    /** That choice (`COUNT` or `TRANSIT`), when known: a landing treated as transit leaves no time to ask about sights. */
    val stayMode: String? = null,
    /** Local minute of the day of the landing (0..1439); `null` for `DATE_ONLY` flights, whose clock time is unknown. */
    val arrivalMinuteOfDay: Int? = null
)

/** A catalogue sight near a stay. [tier] is the place rarity (`null` when unknown, never guessed). */
data class DiscoverySight(
    val id: String,
    val name: String,
    val coordinates: GeoCoordinate,
    val tier: RarityTier?,
    val unesco: Boolean,
    val alreadyVisited: Boolean = false,
    /** `place_detail.category_code` (`LANDMARK`, `PARK`, `VOLCANO`, ...); picks the pin shown for the sight. */
    val categoryCode: String? = null,
    /** Canonical GeoEntity artwork identifier, resolved by the catalogue. */
    val artKey: String? = null
)

data class DiscoveryPrompt(
    val key: String,
    val kind: DiscoveryPromptKind,
    /** The flight whose landing the prompt is about. */
    val flightId: String,
    /** The next flight in the user's history, when the prompt compares two flights. */
    val nextFlightId: String? = null,
    val sightId: String? = null,
    /** The sight's `place_detail.category_code`, when known. */
    val sightCategory: String? = null,
    /** Whether the sight is a UNESCO World Heritage Site; the question and the card always say so. */
    val unesco: Boolean = false,
    val args: List<String> = emptyList(),
    /** Wonder prompts: the earliest realistic local date (`yyyy-MM-dd`) and time (`HH:mm`) of reaching the sight. The time is `null` without a landing clock time. */
    val suggestedDate: String? = null,
    val suggestedTime: String? = null,
    /** Wonder prompts: the local date (`yyyy-MM-dd`) and time (`HH:mm`, `null` without a clock time) the flight landed. */
    val arrivalDate: String? = null,
    val arrivalTime: String? = null,
    /** Wonder prompts: one-way car minutes from the airport. */
    val driveMinutes: Int? = null,
    /** Open-jaw prompts: the geo entity ids of the arrival and the departure airport, used to prefill a trip between the airports (TV-289). */
    val airportIds: List<String> = emptyList(),
    /** Explicit producer-supplied road-trip source; never inferred from airport stops (TV-359). */
    val roadTripId: String? = null,
    /** Explicit producer-supplied GPX candidate source, not a landmark ID (TV-359). */
    val gpxCandidateId: String? = null,
    /** Connection prompts: whether the stay already counts without an answer (the canonical landing decision: gap at or above the user's transit limit). `null` for other kinds. */
    val countedByDefault: Boolean? = null,
    /** Wonder prompts: canonical GeoEntity artwork identifier. */
    val artKey: String? = null
)

/**
 * Pure, deterministic detector for Discovery Inbox prompts. It reads flights only, never changes them, and never
 * decides for the user: the answer to every prompt is a user action (an existing stay override, or a dismissal).
 */
object DiscoveryPromptDetector {
    const val DEFAULT_TRANSIT_THRESHOLD_MINUTES = 360
    /** Connections from this length (or the user's lower threshold) up to [BORDERLINE_UPPER_MINUTES] are worth asking about. */
    const val BORDERLINE_LOWER_MINUTES = 240
    const val BORDERLINE_UPPER_MINUTES = 720
    const val OPEN_JAW_MAX_GAP_DAYS = 30L
    const val OPEN_JAW_MAX_DISTANCE_KM = 1_500.0
    const val WONDER_RADIUS_KM = 100.0

    /** Between two flights this far apart the user was living or staying there, not passing through: nearby sights are not asked about. */
    const val WONDER_MAX_STAY_DAYS = 30L

    /** The user can widen the sight search in steps of [WONDER_RADIUS_STEP_KM] up to this distance. */
    const val WONDER_MAX_RADIUS_KM = 500.0
    const val WONDER_RADIUS_STEP_KM = 100

    /** At most this much driving a day; every extra day also needs a night's rest. */
    const val MAX_DRIVING_MINUTES_PER_DAY = 480
    const val OVERNIGHT_REST_MINUTES = 960

    /** Without clock times only a stay of at least this many calendar days is long enough for a day trip. */
    const val MULTI_DAY_STAY_DAYS = 2L

    // Realistic day-trip budget: time to leave the airport, to get back, to travel by car, and to actually be there.
    const val POST_LANDING_BUFFER_MINUTES = 60
    const val PRE_DEPARTURE_BUFFER_MINUTES = 120
    const val MIN_TIME_ON_SITE_MINUTES = 60
    const val CAR_SPEED_KMH = 70.0

    /** Roads are longer than the straight line between two points. */
    const val ROAD_DETOUR_FACTOR = 1.3
    const val MAX_WONDERS_PER_STAY = 3
    private const val MILLIS_PER_DAY = 86_400_000L

    fun detect(
        flights: List<DiscoveryFlight>,
        transitThresholdMinutes: Int = DEFAULT_TRANSIT_THRESHOLD_MINUTES,
        wonderRadiusKm: Double = WONDER_RADIUS_KM,
        isDismissed: (String) -> Boolean = { false },
        sightsNear: (DiscoveryAirport) -> List<DiscoverySight> = { emptyList() }
    ): List<DiscoveryPrompt> {
        val ordered = chronological(flights)
        val prompts = mutableListOf<DiscoveryPrompt>()
        val wonders = mutableListOf<WonderCandidate>()
        for (index in 0 until ordered.size - 1) {
            val arriving = ordered[index]
            val departing = ordered[index + 1]
            val connection = layoverPrompt(arriving, departing, transitThresholdMinutes)
                ?: openJawPrompt(arriving, departing)
            if (connection != null) prompts += connection
            wonders += wonderCandidates(arriving, departing, transitThresholdMinutes, wonderRadiusKm, isDismissed, sightsNear)
        }
        prompts += pickWonders(wonders)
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
            if (stayMinutes < minOf(threshold, BORDERLINE_LOWER_MINUTES) || stayMinutes >= BORDERLINE_UPPER_MINUTES) return null
            return DiscoveryPrompt(
                key = key(DiscoveryPromptKind.BORDERLINE_LAYOVER, arriving.flightId, departing.flightId),
                kind = DiscoveryPromptKind.BORDERLINE_LAYOVER,
                flightId = arriving.flightId,
                nextFlightId = departing.flightId,
                args = listOf(iata, stayMinutes.toString()),
                countedByDefault = stayMinutes >= threshold
            )
        }
        // At least one side has no clock time: only a same-day connection is a question; it defaults to transit.
        if (arriving.arrivalDay != departing.departureDay) return null
        return DiscoveryPrompt(
            key = key(DiscoveryPromptKind.DATE_ONLY_LAYOVER, arriving.flightId, departing.flightId),
            kind = DiscoveryPromptKind.DATE_ONLY_LAYOVER,
            flightId = arriving.flightId,
            nextFlightId = departing.flightId,
            args = listOf(iata, LocalDate.fromEpochDays(arriving.arrivalDay.toInt()).toString()),
            countedByDefault = false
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
            args = listOf(arrivalIata, departureIata, distanceKm.roundToInt().toString()),
            airportIds = listOf(arriving.destination.id, departing.origin.id)
        )
    }

    /** Minutes by car between two airports/sights, using road length (straight line times a detour factor). */
    private fun carMinutes(from: GeoCoordinate, to: GeoCoordinate): Double =
        FlightDistanceCalculator.greatCircleKm(from, to) * ROAD_DETOUR_FACTOR / CAR_SPEED_KMH * 60.0

    /**
     * Elapsed minutes for the car part of a sight trip: driving never exceeds [MAX_DRIVING_MINUTES_PER_DAY] a day, and each
     * additional driving day adds a night's rest. A sight 100 km away is one short drive; one 500 km away needs days.
     */
    private fun tripMinutes(there: Double, back: Double): Double {
        val driving = there + back
        val drivingDays = kotlin.math.ceil(driving / MAX_DRIVING_MINUTES_PER_DAY).toInt().coerceAtLeast(1)
        return driving + (drivingDays - 1) * OVERNIGHT_REST_MINUTES
    }

    private class WonderCandidate(val prompt: DiscoveryPrompt, val km: Double, val tierRank: Int)

    /** Each sight is asked about once, from the stay it is nearest to; at most [MAX_WONDERS_PER_STAY] per stay, rarest first. */
    private fun pickWonders(candidates: List<WonderCandidate>): List<DiscoveryPrompt> =
        candidates.groupBy { it.prompt.sightId }.values
            .map { sameSight -> sameSight.minByOrNull { it.km }!! }
            .groupBy { it.prompt.flightId }.values
            .flatMap { stay ->
                stay.sortedWith(compareByDescending<WonderCandidate> { it.tierRank }.thenBy { it.km }.thenBy { it.prompt.sightId })
                    .take(MAX_WONDERS_PER_STAY)
            }
            .map { it.prompt }

    /**
     * The earliest realistic local date and time of reaching a sight: the landing, [POST_LANDING_BUFFER_MINUTES], then the drive
     * (with a rest night for each extra driving day). Without a landing clock time only the date is known (and no time is invented).
     */
    private fun reachableAt(arriving: DiscoveryFlight, driveMinutes: Double): Pair<String, String?> {
        val minuteOfDay = arriving.arrivalMinuteOfDay
        if (arriving.arrivalAtMillis == null || minuteOfDay == null) {
            return LocalDate.fromEpochDays(arriving.arrivalDay.toInt()).toString() to null
        }
        val drivingDays = kotlin.math.ceil(driveMinutes / MAX_DRIVING_MINUTES_PER_DAY).toInt().coerceAtLeast(1)
        val elapsed = POST_LANDING_BUFFER_MINUTES + driveMinutes + (drivingDays - 1) * OVERNIGHT_REST_MINUTES
        val total = arriving.arrivalDay * 1_440L + minuteOfDay + elapsed.roundToInt()
        val day = total.floorDiv(1_440L)
        val minute = (total - day * 1_440L).toInt()
        return LocalDate.fromEpochDays(day.toInt()).toString() to clock(minute)
    }

    private fun clock(minuteOfDay: Int): String =
        "${(minuteOfDay / 60).toString().padStart(2, '0')}:${(minuteOfDay % 60).toString().padStart(2, '0')}"

    private fun wonderCandidates(
        arriving: DiscoveryFlight,
        departing: DiscoveryFlight,
        transitThresholdMinutes: Int,
        radiusKm: Double,
        isDismissed: (String) -> Boolean,
        sightsNear: (DiscoveryAirport) -> List<DiscoverySight>
    ): List<WonderCandidate> {
        val anchor = arriving.destination
        val anchorCoordinates = anchor.coordinates ?: return emptyList()
        val iata = anchor.iata ?: return emptyList()
        val arrival = arriving.arrivalAtMillis
        val departure = departing.departureAtMillis
        val timed = arrival != null && departure != null
        val stayMinutes: Long = if (timed) (departure!! - arrival!!) / 60_000L
        else (departing.departureDay - arriving.arrivalDay) * 24 * 60
        // A connection that counts as transit (the user's choice, else shorter than their transit limit) is not a stay: no sight questions.
        // The canonical landing decision: an explicit answer first; a timed gap is transit only when the next flight leaves from this same airport.
        val sameAirport = arriving.destination.id == departing.origin.id
        if (arriving.stayMode == "TRANSIT" || (arriving.stayMode == null && timed && sameAirport && stayMinutes < transitThresholdMinutes)) return emptyList()
        // A gap of over a month is a home or long stay, not a stopover: stay quiet instead of asking about every sight around.
        if (stayMinutes > WONDER_MAX_STAY_DAYS * 24 * 60) return emptyList()
        // Without clock times, only a multi-day gap is certainly long enough for a day trip.
        if (!timed && departing.departureDay - arriving.arrivalDay < MULTI_DAY_STAY_DAYS) return emptyList()
        // A short gap cannot fit even a sight at the airport: skip the catalogue lookup altogether.
        val fixedMinutes = POST_LANDING_BUFFER_MINUTES + PRE_DEPARTURE_BUFFER_MINUTES + MIN_TIME_ON_SITE_MINUTES
        if (stayMinutes < fixedMinutes) return emptyList()
        val onwardCoordinates = departing.origin.coordinates ?: anchorCoordinates
        return sightsNear(anchor)
            .asSequence()
            .filter { !it.alreadyVisited && !isDismissed(wonderKey(it.id)) && (it.unesco || (it.tier != null && it.tier >= RarityTier.RARE)) }
            .map { it to FlightDistanceCalculator.greatCircleKm(anchorCoordinates, it.coordinates) }
            .filter { (sight, km) ->
                km <= radiusKm && stayMinutes - fixedMinutes >= tripMinutes(
                    // There from the arrival airport and back to the airport the next flight leaves from.
                    carMinutes(anchorCoordinates, sight.coordinates), carMinutes(sight.coordinates, onwardCoordinates)
                )
            }
            .map { (sight, km) ->
                val driveMinutes = carMinutes(anchorCoordinates, sight.coordinates)
                val reachable = reachableAt(arriving, driveMinutes)
                WonderCandidate(
                    DiscoveryPrompt(
                        key = wonderKey(sight.id),
                        kind = DiscoveryPromptKind.NEARBY_WONDER,
                        flightId = arriving.flightId,
                        nextFlightId = departing.flightId,
                        sightId = sight.id,
                        sightCategory = sight.categoryCode,
                        artKey = sight.artKey,
                        unesco = sight.unesco,
                        args = listOf(sight.name, iata, km.roundToInt().toString(), stayMinutes.toString()),
                        suggestedDate = reachable.first,
                        suggestedTime = reachable.second,
                        arrivalDate = LocalDate.fromEpochDays(arriving.arrivalDay.toInt()).toString(),
                        arrivalTime = arriving.arrivalMinuteOfDay?.takeIf { arriving.arrivalAtMillis != null }?.let(::clock),
                        driveMinutes = driveMinutes.roundToInt()
                    ),
                    km,
                    sight.tier?.ordinal ?: -1
                )
            }
            .toList()
    }

    /** A sight has one prompt for the whole history, so dismissing it once hides it everywhere. */
    private fun wonderKey(sightId: String) = "${DiscoveryPromptKind.NEARBY_WONDER.name}|$sightId"

    private fun key(kind: DiscoveryPromptKind, first: String, second: String) = "${kind.name}|$first|$second"
}
