package io.tripventory.shared.domain

import kotlin.jvm.JvmInline

@JvmInline
value class UserId(val value: String) {
    init { require(value.isNotBlank()) { "User ID must not be blank" } }
}

@JvmInline
value class ActivityId(val value: String) {
    init { require(value.isNotBlank()) { "Activity ID must not be blank" } }
}

enum class ActivityKind {
    FLIGHT, CAR_TRIP, MOTORCYCLE, CAMPER, TRAIN_RIDE, BUS_RIDE, FERRY_RIDE, HELICOPTER_RIDE,
    CYCLING, WALKING, OTHER_TRANSPORT, UNKNOWN_TRANSPORT, VISIT, STOP, TREKKING
}

/** Transport selected by the user for a captured journey. One trip has one declared mode. */
enum class TravelMode(val label: String, val activityKind: ActivityKind) {
    CAR("Car", ActivityKind.CAR_TRIP),
    MOTORCYCLE("Motorcycle", ActivityKind.MOTORCYCLE),
    CAMPER("Campervan", ActivityKind.CAMPER),
    TRAIN("Train", ActivityKind.TRAIN_RIDE),
    BUS("Bus", ActivityKind.BUS_RIDE),
    FERRY("Ferry", ActivityKind.FERRY_RIDE),
    HELICOPTER("Helicopter", ActivityKind.HELICOPTER_RIDE),
    BICYCLE("Bicycle", ActivityKind.CYCLING),
    WALKING("On foot", ActivityKind.WALKING),
    HIKING("Hiking", ActivityKind.TREKKING),
    OTHER("Other", ActivityKind.OTHER_TRANSPORT),
    UNKNOWN("Unknown", ActivityKind.UNKNOWN_TRANSPORT);

    companion object {
        fun fromApi(value: String?): TravelMode = when (value?.uppercase()) {
            "COACH" -> BUS
            else -> entries.firstOrNull { it.name == value?.uppercase() } ?: OTHER
        }

        fun fromStoryApi(value: String?): TravelMode = when (value?.uppercase()) {
            "COACH" -> BUS
            null, "", "UNKNOWN" -> UNKNOWN
            else -> entries.firstOrNull { it.name == value.uppercase() } ?: OTHER
        }
    }
}

enum class ActivityStatus { PLANNED, CONFIRMED, COMPLETED, CANCELLED, SOFT_DELETED }

enum class ActivityRelationKind {
    VISIT_DURING_TRANSPORT_STOP,
    STOP_DURING_TRANSPORT,
    TREKKING_DURING_TRIP,
    EXPLICITLY_RELATED
}

data class TemporalRange(val startEpochMillis: Long, val endEpochMillis: Long) {
    init { require(startEpochMillis < endEpochMillis) { "Range start must be before end" } }
    fun overlaps(other: TemporalRange): Boolean =
        startEpochMillis < other.endEpochMillis && other.startEpochMillis < endEpochMillis
}

data class ActivityInterval(
    val id: ActivityId,
    val userId: UserId,
    val kind: ActivityKind,
    val status: ActivityStatus,
    val range: TemporalRange
)

data class ActivityRelation(
    val activityId: ActivityId,
    val relatedActivityId: ActivityId,
    val kind: ActivityRelationKind
) {
    init { require(activityId != relatedActivityId) { "An activity cannot relate to itself" } }
    fun connects(first: ActivityId, second: ActivityId): Boolean =
        (activityId == first && relatedActivityId == second) ||
            (activityId == second && relatedActivityId == first)
}

data class TimelineConflict(val candidate: ActivityInterval, val conflicting: ActivityInterval)

object TimelineValidator {
    private val stoppableTransportKinds = setOf(
        ActivityKind.CAR_TRIP,
        ActivityKind.MOTORCYCLE,
        ActivityKind.CAMPER,
        ActivityKind.TRAIN_RIDE,
        ActivityKind.BUS_RIDE,
        ActivityKind.FERRY_RIDE,
        ActivityKind.HELICOPTER_RIDE,
        ActivityKind.CYCLING,
        ActivityKind.WALKING,
        ActivityKind.TREKKING,
        ActivityKind.OTHER_TRANSPORT,
        ActivityKind.UNKNOWN_TRANSPORT
    )

