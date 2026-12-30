package io.tripventory.motion.application.catalogue

import io.tripventory.motion.infrastructure.jdbc.geometryDigest
import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.domain.motion.MotionClaimScope
import io.tripventory.shared.domain.motion.MotionDistanceKind
import io.tripventory.shared.domain.motion.MotionDurationMeasure
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionFactSource
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionRankOrder
import io.tripventory.shared.domain.motion.MotionRunwayComparisonEngine
import io.tripventory.shared.domain.motion.MotionSuperlativeClaim
import io.tripventory.shared.domain.motion.MotionTimeBasis
import io.tripventory.shared.explore.Geodesic
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.roundToLong
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class MotionRouteFactsResolverTest {
    private val today = LocalDate.of(2026, 12, 20)
    private val clock = Clock.fixed(Instant.parse("2026-12-20T00:00:00Z"), ZoneOffset.UTC)

    private fun airport(
        id: String,
        ident: String,
        label: String,
        lat: Double,
        lon: Double,
        operationalFrom: LocalDate? = LocalDate.of(2020, 1, 1),
        operationalTo: LocalDate? = null,
        extraPoints: List<GeoPointDto> = emptyList(),
    ): CanonicalAirportGeometry {
        val point = GeoPointDto(lat, lon)
        val geometry = EntityGeometryDto(points = listOf(point) + extraPoints)
        return CanonicalAirportGeometry(
            entityId = id,
            sourceIdent = ident,
            label = label,
            point = point,
            geometry = geometry,
            geometrySha256 = geometryDigest(geometry),
            operationalFrom = operationalFrom,
            operationalTo = operationalTo,
        )
    }

    private val defaultOrigin = airport("11111111-1111-1111-1111-111111111111", "XSYA", "Synthetic A", 59.35, -2.90)
    private val defaultDestination = airport("22222222-2222-2222-2222-222222222222", "XSYB", "Synthetic B", 59.37, -2.89)
    private val defaultGreatCircleMeters = Geodesic.distanceMeters(
        defaultOrigin.point.latitude,
        defaultOrigin.point.longitude,
        defaultDestination.point.latitude,
        defaultDestination.point.longitude,
    ).roundToLong()

    private fun routeRecord(
        subject: String = "route:syn-a-b",
        distance: Long = defaultGreatCircleMeters,
        unit: String = "m",
        originIdent: String = "XSYA",
        destinationIdent: String = "XSYB",
        distanceMethod: MotionDistanceKind = MotionDistanceKind.ENDPOINT_GREAT_CIRCLE,
        sourceDate: LocalDate = today.minusDays(10),
        asOf: LocalDate = today.minusDays(10),
        status: RouteScheduleStatus = RouteScheduleStatus.ACTIVE_SCHEDULED,
        timetableSourceDate: LocalDate? = today.minusDays(10),
        validFrom: LocalDate? = today.minusDays(30),
        validTo: LocalDate? = today.plusDays(60),
        timetableSourceUrl: String = "https://example.org/timetable",
        duration: MotionDurationMeasure = MotionDurationMeasure(120L, MotionTimeBasis.SCHEDULED_BLOCK),
        maxListingAgeDays: Long = 90L,
        superlative: MotionSuperlativeClaim = MotionSuperlativeClaim.NONE,
        claimScope: MotionClaimScope = MotionClaimScope.SCOPED_DATASET,
        reviewedGlobalScope: Boolean = false,
        scopeId: String? = "syn-scope",
        currentCommercialRanking: Boolean = true,
        worldwideTitleKey: String? = null,
        scopedTitleKey: String? = "motion.route.title.scopedShortest",
        originGeometrySha256: String = "",
        destinationGeometrySha256: String = "",
        syntheticFixture: Boolean = false,
        verification: PublicFactVerification = PublicFactVerification.VERIFIED,
        approval: PublicFactApproval = PublicFactApproval.EDITORIAL_APPROVED,
        rightsApproved: Boolean = true,
        rightsEvidenceUrl: String = "https://example.org/rights",
        reviewReference: String = "review-syn-1",
        methodology: String = "Synthetic endpoint review",
    ): PublicFactRecord = PublicFactRecord(
        subject = subject,
        attribute = "distance",
        kind = MotionFactKind.DISTANCE,
        valueType = PublicFactValueType.MEASURE,
        n = distance,
        of = null,
        unit = unit,
        scope = MotionFactScopeKind.CURRENT,
        label = "Synthetic Route",
        labelKey = "motion.catalogue.routeExampleShort",
        methodKey = "motion.method.catalogue.routeGreatCircle",
        version = "catalogue-2026.12",
        sourceUrl = "https://example.org/routes/$subject",
        sourceName = "Synthetic Source",
        asOf = asOf,
        license = "CC0",
        credit = "Synthetic Source",
        timeSensitive = true,
        approval = approval,
        verification = verification,
        rightsEvidenceUrl = rightsEvidenceUrl,
        methodology = methodology,
        reviewReference = reviewReference,
        rightsApproved = rightsApproved,
        route = PublicRouteEvidence(
            originAirportIdent = originIdent,
            destinationAirportIdent = destinationIdent,
            distanceMethod = distanceMethod,
            sourceDate = sourceDate,
            schedule = RouteScheduleValidity(
                status = status,
                timetableSourceDate = timetableSourceDate,
                validFrom = validFrom,
                validTo = validTo,
                timetableSourceUrl = timetableSourceUrl,
                duration = duration,
                maxListingAgeDays = maxListingAgeDays,
            ),
            qualification = RouteClaimQualification(
                superlative = superlative,
                claimScope = claimScope,
                reviewedGlobalScope = reviewedGlobalScope,
                scopeId = scopeId,
                currentCommercialRanking = currentCommercialRanking,
                worldwideTitleKey = worldwideTitleKey,
                scopedTitleKey = scopedTitleKey,
            ),
            originGeometrySha256 = originGeometrySha256,
            destinationGeometrySha256 = destinationGeometrySha256,
            syntheticFixture = syntheticFixture,
        ),
    )

    private val lookup = PublicFactCanonicalLookup { r, _ ->
        val method = r.route?.distanceMethod?.name ?: "NONE"
        CanonicalPublicSubject(
            key = "${r.subject}|$method|canonical",
            label = r.label,
            routeEndpoints = CanonicalRouteEndpoints(origin = defaultOrigin, destination = defaultDestination),
        )
    }

    private fun resolver(
        records: List<PublicFactRecord>,
        canonicalLookup: PublicFactCanonicalLookup = lookup,
    ) = MotionCatalogueFactResolver(records, canonicalLookup, clock)

    private fun singleExclusion(record: PublicFactRecord, canonicalLookup: PublicFactCanonicalLookup = lookup): List<PublicFactExclusion> =
        resolver(listOf(record), canonicalLookup).resolve(PublicFactRequest(setOf(record.subject))).excluded.map { it.reason }

    @Test fun `resolves approved route evidence deterministically with endpoints and geometry`() {
        val record = routeRecord(
            originGeometrySha256 = defaultOrigin.geometrySha256,
            destinationGeometrySha256 = defaultDestination.geometrySha256,
        )
        val res = resolver(listOf(record)).resolve(PublicFactRequest(setOf(record.subject), "en"))
        assertTrue(res.excluded.isEmpty())
        assertEquals(1, res.snapshot.facts.size)
        val fact = res.snapshot.facts.single()
        assertEquals(MotionFactSource.PUBLIC_CATALOGUE, fact.provenance.source)
        assertTrue(MotionFactValidator.validate(res.snapshot).isEmpty())
        val evidence = res.routeEvidenceByFactId[fact.id]
        assertNotNull(evidence)
        evidence!!
        assertEquals(defaultOrigin.entityId, evidence.origin.entityId)
        assertEquals(defaultDestination.entityId, evidence.destination.entityId)
        assertEquals(MotionDistanceKind.ENDPOINT_GREAT_CIRCLE, evidence.distanceMethod)
        assertEquals(today.minusDays(10), evidence.sourceDate)
        assertEquals(MotionTimeBasis.SCHEDULED_BLOCK, evidence.schedule.duration.basis)
        assertEquals(120L, evidence.schedule.duration.seconds)
        assertEquals(defaultGreatCircleMeters.toDouble(), evidence.distanceMeters)
        assertEquals(
            Geodesic.distanceMeters(
                defaultOrigin.point.latitude,
                defaultOrigin.point.longitude,
                defaultDestination.point.latitude,
                defaultDestination.point.longitude,
            ),
            evidence.canonicalGreatCircleMeters,
            1e-6,
        )
        assertEquals(2, res.geometryByFactId[fact.id]?.points?.size)
        assertEquals("Shortest flights in this reviewed selection", evidence.resolvedTitle)
    }

    @Test fun `reconciles ENDPOINT_GREAT_CIRCLE distance against canonical endpoints`() {
        val mismatched = routeRecord(subject = "route:gc-bad-dist", distance = defaultGreatCircleMeters + 500L)
        assertEquals(listOf(PublicFactExclusion.CANONICAL_MISMATCH), singleExclusion(mismatched))

        val observedDifferent = routeRecord(
            subject = "route:obs-diff-dist",
            distance = defaultGreatCircleMeters + 500L,
            distanceMethod = MotionDistanceKind.OBSERVED_TRACK_LENGTH,
        )
        assertTrue(singleExclusion(observedDifferent).isEmpty())
    }

    @Test fun `stale airline listing, seasonal closure, expired schedule and missing timetable block ranking`() {
        val cases = listOf(
            routeRecord(subject = "route:stale-listing", timetableSourceDate = today.minusDays(91)) to
                PublicFactExclusion.STALE_AIRLINE_LISTING,
            routeRecord(subject = "route:expired-past", validFrom = today.minusDays(60), validTo = today.minusDays(1)) to
                PublicFactExclusion.EXPIRED_SCHEDULE,
            routeRecord(subject = "route:expired-future", validFrom = today.plusDays(1), validTo = today.plusDays(30)) to
                PublicFactExclusion.EXPIRED_SCHEDULE,
            routeRecord(subject = "route:seasonally-closed", status = RouteScheduleStatus.SEASONALLY_CLOSED) to
                PublicFactExclusion.SEASONAL_CLOSURE,
            routeRecord(
                subject = "route:seasonal-out",
                status = RouteScheduleStatus.SEASONAL,
                validFrom = today.minusDays(90),
                validTo = today.minusDays(10),
            ) to PublicFactExclusion.SEASONAL_CLOSURE,
            routeRecord(subject = "route:missing-tt", status = RouteScheduleStatus.MISSING_TIMETABLE, timetableSourceDate = null) to
                PublicFactExclusion.MISSING_TIMETABLE,
            routeRecord(subject = "route:missing-tt-date", timetableSourceDate = null) to
                PublicFactExclusion.MISSING_TIMETABLE,
            routeRecord(subject = "route:missing-tt-window", validFrom = null, validTo = null) to
                PublicFactExclusion.MISSING_TIMETABLE,
            routeRecord(subject = "route:missing-tt-url", timetableSourceUrl = "") to
                PublicFactExclusion.MISSING_TIMETABLE,
            routeRecord(subject = "route:runway-only", status = RouteScheduleStatus.RUNWAY_FILE_ONLY) to
                PublicFactExclusion.UNSUPPORTED_SCHEDULE,
            routeRecord(subject = "route:non-scheduled", status = RouteScheduleStatus.NON_SCHEDULED) to
                PublicFactExclusion.UNSUPPORTED_SCHEDULE,
            routeRecord(subject = "route:discontinued", status = RouteScheduleStatus.DISCONTINUED) to
                PublicFactExclusion.UNSUPPORTED_SCHEDULE,
        )
        for ((record, expected) in cases) {
            assertEquals(listOf(expected), singleExclusion(record), record.subject)
            val ranking = resolver(listOf(record)).resolveRouteRanking(
                PublicRouteRankingRequest(
                    subjects = setOf(record.subject),
                    scopeId = "syn-scope",
                    scopedTitleKey = "motion.route.title.scopedShortest",
                    currentCommercialRanking = true,
                ),
            )
            assertFalse(ranking.eligibleForCurrentCommercialRanking, record.subject)
            assertEquals(RouteRankingTitleKind.UNQUALIFIED_BLOCKED, ranking.titleKind, record.subject)
            assertTrue(ranking.items.isEmpty(), record.subject)
            assertTrue(ranking.snapshot.facts.isEmpty(), record.subject)
            assertTrue(expected in ranking.blockingReasons, record.subject)
        }

        val activeSeasonal = routeRecord(
            subject = "route:seasonal-open",
            status = RouteScheduleStatus.SEASONAL,
            validFrom = today.minusDays(15),
            validTo = today.plusDays(15),
            timetableSourceDate = today.minusDays(20),
        )
        assertTrue(singleExclusion(activeSeasonal).isEmpty())
    }

    @Test fun `ambiguous, closed and not-yet-open airports fail closed and block commercial ranking`() {
        val ambiguousOrigin = PublicFactCanonicalLookup { r, _ ->
            CanonicalPublicSubject(r.subject, r.label, routeEndpoints = CanonicalRouteEndpoints(null, null, ambiguousOrigin = true))
        }
        val ambiguousDest = PublicFactCanonicalLookup { r, _ ->
            CanonicalPublicSubject(r.subject, r.label, routeEndpoints = CanonicalRouteEndpoints(null, null, ambiguousDestination = true))
        }
        val sameEntity = PublicFactCanonicalLookup { r, _ ->
            CanonicalPublicSubject(r.subject, r.label, routeEndpoints = CanonicalRouteEndpoints(defaultOrigin, defaultOrigin))
        }
        val zeroDistance = PublicFactCanonicalLookup { r, _ ->
            val other = airport("33333333-3333-3333-3333-333333333333", "XSYB", "Overlap", defaultOrigin.point.latitude, defaultOrigin.point.longitude)
            CanonicalPublicSubject(r.subject, r.label, routeEndpoints = CanonicalRouteEndpoints(defaultOrigin, other))
        }
        val closedAirport = PublicFactCanonicalLookup { r, _ ->
            val closed = airport("44444444-4444-4444-4444-444444444444", "XSYB", "Closed", 59.37, -2.89, operationalTo = today.minusDays(1))
            CanonicalPublicSubject(r.subject, r.label, routeEndpoints = CanonicalRouteEndpoints(defaultOrigin, closed))
        }
        val futureAirport = PublicFactCanonicalLookup { r, _ ->
            val future = airport("55555555-5555-5555-5555-555555555555", "XSYB", "Future", 59.37, -2.89, operationalFrom = today.plusDays(1))
            CanonicalPublicSubject(r.subject, r.label, routeEndpoints = CanonicalRouteEndpoints(defaultOrigin, future))
        }

        assertEquals(listOf(PublicFactExclusion.AMBIGUOUS_AIRPORT), singleExclusion(routeRecord(originIdent = "XSYA", destinationIdent = "XSYA")))
        assertEquals(listOf(PublicFactExclusion.AMBIGUOUS_AIRPORT), singleExclusion(routeRecord(), ambiguousOrigin))
        assertEquals(listOf(PublicFactExclusion.AMBIGUOUS_AIRPORT), singleExclusion(routeRecord(), ambiguousDest))
        assertEquals(listOf(PublicFactExclusion.AMBIGUOUS_AIRPORT), singleExclusion(routeRecord(), sameEntity))
        assertEquals(listOf(PublicFactExclusion.AMBIGUOUS_AIRPORT), singleExclusion(routeRecord(), zeroDistance))
        assertEquals(listOf(PublicFactExclusion.EXPIRED_SCHEDULE), singleExclusion(routeRecord(), closedAirport))
        assertEquals(listOf(PublicFactExclusion.EXPIRED_SCHEDULE), singleExclusion(routeRecord(), futureAirport))

        val ranking = resolver(listOf(routeRecord()), ambiguousOrigin).resolveRouteRanking(
            PublicRouteRankingRequest(
                subjects = setOf("route:syn-a-b"),
                scopeId = "syn-scope",
                scopedTitleKey = "motion.route.title.scopedShortest",
            ),
        )
        assertFalse(ranking.eligibleForCurrentCommercialRanking)
        assertTrue(PublicFactExclusion.AMBIGUOUS_AIRPORT in ranking.blockingReasons)
    }

    @Test fun `pending proofs, synthetic fixtures and shipped route catalogue never emit editorial facts`() {
        val shipped = PublicRouteFactCatalogue.load()
        assertEquals(2, shipped.size)
        val shippedResult = resolver(shipped).resolve(PublicFactRequest(shipped.map { it.subject }.toSet()))
        assertTrue(shippedResult.snapshot.facts.isEmpty())
        assertEquals(2, shippedResult.excluded.size)

        assertEquals(listOf(PublicFactExclusion.NEEDS_EDITORIAL_APPROVAL), singleExclusion(routeRecord(approval = PublicFactApproval.NONE)))
        assertEquals(listOf(PublicFactExclusion.UNVERIFIED), singleExclusion(routeRecord(verification = PublicFactVerification.PENDING)))
        assertEquals(listOf(PublicFactExclusion.UNVERIFIED), singleExclusion(routeRecord(reviewReference = "")))
        assertEquals(listOf(PublicFactExclusion.MISSING_RIGHTS_EVIDENCE), singleExclusion(routeRecord(rightsApproved = false)))
        assertEquals(listOf(PublicFactExclusion.MISSING_RIGHTS_EVIDENCE), singleExclusion(routeRecord(rightsEvidenceUrl = "")))
        assertEquals(listOf(PublicFactExclusion.UNVERIFIED), singleExclusion(routeRecord(syntheticFixture = true)))
    }

    @Test fun `distance method rejects runway strips, mixed methods and avoids cross-method key shadowing`() {
        assertEquals(
            listOf(PublicFactExclusion.UNSUPPORTED_DISTANCE_METHOD),
            singleExclusion(routeRecord(distanceMethod = MotionDistanceKind.RUNWAY_STRIP_LENGTH)),
        )
        val runwayRanking = resolver(listOf(routeRecord())).resolveRouteRanking(
            PublicRouteRankingRequest(
                subjects = setOf("route:syn-a-b"),
                requiredDistanceMethod = MotionDistanceKind.RUNWAY_STRIP_LENGTH,
                scopeId = "syn-scope",
                scopedTitleKey = "motion.route.title.scopedShortest",
            ),
        )
        assertFalse(runwayRanking.eligibleForCurrentCommercialRanking)
        assertEquals(setOf(PublicFactExclusion.UNSUPPORTED_DISTANCE_METHOD), runwayRanking.blockingReasons)

        val sharedEndpointsLookup = PublicFactCanonicalLookup { r, _ ->
            CanonicalPublicSubject(
                key = "route:${defaultOrigin.entityId}:${defaultDestination.entityId}:${r.route!!.distanceMethod.name}",
                label = r.label,
                routeEndpoints = CanonicalRouteEndpoints(defaultOrigin, defaultDestination),
            )
        }
        val greatCircle = routeRecord(subject = "route:a-gc", distanceMethod = MotionDistanceKind.ENDPOINT_GREAT_CIRCLE)
        val observed = routeRecord(subject = "route:b-obs", distance = defaultGreatCircleMeters + 300L, distanceMethod = MotionDistanceKind.OBSERVED_TRACK_LENGTH)

        val mixed = resolver(listOf(greatCircle, observed), sharedEndpointsLookup).resolveRouteRanking(
            PublicRouteRankingRequest(
                subjects = setOf("route:a-gc", "route:b-obs"),
                requiredDistanceMethod = MotionDistanceKind.ENDPOINT_GREAT_CIRCLE,
                claimScope = MotionClaimScope.REVIEWED_GLOBAL,
                reviewedGlobalScope = true,
                worldwideTitleKey = "motion.route.title.worldwideShortest",
                scopeId = "syn-scope",
                scopedTitleKey = "motion.route.title.scopedShortest",
            ),
        )
        assertTrue(mixed.eligibleForCurrentCommercialRanking)
        assertEquals(RouteRankingTitleKind.SCOPED_ALTERNATIVE, mixed.titleKind)
        assertEquals(1, mixed.items.size)
        assertEquals("route:b-obs", mixed.excluded.single().subject)
        assertTrue(PublicFactExclusion.UNSUPPORTED_DISTANCE_METHOD in mixed.blockingReasons)
        assertTrue(PublicFactExclusion.UNREVIEWED_GLOBAL_SCOPE in mixed.blockingReasons)

        val observedOnly = resolver(listOf(greatCircle, observed), sharedEndpointsLookup).resolveRouteRanking(
            PublicRouteRankingRequest(
                subjects = setOf("route:a-gc", "route:b-obs"),
                requiredDistanceMethod = MotionDistanceKind.OBSERVED_TRACK_LENGTH,
                scopeId = "syn-scope",
                scopedTitleKey = "motion.route.title.scopedShortest",
            ),
        )
        assertEquals(1, observedOnly.items.size)
        assertEquals("route:b-obs", observedOnly.items.single().route.subject)
    }

    @Test fun `worldwide scope gate requires review and supports scoped alternative titles with ties across seven locales`() {
        val unreviewedGlobal = routeRecord(
            subject = "route:g-unrev",
            claimScope = MotionClaimScope.REVIEWED_GLOBAL,
            reviewedGlobalScope = false,
            superlative = MotionSuperlativeClaim.SHORTEST,
            worldwideTitleKey = "motion.route.title.worldwideShortest",
        )
        assertEquals(listOf(PublicFactExclusion.UNREVIEWED_GLOBAL_SCOPE), singleExclusion(unreviewedGlobal))

        val r1 = routeRecord(
            subject = "route:r1",
            distance = defaultGreatCircleMeters,
            distanceMethod = MotionDistanceKind.OBSERVED_TRACK_LENGTH,
            claimScope = MotionClaimScope.REVIEWED_GLOBAL,
            reviewedGlobalScope = true,
            superlative = MotionSuperlativeClaim.SHORTEST,
            worldwideTitleKey = "motion.route.title.worldwideShortest",
            scopedTitleKey = "motion.route.title.scopedShortest",
        )
        val r2 = r1.copy(subject = "route:r2", n = 4500L)
        val r3 = r1.copy(subject = "route:r3", n = 4500L)
        val r4 = r1.copy(subject = "route:r4", n = 6000L)
        val allGlobal = resolver(listOf(r1, r2, r3, r4))

        val blockedNoFallback = allGlobal.resolveRouteRanking(
            PublicRouteRankingRequest(
                subjects = setOf("route:r1", "route:r2", "route:r3", "route:r4"),
                requiredDistanceMethod = MotionDistanceKind.OBSERVED_TRACK_LENGTH,
                claimScope = MotionClaimScope.REVIEWED_GLOBAL,
                reviewedGlobalScope = false,
                worldwideTitleKey = "motion.route.title.worldwideShortest",
                scopedTitleKey = null,
            ),
        )
        assertFalse(blockedNoFallback.eligibleForCurrentCommercialRanking)
        assertEquals(RouteRankingTitleKind.UNQUALIFIED_BLOCKED, blockedNoFallback.titleKind)
        assertTrue(blockedNoFallback.items.isEmpty())

        val downgraded = allGlobal.resolveRouteRanking(
            PublicRouteRankingRequest(
                subjects = setOf("route:r1", "route:r2", "route:r3", "route:r4"),
                requiredDistanceMethod = MotionDistanceKind.OBSERVED_TRACK_LENGTH,
                claimScope = MotionClaimScope.REVIEWED_GLOBAL,
                reviewedGlobalScope = false,
                worldwideTitleKey = "motion.route.title.worldwideShortest",
                scopeId = "syn-scope",
                scopedTitleKey = "motion.route.title.scopedShortest",
            ),
        )
        assertTrue(downgraded.eligibleForCurrentCommercialRanking)
        assertEquals(RouteRankingTitleKind.SCOPED_ALTERNATIVE, downgraded.titleKind)
        assertEquals("motion.route.title.scopedShortest", downgraded.titleKey)
        assertTrue(PublicFactExclusion.UNREVIEWED_GLOBAL_SCOPE in downgraded.blockingReasons)

        for (locale in MotionLimits.locales) {
            val worldwide = allGlobal.resolveRouteRanking(
                PublicRouteRankingRequest(
                    subjects = setOf("route:r1", "route:r2", "route:r3", "route:r4"),
                    locale = locale,
                    order = MotionRankOrder.ASCENDING,
                    requiredDistanceMethod = MotionDistanceKind.OBSERVED_TRACK_LENGTH,
                    claimScope = MotionClaimScope.REVIEWED_GLOBAL,
                    reviewedGlobalScope = true,
                    worldwideTitleKey = "motion.route.title.worldwideShortest",
                ),
            )
            assertTrue(worldwide.eligibleForCurrentCommercialRanking, locale)
            assertEquals(RouteRankingTitleKind.WORLDWIDE_RECORD, worldwide.titleKind, locale)
            assertFalse(worldwide.title.isNullOrBlank(), locale)
            assertEquals(listOf(1, 2, 2, 4), worldwide.items.map { it.rank }, locale)
            assertEquals(listOf(false, true, true, false), worldwide.items.map { it.isTied }, locale)
            assertEquals(MotionRunwayComparisonEngine.TIE_LABEL_KEY, worldwide.items[1].tieLabelKey, locale)
        }
    }

    @Test fun `non-current ranking, mismatched scopeId and mismatched superlative order behave strictly`() {
        val historical = routeRecord(
            subject = "route:hist",
            currentCommercialRanking = false,
            scopeId = "syn-scope",
        ).copy(timeSensitive = false, scope = MotionFactScopeKind.LIFETIME)
        val nonCurrentRes = resolver(listOf(historical)).resolveRouteRanking(
            PublicRouteRankingRequest(
                subjects = setOf("route:hist"),
                scopeId = "syn-scope",
                scopedTitleKey = "motion.route.title.scopedOverview",
                currentCommercialRanking = false,
            ),
        )
        assertFalse(nonCurrentRes.eligibleForCurrentCommercialRanking)
        assertEquals(RouteRankingTitleKind.SCOPED_ALTERNATIVE, nonCurrentRes.titleKind)
        assertEquals(1, nonCurrentRes.items.size)

        val wrongScope = routeRecord(subject = "route:other-scope", scopeId = "other-scope")
        val scopeRes = resolver(listOf(wrongScope)).resolveRouteRanking(
            PublicRouteRankingRequest(
                subjects = setOf("route:other-scope"),
                scopeId = "syn-scope",
                scopedTitleKey = "motion.route.title.scopedShortest",
            ),
        )
        assertFalse(scopeRes.eligibleForCurrentCommercialRanking)
        assertTrue(PublicFactExclusion.UNSUPPORTED_SCOPE in scopeRes.blockingReasons)
        assertEquals("route:other-scope", scopeRes.excluded.single().subject)

        val longest = routeRecord(
            subject = "route:longest",
            superlative = MotionSuperlativeClaim.LONGEST,
            scopedTitleKey = "motion.route.title.scopedLongest",
        )
        val orderMismatch = resolver(listOf(longest)).resolveRouteRanking(
            PublicRouteRankingRequest(
                subjects = setOf("route:longest"),
                order = MotionRankOrder.ASCENDING,
                scopeId = "syn-scope",
                scopedTitleKey = "motion.route.title.scopedShortest",
            ),
        )
        assertFalse(orderMismatch.eligibleForCurrentCommercialRanking)
        assertTrue(PublicFactExclusion.UNSUPPORTED_SCOPE in orderMismatch.blockingReasons)
    }

    @Test fun `geometry pin mismatch, point cap, dates, urls and duration basis fail closed`() {
        assertEquals(
            listOf(PublicFactExclusion.CANONICAL_MISMATCH),
            singleExclusion(routeRecord(originGeometrySha256 = "0".repeat(64))),
        )
        val hugeLookup = PublicFactCanonicalLookup { r, _ ->
            val extra = (1..30_000).map { GeoPointDto(10.0 + it * 0.0001, 20.0) }
            val a = airport("11111111-1111-1111-1111-111111111111", "XSYA", "Huge A", 10.0, 20.0, extraPoints = extra)
            val b = airport("22222222-2222-2222-2222-222222222222", "XSYB", "Huge B", 11.0, 21.0, extraPoints = extra)
            CanonicalPublicSubject(r.subject, r.label, routeEndpoints = CanonicalRouteEndpoints(a, b))
        }
        val hugeDistance = Geodesic.distanceMeters(10.0, 20.0, 11.0, 21.0).roundToLong()
        assertEquals(listOf(PublicFactExclusion.LIMIT_EXCEEDED), singleExclusion(routeRecord(distance = hugeDistance), hugeLookup))
        assertEquals(listOf(PublicFactExclusion.STALE), singleExclusion(routeRecord(sourceDate = today.minusDays(400))))
        assertEquals(listOf(PublicFactExclusion.INVALID), singleExclusion(routeRecord(sourceDate = today.plusDays(1))))
        assertEquals(listOf(PublicFactExclusion.INVALID), singleExclusion(routeRecord(timetableSourceDate = today.plusDays(1))))
        assertEquals(listOf(PublicFactExclusion.UNSAFE_SOURCE), singleExclusion(routeRecord(timetableSourceUrl = "http://example.org/tt")))
        assertEquals(
            listOf(PublicFactExclusion.INVALID),
            singleExclusion(routeRecord(duration = MotionDurationMeasure(120L, MotionTimeBasis.UNKNOWN))),
        )
        assertEquals(
            listOf(PublicFactExclusion.INVALID),
            singleExclusion(routeRecord(duration = MotionDurationMeasure(null, MotionTimeBasis.ACTUAL_AIRBORNE))),
        )
        assertEquals(
            listOf(PublicFactExclusion.UNSUPPORTED_SCOPE),
            singleExclusion(routeRecord(claimScope = MotionClaimScope.SYNTHETIC_EXAMPLE)),
        )
        assertEquals(
            listOf(PublicFactExclusion.INVALID),
            singleExclusion(routeRecord().copy(subject = "airport:XSYA")),
        )
    }

    @Test fun `route catalogue parser fails loudly on malformed rows and duplicates`() {
        val head = PublicRouteFactCatalogue.header.joinToString("\t")
        assertThrows<IllegalArgumentException> { PublicRouteFactCatalogue.parse("") }
        assertThrows<IllegalArgumentException> { PublicRouteFactCatalogue.parse("bad\theader\nx") }
        assertThrows<IllegalArgumentException> { PublicRouteFactCatalogue.parse("$head\ntoo\tfew") }
        val row = "route:syn-01\tdistance\tDISTANCE\tMEASURE\t3200\tm\tCURRENT\tSyn\tmotion.catalogue.routeExampleShort\tmotion.method.catalogue.routeGreatCircle\tcatalogue-2026.12\thttps://example.org/r\tSrc\t2026-12-01\tCC0\tSrc\ttrue\tNONE\tPENDING\t\t\t\tfalse\t\tXSYA\tXSYB\tENDPOINT_GREAT_CIRCLE\t2026-12-01\tMISSING_TIMETABLE\t\t\t\thttps://example.org/tt\t\tUNKNOWN\t90\tNONE\tSCOPED_DATASET\tfalse\tsyn\ttrue\t\tmotion.route.title.scopedShortest\t\t\ttrue"
        assertEquals(1, PublicRouteFactCatalogue.parse("$head\n$row").size)
        assertThrows<IllegalArgumentException> { PublicRouteFactCatalogue.parse("$head\n$row\n$row") }
        assertThrows<IllegalArgumentException> { PublicRouteFactCatalogue.parse("$head\n${row.replace("route:syn-01", "airport:XSYA")}") }
        assertThrows<IllegalArgumentException> { PublicRouteFactCatalogue.parse("$head\n${row.replace("\tCURRENT\t", "\tYEAR\t")}") }
    }
}
