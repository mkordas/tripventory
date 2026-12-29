package io.tripventory.shared.domain.footprint

import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.datetime.LocalDate

/** Canonical `GeoEntity` types (five, fixed). */
enum class GeoType { TERRITORIAL_UNIT, CITY, ATTRACTION, AIRPORT, TRANSPORT_HUB }

/**
 * One touched entity plus its 1–2 hop ancestor edges, as loaded by an indexed query (never the full graph).
 * [withinCityId] is set only for an official `WITHIN_CITY_BOUNDARY` link. [territorialUnitIds] are the containing units
 * (more than one only for transboundary sights). For a TERRITORIAL_UNIT, [territorialUnitIds] are its parents
 * (Western Sahara simply has none to Morocco; Madeira lists Portugal). [countsAsCountry] and [replacedBy] carry
 * Category Replacements: a unit with a non-empty [replacedBy] (e.g. UK -> its constituents) is not counted itself.
 */
data class GeoNode(
    val id: String,
    val type: GeoType,
    val withinCityId: String? = null,
    val territorialUnitIds: List<String> = emptyList(),
    val countsAsCountry: Boolean = false,
    val replacedBy: Set<String> = emptySet(),
)

enum class FlightPrecision { TIMED, DATE_ONLY, MONTH, YEAR }

/** `COUNT` forces a stay landing; `TRANSIT` forces transit; `null` uses the default rule. */
enum class LandingOverride { COUNT, TRANSIT }

/**
 * A flight segment. [departUtcMs]/[arriveUtcMs] are null for [FlightPrecision.DATE_ONLY] (never fabricated).
 * [contextOnly] segments (planned flights, `TV-325`) are onward context for landing classification only: they yield no
 * airport counters, landing, country or evidence of their own.
 */
data class FlightSegmentFact(
    val id: String,
    val departureAirportId: String,
    val arrivalAirportId: String,
    val precision: FlightPrecision,
    val departLocalDate: LocalDate,
    val arriveLocalDate: LocalDate,
    val departUtcMs: Long? = null,
    val arriveUtcMs: Long? = null,
    val cancelled: Boolean = false,
    val landingOverride: LandingOverride? = null,
    val contextOnly: Boolean = false,
)

/** A confirmed trip stop at [entityId]; [selectedTerritorialUnitId] resolves transboundary sights. */
data class TripStopFact(
    val id: String, val entityId: String, val selectedTerritorialUnitId: String? = null, val occurredOn: LocalDate? = null,
    /** Explicit mode and immediate preceding confirmed city stop of the same completed trip; never guessed from dates. */
    val travelMode: io.tripventory.shared.domain.TravelMode? = null,
    val previousStopId: String? = null,
    /** Explicitly reviewed attraction credited by this stop; route and arrival identity remain [entityId]. */
    val visitEntityId: String? = null,
    /** Recorded local dates only; the trip fallback is never an exact stop stay. */
    val stopStartsOn: LocalDate? = null,
    val stopEndsOn: LocalDate? = null,
    val tripStartsOn: LocalDate? = null,
    val tripEndsOn: LocalDate? = null,
    /** Owning completed trip; used only to evaluate one trip's unique atlas credit. */
    val roadTripId: String? = null,
)

/** Directed recorded travel between two consecutive non-transit city stops. No claims about intermediate stops. */
data class TransportArrivalFact(
    val previousStopId: String, val stopId: String, val fromCityId: String, val toCityId: String,
    val mode: io.tripventory.shared.domain.TravelMode,
)

/**
 * A direct (check-in/manual) visit. A transboundary sight can be one visit in several countries: [selectedTerritorialUnitId] plus
 * [additionalTerritorialUnitIds] are the explicit country sides, and the visit propagates to every one of them (never to an unselected side).
 */
data class DirectVisitFact(
    val id: String,
    val entityId: String,
    val selectedTerritorialUnitId: String? = null,
    val occurredOn: LocalDate? = null,
    val additionalTerritorialUnitIds: List<String> = emptyList(),
    /** A normalized year-only date or a range crossing quarters cannot prove a calendar quarter. */
    val quarterKnown: Boolean = occurredOn != null,
    /** Complete normalized source interval, absent for ambiguous or unavailable bounds. */
    val recordedSpan: WrappedSpan? = null,
    val endsOn: LocalDate? = null,
    /** The stored visit precision; null is unknown, not an exact day. */
    val precision: String? = null,
    val dateSemantics: String? = null,
    val visitSource: String? = null,
) {
    val allSelectedTerritorialUnitIds: List<String> get() = (listOfNotNull(selectedTerritorialUnitId) + additionalTerritorialUnitIds).distinct()
}

