package io.tripventory.compose.autopilot

import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import io.tripventory.shared.autopilot.AutopilotPublicProjection
import io.tripventory.shared.autopilot.TripRecapAndCoverageEngine
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.offline.SessionCacheStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * R04 regression suite proving:
 * 1. Historical 9.9 visit from Trip 1 (Japan) NEVER leaks into Trip 2 (Italy) discoveries or best discovery.
 * 2. Trip 2 progresses 8.4 -> 9.8 -> Undo 9.8 -> 8.4 and persists across projector restart.
 * 3. Repeat visit remains visible with `isFirstVisit = false`.
 * 4. Missing-coordinate place keeps `hasCoordinates = false` and is excluded from public map framing (never 0,0).
 * 5. Regional Coverage scopes strictly to active trip countries and reports honest `totalQualifiedCount == null`
 *    when denominator is unverified (never hardcoded `denominatorReliable = true`).
 */
class AutopilotR04TripIsolationAndCoverageTest {
    private fun ratedPlace(
        id: String,
        name: String,
        countryIso3: String,
        scoreTen: Double,
        lat: Double? = 45.76,
        lon: Double? = 10.81
    ): PlaceSnapshotEntryDto {
        val v = (scoreTen * 100.0).toInt()
        return PlaceSnapshotEntryDto(
            geoEntityId = id,
            entityType = "ATTRACTION",
            name = name,
            latitude = lat,
            longitude = lon,
            categoryCode = "LANDMARK",
            countryIso3 = countryIso3,
            explore = ExploreMetadata(
                prominence = 100,
                countryIso3s = listOf(countryIso3),
                publishedScore = PublishedSightScore(
                    score = SightScore(
                        wow = v, uniqueness = v, significance = v, atmosphere = v, experience = v,
                        rationale = "Synthetic rating", source = "synthetic", status = SightScoreStatus.REVIEWED
                    ),
                    rank = 1,
                    ordinal = 1,
                    rankedCount = 10,
                    reviewedOn = "2026-12-30"
                )
            )
        )
    }

    @Test
    fun activeArrivalNeedsUniqueDateAndLocationAndSurvivesConsumption() {
        val storage = SessionCacheStorage()
        val projector = AutopilotDiscoveryProjector(storage, "local", TripRecapAndCoverageEngine())
        val trip = RoadTripDto("t", "drive", "Garda", "GPS_RECORDING", "RECORDING",
            startedAt = "2026-07-10T08:00:00Z", rowVersion = 1L, createdAt = "2026-07-10T08:00:00Z")
        val arrival = io.tripventory.compose.autovisit.AutoVisitArrival(detectionId = "d", visitId = "v",
            activityId = "visit", placeId = "castle", localDate = "2026-07-10")
        val fix = io.tripventory.shared.autopilot.AutopilotSample("fix", "t", "local", 0L,
            1_783_670_400_000L, "Europe/Rome", "2026-07-10", 45.76, 10.81, 5.0)
        val place = ratedPlace("castle", "Castle", "ITA", 9.8)
        fun capture(trips: List<RoadTripDto>, lon: Double) = projector.captureArrival(
            arrival, trip, trips, listOf(fix.copy(longitude = lon)), emptyList(), emptyList(), place,
            ExploreState(footprintBeenIds = setOf("castle"))
        )
        capture(listOf(trip, trip.copy(id = "other", activityId = "other")), 10.81)
        capture(listOf(trip), 9.0)
        assertTrue(projector.episodesForTrip("t").isEmpty())
        repeat(2) { capture(listOf(trip), 10.81) }
        val persisted = AutopilotDiscoveryProjector(storage, "local", TripRecapAndCoverageEngine())
        val episode = persisted.episodesForTrip("t").single()
        assertEquals("v", episode.visitId)
        assertFalse(episode.wasAlreadyBeenBeforeTrip)
        assertTrue(AutopilotDiscoveryProjector(storage, "other", TripRecapAndCoverageEngine()).episodesForTrip("t").isEmpty())
    }

