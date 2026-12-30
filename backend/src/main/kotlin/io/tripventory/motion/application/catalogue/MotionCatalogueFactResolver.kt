package io.tripventory.motion.application.catalogue

import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.domain.motion.MotionClaimScope
import io.tripventory.shared.domain.motion.MotionDistanceKind
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactIds
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactLimits
import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactProvenance
import io.tripventory.shared.domain.motion.MotionFactScope
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFactSource
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionLengthUnit
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPrivacyPreset
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionRankedDistanceEntry
import io.tripventory.shared.domain.motion.MotionRankingOutcome
import io.tripventory.shared.domain.motion.MotionRankOrder
import io.tripventory.shared.domain.motion.MotionRunwayComparisonEngine
import io.tripventory.shared.domain.motion.MotionSuperlativeClaim
import io.tripventory.shared.domain.motion.MotionTimeBasis
import io.tripventory.shared.domain.motion.MotionVerificationStatus
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringTextPolicy
import io.tripventory.shared.explore.Geodesic
import java.net.URI
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

data class PublicFactRequest(
    /** Canonical subject keys (e.g. `set:benelux`, `airport:ZUDC`, `route:synthetic-short-01`); at most [MAX_SUBJECTS]. */
    val subjects: Set<String>,
    val locale: String = "en",
) {
    companion object { const val MAX_SUBJECTS = 25 }
}

data class PublicFactResolution(
    val snapshot: MotionFactSnapshot,
    val attributions: List<PublicFactAttribution>,
    val excluded: List<ExcludedFact>,
    val geometryByFactId: Map<String, EntityGeometryDto> = emptyMap(),
    val routeEvidenceByFactId: Map<String, ResolvedRouteFact> = emptyMap(),
)

/**
 * Public-only fact resolver for editorial Motion stories (TV-516, TV-1252). Reads a bounded, in-memory review catalogue
 * and reconciles it with public canonical data (no personal data) and emits the same typed [MotionFactSnapshot] contract
 * as the personal path, with [MotionPurpose.EDITORIAL_PUBLIC]. A row is used only with an allowed licence, credit, https
 * source, a fresh as-of date and, for time-sensitive or route claims, explicit editorial approval, valid schedule/timetable
 * evidence, unambiguous airport endpoints and reviewed scope; anything else is excluded with a reason, never guessed.
 */
