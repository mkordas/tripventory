package io.tripventory.compose

import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.resources.Utf8Properties

internal data class AirportCrownJewel(val iata: String, val reasonKind: String)

internal fun loadAirportCrownJewels(): List<AirportCrownJewel> = airportCrownJewelEdition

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
