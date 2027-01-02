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

    /** A visit does not prove these activities, so the founder states each of them separately. */
    val needsAttestation: Boolean get() = this == TRAIL_TESTED || this == DRONE_TESTED || this == AIRPORT_TESTED
    val needsMonth: Boolean get() = this == TRAIL_TESTED || this == DRONE_TESTED

    /** The label that cannot be true at the same time. */
    val opposite: FounderMarkKind? get() = when (this) { WOULD_RETURN -> ONCE_IS_ENOUGH; ONCE_IS_ENOUGH -> WOULD_RETURN; else -> null }
}

enum class FounderTextField {
    TITLE, INTRO, STORY, VERDICT, FIRST_IMPRESSION, SURPRISE, WOULD_CHANGE, EXPECTATIONS,
    DETOUR, TIME_ALLOWANCE, BEST_FOR, INSIDER_TIP, VIEWPOINT, MEMORABLE_MOMENT, ADVICE, COSTS,
    HEADLINE, CLOSING, LANDING_LEAD, LANDING_BODY;

    /** Only someone who was there can write these. The other fields of a place note carry their own flag. */
    val firsthand: Boolean get() = this == FIRST_IMPRESSION || this == SURPRISE || this == EXPECTATIONS || this == MEMORABLE_MOMENT || this == WOULD_CHANGE

    companion object {
        private val OBSERVATION = listOf(VERDICT, FIRST_IMPRESSION, SURPRISE, EXPECTATIONS, MEMORABLE_MOMENT, DETOUR, TIME_ALLOWANCE, BEST_FOR, WOULD_CHANGE).map { it.name }
        private val TIP = listOf(INSIDER_TIP, VIEWPOINT).map { it.name }

        /** What a place page shows before "Read more", on the web and in the app: one observation, then one tip. */
        fun lead(present: Collection<String>): List<String> =
            listOfNotNull(OBSERVATION.firstOrNull { it in present }, TIP.firstOrNull { it in present })

        /** The observation that opens a note needs no label above it. */
        fun opens(field: String): Boolean = field == VERDICT.name || field == FIRST_IMPRESSION.name || field == SURPRISE.name || field == MEMORABLE_MOMENT.name
    }
}

/** [required] fields must be present before approval. A draft may be incomplete. */
enum class FounderSubjectKind(val fields: Set<FounderTextField>, val required: Set<FounderTextField> = setOf(FounderTextField.TITLE)) {
    PROFILE(
        setOf(FounderTextField.HEADLINE, FounderTextField.INTRO, FounderTextField.STORY, FounderTextField.CLOSING, FounderTextField.LANDING_LEAD, FounderTextField.LANDING_BODY),
        setOf(FounderTextField.HEADLINE, FounderTextField.INTRO)),
    PLACE_TAKE(
        setOf(
            FounderTextField.VERDICT, FounderTextField.FIRST_IMPRESSION, FounderTextField.SURPRISE,
            FounderTextField.WOULD_CHANGE, FounderTextField.EXPECTATIONS, FounderTextField.DETOUR,
            FounderTextField.TIME_ALLOWANCE, FounderTextField.BEST_FOR, FounderTextField.INSIDER_TIP,
            FounderTextField.VIEWPOINT, FounderTextField.MEMORABLE_MOMENT,
        ),
        emptySet(),
    ),
    JOURNEY(setOf(FounderTextField.TITLE, FounderTextField.INTRO, FounderTextField.STORY, FounderTextField.ADVICE, FounderTextField.COSTS)),
    COLLECTION(setOf(FounderTextField.TITLE, FounderTextField.INTRO)),
    STORY(setOf(FounderTextField.TITLE, FounderTextField.INTRO, FounderTextField.STORY), setOf(FounderTextField.TITLE, FounderTextField.STORY)),
    ;

    val hasStops: Boolean get() = this == JOURNEY || this == COLLECTION
}

/** What a story is about. The profile groups stories by it. */
enum class FounderTopic { PHOTOGRAPHY, GEAR, QUESTIONS, MILESTONE, YEAR }

/** Field and mark names travel as strings, so an older client skips what it does not know. */
@Serializable
data class FounderTextDto(
    val field: String,
    val body: String,
    /** Studio only: true when this field of a place note comes from being there. Without a value it counts as first-hand. */
    val firsthand: Boolean? = null,
)

@Serializable
data class FounderMarkDto(
    val kind: String,
    val month: String? = null,
    /** What exactly was tested, for example a terminal. */
    val detail: String? = null,
    /** A pick without a published visit: a selection, not an experience. */
    val editorial: Boolean = false,
    /** The founder only changed planes at this airport. */
    val transit: Boolean = false,
    /** Studio only: the label is not public until the founder confirms the activity. */
    val needsAttestation: Boolean = false,
)

@Serializable
data class FounderFactDto(
    val fact: String, val scope: String = "", val value: String, val source: String, val checkedOn: String, val validUntil: String,
    /** True when the check is bound to a value in the catalogue and ends with it. Otherwise it is only what the founder observed. */
    val verified: Boolean = false,
)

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
    val topic: String? = null,
    val featured: Boolean = false,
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
    /** Identifies exactly this list of places. A position means the same stop only within one version. */
    val version: String? = null,
)

@Serializable
data class FounderProfileDto(
    val name: String = FounderIdentity.NAME,
    val locale: String? = null,
    val texts: List<FounderTextDto> = emptyList(),
    val stats: FounderStatsDto = FounderStatsDto(),
    val countries: List<FounderCountryDto> = emptyList(),
    /** Groups the founder's own settings count as countries, as `country.category` names. Present with any country figure or the map. */
    val countingRules: List<String> = emptyList(),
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
    /** Groups of countries counted for both sides, as [FounderProfileDto.countingRules]. */
    val countingRules: List<String> = emptyList(),
    /** Null while there is too little to compare. */
    val taste: FounderTasteDto? = null,
)

