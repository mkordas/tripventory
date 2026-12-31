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
        val matches = if (name == null || name.equals(identifier, true)) emptyList() else
            placeForms(name).firstNotNullOfOrNull { form ->
                catalogue.airportsForPlace(form).takeIf { it.isNotEmpty() }
            }.orEmpty()
        if (matches.size > 1 && !explicit) return StoryAirport(null, null, requireNotNull(name), matches.options())
        val only = matches.singleOrNull()
        if (identifier != null) {
            if (!explicit && name != null && only == null) return null
            val resolved = runCatching { airports.resolve(identifier, date, "Airport") }.getOrNull() ?: return null
            val id = resolved.airport.geoEntityId
            if (matches.isNotEmpty() && matches.none { it.id == id }) return null
            val options = catalogue.airportOptionsOfSameCity(id).options()
            if (!explicit && only == null) {
                // A code without endpoint evidence is a suggestion, never a preselected airport.
                val choices = options.ifEmpty { listOf(AirportOptionDto(id.toString(), resolved.iata, resolved.airport.name)) }
                return StoryAirport(null, null, resolved.iata, choices)
            }
            return StoryAirport(id.toString(), resolved.iata, resolved.iata, options)
        }
        if (only == null) return null
        return StoryAirport(only.id.toString(), only.code, only.code, catalogue.airportOptionsOfSameCity(only.id).options())
    }
}

/** Exact catalogue names take precedence. Never derive a city by dropping an arbitrary last letter. */
private val inflectedCities = mapOf(
    "krakowa" to "Kraków", "warszawy" to "Warszawa", "dubaju" to "Dubaj",
    "berlina" to "Berlin", "londynu" to "Londyn", "paryża" to "Paryż",
    "gdańska" to "Gdańsk", "wrocławia" to "Wrocław", "poznania" to "Poznań",
    "wiednia" to "Wiedeń", "rzymu" to "Rzym", "madrytu" to "Madryt",
    "frankfurtu" to "Frankfurt", "amsterdamu" to "Amsterdam", "pragi" to "Praga",
    "barcelony" to "Barcelona", "nowego jorku" to "Nowy Jork", "stambułu" to "Stambuł"
)

internal fun placeForms(word: String): List<String> = buildList {
    add(word)
    inflectedCities[word.lowercase()]?.let { add(if (word.first().isLowerCase()) it.lowercase() else it) }
}
