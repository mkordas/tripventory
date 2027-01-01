package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** `GET /api/v1/entities/{id}`: the collector card of one place, with the caller's own visits and read-time ancestors. */
@Serializable
data class EntityDetailDto(
    /** The id that was asked for. */
    val id: String,
    /** One of the five canonical GeoEntity types. */
    val entityType: String,
    val name: String,
    val lifecycleStatus: String,
    /** Subcategory of an attraction (`place_detail.category_code`), null for other types. */
    val categoryCode: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** `COMMON`..`MYTHIC`; null when the entity has no rarity (Tier E: nothing is guessed). */
    val rarityTier: String? = null,
    /** Plain-language `because` provenance behind [rarityTier] (Tier B, derived at read time). */
    val rarityBecause: String? = null,
    /** True when the tier rests on an estimated passenger figure (never a verified count); the UI labels it. */
    val rarityEstimated: Boolean = false,
    /** TP this entity is worth at its tier; null when there is no tier. */
    val tp: Int? = null,
    val visited: Boolean = false,
    /** Closest first: the city the place lies within, then territorial units, nearest to farthest. */
    val ancestors: List<EntityRefDto> = emptyList(),
    val children: List<EntityRefDto> = emptyList(),
    /** Curated sets that include this place. */
    val sets: List<EntitySetDto> = emptyList(),
    /** The caller's own visits to exactly this place, newest first. */
    val visits: List<VisitEpisodeDto> = emptyList(),
    /** Parents that checking in here also collects (Tier B, never written as rows); drives the cascade preview. */
    val cascade: List<EntityCascadeDto> = emptyList(),
    /** Countries a transboundary place lies in; more than one means the user must pick a side. */
    val countrySides: List<EntityRefDto> = emptyList(),
    /** Where the place is: a point, outline(s) or serial-place components; null when the catalogue holds no geometry. */
    val geometry: EntityGeometryDto? = null,
    /** True when the user may start a Memory Hunt here: a collected country or a collected OD-11 city (TV-353). */
    val memoryHunt: Boolean = false,
    val unescoKind: String? = null,
    val artKey: String? = null,
    /** The id of the place today, when [id] belongs to a record that was joined into it. */
    val replacedBy: String? = null,
    val shortDescription: String? = null,
    val publishedScore: PublishedSightScore? = null,
    /** Navigation only. These references never form visit or footprint edges. */
    val sightParents: List<EntityRefDto> = emptyList(),
    val sightParts: List<EntityRefDto> = emptyList(),
    val relatedSights: List<EntityRefDto> = emptyList(),
    /** True when this entity is a visible city (national capital or World Top Cities 250, OD-11). */
    val visibleCity: Boolean = false,
)

@Serializable
data class GeoPointDto(val latitude: Double, val longitude: Double)

/**
 * Drawable shape of an entity (TV-284): [points] for a point place, [outlines] for polygon rings (already simplified),
 * [components] for the `COMPONENT_POINT` set of a serial place. Never synthetic sub-attractions.
 */
@Serializable
data class EntityGeometryDto(
    val points: List<GeoPointDto> = emptyList(),
    val outlines: List<List<GeoPointDto>> = emptyList(),
    val components: List<GeoPointDto> = emptyList(),
) {
    val isEmpty: Boolean get() = points.isEmpty() && outlines.isEmpty() && components.isEmpty()
}

@Serializable
data class EntityRefDto(
    val id: String,
    val entityType: String,
    val name: String,
    /** Optional primary point for a linked sight's map label. Never visit evidence. */
    val mapPoint: GeoPointDto? = null,
)

@Serializable
data class EntitySetDto(val collectionCode: String, val rank: Int? = null, val collectionId: String? = null)

/** One set's progress from `POST /api/v1/collections/progress` (TV-327); counts are null when [state] is `UNAVAILABLE`. */
@Serializable
data class SetProgressDto(
    val collectionId: String,
    val systemCode: String? = null,
    val editionToken: Long? = null,
    val total: Int? = null,
    val collected: Int? = null,
    val state: String = "AVAILABLE",
)

/** One contributing set of a [LastMemberDto]; localize with [nameKey], fall back to [name]. */
@Serializable
data class LastMemberSetDto(val collectionId: String, val name: String, val nameKey: String? = null, val total: Int? = null)

/** An entity that is the only missing member of [setCount] started sets (`GET /api/v1/collections/last-members`, TV-335). */
@Serializable
data class LastMemberDto(
    val geoEntityId: String,
    val entityType: String,
    val name: String,
    val setCount: Int,
    val sets: List<LastMemberSetDto> = emptyList(),
    val categoryCode: String? = null,
    val artKey: String? = null,
)

@Serializable
data class SetProgressRequestDto(val collectionIds: List<String>)

/** One keyset page of set members; [editionToken] changes when the set's membership changes. */
@Serializable
data class SetMemberPageDto(val items: List<SetMemberDto> = emptyList(), val nextCursor: String? = null, val editionToken: Long = 0)

@Serializable
data class SetMemberDto(val geoEntityId: String, val entityType: String, val name: String, val visited: Boolean)

/** One parent a check-in would also collect. [alreadyCollected] parents are not announced as new. */
@Serializable
data class EntityCascadeDto(val id: String, val entityType: String, val name: String, val alreadyCollected: Boolean)

/** The card owns check-in and publishedScore. Neither a link nor a variant can retarget them. */
fun EntityDetailDto.visitGuide(candidate: ExperienceGuideDto?): ExperienceGuideDto? =
    candidate?.takeIf {
        it.attractionId == id && entityType == "ATTRACTION" && lifecycleStatus == "ACTIVE" && it.hasFreshContent
    }