    fun findUnexplainedOverlaps(
        candidate: ActivityInterval,
        existing: Iterable<ActivityInterval>,
        relations: Iterable<ActivityRelation>
    ): List<TimelineConflict> {
        val knownRelations = relations.toList()
        return existing.asSequence()
            .filter { it.userId == candidate.userId }
            .filter { it.id != candidate.id }
            .filter { it.status != ActivityStatus.CANCELLED && it.status != ActivityStatus.SOFT_DELETED }
            .filter { candidate.range.overlaps(it.range) }
            .filterNot { existingActivity ->
                knownRelations.any { relation ->
                    relation.connects(candidate.id, existingActivity.id) &&
                        explainsOverlap(candidate, existingActivity, relation.kind)
                }
            }
            .map { TimelineConflict(candidate, it) }
            .toList()
    }

    private fun explainsOverlap(
        first: ActivityInterval,
        second: ActivityInterval,
        relationKind: ActivityRelationKind
    ): Boolean {
        val kinds = setOf(first.kind, second.kind)
        return when (relationKind) {
            ActivityRelationKind.VISIT_DURING_TRANSPORT_STOP ->
                ActivityKind.VISIT in kinds && kinds.any { it in stoppableTransportKinds }
            ActivityRelationKind.STOP_DURING_TRANSPORT ->
                ActivityKind.STOP in kinds && kinds.any { it in stoppableTransportKinds }
            ActivityRelationKind.TREKKING_DURING_TRIP ->
                ActivityKind.TREKKING in kinds && kinds.any { it in stoppableTransportKinds && it != ActivityKind.TREKKING }
            ActivityRelationKind.EXPLICITLY_RELATED -> false
        }
    }
}

/** Request validation shared by Android, iOS, web and the backend. */
data class FlightSearchQuery(
    val originIata: String,
    val destinationIata: String,
    val departureDateIso: String
) {
    init {
        require(originIata.matches(Regex("[A-Z0-9]{3}"))) { "Choose a valid origin airport" }
        require(destinationIata.matches(Regex("[A-Z0-9]{3}"))) { "Choose a valid destination airport" }
        require(originIata != destinationIata) { "Origin and destination must be different airports" }
        require(isCalendarDate(departureDateIso)) { "Enter a valid departure date (YYYY-MM-DD)" }
    }

    companion object {
        private fun isCalendarDate(value: String): Boolean {
            if (!value.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) return false
            val year = value.substring(0, 4).toIntOrNull() ?: return false
            val month = value.substring(5, 7).toIntOrNull() ?: return false
            val day = value.substring(8, 10).toIntOrNull() ?: return false
            if (year !in 1900..2200 || month !in 1..12) return false
            val leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
            val days = when (month) {
                2 -> if (leap) 29 else 28
                4, 6, 9, 11 -> 30
                else -> 31
            }
            return day in 1..days
        }
    }
}

enum class FlightSearchPhase { IDLE, SEARCHING, RESULTS, EMPTY, SELECTING, SAVED, ERROR }

data class AddFlightState(
    val originInput: String = "",
    val destinationInput: String = "",
    val departureDate: String = "",
    val originOptions: List<AirportOption> = emptyList(),
    val destinationOptions: List<AirportOption> = emptyList(),
    val selectedOrigin: AirportOption? = null,
    val selectedDestination: AirportOption? = null,
    val candidates: List<FlightOption> = emptyList(),
    val savedFlights: List<SavedFlightOption> = emptyList(),
    val phase: FlightSearchPhase = FlightSearchPhase.IDLE,
    val errorMessage: String? = null,
    val noticeMessage: String? = null,
    /** Support code (API `requestId`, TV-281) belonging to [errorMessage]; null when the error has none. */
    val errorSupportCode: String? = null
) {
    val canSearch: Boolean
        get() = selectedOrigin != null && selectedDestination != null && departureDate.isNotBlank() &&
            phase != FlightSearchPhase.SEARCHING && phase != FlightSearchPhase.SELECTING
}

