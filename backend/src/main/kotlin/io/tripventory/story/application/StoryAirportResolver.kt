package io.tripventory.story.application

import io.tripventory.geography.application.HistoricalAirportResolver
import io.tripventory.intelligence.infrastructure.jdbc.JdbcStagedProposalRepository
import io.tripventory.intelligence.infrastructure.jdbc.JdbcStagedProposalRepository.AirportOption
import io.tripventory.shared.api.AirportOptionDto
import java.time.LocalDate

/** An ambiguous endpoint keeps its options but has no selected airport. */
internal data class StoryAirport(
    val id: String?,
    val code: String?,
    val label: String,
    val options: List<AirportOptionDto>
)

internal class StoryAirportResolver(
    private val airports: HistoricalAirportResolver,
    private val catalogue: JdbcStagedProposalRepository
) {
    private fun List<AirportOption>.options() = map { AirportOptionDto(it.id.toString(), it.code, it.name) }

    fun resolve(
        code: String?, place: String?, mention: String?, date: LocalDate, booking: Boolean, source: String, singleFlight: Boolean
    ): StoryAirport? {
        val name = (place?.takeIf { it.isNotBlank() } ?: mention)?.trim()?.takeIf { it.isNotEmpty() }
        val identifier = code?.trim()?.uppercase()?.takeIf { it.isNotBlank() }
        // A code elsewhere in a narrative is not evidence for this endpoint.
        val explicit = identifier != null && (booking || when {
            mention.equals(identifier, true) || name.equals(identifier, true) ->
                Regex("""\b${Regex.escape(identifier)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(source)
            singleFlight && name != null ->
                Regex("""\b${Regex.escape(name)}\s*\(\s*${Regex.escape(identifier)}\s*\)""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(source)
            else -> false
        })
        val matches = if (name == null || explicit) emptyList() else
            placeForms(name).firstNotNullOfOrNull { form ->
                catalogue.airportsForPlace(form).takeIf { it.isNotEmpty() }
            }.orEmpty()
        if (matches.size > 1) return StoryAirport(null, null, requireNotNull(name), matches.options())
        val only = matches.singleOrNull()
        if (identifier != null) {
            val resolved = runCatching { airports.resolve(identifier, date, "Airport") }.getOrNull() ?: return null
            val id = resolved.airport.geoEntityId
            if (only != null && only.id != id) return null
            return StoryAirport(id.toString(), resolved.iata, resolved.iata, catalogue.airportOptionsOfSameCity(id).options())
        }
        if (only == null) return null
        return StoryAirport(only.id.toString(), only.code, only.code, catalogue.airportOptionsOfSameCity(only.id).options())
    }
}

/** Prefer a complete catalogue match before trying possible inflection stems. */
internal fun placeForms(word: String): List<String> = buildList {
    add(word)
    if (word.endsWith("owa", true)) add(word.dropLast(3) + "ów")
    if (word.length > 1 && word.last().lowercaseChar() in "au") add(word.dropLast(1))
    if (word.isNotEmpty() && word.last().lowercaseChar() in "iy") add(word.dropLast(1) + "a")
}
