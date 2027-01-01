package io.tripventory.intelligence.application

/** Raw, unverified fields read from pasted text. Nothing here is trusted until [TravelTextParsingService] resolves it. */
data class ExtractedFlight(
    val flightNumber: String? = null,
    val originIata: String? = null,
    val destinationIata: String? = null,
    /** City or airport as written ("London"), in English; used when no IATA code was stated. */
    val originPlace: String? = null,
    val destinationPlace: String? = null,
    val departureDate: String? = null,
    val arrivalDate: String? = null,
    val departureTime: String? = null,
    val arrivalTime: String? = null,
    val confidence: Double? = null,
    /** Given names as read from the text; used in memory only until the server applies [io.tripventory.shared.domain.NameMatchPolicy]. */
    val passengerNames: List<String> = emptyList(),
    val missingOrigin: Boolean = false,
    val missingDestination: Boolean = false,
    val requiresConfirmation: Boolean = false,
    val originMention: String? = null,
    val destinationMention: String? = null
)

data class ExtractedVisit(
    val placeName: String? = null,
    /** The country (standard English name) of a city or sight, to tell apart cities that share a name. */
    val country: String? = null,
    val date: String? = null,
    val confidence: Double? = null
)

data class ExtractedSailing(
    val origin: String?,
    val destination: String?,
    val originCountry: String? = null,
    val destinationCountry: String? = null,
    val departureDate: String? = null,
    val arrivalDate: String? = null,
    val confidence: Double? = null
)

data class ExtractedStop(val city: String?, val country: String? = null)

data class ExtractedGroundTrip(
    val mode: String?,
    val stops: List<ExtractedStop>,
    val departureDate: String? = null,
    val arrivalDate: String? = null,
    val confidence: Double? = null
)

data class ExtractedTravel(
    val flights: List<ExtractedFlight> = emptyList(),
    val visits: List<ExtractedVisit> = emptyList(),
    /** Only for spoken input: the words the parser heard. */
    val transcript: String? = null,
    val sailings: List<ExtractedSailing> = emptyList(),
    val groundTrips: List<ExtractedGroundTrip> = emptyList()
)

/** A short spoken clip, used once and never stored. Only formats the provider reads directly are accepted. */
class AudioClip(val mimeType: String, val base64: String) {
    init {
        require(mimeType in SUPPORTED) { "Use a WAV, MP3, AAC, OGG or FLAC recording" }
        require(base64.isNotBlank() && base64.length <= MAX_BASE64) { "The recording is empty or too long; keep it under about a minute" }
    }

    companion object {
        val SUPPORTED = setOf("audio/wav", "audio/mp3", "audio/mpeg", "audio/aac", "audio/ogg", "audio/flac")
        const val MAX_BASE64 = 3_000_000
    }
}

class TravelTextExtractionException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Stateless: implementations must not store, log or cache the pasted text or the provider response. */
interface TravelTextExtractor {
    fun extract(text: String, audio: AudioClip? = null): ExtractedTravel

    /** Explicitly opted-in booking text, never an audio clip or a note. */
    fun extractBooking(text: String): ExtractedTravel = extract(text)
}
