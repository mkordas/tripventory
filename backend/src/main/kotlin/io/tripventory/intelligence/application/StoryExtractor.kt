package io.tripventory.intelligence.application

enum class StoryIntent { FLIGHTS_ONLY, VISITS_ONLY, JOURNEY, MIXED, UNCERTAIN }

/**
 * Raw, untrusted narrative extraction output (TV-1170, §8).
 * Nothing here is trusted until [io.tripventory.story.application.StoryReconstructionService]
 * resolves entities against the indexed catalogue and validates dates deterministically.
 */
data class ExtractedStory(
    val journeys: List<ExtractedJourney> = emptyList(),
    val standaloneVisits: List<ExtractedStoryVisit> = emptyList(),
    val standaloneFlights: List<ExtractedFlight> = emptyList(),
    val contextCues: List<ExtractedContextCue> = emptyList(),
    val suppressed: List<ExtractedSuppressed> = emptyList(),
    val unresolvedMentions: List<String> = emptyList(),
    val transcript: String? = null,
    val truncated: Boolean = false,
    val intent: StoryIntent = StoryIntent.UNCERTAIN
)

data class ExtractedJourney(
    val title: String? = null,
    val time: ExtractedTimeCue? = null,
    val orderMode: String = "UNORDERED", // ORDERED | PARTIAL | UNORDERED
    val originPlace: String? = null,
    val originCountry: String? = null,
    val originSource: String = "UNKNOWN", // EXPLICIT | NARRATIVE | UNKNOWN
    val returnPlace: String? = null,
    val returnCountry: String? = null,
    val returnSource: String = "UNKNOWN",
    val visits: List<ExtractedStoryVisit> = emptyList(),
    val legs: List<ExtractedLeg> = emptyList(),
    val flights: List<ExtractedFlight> = emptyList(),
    val hasAdditionalUnlistedStops: Boolean = false,
    val notes: String? = null
)

data class ExtractedTimeCue(
    /** ISO date (`YYYY-MM-DD`), month (`YYYY-MM`), year (`YYYY`), month-range (`YYYY-MM..YYYY-MM`), year-range (`YYYY..YYYY`), or null. */
    val rawDate: String? = null,
    val precision: String = "UNKNOWN", // EXACT_DAY | DATE_RANGE | MONTH | MONTH_RANGE | YEAR | YEAR_RANGE | SEASON | DECADE | APPROXIMATE | OPEN_ENDED | UNKNOWN
    val semantics: String = "UNSPECIFIED", // POINT | DURATION | WINDOW | UNSPECIFIED
    val season: String? = null, // SPRING | SUMMER | AUTUMN | WINTER
    val hemisphere: String? = null, // NORTHERN | SOUTHERN
    val decade: Int? = null,
    val ageYears: Int? = null,
    val isBirthday: Boolean = false,
    val isChildhood: Boolean = false,
    val openEndDirection: String? = null, // BEFORE | AFTER
    val relativeToAnchorYear: Int? = null,
    val rawExpression: String? = null,
    val approximate: Boolean = false
)

data class ExtractedStoryVisit(
    val rawMention: String,
    val canonicalNameHint: String? = null,
    val country: String? = null,
    val time: ExtractedTimeCue? = null,
    val groupLabel: String? = null,
    val orderRank: Int? = null,
    val repeatCountHint: String? = null, // ONCE | EXACT:N | AT_LEAST:N | SEVERAL
    val visitIntent: String = "COMPLETED", // COMPLETED | TRANSIT_ONLY | NEGATED | PLANNED | CANCELLED | HYPOTHETICAL
    val sightingContext: String? = null, // e.g. "BUSINESS_ONLY", "FROM_AFAR"
    val notes: String? = null,
    val confidence: Double? = null
)

data class ExtractedLeg(
    val travelMode: String = "UNKNOWN", // CAR | MOTORCYCLE | CAMPER | TRAIN | BUS | HELICOPTER | FERRY | BICYCLE | WALKING | HIKING | OTHER | UNKNOWN
    val direction: String = "UNSPECIFIED", // OUTBOUND | RETURN | INTERNAL | UNSPECIFIED
    val originPlace: String? = null,
    val originCountry: String? = null,
    val originSource: String = "UNKNOWN",
    val destinationPlace: String? = null,
    val destinationCountry: String? = null,
    val destinationSource: String = "UNKNOWN",
    val afterMemberGroup: String? = null,
    val beforeMemberGroup: String? = null,
    val orderRank: Int? = null,
    val notes: String? = null
)

data class ExtractedContextCue(
    val kind: String, // LIVED_IN | DEPARTED_FROM_HOME | BIRTH_YEAR
    val placeName: String? = null,
    val country: String? = null,
    val year: Int? = null,
    val periodStartYear: Int? = null,
    val periodEndYear: Int? = null,
    val rawExpression: String? = null
)

data class ExtractedSuppressed(
    val rawMention: String,
    val reason: String // TRANSIT_ONLY | NEGATED | CANCELLED | HYPOTHETICAL | PLANNED_EXCLUDED
)

/** Stateless narrative extractor: never logs, stores, or caches story text or provider responses. */
interface StoryExtractor {
    fun isAvailable(): Boolean = true
    fun extractStory(text: String, booking: Boolean = false, todayIso: String): ExtractedStory
}
