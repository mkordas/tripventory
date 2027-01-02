package io.tripventory.shared.explore

import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.SightScoreDimension
import io.tripventory.shared.api.SightRanking

/** Status filter chip values in Explore (`EXPLORE_LIVING_ATLAS.md`). */
enum class ExploreStatusFilter {
    ALL,
    /** Uncollected places (`GHOST` or `WANT`). */
    NOT_BEEN,
    /** Places with an active open Want (`WANT` or `GO_AGAIN`, i.e. Dream Map). */
    WANT,
    /** Collected places (`INKED` or `GO_AGAIN`). */
    BEEN,
    /** Collected places with an active open Want (`GO_AGAIN` only). */
    GO_AGAIN,
}

/** Deterministic sort orders for Explore results (unknown dates/distances always last). */
enum class ExploreSort(val scoreDimension: SightScoreDimension? = null) {
    /** Lower [ExplorePlace.prominence] first, tie-broken by id. */
    PROMINENCE,
    /** Ascending minimum great-circle distance to eligible points from [ExploreQuery.origin] (unmapped last; prominence fallback without origin). */
    DISTANCE,
    /** Rarest first (`MYTHIC` down to `COMMON`, null rarity last). */
    RARITY,
    /** Case- and diacritic-insensitive alphabetical by name, tie-broken by id. */
    NAME,
    /** Most recently inked first (unknown/undated or un-inked last). */
    DATE_INKED,
    /** Most recently wanted first (unknown/uncertain or un-wanted last). */
    DATE_WANTED,
    SCORE,
    SCORE_WOW(SightScoreDimension.WOW),
    SCORE_UNIQUE(SightScoreDimension.UNIQUENESS),
    SCORE_SIGNIFICANCE(SightScoreDimension.SIGNIFICANCE),
    SCORE_ATMOSPHERE(SightScoreDimension.ATMOSPHERE),
    SCORE_EXPERIENCE(SightScoreDimension.EXPERIENCE);

    val isScore: Boolean get() = this == SCORE || scoreDimension != null
}

/** Labels the founder made public (TV-1300). They are separate from the traveller's own status. */
enum class ExploreFounderFacet { PICK, VISITED, WOULD_RETURN }

/** Composable filter criteria for [ExploreIndex.query] and [ExploreIndex.nodes]. */
data class ExploreFilter(
    val status: ExploreStatusFilter = ExploreStatusFilter.ALL,
    val unescoKinds: Set<UnescoKind> = emptySet(),
    val categories: Set<String> = emptySet(),
    val rarities: Set<RarityTier> = emptySet(),
    val setCodes: Set<String> = emptySet(),
    val countryIso3: Set<String> = emptySet(),
    val continentCodes: Set<String> = emptySet(),
    val queryText: String? = null,
    val autoVisitModes: Set<AutoVisitMode> = emptySet(),
    val onlyUnmapped: Boolean = false,
    val minimumScoreHundredths: Int? = null,
    val minimumScoreDimension: SightScoreDimension? = null,
    val topScoreCount: Int? = null,
    /** Exact canonical place IDs held by the caller; empty means no ID constraint. */
    val ids: Set<String> = emptySet(),
    /** Calendar month `1..12` that must be a known best month; unknown places never match. */
    val bestInMonth: Int? = null,
    /** Any of these detour verdicts; unknown places never match a non-empty set. */
    val detourLevels: Set<DetourWorthiness> = emptySet(),
    /** Only places confirmed step-free; unknown never matches. */
    val stepFreeOnly: Boolean = false,
    /** Drops places with a confirmed high crowd risk; unknown places stay. */
    val excludeHighCrowdRisk: Boolean = false,
    /** Any of these public labels. [founderIds] holds the places that carry them; the caller loads both together. */
    val founderFacets: Set<ExploreFounderFacet> = emptySet(),
    val founderIds: Set<String> = emptySet(),
) {
    init {
        require(minimumScoreHundredths == null || minimumScoreHundredths in 0..1000)
        require(topScoreCount == null || topScoreCount in SightRanking.supportedSizes)
        require(bestInMonth == null || bestInMonth in 1..12)
    }
}

/** Pinned query contract for [ExploreIndex]. */
data class ExploreQuery(
    val bounds: GeoBounds? = null,
    val filter: ExploreFilter = ExploreFilter(),
    val sort: ExploreSort = ExploreSort.PROMINENCE,
    val origin: GeoPoint? = null,
)

/** Exact place counts for a query or cluster. */
data class Counts(
    val total: Int,
    val been: Int,
    val want: Int,
)

/**
 * Result of [ExploreIndex.query].
 *
 * - At global scope (`bounds == null`): [ids] contains both mapped and unmapped matching places,
 *   and [counts] equals [mappedCounts] + [unmappedCounts].
 * - At viewport scope (`bounds != null`): [ids] equals [mappedIds] and [counts] equals [mappedCounts];
 *   matching unmapped places are still exposed separately in [unmappedIds] / [unmappedCounts] and
 *   never injected as fake `(0, 0)` pins.
 */
data class ExploreResult(
    val ids: List<String>,
    val counts: Counts,
    val mappedIds: List<String> = ids,
    val unmappedIds: List<String> = emptyList(),
    val mappedCounts: Counts = counts,
    val unmappedCounts: Counts = Counts(0, 0, 0),
)

/**
 * A counting node rendered on the Explore map.
 *
 * Invariant: for a given `(query, state, zoom)`, every ID in `query.mappedIds` is covered
 * by either one [Place] or inside [Cluster.memberIds] of one [Cluster] — never zero times,
 * never twice.
 */
sealed interface MapNode {
    data class Place(
        val id: String,
        val anchor: GeoPoint? = null,
    ) : MapNode

    data class Cluster(
        val key: String,
        val lat: Double,
        val lon: Double,
        val total: Int,
        val been: Int,
        val want: Int,
        val topPlaceId: String,
        val bounds: GeoBounds,
        val memberIds: List<String> = emptyList(),
        /** True when members collide at high/max zoom and should open a spider/cluster list. */
        val isOverlap: Boolean = false,
    ) : MapNode
}

/**
 * Non-counting detail marker for an additional component of a serial property.
 * Never counts as a second collectible.
 */
data class ComponentMarker(
    val placeId: String,
    val componentIndex: Int,
    val point: GeoPoint,
)

/** Result of a geodesic [ExploreIndex.within] or [ExploreIndex.along] query. */
data class Hit(
    val placeId: String,
    val distanceMeters: Double,
    val initialBearingDegrees: Double,
    val matchedPoint: GeoPoint,
)

/** A corridor hit enriched with route-relative pass information. */
data class PassHit(
    val placeId: String,
    val distanceMeters: Double,
    val initialBearingDegrees: Double,
    val matchedPoint: GeoPoint,
    val distanceAlongMeters: Double,
    val sideOffsetMeters: Double,
    val isInterior: Boolean,
)
