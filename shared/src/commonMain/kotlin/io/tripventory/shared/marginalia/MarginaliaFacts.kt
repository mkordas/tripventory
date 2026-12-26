package io.tripventory.shared.marginalia

import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/** Manifest groups, in the order the manifest lists them (`catalogue/marginalia.json`). */
@Serializable
enum class MarginGroup { DISTANCE, TIME, AIRCRAFT, AIRPORTS, VAULT, PLACES, MEMORY, PEOPLE }

enum class DistanceUnit { KILOMETERS, MILES }

/** A typed value for a template placeholder; the formatter, not the engine, applies locale and unit (`TV-383`). */
sealed interface MarginValue {
    /** A plain number shown with [decimals] fraction digits (integers when 0). */
    data class Number(val value: Double, val decimals: Int = 0) : MarginValue

    /** A distance in kilometres, rendered with the user's unit and its short label ("12,345 km" / "7,670 mi"). */
    data class Distance(val km: Double) : MarginValue

    /** A length in metres, rendered with the label "m". */
    data class Meters(val value: Int) : MarginValue

    data class Text(val value: String) : MarginValue

    /** ISO weekday, 1 = Monday .. 7 = Sunday; rendered from the `marginalia.weekday.N` strings. */
    data class Weekday(val isoDay: Int) : MarginValue

    data class Date(val value: LocalDate) : MarginValue
}

@Serializable
enum class EvidenceKind { FLIGHT, AIRPORT, COUNTRY }

/** A link to the primary fact a sentence rests on (a flight segment, an airport or a counted country id). */
@Serializable
data class MarginEvidence(val kind: EvidenceKind, val id: String)

/** A one-line caveat shown with the evidence, e.g. `timedOnly` (n = timed flights used, total = all flights). */
@Serializable
data class MarginNote(val key: String, val used: Int, val total: Int)

/**
 * One computed fact. [variant] selects an alternative template (`marginalia.<id>.<variant>`) when the manifest metric says the
 * wording changes with the value. [ratio] is the value over its threshold; it describes threshold magnitude; not comparable across unrelated metrics.
 */
data class MarginFact(
    val id: String,
    val group: MarginGroup,
    val values: Map<String, MarginValue>,
    val evidence: List<MarginEvidence>,
    val variant: String? = null,
    val notes: List<MarginNote> = emptyList(),
    val ratio: Double = 1.0,
) {
    val templateKey: String get() = if (variant == null) "marginalia.$id" else "marginalia.$id.$variant"
}

/**
 * Names and country ids the engine cannot read off `JourneyFacts`: read from the catalogue by the consumer. Anything missing
 * degrades honestly (a code instead of a name; a transit country without an id is skipped, never guessed).
 */
data class MarginaliaCatalogueValues(
    val today: LocalDate,
    val airportNames: Map<String, String> = emptyMap(),
    val aircraftNames: Map<String, String> = emptyMap(),
    /** Country id of each airport (needed only by `CHANGED_PLANES_ONLY`). */
    val airportCountryIds: Map<String, String> = emptyMap(),
    /** Verified physical island IDs, not country or archipelago IDs. Unmapped airports break an island sequence. */
    val airportIslandIds: Map<String, String> = emptyMap(),
    /** Verified canonical served-city IDs and physical continent IDs for each airport, never inferred from country or city name. */
    val airportCityIds: Map<String, String> = emptyMap(),
    val airportContinentIds: Map<String, String> = emptyMap(),
)