data class AirportOption(val iataCode: String, val name: String, val cityName: String?, val countryName: String?)
data class FlightOption(
    val providerCode: String,
    val candidateId: String,
    val flightNumber: String,
    val departureLabel: String,
    val arrivalLabel: String,
    val dataQualityLabel: String,
    val originIata: String,
    val destinationIata: String
)
data class SavedFlightOption(
    val id: String,
    val flightNumber: String,
    val routeLabel: String,
    val status: String,
    val rowVersion: Long = 0,
    val departureZone: String,
    val arrivalZone: String,
    val actualDepartureLocal: String? = null,
    val actualDepartureOffset: String? = null,
    val actualArrivalLocal: String? = null,
    val actualArrivalOffset: String? = null,
    val actualAircraftRegistration: String? = null,
    val actualDestinationIata: String? = null,
    val scheduledDepartureLocal: String? = null,
    val scheduledArrivalLocal: String? = null,
    val scheduledDestinationIata: String? = null,
    val aircraftTypeCode: String? = null,
    val actualDepartureZone: String? = null,
    val actualArrivalZone: String? = null,
    val departureSource: String? = null,
    val arrivalSource: String? = null,
    val aircraftSource: String? = null,
    val destinationSource: String? = null,
    val manualCorrectionAt: String? = null,
    val originIata: String? = null,
    val destinationIata: String? = null,
    val scheduledDepartureOffset: String? = null,
    val scheduledArrivalOffset: String? = null,
    val scheduledDepartureInstant: String? = null,
    val scheduledArrivalInstant: String? = null,
    val carrierCode: String? = null,
    /** `★` countries this flight reached first (TV-215). */
    val firstTimeCountries: List<String> = emptyList(),
    /** `★` earliest flight to touch a RARE-or-rarer or VAULTED airport (TV-215). */
    val firstTimeAirport: Boolean = false,
    /** A historical flight saved without clock times (`DATE_ONLY`, `MONTH` or `YEAR`; TV-277/TV-1141). */
    val dateOnly: Boolean = false,
    /** Explicit precision (`EXACT_INSTANT`, `DATE_ONLY`, `MONTH`, `YEAR`). */
    val timePrecision: String = if (dateOnly) "DATE_ONLY" else "EXACT_INSTANT",
    /** Closed inclusive span start for `MONTH`/`YEAR` flights; null for exact-day/timed flights. */
    val departureSpanStart: String? = null,
    /** Closed inclusive span end for `MONTH`/`YEAR` flights; null for exact-day/timed flights. */
    val departureSpanEnd: String? = null,
    /** Separate from the marketing brand, used only to estimate the map path. */
    val routeOperatorCode: String? = null,
    /** Verified operating carrier from the flight record, never the marketing fallback. */
    val operatingCarrierCode: String? = null,
) {
    val isCoarseHistorical: Boolean get() = timePrecision == "MONTH" || timePrecision == "YEAR"
}

sealed interface AddFlightEvent {
    data class OriginInputChanged(val value: String) : AddFlightEvent
    data class DestinationInputChanged(val value: String) : AddFlightEvent
    data class DepartureDateChanged(val value: String) : AddFlightEvent
    data class OriginOptionsLoaded(val options: List<AirportOption>) : AddFlightEvent
    data class DestinationOptionsLoaded(val options: List<AirportOption>) : AddFlightEvent
    data class OriginSelected(val airport: AirportOption) : AddFlightEvent
    data class DestinationSelected(val airport: AirportOption) : AddFlightEvent
    /** Turns the chosen route around, e.g. to enter the flight back. */
    data object RouteReversed : AddFlightEvent
    data object SearchStarted : AddFlightEvent
    data class SearchCompleted(val candidates: List<FlightOption>) : AddFlightEvent
    data class SearchFailed(val message: String) : AddFlightEvent
    data class SelectionStarted(val candidateId: String) : AddFlightEvent
    data class FlightSaved(val flight: SavedFlightOption) : AddFlightEvent
    data class FlightsLoaded(val flights: List<SavedFlightOption>) : AddFlightEvent
    data class OperationFailed(val message: String, val supportCode: String? = null) : AddFlightEvent
    data object DismissMessage : AddFlightEvent
}

