package io.tripventory.compose.countryprofile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.countryprofile.CountryProfileDto
import kotlinx.serialization.json.Json

internal data class HomeChoice(
    val key: String, val iso: String, val currency: String, val zone: String,
    val low: Int?, val high: Int?, val plugs: List<String>, val name: String, val aliases: String,
)

internal data class TravellerDirectory(
    val countries: List<HomeChoice> = emptyList(),
    val currencies: Map<String, String> = emptyMap(),
)

@Composable
internal fun travellerDirectory(): TravellerDirectory {
    val language = LocalUiStrings.current.language.code
    return produceState(TravellerDirectory(), language) {
        val index = listOf("en", "pl", "de", "es", "fr", "it", "pt").indexOf(language).coerceAtLeast(0)
        val rows = cancellableRunCatching {
            readBundledResourceBytes("files/country/choices.tsv").decodeToString()
                .lineSequence().filter { it.isNotBlank() }.map { it.split('\t') }.toList()
        }.getOrNull() ?: return@produceState
        value = TravellerDirectory(
            countries = rows.filter { it.size >= 15 }.map {
                HomeChoice(it[0], it[1], it[2], it[3], it[4].toIntOrNull(), it[5].toIntOrNull(),
                    it[6].split(',').filter(String::isNotEmpty), it[8 + index], it.joinToString(" "))
            }.sortedBy { it.name },
            currencies = rows.filter { it.size == 3 }.associate { it[0] to it[if (language == "pl") 2 else 1] },
        )
    }.value
}

// Only public facts are bundled. Never cache user history, settings or entry decisions.
internal suspend fun bundledArrival(key: String): CountryProfileDto? {
    val line = readBundledResourceBytes("files/country/arrival.tsv").decodeToString()
        .lineSequence().firstOrNull { it.substringBefore('\t').equals(key, ignoreCase = true) } ?: return null
    return Json.decodeFromString(CountryProfileDto.serializer(), line.substringAfter('\t'))
}
