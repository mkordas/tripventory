package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** The one person behind the editorial Tripventory score. Names are not translated. */
object FounderIdentity {
    const val NAME = "Michał Kordas"
    const val FIRST_NAME = "Michał"
    const val PUBLIC_PATH = "/michal"
    const val INSTAGRAM_URL = "https://www.instagram.com/michal_k_photos/"
}

enum class FounderMarkKind {
    BEEN_THERE, FOUNDERS_PICK, PERSONAL_FAVORITE, WOULD_RETURN, ONCE_IS_ENOUGH, REALITY_CHECK,
    TRAIL_TESTED, DRONE_TESTED, AIRPORT_TESTED, ON_MY_RADAR;

    /** These claims are shown only while the founder's own history still proves them. */
    val needsVisit: Boolean get() = this != FOUNDERS_PICK && this != REALITY_CHECK && this != ON_MY_RADAR
}

enum class FounderTextField {
    TITLE, INTRO, STORY, VERDICT, FIRST_IMPRESSION, SURPRISE, WOULD_CHANGE, EXPECTATIONS,
    DETOUR, TIME_ALLOWANCE, BEST_FOR, INSIDER_TIP, VIEWPOINT, MEMORABLE_MOMENT, ADVICE, COSTS,
    HEADLINE, CLOSING;

    /** Only someone who was there can write these, so they are shown only while the visit is proven. */
    val firsthand: Boolean get() = this == FIRST_IMPRESSION || this == SURPRISE || this == EXPECTATIONS || this == MEMORABLE_MOMENT

    companion object {
        private const val LEAD_COUNT = 3
        private val LEAD = listOf(VERDICT, INSIDER_TIP, VIEWPOINT, DETOUR, FIRST_IMPRESSION, SURPRISE, EXPECTATIONS, TIME_ALLOWANCE).map { it.name }

        /** What a place page shows before "Read more", on the web and in the app. */
        fun lead(present: Collection<String>): List<String> = LEAD.filter { it in present }.take(LEAD_COUNT)
    }
}

enum class FounderSubjectKind(val fields: Set<FounderTextField>) {
    PROFILE(setOf(FounderTextField.HEADLINE, FounderTextField.INTRO, FounderTextField.STORY, FounderTextField.CLOSING)),
    PLACE_TAKE(
        setOf(
            FounderTextField.VERDICT, FounderTextField.FIRST_IMPRESSION, FounderTextField.SURPRISE,
            FounderTextField.WOULD_CHANGE, FounderTextField.EXPECTATIONS, FounderTextField.DETOUR,
            FounderTextField.TIME_ALLOWANCE, FounderTextField.BEST_FOR, FounderTextField.INSIDER_TIP,
            FounderTextField.VIEWPOINT, FounderTextField.MEMORABLE_MOMENT,
        ),
    ),
    JOURNEY(setOf(FounderTextField.TITLE, FounderTextField.INTRO, FounderTextField.STORY, FounderTextField.ADVICE, FounderTextField.COSTS)),
    COLLECTION(setOf(FounderTextField.TITLE, FounderTextField.INTRO)),
    STORY(setOf(FounderTextField.TITLE, FounderTextField.INTRO, FounderTextField.STORY)),
}

/** Field and mark names travel as strings, so an older client skips what it does not know. */
@Serializable
data class FounderTextDto(val field: String, val body: String)

@Serializable
data class FounderMarkDto(val kind: String, val month: String? = null)

@Serializable
data class FounderFactDto(val fact: String, val scope: String = "", val value: String, val source: String, val checkedOn: String, val validUntil: String)

/** Everything the founder has made public about one place. Never carries a score. */
@Serializable
data class FounderPlaceDto(
    val geoEntityId: String,
    /** Language of [texts]; it can differ from the requested one. */
    val locale: String? = null,
    val texts: List<FounderTextDto> = emptyList(),
    val marks: List<FounderMarkDto> = emptyList(),
    val facts: List<FounderFactDto> = emptyList(),
) {
    val isEmpty: Boolean get() = texts.isEmpty() && marks.isEmpty() && facts.isEmpty()
}

@Serializable
data class FounderCountryDto(val mapKey: String, val name: String, val flagEmoji: String? = null)

@Serializable
data class FounderStatsDto(val countries: Int? = null, val continents: Int? = null, val airports: Int? = null)

@Serializable
data class FounderListingDto(
    val slug: String,
    val locale: String,
    val title: String,
    val intro: String? = null,
    val placeCount: Int = 0,
    val updatedOn: String? = null,
    /** Catalogue positions of the first places, in order, for the cover map. */
    val cover: List<FounderPointDto> = emptyList(),
)

/** A catalogue position of a public place. Never a position recorded by a device. */
@Serializable
data class FounderPointDto(val latitude: Double, val longitude: Double)