    @Test
    fun tripDiscoveriesIsolateHistorical99AndTrack84To98ToUndoAcrossRestart() {
        val storage = SessionCacheStorage()
        val projector = AutopilotDiscoveryProjector(storage, "acct-r04", TripRecapAndCoverageEngine())

        val jp99 = ratedPlace("jp-99", "Kyoto Temple", "JPN", 9.9, 35.0, 135.7)
        val it84 = ratedPlace("it-84", "Torri Castle", "ITA", 8.4, 45.61, 10.69)
        val it98 = ratedPlace("it-98", "Malcesine Castle", "ITA", 9.8, 45.77, 10.81)
        val itNoCoords = ratedPlace("it-nc", "Mystery Viewpoint", "ITA", 7.5, lat = null, lon = null)
        val allPlaces = listOf(jp99, it84, it98, itNoCoords)
        val byId = allPlaces.associateBy { it.geoEntityId }

        val trip1 = RoadTripDto("t1", "a1", "Japan Trip", "GPS_RECORDING", "COMPLETED", startedAt = "2026-05-01T08:00:00Z", endedAt = "2026-05-05T20:00:00Z", rowVersion = 1L, createdAt = "2026-05-01T08:00:00Z")
        val trip2 = RoadTripDto("t2", "a2", "Garda Trip", "GPS_RECORDING", "RECORDING", startedAt = "2026-07-10T08:00:00Z", rowVersion = 1L, createdAt = "2026-07-10T08:00:00Z")

        // Trip 1 had historical 9.9 in Japan; lifetime footprint already includes jp-99 AND it-84 (repeat).
        projector.recordEpisode(TripDiscoveryEpisode("ep-jp", "t1", "jp-99", visitId = "v-jp", epochMillis = 1_777_622_400_000L))
        val explore = ExploreState(footprintBeenIds = setOf("jp-99", "it-84"))
        val candidates = allPlaces.mapNotNull { p ->
            val lat = p.latitude ?: return@mapNotNull null
            val lon = p.longitude ?: return@mapNotNull null
            io.tripventory.shared.autopilot.RadarCandidate(p.geoEntityId, p.name, lat, lon, "LANDMARK", p.explore?.publishedScore?.score?.totalTenThousandths?.div(10_000.0), p.geoEntityId in explore.footprintBeenIds, false)
        }

        // Trip 2 sees 8.4 (repeat!) + missing-coords place; historical jp-99 MUST NOT leak!
        projector.recordEpisode(TripDiscoveryEpisode("ep-84", "t2", "it-84", visitId = "v-84", epochMillis = 1_783_670_400_000L, wasAlreadyBeenBeforeTrip = true))
        projector.recordEpisode(TripDiscoveryEpisode("ep-nc", "t2", "it-nc", visitId = "v-nc", epochMillis = 1_783_670_500_000L))

        val r1 = projector.project(trip2, emptyList(), byId, explore, emptyList(), emptyList(), emptySet(), candidates, emptySet())
        assertFalse(r1.discoveries.any { it.geoEntityId == "jp-99" }, "Historical 9.9 from Trip 1 MUST NOT appear in Trip 2")
        assertEquals("it-84", r1.bestDiscovery?.geoEntityId, "Best discovery on Trip 2 must be 8.4, never historical 9.9")
        assertEquals(8.4, r1.bestDiscovery?.score, "SightScore must divide totalTenThousandths by 10_000.0")
        assertFalse(r1.discoveries.first { it.geoEntityId == "it-84" }.isFirstVisit, "Repeat visit must have isFirstVisit=false")
        val noCoordsFact = r1.discoveries.first { it.geoEntityId == "it-nc" }
        assertFalse(noCoordsFact.hasCoordinates, "Missing-coordinate place must keep hasCoordinates=false")
        val pubProj = AutopilotPublicProjection.build("Garda", emptyList(), emptyList(), r1.discoveries)
        assertFalse(pubProj.publicDiscoveries.any { it.geoEntityId == "it-nc" }, "Missing-coordinate discovery must NEVER fabricate (0,0) pin")

        // Regional coverage scopes to ITA only (2 candidates, NOT JPN) and denominator is unverified (null)!
        assertEquals("ITA", r1.coverageReport?.regionLabel)
        assertNull(r1.coverageReport?.totalQualifiedCount, "Partial client cache MUST NOT claim reliable denominator")
        assertNull(r1.coverageReport?.coveragePercent)

        // Trip 2 gets 9.8 -> best discovery updates to 9.8.
        projector.recordEpisode(TripDiscoveryEpisode("ep-98", "t2", "it-98", visitId = "v-98", epochMillis = 1_783_674_000_000L))
        val r2 = projector.project(trip2, emptyList(), byId, explore, emptyList(), emptyList(), emptySet(), candidates, emptySet())
        assertEquals("it-98", r2.bestDiscovery?.geoEntityId, "New 9.8 discovery must become Trip 2 best")
        assertEquals(9.8, r2.bestDiscovery?.score)

        // Undo 9.8 -> best returns to 8.4 AND survives restart!
        projector.markEpisodeUndone("ep-98")
        val restarted = AutopilotDiscoveryProjector(storage, "acct-r04", TripRecapAndCoverageEngine())
        val r3 = restarted.project(trip2, emptyList(), byId, explore, emptyList(), emptyList(), emptySet(), candidates, emptySet())
        assertEquals("it-84", r3.bestDiscovery?.geoEntityId, "After undoing 9.8 and restarting, best discovery must revert to 8.4")
        assertTrue(r3.discoveries.none { it.geoEntityId == "it-98" })
    }
}
