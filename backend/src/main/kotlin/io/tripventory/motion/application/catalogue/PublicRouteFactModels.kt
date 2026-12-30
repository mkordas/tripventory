package io.tripventory.motion.application.catalogue

import io.tripventory.shared.api.AirportRunwayDto
import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.domain.motion.MotionClaimScope
import io.tripventory.shared.domain.motion.MotionDistanceKind
import io.tripventory.shared.domain.motion.MotionDurationMeasure
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionRankOrder
import io.tripventory.shared.domain.motion.MotionSuperlativeClaim
import java.time.LocalDate

/** Operational schedule classification for a public editorial route claim (TV-1252). */
enum class RouteScheduleStatus {
    ACTIVE_SCHEDULED,
    SEASONAL,
    SEASONALLY_CLOSED,
    NON_SCHEDULED,
    RUNWAY_FILE_ONLY,
    MISSING_TIMETABLE,
    DISCONTINUED,
}

/** Timetable and seasonal validity window attached to a public route fact. */
data class RouteScheduleValidity(
    val status: RouteScheduleStatus,
    val timetableSourceDate: LocalDate?,
    val validFrom: LocalDate?,
    val validTo: LocalDate?,
    val timetableSourceUrl: String = "",
    val duration: MotionDurationMeasure = MotionDurationMeasure(),
    val maxListingAgeDays: Long = DEFAULT_TIMETABLE_MAX_AGE_DAYS,
) {
    companion object {
        const val DEFAULT_TIMETABLE_MAX_AGE_DAYS = 90L
        const val MAX_ALLOWED_LISTING_AGE_DAYS = 365L
    }
}

/** Scope and title qualification controlling whether a route fact may assert a record or current ranking. */
data class RouteClaimQualification(
    val superlative: MotionSuperlativeClaim = MotionSuperlativeClaim.NONE,
    val claimScope: MotionClaimScope = MotionClaimScope.SCOPED_DATASET,
    val reviewedGlobalScope: Boolean = false,
    val scopeId: String? = null,
    val currentCommercialRanking: Boolean = false,
    val worldwideTitleKey: String? = null,
    val scopedTitleKey: String? = null,
)

/** Approved or candidate route evidence bound to a [PublicFactRecord] (TV-1252). */
data class PublicRouteEvidence(
    val originAirportIdent: String,
    val destinationAirportIdent: String,
    val distanceMethod: MotionDistanceKind,
    val sourceDate: LocalDate,
    val schedule: RouteScheduleValidity,
    val qualification: RouteClaimQualification = RouteClaimQualification(),
    val originGeometrySha256: String = "",
    val destinationGeometrySha256: String = "",
    val syntheticFixture: Boolean = false,
)

/** Canonical active airport identity, coordinates, geometry, and runway strips for route verification. */
data class CanonicalAirportGeometry(
    val entityId: String,
    val sourceIdent: String,
    val label: String,
    val point: GeoPointDto,
    val geometry: EntityGeometryDto,
    val runways: List<AirportRunwayDto> = emptyList(),
    val geometrySha256: String,
    val operationalFrom: LocalDate? = null,
    val operationalTo: LocalDate? = null,
)

/** Resolved origin/destination pair; ambiguity flags fail closed rather than picking an arbitrary airport. */
data class CanonicalRouteEndpoints(
    val origin: CanonicalAirportGeometry?,
    val destination: CanonicalAirportGeometry?,
    val ambiguousOrigin: Boolean = false,
    val ambiguousDestination: Boolean = false,
)

/** Verified route evidence emitted alongside a resolved [MotionFact]. */
data class ResolvedRouteFact(
    val factId: String,
    val origin: CanonicalAirportGeometry,
    val destination: CanonicalAirportGeometry,
    val canonicalGreatCircleMeters: Double,
    val distanceMeters: Double,
    val distanceMethod: MotionDistanceKind,
    val sourceDate: LocalDate,
    val schedule: RouteScheduleValidity,
    val claimScope: MotionClaimScope,
    val superlative: MotionSuperlativeClaim,
    val worldwideRecordAllowed: Boolean,
    val scopeId: String?,
    val currentCommercialRanking: Boolean,
    val resolvedTitleKey: String?,
    val resolvedTitle: String?,
    val subject: String = "",
)

/** Request to resolve and rank public editorial route facts under a single distance method and scope. */
data class PublicRouteRankingRequest(
    val subjects: Set<String>,
    val locale: String = "en",
    val order: MotionRankOrder = MotionRankOrder.ASCENDING,
    val requiredDistanceMethod: MotionDistanceKind = MotionDistanceKind.ENDPOINT_GREAT_CIRCLE,
    val claimScope: MotionClaimScope = MotionClaimScope.SCOPED_DATASET,
    val reviewedGlobalScope: Boolean = false,
    val scopeId: String? = null,
    val worldwideTitleKey: String? = null,
    val scopedTitleKey: String? = null,
    val currentCommercialRanking: Boolean = true,
    val minimumEntries: Int = 1,
)

enum class RouteRankingTitleKind {
    WORLDWIDE_RECORD,
    SCOPED_ALTERNATIVE,
    UNQUALIFIED_BLOCKED,
}

data class ResolvedRouteRankingItem(
    val rank: Int,
    val isTied: Boolean,
    val tieGroupId: String?,
    val tieGroupSize: Int,
    val tieLabelKey: String?,
    val fact: MotionFact,
    val attribution: PublicFactAttribution,
    val route: ResolvedRouteFact,
)

data class PublicRouteRankingResolution(
    val eligibleForCurrentCommercialRanking: Boolean,
    val titleKind: RouteRankingTitleKind,
    val titleKey: String?,
    val title: String?,
    val order: MotionRankOrder,
    val distanceMethod: MotionDistanceKind,
    val items: List<ResolvedRouteRankingItem>,
    val snapshot: MotionFactSnapshot,
    val attributions: List<PublicFactAttribution>,
    val excluded: List<ExcludedFact>,
    val blockingReasons: Set<PublicFactExclusion>,
    val geometryByFactId: Map<String, EntityGeometryDto> = emptyMap(),
)
