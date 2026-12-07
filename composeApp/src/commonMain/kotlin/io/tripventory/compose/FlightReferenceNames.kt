package io.tripventory.compose

import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.resources.Utf8Properties

/**
 * Offline names for airline designators and aircraft type codes, bundled as flat `.properties` maps
 * (`composeResources/files/catalogue/`). An unknown code simply has no name: the UI then shows the bare code and never guesses.
 */
internal object FlightReferenceNames {
    private var airlines: Map<String, String> = emptyMap()
    private var aircraft: Map<String, String> = emptyMap()
    private var loaded = false

    suspend fun ensureLoaded() {
        if (loaded) return
        airlines = runCatching { Utf8Properties.parseStrict(readBundledResourceBytes("files/catalogue/airlines.properties").decodeToString()) }.getOrDefault(emptyMap())
        aircraft = runCatching { Utf8Properties.parseStrict(readBundledResourceBytes("files/catalogue/aircraft-types.properties").decodeToString()) }.getOrDefault(emptyMap())
        loaded = true
    }

    /** Airline from the carrier code when the schedule has one, otherwise from the letters that start the flight number. */
    fun airlineName(carrierCode: String?, flightNumber: String): String? {
        val candidates = listOfNotNull(carrierCode?.uppercase(), flightNumber.take(2).uppercase(), flightNumber.take(3).uppercase())
        return candidates.firstNotNullOfOrNull { airlines[it] }
    }

    fun aircraftName(typeCode: String?): String? = typeCode?.uppercase()?.let { aircraft[it] }
}
