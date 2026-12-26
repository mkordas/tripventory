package io.tripventory.compose.countryprofile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.countryprofile.CountryProfileDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.builtins.serializer
import io.tripventory.shared.offline.OfflineReadCache

internal data class HomeChoice(
    val key: String, val iso: String, val currency: String, val zone: String,
    val low: Int?, val high: Int?, val plugs: List<String>, val name: String, val aliases: String,
    val countryNames: List<String> = listOf(name),
)

internal data class TravellerDirectory(
    val countries: List<HomeChoice> = emptyList(),
    val currencies: Map<String, String> = emptyMap(),
)

@Composable
internal fun travellerDirectory(cache: OfflineReadCache? = null): TravellerDirectory {
    val language = LocalUiStrings.current.language.code
    return produceState(TravellerDirectory(), language, cache) {
        // Web resources can require HTTP. Keep the public directory available on subsequent offline visits.
        val key = OfflineReadCache.KEY_COUNTRY_DIRECTORY
        val cached = cache?.load(key, String.serializer())
        if (cached != null) value = parseTravellerDirectory(cached, language)
        val raw = cancellableRunCatching {
            readBundledResourceBytes("files/country/choices.tsv").decodeToString()
        }.getOrNull() ?: return@produceState
        if (raw != cached) {
            val fresh = parseTravellerDirectory(raw, language)
            if (fresh.countries.isNotEmpty()) {
                value = fresh
                cache?.save(key, String.serializer(), raw)
            }
        }
    }.value
}

internal fun parseTravellerDirectory(raw: String, language: String): TravellerDirectory {
    val index = listOf("en", "pl", "de", "es", "fr", "it", "pt").indexOf(language).coerceAtLeast(0)
    val rows = raw.lineSequence().filter { it.isNotBlank() }.map { it.split('\t') }.toList()
    return TravellerDirectory(
        countries = rows.filter { it.size >= 15 }.map {
            HomeChoice(it[0], it[1], it[2], it[3], it[4].toIntOrNull(), it[5].toIntOrNull(),
                it[6].split(',').filter(String::isNotEmpty), it[8 + index], it.joinToString(" "), it.drop(7).distinct())
        }.sortedBy { it.name },
        currencies = rows.filter { it.size == 3 }.associate { it[0] to it[if (language == "pl") 2 else 1] },
    )
}

// Only public facts are bundled. Never cache user history, settings or entry decisions.
internal suspend fun bundledArrival(key: String): CountryProfileDto? {
    val line = readBundledResourceBytes("files/country/arrival.tsv").decodeToString()
        .lineSequence().firstOrNull { it.substringBefore('\t').equals(key, ignoreCase = true) } ?: return null
    return Json.decodeFromString(CountryProfileDto.serializer(), line.substringAfter('\t'))
}
