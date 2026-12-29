package io.tripventory.compose

import io.tripventory.shared.resources.Utf8Properties

internal data class AirportCrownJewel(val iata: String, val reasonKind: String)

internal fun loadAirportCrownJewels(): List<AirportCrownJewel> = airportCrownJewelEdition

private val airportCrownJewelReasons by lazy {
    airportCrownJewelReasonProperties.mapValues { (_, text) -> Utf8Properties.parseStrict(text) }
}

/** Public edition copy is embedded with its membership, not fetched on demand. */
internal fun loadAirportCrownJewelReason(iata: String, locale: String): String? {
    val key = "airport_crown_jewels.1.$iata"
    return airportCrownJewelReasons[locale]?.get(key) ?: airportCrownJewelReasons["en"]?.get(key)
}