object AddFlightReducer {
    fun reduce(state: AddFlightState, event: AddFlightEvent): AddFlightState {
        val next = reduceMessages(state, event)
        // A support code only ever travels with the error it was issued for.
        val supportCode = when {
            event is AddFlightEvent.OperationFailed -> event.supportCode
            next.errorMessage != null && next.errorMessage == state.errorMessage && event !is AddFlightEvent.SearchFailed -> state.errorSupportCode
            else -> null
        }
        return next.copy(errorSupportCode = supportCode)
    }

    private fun reduceMessages(state: AddFlightState, event: AddFlightEvent): AddFlightState = when (event) {
        is AddFlightEvent.OriginInputChanged -> state.copy(
            originInput = event.value,
            selectedOrigin = null,
            originOptions = emptyList(),
            candidates = emptyList(),
            phase = FlightSearchPhase.IDLE,
            errorMessage = null,
            noticeMessage = null
        )
        is AddFlightEvent.DestinationInputChanged -> state.copy(
            destinationInput = event.value,
            selectedDestination = null,
            destinationOptions = emptyList(),
            candidates = emptyList(),
            phase = FlightSearchPhase.IDLE,
            errorMessage = null,
            noticeMessage = null
        )
        is AddFlightEvent.DepartureDateChanged -> state.copy(
            departureDate = event.value,
            candidates = emptyList(),
            phase = FlightSearchPhase.IDLE,
            errorMessage = null,
            noticeMessage = null
        )
        is AddFlightEvent.OriginOptionsLoaded -> state.copy(originOptions = event.options)
        is AddFlightEvent.DestinationOptionsLoaded -> state.copy(destinationOptions = event.options)
        is AddFlightEvent.OriginSelected -> state.copy(
            selectedOrigin = event.airport,
            originInput = "${event.airport.iataCode} · ${event.airport.name}",
            originOptions = emptyList(),
            candidates = emptyList(),
            phase = FlightSearchPhase.IDLE,
            errorMessage = null
        )
        is AddFlightEvent.DestinationSelected -> state.copy(
            selectedDestination = event.airport,
            destinationInput = "${event.airport.iataCode} · ${event.airport.name}",
            destinationOptions = emptyList(),
            candidates = emptyList(),
            phase = FlightSearchPhase.IDLE,
            errorMessage = null
        )
        AddFlightEvent.RouteReversed -> state.copy(
            originInput = state.destinationInput,
            destinationInput = state.originInput,
            selectedOrigin = state.selectedDestination,
            selectedDestination = state.selectedOrigin,
            originOptions = emptyList(),
            destinationOptions = emptyList(),
            candidates = emptyList(),
            phase = FlightSearchPhase.IDLE,
            errorMessage = null,
            noticeMessage = null
        )
        AddFlightEvent.SearchStarted -> state.copy(phase = FlightSearchPhase.SEARCHING, candidates = emptyList(), errorMessage = null, noticeMessage = null)
        is AddFlightEvent.SearchCompleted -> state.copy(
            candidates = event.candidates,
            phase = if (event.candidates.isEmpty()) FlightSearchPhase.EMPTY else FlightSearchPhase.RESULTS,
            errorMessage = null
        )
        is AddFlightEvent.SearchFailed -> state.copy(phase = FlightSearchPhase.ERROR, errorMessage = event.message, candidates = emptyList())
        is AddFlightEvent.SelectionStarted -> state.copy(phase = FlightSearchPhase.SELECTING, errorMessage = null, noticeMessage = null)
        is AddFlightEvent.FlightSaved -> state.copy(
            phase = FlightSearchPhase.SAVED,
            candidates = emptyList(),
            savedFlights = listOf(event.flight) + state.savedFlights.filterNot { it.id == event.flight.id },
            noticeMessage = "Flight ${event.flight.flightNumber} added to your travel log",
            errorMessage = null
        )
        is AddFlightEvent.FlightsLoaded -> state.copy(savedFlights = event.flights)
        is AddFlightEvent.OperationFailed -> state.copy(phase = FlightSearchPhase.ERROR, errorMessage = event.message)
        AddFlightEvent.DismissMessage -> state.copy(errorMessage = null, noticeMessage = null)
    }
}
