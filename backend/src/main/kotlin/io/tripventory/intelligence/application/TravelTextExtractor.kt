package io.tripventory.intelligence.application

/** Raw, unverified fields read from pasted text. Nothing here is trusted until [TravelTextParsingService] resolves it. */
data class ExtractedFlight(
    val flightNumber: String? = null,
    val originIata: String? = null,
    val destinationIata: String? = null,
    val departureDate: String? = null,
    val arrivalDate: String? = null,
    val departureTime: String? = null,
    val arrivalTime: String? = null,
    val confidence: Double? = null
)

data class ExtractedVisit(
    val placeName: String? = null,
    val date: String? = null,
    val confidence: Double? = null
)

data class ExtractedTravel(val flights: List<ExtractedFlight> = emptyList(), val visits: List<ExtractedVisit> = emptyList())

class TravelTextExtractionException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Stateless: implementations must not store, log or cache the pasted text or the provider response. */
fun interface TravelTextExtractor {
    fun extract(text: String): ExtractedTravel
}
