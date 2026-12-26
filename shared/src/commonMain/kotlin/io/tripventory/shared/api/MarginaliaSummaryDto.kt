package io.tripventory.shared.api

import io.tripventory.shared.marginalia.MarginEvidence
import io.tripventory.shared.marginalia.MarginFact
import io.tripventory.shared.marginalia.MarginGroup
import io.tripventory.shared.marginalia.MarginNote
import io.tripventory.shared.marginalia.MarginValue
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/** Private GET /api/v1/achievements/marginalia. No journey records, rendered copy or account identifiers. */
@Serializable
data class MarginaliaSummaryDto(
    val availability: MarginaliaAvailability,
    val asOf: String,
    val coverage: MarginaliaCoverageDto,
    val facts: List<MarginFactDto>,
)

@Serializable
enum class MarginaliaAvailability { AVAILABLE, EMPTY, UNAVAILABLE }

@Serializable
data class MarginaliaCoverageDto(
    val eligibleFlights: Int,
    val resolvedFlights: Int,
    val timedFlights: Int,
    val airports: Int,
    val airportsWithCountry: Int,
    val airportsWithIsland: Int,
    val airportsWithCityAndContinent: Int,
)

@Serializable
data class MarginFactDto(
    val id: String,
    val group: MarginGroup,
    val values: Map<String, MarginValueDto>,
    val evidence: List<MarginEvidence>,
    val variant: String? = null,
    val notes: List<MarginNote> = emptyList(),
) {
    /** Use the normal formatter with the current locale and distance unit, even after a setting change. */
    fun toFact() = MarginFact(id, group, values.mapValues { it.value.toValue() }, evidence, variant, notes)

    companion object {
        fun from(fact: MarginFact) = MarginFactDto(
            fact.id, fact.group, fact.values.mapValues { MarginValueDto.from(it.value) },
            fact.evidence, fact.variant, fact.notes,
        )
    }
}

@Serializable
enum class MarginValueKind { NUMBER, DISTANCE_KM, METERS, TEXT, WEEKDAY, DATE }

/** Explicit discriminant shared by Jackson and kotlinx.serialization. Dates are ISO local days. */
@Serializable
data class MarginValueDto(
    val kind: MarginValueKind,
    val number: Double? = null,
    val decimals: Int = 0,
    val text: String? = null,
) {
    init {
        require((kind == MarginValueKind.TEXT || kind == MarginValueKind.DATE) == (text != null))
        require((number == null) == (text != null))
        require(text == null || text.length <= 384)
        require(number == null || number.isFinite())
    }

    fun toValue(): MarginValue = when (kind) {
        MarginValueKind.NUMBER -> MarginValue.Number(requireNotNull(number), decimals)
        MarginValueKind.DISTANCE_KM -> MarginValue.Distance(requireNotNull(number))
        MarginValueKind.METERS -> MarginValue.Meters(requireNotNull(number).toInt())
        MarginValueKind.TEXT -> MarginValue.Text(requireNotNull(text))
        MarginValueKind.WEEKDAY -> MarginValue.Weekday(requireNotNull(number).toInt())
        MarginValueKind.DATE -> MarginValue.Date(LocalDate.parse(requireNotNull(text)))
    }

    companion object {
        fun from(value: MarginValue): MarginValueDto = when (value) {
            is MarginValue.Number -> MarginValueDto(MarginValueKind.NUMBER, value.value, value.decimals)
            is MarginValue.Distance -> MarginValueDto(MarginValueKind.DISTANCE_KM, value.km)
            is MarginValue.Meters -> MarginValueDto(MarginValueKind.METERS, value.value.toDouble())
            is MarginValue.Text -> MarginValueDto(MarginValueKind.TEXT, text = value.value)
            is MarginValue.Weekday -> MarginValueDto(MarginValueKind.WEEKDAY, value.isoDay.toDouble())
            is MarginValue.Date -> MarginValueDto(MarginValueKind.DATE, text = value.value.toString())
        }
    }
}