class MotionCatalogueFactResolver(
    records: List<PublicFactRecord>,
    private val canonical: PublicFactCanonicalLookup,
    private val clock: Clock = Clock.systemUTC(),
) {
    init {
        val keys = records.map { it.canonicalKey }
        require(keys.size == keys.toSet().size) { "Duplicate public fact key" }
        require(records.none { '|' in it.subject || '|' in it.attribute }) { "Subject/attribute must not contain '|'" }
    }
    private val bySubject = records.sortedBy { it.canonicalKey }.groupBy { it.subject }

    fun resolve(request: PublicFactRequest): PublicFactResolution {
        require(request.subjects.size <= PublicFactRequest.MAX_SUBJECTS) { "At most ${PublicFactRequest.MAX_SUBJECTS} subjects" }
        require(request.locale in MotionLimits.locales) { "Unsupported locale ${request.locale}" }
        require(request.subjects.all { it.length in 1..96 && it.none { c -> c.isISOControl() || c.isWhitespace() } }) { "Invalid subject key" }
        val today = LocalDate.now(clock)
        val excluded = ArrayList<ExcludedFact>()
        val facts = ArrayList<Pair<MotionFact, PublicFactAttribution>>()
        val geometry = LinkedHashMap<String, EntityGeometryDto>()
        val routeEvidence = LinkedHashMap<String, ResolvedRouteFact>()
        var geometryPoints = 0
        for (subject in request.subjects.sorted()) {
            val rows = bySubject[subject]
            if (rows == null) { excluded += ExcludedFact(subject, "", PublicFactExclusion.UNKNOWN_SUBJECT); continue }
            for (r in rows) {
                val reason = reject(r, today)
                if (reason != null) { excluded += ExcludedFact(r.subject, r.attribute, reason); continue }
                if (r.valueType == PublicFactValueType.UNKNOWN) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.UNKNOWN_VALUE); continue }
                if (facts.size >= MotionFactLimits.MAX_FACTS) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.LIMIT_EXCEEDED); continue }
                val methodLabel = PublicFactLabels.get(request.locale, r.methodKey)
                if (methodLabel == null) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.INVALID); continue }
                val resolvedTitleKey = r.route?.qualification?.let { q ->
                    if (q.claimScope == MotionClaimScope.REVIEWED_GLOBAL && q.reviewedGlobalScope) q.worldwideTitleKey else q.scopedTitleKey
                }
                val resolvedTitle = resolvedTitleKey?.let { key ->
                    PublicFactLabels.get(request.locale, key)?.takeIf(MotionAuthoringTextPolicy::isInertPlainText)
                }
                if (resolvedTitleKey != null && resolvedTitle == null) {
                    excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.INVALID)
                    continue
                }
                val canonicalSubject = canonical.find(r, request.locale)
                if (canonicalSubject == null) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.CANONICAL_MISMATCH); continue }
                val route = r.route
                val asset = canonicalSubject.geometry
                if (route == null) {
                    if ((r.attribute == "geometry") != (asset != null)) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.CANONICAL_MISMATCH); continue }
                } else if (asset != null) {
                    excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.CANONICAL_MISMATCH)
                    continue
                }
                val routeResolution = if (route != null) {
                    when (val outcome = reconcileRoute(r, route, canonicalSubject, today, resolvedTitleKey, resolvedTitle)) {
                        is RouteReconciliation.Accepted -> outcome
                        is RouteReconciliation.Rejected -> {
                            excluded += ExcludedFact(r.subject, r.attribute, outcome.reason)
                            continue
                        }
                    }
                } else {
                    null
                }
                val emittedGeometry = routeResolution?.combinedGeometry ?: asset
                val pointCount = emittedGeometry?.let { it.points.size + it.components.size + it.outlines.sumOf { ring -> ring.size } } ?: 0
                if (geometryPoints + pointCount > MAX_GEOMETRY_POINTS) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.LIMIT_EXCEEDED); continue }
                val id = MotionFactIds.derive(SALT, "${canonicalSubject.key}|${r.attribute}")
                if (facts.any { it.first.id == id }) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.INVALID); continue }
                val fact = MotionFact(
                    id = id,
                    kind = r.kind,
                    scope = MotionFactScope(r.scope),
                    precision = if (r.attribute == "elevation" && r.unit == "m") MotionFactPrecision.APPROXIMATE else MotionFactPrecision.EXACT,
                    value = when (r.valueType) {
                        PublicFactValueType.COUNT -> MotionFactValue.Count(requireNotNull(r.n), r.of)
                        PublicFactValueType.MEASURE -> MotionFactValue.Measure(requireNotNull(r.n), requireNotNull(r.unit))
                        PublicFactValueType.PRESENT -> MotionFactValue.Present
                        PublicFactValueType.UNKNOWN -> MotionFactValue.Unknown
                    },
                    methodKey = r.methodKey,
                    provenance = MotionFactProvenance(MotionFactSource.PUBLIC_CATALOGUE, r.version),
                    labelKey = r.labelKey,
                    label = PublicFactLabels.get(request.locale, r.labelKey) ?: canonicalSubject.label,
                    evidenceUrl = r.sourceUrl,
                )
                // Each candidate must pass the shared contract on its own; a malformed row is excluded, never fatal.
                val single = MotionFactSnapshot(MotionFactLimits.SCHEMA_VERSION, MotionPurpose.EDITORIAL_PUBLIC, request.locale, PRIVACY, listOf(fact))
                if (fact.label?.let { !MotionAuthoringTextPolicy.isInertPlainText(it) } == true || MotionFactValidator.validate(single).isNotEmpty()) {
                    excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.INVALID)
                    continue
                }
                emittedGeometry?.let { geometry[id] = it; geometryPoints += pointCount }
                routeResolution?.fact?.let { routeEvidence[id] = it.copy(factId = id) }
                facts += fact to PublicFactAttribution(id, r.sourceName, r.sourceUrl, r.license, r.credit, r.asOf, r.rightsEvidenceUrl, r.methodology, r.reviewReference, r.rightsNotes, methodLabel)
            }
        }
        val sorted = facts.sortedBy { it.first.id }
        val snapshot = MotionFactSnapshot(
            purpose = MotionPurpose.EDITORIAL_PUBLIC,
            locale = request.locale,
            privacy = PRIVACY,
            facts = sorted.map { it.first },
        )
        val errors = MotionFactValidator.validate(snapshot)
        check(errors.isEmpty()) { "Resolved snapshot invalid: ${errors.take(3)}" }
        return PublicFactResolution(
            snapshot = snapshot,
            attributions = sorted.map { it.second },
            excluded = excluded.sortedWith(compareBy({ it.subject }, { it.attribute })),
            geometryByFactId = geometry.toSortedMap(),
            routeEvidenceByFactId = routeEvidence.toSortedMap(),
        )
    }

    /**
     * Resolves and ranks public route facts under one distance method and claim scope (TV-1252).
     * Reuses TV-1249 standard competition ranking and never promotes an unreviewed or incomplete set to a worldwide record.
     */
    fun resolveRouteRanking(request: PublicRouteRankingRequest): PublicRouteRankingResolution {
        require(request.subjects.size <= PublicFactRequest.MAX_SUBJECTS) { "At most ${PublicFactRequest.MAX_SUBJECTS} subjects" }
        require(request.locale in MotionLimits.locales) { "Unsupported locale ${request.locale}" }
        require(request.subjects.all { it.length in 1..96 && it.none { c -> c.isISOControl() || c.isWhitespace() } }) { "Invalid subject key" }
        if (request.requiredDistanceMethod == MotionDistanceKind.RUNWAY_STRIP_LENGTH) {
            return blockedRanking(request, emptyList(), setOf(PublicFactExclusion.UNSUPPORTED_DISTANCE_METHOD))
        }
        if (request.claimScope == MotionClaimScope.SYNTHETIC_EXAMPLE) {
            return blockedRanking(request, emptyList(), setOf(PublicFactExclusion.UNSUPPORTED_SCOPE))
        }
        val resolution = resolve(PublicFactRequest(request.subjects, request.locale))
        val attributionById = resolution.attributions.associateBy { it.factId }
        val allExcluded = ArrayList(resolution.excluded)
        val candidates = ArrayList<Triple<MotionFact, PublicFactAttribution, ResolvedRouteFact>>()
        for (fact in resolution.snapshot.facts) {
            val route = resolution.routeEvidenceByFactId[fact.id]
            val attribution = attributionById[fact.id]
            val subjectKey = route?.subject?.ifEmpty { fact.id } ?: fact.id
            when {
                route == null || attribution == null ->
                    allExcluded += ExcludedFact(subjectKey, "route", PublicFactExclusion.INVALID)
                route.distanceMethod != request.requiredDistanceMethod ->
                    allExcluded += ExcludedFact(subjectKey, "distanceMethod", PublicFactExclusion.UNSUPPORTED_DISTANCE_METHOD)
                request.currentCommercialRanking && !route.currentCommercialRanking ->
                    allExcluded += ExcludedFact(subjectKey, "schedule", PublicFactExclusion.UNSUPPORTED_SCHEDULE)
                request.claimScope == MotionClaimScope.SCOPED_DATASET && request.scopeId != null && route.scopeId != request.scopeId ->
                    allExcluded += ExcludedFact(subjectKey, "scope", PublicFactExclusion.UNSUPPORTED_SCOPE)
                request.order == MotionRankOrder.ASCENDING && route.superlative == MotionSuperlativeClaim.LONGEST ->
                    allExcluded += ExcludedFact(subjectKey, "superlative", PublicFactExclusion.UNSUPPORTED_SCOPE)
                request.order == MotionRankOrder.DESCENDING && route.superlative == MotionSuperlativeClaim.SHORTEST ->
                    allExcluded += ExcludedFact(subjectKey, "superlative", PublicFactExclusion.UNSUPPORTED_SCOPE)
                else -> candidates += Triple(fact, attribution, route)
            }
        }
        val sortedExcluded = allExcluded.sortedWith(compareBy({ it.subject }, { it.attribute }))
        val excludedReasons = sortedExcluded.mapTo(LinkedHashSet()) { it.reason }
        if (request.minimumEntries < 1 || candidates.size < request.minimumEntries) {
            val reasons = excludedReasons.ifEmpty { setOf(PublicFactExclusion.UNKNOWN_VALUE) }
            return blockedRanking(request, sortedExcluded, reasons)
        }
        val rankingEntries = candidates.map { (fact, _, route) ->
            MotionRankedDistanceEntry(
                id = fact.id,
                distanceMeters = route.distanceMeters,
                kind = route.distanceMethod,
                timeBasis = route.schedule.duration.basis,
                verification = MotionVerificationStatus.VERIFIED,
                sourceEdition = fact.provenance.version,
            )
        }
        val ranked = when (val outcome = MotionRunwayComparisonEngine.rank(rankingEntries, request.order)) {
            is MotionRankingOutcome.Valid -> outcome.items
            is MotionRankingOutcome.Invalid ->
                return blockedRanking(request, sortedExcluded, excludedReasons + PublicFactExclusion.INVALID)
        }
        val candidateById = candidates.associateBy { it.first.id }
        val items = ranked.map { item ->
            val (fact, attribution, route) = candidateById.getValue(item.entry.id)
            ResolvedRouteRankingItem(
                rank = item.rank,
                isTied = item.isTied,
                tieGroupId = item.tieGroupId,
                tieGroupSize = item.tieGroupSize,
                tieLabelKey = item.tieLabelKey,
                fact = fact,
                attribution = attribution,
                route = route,
            )
        }
        val worldwideTitle = resolveInertTitle(request.locale, request.worldwideTitleKey)
        val scopedTitle = resolveInertTitle(request.locale, request.scopedTitleKey)
        val validScopeId = request.scopeId != null && MotionLimits.refPattern.matches(request.scopeId)
        val titleSelection: Triple<RouteRankingTitleKind, String, String>?
        val blockingReasons: Set<PublicFactExclusion>
        when (request.claimScope) {
            MotionClaimScope.REVIEWED_GLOBAL -> {
                val globalAllowed = request.reviewedGlobalScope &&
                    sortedExcluded.isEmpty() &&
                    items.all { it.route.worldwideRecordAllowed } &&
                    worldwideTitle != null
                if (globalAllowed) {
                    titleSelection = Triple(RouteRankingTitleKind.WORLDWIDE_RECORD, requireNotNull(request.worldwideTitleKey), requireNotNull(worldwideTitle))
                    blockingReasons = emptySet()
                } else if (validScopeId && scopedTitle != null) {
                    titleSelection = Triple(RouteRankingTitleKind.SCOPED_ALTERNATIVE, requireNotNull(request.scopedTitleKey), scopedTitle)
                    blockingReasons = excludedReasons + PublicFactExclusion.UNREVIEWED_GLOBAL_SCOPE
                } else {
                    return blockedRanking(request, sortedExcluded, excludedReasons + PublicFactExclusion.UNREVIEWED_GLOBAL_SCOPE)
                }
            }
            MotionClaimScope.SCOPED_DATASET -> {
                if (validScopeId && scopedTitle != null) {
                    titleSelection = Triple(RouteRankingTitleKind.SCOPED_ALTERNATIVE, requireNotNull(request.scopedTitleKey), scopedTitle)
                    blockingReasons = excludedReasons
                } else {
                    return blockedRanking(request, sortedExcluded, excludedReasons + PublicFactExclusion.UNSUPPORTED_SCOPE)
                }
            }
            MotionClaimScope.SYNTHETIC_EXAMPLE ->
                return blockedRanking(request, sortedExcluded, excludedReasons + PublicFactExclusion.UNSUPPORTED_SCOPE)
        }
        val emittedIds = items.mapTo(LinkedHashSet()) { it.fact.id }
        val emittedFacts = items.map { it.fact }.sortedBy { it.id }
        val emittedAttributions = items.map { it.attribution }.sortedBy { it.factId }
        val emittedGeometry = resolution.geometryByFactId.filterKeys { it in emittedIds }.toSortedMap()
        val snapshot = MotionFactSnapshot(
            purpose = MotionPurpose.EDITORIAL_PUBLIC,
            locale = request.locale,
            privacy = PRIVACY,
            facts = emittedFacts,
        )
        check(MotionFactValidator.validate(snapshot).isEmpty()) { "Resolved route ranking snapshot invalid" }
        return PublicRouteRankingResolution(
            eligibleForCurrentCommercialRanking = request.currentCommercialRanking && items.all { it.route.currentCommercialRanking },
            titleKind = titleSelection.first,
            titleKey = titleSelection.second,
            title = titleSelection.third,
            order = request.order,
            distanceMethod = request.requiredDistanceMethod,
            items = items,
            snapshot = snapshot,
            attributions = emittedAttributions,
            excluded = sortedExcluded,
            blockingReasons = blockingReasons,
            geometryByFactId = emittedGeometry,
        )
    }

    private fun blockedRanking(
        request: PublicRouteRankingRequest,
        excluded: List<ExcludedFact>,
        blockingReasons: Set<PublicFactExclusion>,
    ): PublicRouteRankingResolution = PublicRouteRankingResolution(
        eligibleForCurrentCommercialRanking = false,
        titleKind = RouteRankingTitleKind.UNQUALIFIED_BLOCKED,
        titleKey = null,
        title = null,
        order = request.order,
        distanceMethod = request.requiredDistanceMethod,
        items = emptyList(),
        snapshot = MotionFactSnapshot(
            purpose = MotionPurpose.EDITORIAL_PUBLIC,
            locale = request.locale,
            privacy = PRIVACY,
            facts = emptyList(),
        ),
        attributions = emptyList(),
        excluded = excluded,
        blockingReasons = blockingReasons,
        geometryByFactId = emptyMap(),
    )

    private fun resolveInertTitle(locale: String, key: String?): String? {
        if (key == null || !MotionFactLimits.keyPattern.matches(key)) return null
        return PublicFactLabels.get(locale, key)?.takeIf(MotionAuthoringTextPolicy::isInertPlainText)
    }

    private sealed interface RouteReconciliation {
        data class Accepted(val fact: ResolvedRouteFact, val combinedGeometry: EntityGeometryDto) : RouteReconciliation
        data class Rejected(val reason: PublicFactExclusion) : RouteReconciliation
    }

    private fun reconcileRoute(
        r: PublicFactRecord,
        route: PublicRouteEvidence,
        canonicalSubject: CanonicalPublicSubject,
        today: LocalDate,
        resolvedTitleKey: String?,
        resolvedTitle: String?,
    ): RouteReconciliation {
        val endpoints = canonicalSubject.routeEndpoints ?: return RouteReconciliation.Rejected(PublicFactExclusion.CANONICAL_MISMATCH)
        if (endpoints.ambiguousOrigin || endpoints.ambiguousDestination) {
            return RouteReconciliation.Rejected(PublicFactExclusion.AMBIGUOUS_AIRPORT)
        }
        val origin = endpoints.origin ?: return RouteReconciliation.Rejected(PublicFactExclusion.CANONICAL_MISMATCH)
        val destination = endpoints.destination ?: return RouteReconciliation.Rejected(PublicFactExclusion.CANONICAL_MISMATCH)
        if (origin.entityId == destination.entityId) {
            return RouteReconciliation.Rejected(PublicFactExclusion.AMBIGUOUS_AIRPORT)
        }
        val isCurrentOrTimeSensitive = r.isCurrentOrTimeSensitiveRoute()
        if (isCurrentOrTimeSensitive && (!isOperational(origin, today) || !isOperational(destination, today))) {
            return RouteReconciliation.Rejected(PublicFactExclusion.EXPIRED_SCHEDULE)
        }
        if (!isValidAirportGeometry(origin) || !isValidAirportGeometry(destination)) {
            return RouteReconciliation.Rejected(PublicFactExclusion.CANONICAL_MISMATCH)
        }
        val canonicalGreatCircleMeters = Geodesic.distanceMeters(
            origin.point.latitude,
            origin.point.longitude,
            destination.point.latitude,
            destination.point.longitude,
        )
        if (!canonicalGreatCircleMeters.isFinite()) {
            return RouteReconciliation.Rejected(PublicFactExclusion.CANONICAL_MISMATCH)
        }
        if (canonicalGreatCircleMeters <= 0.0) {
            return RouteReconciliation.Rejected(PublicFactExclusion.AMBIGUOUS_AIRPORT)
        }
        if (route.originGeometrySha256.isNotEmpty() && route.originGeometrySha256 != origin.geometrySha256) {
            return RouteReconciliation.Rejected(PublicFactExclusion.CANONICAL_MISMATCH)
        }
        if (route.destinationGeometrySha256.isNotEmpty() && route.destinationGeometrySha256 != destination.geometrySha256) {
            return RouteReconciliation.Rejected(PublicFactExclusion.CANONICAL_MISMATCH)
        }
        val distanceMeters = toMeters(requireNotNull(r.n), requireNotNull(r.unit))
            ?: return RouteReconciliation.Rejected(PublicFactExclusion.INVALID)
        if (route.distanceMethod == MotionDistanceKind.ENDPOINT_GREAT_CIRCLE) {
            val unitRoundingMeters = when (r.unit) {
                "m" -> 5.0
                "km" -> 500.0
                "mi" -> MotionLengthUnit.STATUTE_MILES.metersPerUnit / 2.0
                else -> 5.0
            }
            val toleranceMeters = maxOf(unitRoundingMeters, canonicalGreatCircleMeters * 0.006)
            if (abs(distanceMeters - canonicalGreatCircleMeters) > toleranceMeters) {
                return RouteReconciliation.Rejected(PublicFactExclusion.CANONICAL_MISMATCH)
            }
        }
        val q = route.qualification
        val worldwideAllowed = q.claimScope == MotionClaimScope.REVIEWED_GLOBAL && q.reviewedGlobalScope
        val combinedGeometry = EntityGeometryDto(
            points = origin.geometry.points + destination.geometry.points,
            outlines = origin.geometry.outlines + destination.geometry.outlines,
            components = origin.geometry.components + destination.geometry.components,
        )
        return RouteReconciliation.Accepted(
            fact = ResolvedRouteFact(
                factId = "",
                origin = origin,
                destination = destination,
                canonicalGreatCircleMeters = canonicalGreatCircleMeters,
                distanceMeters = distanceMeters,
                distanceMethod = route.distanceMethod,
                sourceDate = route.sourceDate,
                schedule = route.schedule,
                claimScope = q.claimScope,
                superlative = q.superlative,
                worldwideRecordAllowed = worldwideAllowed,
                scopeId = q.scopeId,
                currentCommercialRanking = q.currentCommercialRanking,
                resolvedTitleKey = resolvedTitleKey,
                resolvedTitle = resolvedTitle,
                subject = r.subject,
            ),
            combinedGeometry = combinedGeometry,
        )
    }

    private fun isOperational(airport: CanonicalAirportGeometry, today: LocalDate): Boolean =
        (airport.operationalFrom == null || !today.isBefore(airport.operationalFrom)) &&
            (airport.operationalTo == null || !today.isAfter(airport.operationalTo))

    private fun isValidAirportGeometry(airport: CanonicalAirportGeometry): Boolean {
        if (!isValidPoint(airport.point) || airport.geometry.isEmpty) return false
        val allPoints = airport.geometry.points + airport.geometry.components + airport.geometry.outlines.flatten()
        return allPoints.all(::isValidPoint)
    }

    private fun isValidPoint(point: GeoPointDto): Boolean =
        point.latitude.isFinite() && point.longitude.isFinite() &&
            point.latitude in -90.0..90.0 && point.longitude in -180.0..180.0

    private fun toMeters(value: Long, unit: String): Double? {
        if (value <= 0L) return null
        val meters = when (unit) {
            "m" -> value.toDouble()
            "km" -> value.toDouble() * 1_000.0
            "mi" -> value.toDouble() * MotionLengthUnit.STATUTE_MILES.metersPerUnit
            else -> return null
        }
        return meters.takeIf { it.isFinite() && it > 0.0 }
    }

    private fun reject(r: PublicFactRecord, today: LocalDate): PublicFactExclusion? {
        if (r.subject.startsWith("route:") != (r.route != null)) return PublicFactExclusion.INVALID
        val valid = MotionFactLimits.keyPattern.matches(r.methodKey) && MotionFactLimits.keyPattern.matches(r.labelKey) &&
            MotionFactLimits.versionPattern.matches(r.version) && r.hasValidValueShape() &&
            (r.valueType != PublicFactValueType.MEASURE || r.unit in MotionFactLimits.units) &&
            r.label.isNotBlank() && r.label.length <= MotionFactLimits.MAX_LABEL_CHARS && r.sourceName.isNotBlank()
        if (!valid) return PublicFactExclusion.INVALID
        val route = r.route
        if (route != null) {
            rejectRouteShape(r, route, today)?.let { return it }
        }
        val isCurrentOrTimeSensitive = r.isCurrentOrTimeSensitiveRoute()
        val maxAgeDays = if (isCurrentOrTimeSensitive) 365L else 3650L
        return when {
            r.license !in ALLOWED_LICENSES -> PublicFactExclusion.LICENSE_NOT_ALLOWED
            r.license in ATTRIBUTION_LICENSES && r.credit.isBlank() -> PublicFactExclusion.MISSING_CREDIT
            !safeHttps(r.sourceUrl) -> PublicFactExclusion.UNSAFE_SOURCE
            r.asOf.isAfter(today) -> PublicFactExclusion.INVALID
            ChronoUnit.DAYS.between(r.asOf, today) > maxAgeDays -> PublicFactExclusion.STALE
            route != null && ChronoUnit.DAYS.between(route.sourceDate, today) > maxAgeDays -> PublicFactExclusion.STALE
            isCurrentOrTimeSensitive && r.approval != PublicFactApproval.EDITORIAL_APPROVED -> PublicFactExclusion.NEEDS_EDITORIAL_APPROVAL
            r.verification != PublicFactVerification.VERIFIED || r.reviewReference.isBlank() || r.methodology.isBlank() -> PublicFactExclusion.UNVERIFIED
            route?.syntheticFixture == true -> PublicFactExclusion.UNVERIFIED
            !r.rightsApproved || !safeHttps(r.rightsEvidenceUrl) || (r.license == "ODbL-1.0" && r.rightsNotes.isBlank()) -> PublicFactExclusion.MISSING_RIGHTS_EVIDENCE
            route != null -> rejectRouteEvidence(route, today, isCurrentOrTimeSensitive)
            else -> null
        }
    }

    private fun rejectRouteShape(r: PublicFactRecord, route: PublicRouteEvidence, today: LocalDate): PublicFactExclusion? {
        if (r.valueType != PublicFactValueType.MEASURE && r.valueType != PublicFactValueType.UNKNOWN) {
            return PublicFactExclusion.INVALID
        }
        if (r.valueType == PublicFactValueType.MEASURE) {
            val validMeasure = r.kind in setOf(MotionFactKind.DISTANCE, MotionFactKind.RECORD) &&
                r.n != null && r.n > 0L && r.unit in ROUTE_DISTANCE_UNITS
            if (!validMeasure) return PublicFactExclusion.INVALID
        }
        if (!AIRPORT_IDENT_PATTERN.matches(route.originAirportIdent) || !AIRPORT_IDENT_PATTERN.matches(route.destinationAirportIdent)) {
            return PublicFactExclusion.INVALID
        }
        if (route.originAirportIdent.equals(route.destinationAirportIdent, ignoreCase = true)) {
            return PublicFactExclusion.AMBIGUOUS_AIRPORT
        }
        val sched = route.schedule
        if (route.sourceDate.isAfter(today)) return PublicFactExclusion.INVALID
        if (sched.validFrom != null && sched.validTo != null && sched.validFrom.isAfter(sched.validTo)) {
            return PublicFactExclusion.INVALID
        }
        if (sched.timetableSourceDate != null && sched.timetableSourceDate.isAfter(today)) {
            return PublicFactExclusion.INVALID
        }
        if (sched.maxListingAgeDays !in 1L..RouteScheduleValidity.MAX_ALLOWED_LISTING_AGE_DAYS) {
            return PublicFactExclusion.INVALID
        }
        val duration = sched.duration
        val seconds = duration.seconds
        when (duration.basis) {
            MotionTimeBasis.UNKNOWN -> if (seconds != null) return PublicFactExclusion.INVALID
            MotionTimeBasis.ACTUAL_AIRBORNE, MotionTimeBasis.SCHEDULED_BLOCK ->
                if (seconds == null || seconds <= 0L) return PublicFactExclusion.INVALID
        }
        if (route.originGeometrySha256.isNotEmpty() && !SHA256_PATTERN.matches(route.originGeometrySha256)) {
            return PublicFactExclusion.INVALID
        }
        if (route.destinationGeometrySha256.isNotEmpty() && !SHA256_PATTERN.matches(route.destinationGeometrySha256)) {
            return PublicFactExclusion.INVALID
        }
        val q = route.qualification
        if (q.worldwideTitleKey != null && !MotionFactLimits.keyPattern.matches(q.worldwideTitleKey)) {
            return PublicFactExclusion.INVALID
        }
        if (q.scopedTitleKey != null && !MotionFactLimits.keyPattern.matches(q.scopedTitleKey)) {
            return PublicFactExclusion.INVALID
        }
        if (sched.timetableSourceUrl.isNotBlank() && !safeHttps(sched.timetableSourceUrl)) {
            return PublicFactExclusion.UNSAFE_SOURCE
        }
        return null
    }

    private fun rejectRouteEvidence(
        route: PublicRouteEvidence,
        today: LocalDate,
        isCurrentOrTimeSensitive: Boolean,
    ): PublicFactExclusion? {
        if (route.distanceMethod == MotionDistanceKind.RUNWAY_STRIP_LENGTH) {
            return PublicFactExclusion.UNSUPPORTED_DISTANCE_METHOD
        }
        val sched = route.schedule
        if (sched.status == RouteScheduleStatus.RUNWAY_FILE_ONLY) {
            return PublicFactExclusion.UNSUPPORTED_SCHEDULE
        }
        if (isCurrentOrTimeSensitive) {
            when (sched.status) {
                RouteScheduleStatus.SEASONALLY_CLOSED -> return PublicFactExclusion.SEASONAL_CLOSURE
                RouteScheduleStatus.MISSING_TIMETABLE -> return PublicFactExclusion.MISSING_TIMETABLE
                RouteScheduleStatus.NON_SCHEDULED,
                RouteScheduleStatus.DISCONTINUED,
                RouteScheduleStatus.RUNWAY_FILE_ONLY,
                -> return PublicFactExclusion.UNSUPPORTED_SCHEDULE
                RouteScheduleStatus.SEASONAL -> {
                    val from = sched.validFrom ?: return PublicFactExclusion.MISSING_TIMETABLE
                    val to = sched.validTo ?: return PublicFactExclusion.MISSING_TIMETABLE
                    if (today.isBefore(from) || today.isAfter(to)) return PublicFactExclusion.SEASONAL_CLOSURE
                    if (sched.timetableSourceUrl.isBlank()) return PublicFactExclusion.MISSING_TIMETABLE
                    val listedOn = sched.timetableSourceDate ?: return PublicFactExclusion.MISSING_TIMETABLE
                    if (ChronoUnit.DAYS.between(listedOn, today) > sched.maxListingAgeDays) {
                        return PublicFactExclusion.STALE_AIRLINE_LISTING
                    }
                }
                RouteScheduleStatus.ACTIVE_SCHEDULED -> {
                    if (sched.timetableSourceUrl.isBlank()) return PublicFactExclusion.MISSING_TIMETABLE
                    val listedOn = sched.timetableSourceDate ?: return PublicFactExclusion.MISSING_TIMETABLE
                    val from = sched.validFrom ?: return PublicFactExclusion.MISSING_TIMETABLE
                    val to = sched.validTo ?: return PublicFactExclusion.MISSING_TIMETABLE
                    if (ChronoUnit.DAYS.between(listedOn, today) > sched.maxListingAgeDays) {
                        return PublicFactExclusion.STALE_AIRLINE_LISTING
                    }
                    if (today.isBefore(from) || today.isAfter(to)) {
                        return PublicFactExclusion.EXPIRED_SCHEDULE
                    }
                }
            }
        }
        val q = route.qualification
        when (q.claimScope) {
            MotionClaimScope.SYNTHETIC_EXAMPLE -> return PublicFactExclusion.UNSUPPORTED_SCOPE
            MotionClaimScope.REVIEWED_GLOBAL -> {
                if (!q.reviewedGlobalScope) return PublicFactExclusion.UNREVIEWED_GLOBAL_SCOPE
                if (q.superlative != MotionSuperlativeClaim.NONE && q.worldwideTitleKey == null) {
                    return PublicFactExclusion.UNREVIEWED_GLOBAL_SCOPE
                }
            }
            MotionClaimScope.SCOPED_DATASET -> {
                if (q.scopeId == null || !MotionLimits.refPattern.matches(q.scopeId)) {
                    return PublicFactExclusion.UNSUPPORTED_SCOPE
                }
                if (q.superlative != MotionSuperlativeClaim.NONE && q.scopedTitleKey == null) {
                    return PublicFactExclusion.UNSUPPORTED_SCOPE
                }
            }
        }
        return null
    }

    private fun PublicFactRecord.isCurrentOrTimeSensitiveRoute(): Boolean =
        timeSensitive || scope == MotionFactScopeKind.CURRENT || route?.qualification?.currentCommercialRanking == true

    private fun safeHttps(value: String): Boolean {
        if (value.length > MotionFactLimits.MAX_URL_CHARS || value.any { it.isWhitespace() || it.isISOControl() }) return false
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        return uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443)
    }

    companion object {
        private val PRIVACY = MotionPrivacyPolicy(preset = MotionPrivacyPreset.AGGREGATE, showNames = true)
        private val AIRPORT_IDENT_PATTERN = Regex("[A-Z0-9-]{1,16}")
        private val SHA256_PATTERN = Regex("[0-9a-f]{64}")
        private val ROUTE_DISTANCE_UNITS = setOf("m", "km", "mi")
        private const val MAX_GEOMETRY_POINTS = 50_000
        const val SALT = "motion-public-catalogue-v1"
        /** Licences compatible with freemium/commercial distribution (OD-13); anything else, incl. unknown, is excluded. */
        val ALLOWED_LICENSES = setOf("CC0", "PD", "CC-BY-4.0", "ODbL-1.0")
        val ATTRIBUTION_LICENSES = setOf("CC-BY-4.0", "ODbL-1.0")
    }
}