/**
 * The traveller's own wishlist beside the founder's picks: [shared] of [total] distinct places. Places from his collections
 * are left out on both sides, because they may have been saved from there.
 */
@Serializable
data class FounderTasteDto(val shared: Int, val total: Int) {
    val percent: Int get() = if (total == 0) 0 else (shared * 100 + total / 2) / total

    companion object { const val MINIMUM = 10 }
}

/** Every public label in one answer, so lists and maps never ask place by place. */
@Serializable
data class FounderMarkedPlacesDto(
    val picks: List<String> = emptyList(), val visited: List<String> = emptyList(), val wouldReturn: List<String> = emptyList(),
)

/** The traveller's own choice, kept with the account. */
@Serializable
data class FounderViewerPreferenceDto(val hidden: Boolean = false, val hintDismissed: Boolean = false)

@Serializable
data class FounderProgressDto(val visited: Int, val total: Int)

@Serializable
data class FounderSaveAllResultDto(val added: Int, val alreadySaved: Int, val unavailable: Int)

@Serializable
data class CopyFounderJourneyRequestDto(
    /** One value for one intended plan. The same value is sent again after a lost answer or a restart. */
    val requestId: String,
    val startsOn: String,
    val positions: List<Int>,
    /** [FounderGuideDto.version] and [FounderGuideDto.locale] of the page the traveller chose from. */
    val version: String? = null,
    val locale: String = "en",
)

@Serializable
data class SaveFounderCollectionRequestDto(val version: String? = null, val locale: String = "en")

/** `conflict` value of the 409 answer when the published places differ from the ones the traveller saw. */
const val FOUNDER_GUIDE_CHANGED = "FOUNDER_GUIDE_CHANGED"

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
    /** The places this text is, or will be, published with, and the version an approval confirms. */
    val stops: List<FounderStopDto> = emptyList(),
    val stopsVersion: String? = null,
    /** Required fields that are still empty. */
    val missing: List<String> = emptyList(),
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
    /** The list being edited. Visitors see only the list their text was approved with. */
    val draftStops: List<FounderStopDto> = emptyList(),
    val stopsVersion: String? = null,
    val topic: String? = null,
    val featured: Boolean = false,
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
    /** False for an invited editor, who can only prepare drafts. */
    val canPublish: Boolean = true,
)

@Serializable
data class FounderStudioFactDto(val id: String, val geoEntityId: String, val placeName: String, val fact: FounderFactDto, val outdated: Boolean = false)

/** A place under review. The score is read from the entity card; it cannot be edited here. */
@Serializable
data class FounderStudioPlaceDto(
    val geoEntityId: String,
    val name: String,
    val entityType: String,
    val visitProven: Boolean,
    /** The history shows only a change of planes at this airport. */
    val transitOnly: Boolean = false,
    /** Key of this place in the repository-managed rating workflow. */
    val ratingKey: String? = null,
    val subject: FounderSubjectDto? = null,
    val marks: List<FounderMarkDto> = emptyList(),
    val facts: List<FounderStudioFactDto> = emptyList(),
)

@Serializable
data class CreateFounderSubjectRequestDto(
    val kind: String, val geoEntityId: String? = null, val slug: String? = null, val completedOn: String? = null, val topic: String? = null,
)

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
data class FounderTransitionRequestDto(
    val expectedRowVersion: Long,
    val releaseOn: String? = null,
    /** [FounderRevisionDto.stopsVersion] the founder looked at. Required for a page with places. */
    val expectedStopsVersion: String? = null,
)

@Serializable
data class FounderStopInputDto(val geoEntityId: String, val day: Int? = null)

@Serializable
data class SaveFounderStopsRequestDto(
    val stops: List<FounderStopInputDto>,
    /** [FounderSubjectDto.stopsVersion] these places replace; null when none were saved yet. */
    val expectedVersion: String? = null,
)

@Serializable
data class SetFounderMarkRequestDto(
    val kind: String, val active: Boolean, val month: String? = null,
    /** The founder confirms having done exactly this activity here. */
    val attested: Boolean = false,
    val detail: String? = null,
)

@Serializable
data class CheckFounderFactRequestDto(val fact: FounderFactDto)

@Serializable
data class RevokeFounderFactRequestDto(val reason: String)

@Serializable
data class SetFounderMetricRequestDto(val metric: String, val released: Boolean)

/** One proposed text from a shipped draft pack. Nothing of it is public, and nothing is written until the founder takes it. */
@Serializable
data class FounderPackItemDto(
    val id: String,
    val kind: String,
    /** Name of the page or place as proposed. */
    val label: String,
    val geoEntityId: String? = null,
    /** False when the catalogue has no single match for the place. Such a text stays here until the founder chooses a place. */
    val resolved: Boolean = true,
    val locales: List<FounderPackTextDto> = emptyList(),
)

@Serializable
data class FounderPackTextDto(
    val locale: String,
    val texts: List<FounderTextDto>,
    /** The same fields as they stand in the Studio now: the draft, otherwise the live text. */
    val current: List<FounderTextDto> = emptyList(),
    val accepted: Boolean = false,
    /** Taking this text would replace something the founder wrote or approved. */
    val replaces: Boolean = false,
    val expectedRowVersion: Long? = null,
)

@Serializable
data class FounderPackDto(val id: String, val items: List<FounderPackItemDto>)

@Serializable
data class AcceptFounderPackTextRequestDto(
    val expectedRowVersion: Long? = null,
    /** Confirms replacing the draft shown beside the proposal. */
    val replace: Boolean = false,
    /** The founder's own choice for a place that was not resolved. */
    val geoEntityId: String? = null,
)