/** An explicit achievement confirmation that contributes a visit to its parent attraction. */
data class AchievementVisitFact(
    val id: String, val parentAttractionId: String, val occurredOn: LocalDate? = null,
    /** The exact effective criterion version, not a label or inferred parent visit. */
    val criterionSlug: String? = null,
)

enum class LandingClass { STAY, TRANSIT }

enum class AirportState { FLOWN_GATEWAY, FLOWN_TRANSIT, GROUND_VISITED }

/** Orthogonal per-airport counters (`FP-02`). */
data class AirportFootprint(
    val airportId: String,
    val flownTakeoffs: Int,
    val qualifyingStayLandings: Int,
    val transitLandings: Int,
    val groundVisits: Int,
) {
    val states: Set<AirportState>
        get() = buildSet {
            if (qualifyingStayLandings > 0) add(AirportState.FLOWN_GATEWAY)
            else if (flownTakeoffs + transitLandings > 0) add(AirportState.FLOWN_TRANSIT)
            if (groundVisits > 0) add(AirportState.GROUND_VISITED)
        }
}

enum class BecauseKind { STAY_LANDING, TRIP_STOP, DIRECT_VISIT, PROPAGATED, ATTRACTION_ACHIEVEMENT }

/** Originating fact type behind a [Because] edge, preserved even when the final edge is [BecauseKind.PROPAGATED]. */
enum class EvidenceSourceKind { DIRECT_VISIT, TRIP_STOP, FLIGHT, ATTRACTION_ACHIEVEMENT }

fun BecauseKind.defaultSourceKind(): EvidenceSourceKind = when (this) {
    BecauseKind.STAY_LANDING -> EvidenceSourceKind.FLIGHT
    BecauseKind.TRIP_STOP -> EvidenceSourceKind.TRIP_STOP
    BecauseKind.DIRECT_VISIT -> EvidenceSourceKind.DIRECT_VISIT
    BecauseKind.ATTRACTION_ACHIEVEMENT -> EvidenceSourceKind.ATTRACTION_ACHIEVEMENT
    BecauseKind.PROPAGATED -> EvidenceSourceKind.DIRECT_VISIT
}

/** Role of an endpoint fact for an airport; airport evidence keys are `(sourceId, role)`. */
enum class AirportEvidenceRole { ARRIVAL_STAY, GROUND_VISIT, ARRIVAL_TRANSIT, DEPARTURE }

data class AirportEndpointEvidence(
    val sourceKind: EvidenceSourceKind,
    val sourceId: String,
    val role: AirportEvidenceRole,
    val occurredOn: LocalDate? = null,
)

/** Tier-B provenance: which fact caused a derived visit and the entity path it travelled. */
/** [occurredOn] is the fact's local date; null when the fact is undated (never fabricated). */
data class Because(
    val kind: BecauseKind,
    val sourceId: String,
    val path: List<String>,
    val occurredOn: LocalDate? = null,
    val quarterKnown: Boolean = occurredOn != null,
    val sourceKind: EvidenceSourceKind = kind.defaultSourceKind(),
)

data class UnresolvedFact(val factId: String, val entityId: String, val reason: String)

data class FootprintResult(
    val airports: Map<String, AirportFootprint>,
    val landings: Map<String, LandingClass>,
    val cities: Map<String, List<Because>>,
    val territorialUnits: Map<String, List<Because>>,
    /** Visited units that count as countries after replacements. */
    val countedCountries: Set<String>,
    val unresolved: List<UnresolvedFact>,
    /** Visited `ATTRACTION`/`TRANSPORT_HUB` entities with direct or achievement-derived provenance. */
    val places: Map<String, List<Because>> = emptyMap(),
    val transportArrivals: List<TransportArrivalFact> = emptyList(),
    val confirmedExperiences: List<AchievementVisitFact> = emptyList(),
    /** Per-airport endpoint provenance keyed by airport entity ID; keys within an airport are `(sourceId, role)`. */
    val airportEvidence: Map<String, List<AirportEndpointEvidence>> = emptyMap(),
)