@Serializable
data class FounderStopDto(
    val position: Int,
    val geoEntityId: String,
    val entityType: String,
    val name: String,
    val day: Int? = null,
    val point: FounderPointDto? = null,
    val artKey: String? = null,
    val categoryCode: String? = null,
)

@Serializable
data class FounderGuideDto(
    val slug: String,
    val locale: String,
    val title: String,
    val texts: List<FounderTextDto> = emptyList(),
    val stops: List<FounderStopDto> = emptyList(),
    val updatedOn: String? = null,
)

@Serializable
data class FounderProfileDto(
    val name: String = FounderIdentity.NAME,
    val locale: String? = null,
    val texts: List<FounderTextDto> = emptyList(),
    val stats: FounderStatsDto = FounderStatsDto(),
    val countries: List<FounderCountryDto> = emptyList(),
    val journeys: List<FounderListingDto> = emptyList(),
    val collections: List<FounderListingDto> = emptyList(),
    val stories: List<FounderListingDto> = emptyList(),
) {
    val isPublished: Boolean get() = texts.isNotEmpty()
}

@Serializable
data class FounderCompareDto(
    val shared: List<FounderCountryDto>,
    val onlyYours: List<FounderCountryDto>,
    val onlyFounders: List<FounderCountryDto>,
    val sharedPicks: List<FounderStopDto> = emptyList(),
)

@Serializable
data class FounderProgressDto(val visited: Int, val total: Int)

@Serializable
data class FounderSaveAllResultDto(val added: Int, val alreadySaved: Int, val unavailable: Int)

@Serializable
data class CopyFounderJourneyRequestDto(val requestId: String, val startsOn: String, val positions: List<Int>)

@Serializable
data class TravelPlanStopDto(val geoEntityId: String, val entityType: String, val name: String, val plannedOn: String)

@Serializable
data class TravelPlanDto(val id: String, val title: String, val startsOn: String, val stops: List<TravelPlanStopDto>)

// Studio: founder only.

@Serializable
data class FounderRevisionDto(
    val id: String,
    val locale: String,
    val revision: Int,
    val state: String,
    val rowVersion: Long,
    val texts: List<FounderTextDto>,
    val releaseOn: String? = null,
    /** The translated original has changed since. */
    val stale: Boolean = false,
)

@Serializable
data class FounderSubjectDto(
    val id: String,
    val kind: String,
    val geoEntityId: String? = null,
    val placeName: String? = null,
    val slug: String? = null,
    val completedOn: String? = null,
    val revisions: List<FounderRevisionDto> = emptyList(),
    val draftStops: List<FounderStopDto> = emptyList(),
    val publishedStops: List<FounderStopDto> = emptyList(),
)

@Serializable
data class FounderQueuePlaceDto(val geoEntityId: String, val name: String)

@Serializable
data class FounderStudioDto(
    val subjects: List<FounderSubjectDto>,
    val visitedWithoutTake: List<FounderQueuePlaceDto>,
    val visitedWithoutRating: List<FounderQueuePlaceDto>,
    val expiringFacts: List<FounderStudioFactDto>,
    val metrics: List<String>,
)

@Serializable
data class FounderStudioFactDto(val id: String, val geoEntityId: String, val placeName: String, val fact: FounderFactDto)

/** A place under review. The score is read from the entity card; it cannot be edited here. */
@Serializable
data class FounderStudioPlaceDto(
    val geoEntityId: String,
    val name: String,
    val entityType: String,
    val visitProven: Boolean,
    /** Key of this place in the repository-managed rating workflow. */
    val ratingKey: String? = null,
    val subject: FounderSubjectDto? = null,
    val marks: List<FounderMarkDto> = emptyList(),
    val facts: List<FounderStudioFactDto> = emptyList(),
)

@Serializable
data class CreateFounderSubjectRequestDto(val kind: String, val geoEntityId: String? = null, val slug: String? = null, val completedOn: String? = null)

@Serializable
data class SaveFounderDraftRequestDto(
    val locale: String,
    val texts: List<FounderTextDto>,
    /** Row version of the working draft being edited; null when none exists yet. */
    val expectedRowVersion: Long? = null,
    /** Live revision in the other language that this text translates. */
    val translatedFrom: String? = null,
)

@Serializable
data class FounderTransitionRequestDto(val expectedRowVersion: Long, val releaseOn: String? = null)

@Serializable
data class FounderStopInputDto(val geoEntityId: String, val day: Int? = null)

@Serializable
data class SaveFounderStopsRequestDto(val stops: List<FounderStopInputDto>)

@Serializable
data class SetFounderMarkRequestDto(val kind: String, val active: Boolean, val month: String? = null)

@Serializable
data class CheckFounderFactRequestDto(val fact: FounderFactDto)

@Serializable
data class RevokeFounderFactRequestDto(val reason: String)

@Serializable
data class SetFounderMetricRequestDto(val metric: String, val released: Boolean)
