package io.tripventory.compose

import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.resources.Utf8Properties

internal data class AirportCrownJewel(val iata: String, val reasonKind: String)

internal suspend fun loadAirportCrownJewels(): List<AirportCrownJewel> {
    val lines = readBundledResourceBytes("files/catalogue/airport-crown-jewels-1.tsv").decodeToString().lineSequence()
        .filter { it.isNotBlank() }
    val header = lines.first().split('\t')
    val iataIndex = header.indexOf("iata")
    val reasonIndex = header.indexOf("reason_kind")
    require(iataIndex >= 0 && reasonIndex >= 0) { "Invalid Airport Crown Jewels edition header" }
    return lines.drop(1).map { line ->
        val columns = line.split('\t')
        AirportCrownJewel(columns[iataIndex], columns[reasonIndex])
    }.toList()
}

internal suspend fun loadAirportCrownJewelReason(iata: String, locale: String): String? {
    val key = "airport_crown_jewels.1.$iata"
    val safeLocale = locale.takeIf { it in setOf("en", "de", "es", "fr", "it", "pl", "pt") } ?: "en"
    val localized = runCatching {
        Utf8Properties.parseStrict(
            readBundledResourceBytes("files/catalogue/airport-crown-jewels-1-i18n/$safeLocale.properties").decodeToString()
        )[key]
    }.getOrNull()
    if (localized != null) return localized
    if (safeLocale == "en") return null
    return runCatching {
        Utf8Properties.parseStrict(
            readBundledResourceBytes("files/catalogue/airport-crown-jewels-1-i18n/en.properties").decodeToString()
        )[key]
    }.getOrNull()
}
