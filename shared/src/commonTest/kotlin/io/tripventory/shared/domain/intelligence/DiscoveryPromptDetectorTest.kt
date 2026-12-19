package io.tripventory.shared.domain.intelligence

import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DiscoveryPromptDetectorTest {
    private val hour = 3_600_000L
    private val day = 86_400_000L
    private val waw = DiscoveryAirport("waw", "WAW", GeoCoordinate(52.17, 20.97))
    private val dxb = DiscoveryAirport("dxb", "DXB", GeoCoordinate(25.25, 55.36))
    private val bkk = DiscoveryAirport("bkk", "BKK", GeoCoordinate(13.69, 100.75))
    private val cdg = DiscoveryAirport("cdg", "CDG", GeoCoordinate(49.01, 2.55))
    private val ory = DiscoveryAirport("ory", "ORY", GeoCoordinate(48.72, 2.38))
    private val lis = DiscoveryAirport("lis", "LIS", GeoCoordinate(38.77, -9.13))
    private val opo = DiscoveryAirport("opo", "OPO", GeoCoordinate(41.24, -8.68))

    private fun timed(id: String, from: DiscoveryAirport, to: DiscoveryAirport, depart: Long, arrive: Long, decided: Boolean = false) =
        DiscoveryFlight(id, from, to, depart.floorDiv(day), arrive.floorDiv(day), depart, arrive, decided)

    private fun dateOnly(id: String, from: DiscoveryAirport, to: DiscoveryAirport, departDay: Long, arriveDay: Long) =
        DiscoveryFlight(id, from, to, departDay, arriveDay)

    private fun detect(vararg flights: DiscoveryFlight, sights: List<DiscoverySight> = emptyList()) =
        DiscoveryPromptDetector.detect(flights.toList()) { sights }

    @Test
    fun borderlineLayoverBetweenFourAndTwelveHoursIsAsked() {
        val a = timed("a", waw, dxb, 0, 6 * hour)
        val b = timed("b", dxb, bkk, 6 * hour + 8 * hour, 6 * hour + 14 * hour)
        val prompts = detect(a, b)
        assertEquals(listOf(DiscoveryPromptKind.BORDERLINE_LAYOVER), prompts.map { it.kind })
        assertEquals(listOf("DXB", "480"), prompts.single().args)
        assertEquals("a", prompts.single().flightId)
        assertEquals("b", prompts.single().nextFlightId)
    }

    @Test
    fun layoverOutsideTheBorderlineWindowIsNotAsked() {
        val shortStay = detect(timed("a", waw, dxb, 0, 6 * hour), timed("b", dxb, bkk, 6 * hour + 3 * hour, 20 * hour))
        val longStay = detect(timed("a", waw, dxb, 0, 6 * hour), timed("b", dxb, bkk, 6 * hour + 12 * hour, 30 * hour))
        assertTrue(shortStay.isEmpty())
        assertTrue(longStay.isEmpty())
    }

    @Test
    fun fourHoursIsAlreadyAskedAboutAndExactlyTwelveHoursIsNot() {
        assertEquals(1, detect(timed("a", waw, dxb, 0, hour), timed("b", dxb, bkk, 5 * hour, 12 * hour)).size)
        assertTrue(detect(timed("a", waw, dxb, 0, hour), timed("b", dxb, bkk, 5 * hour - 60_000L, 12 * hour)).isEmpty())
        assertTrue(detect(timed("a", waw, dxb, 0, hour), timed("b", dxb, bkk, 13 * hour, 20 * hour)).isEmpty())
    }

    @Test
    fun customThresholdMovesTheWindow() {
        val a = timed("a", waw, dxb, 0, hour)
        val b = timed("b", dxb, bkk, 4 * hour, 9 * hour)
        assertTrue(DiscoveryPromptDetector.detect(listOf(a, b), 360).isEmpty())
        assertEquals(1, DiscoveryPromptDetector.detect(listOf(a, b), 120).size)
    }

    @Test
    fun alreadyDecidedLayoverIsNotAskedAgain() {
        val a = timed("a", waw, dxb, 0, 6 * hour, decided = true)
        val b = timed("b", dxb, bkk, 14 * hour, 20 * hour)
        assertTrue(detect(a, b).isEmpty())
    }

    @Test
    fun sameDayDateOnlyConnectionIsAskedWithoutInventingATime() {
        val prompts = detect(dateOnly("a", waw, dxb, 100, 100), dateOnly("b", dxb, bkk, 100, 101))
        assertEquals(listOf(DiscoveryPromptKind.DATE_ONLY_LAYOVER), prompts.map { it.kind })
        assertEquals(listOf("DXB", "1970-04-11"), prompts.single().args)
    }

    @Test
    fun dateOnlyConnectionOnADifferentDayIsNotAsked() {
        assertTrue(detect(dateOnly("a", waw, dxb, 100, 100), dateOnly("b", dxb, bkk, 101, 101)).isEmpty())
    }

    @Test
    fun dateOnlyFlightMixedWithTimedFlightUsesTheCalendarDay() {
        val prompts = detect(timed("a", waw, dxb, 0, 6 * hour), dateOnly("b", dxb, bkk, 0, 1))
        assertEquals(listOf(DiscoveryPromptKind.DATE_ONLY_LAYOVER), prompts.map { it.kind })
    }

    @Test
    fun openJawBetweenNearbyAirportsIsAsked() {
        val prompts = detect(timed("a", waw, lis, 0, 4 * hour), timed("b", opo, waw, 3 * day, 3 * day + 4 * hour))
        assertEquals(listOf(DiscoveryPromptKind.OPEN_JAW_GAP), prompts.map { it.kind })
        assertEquals("LIS", prompts.single().args[0])
        assertEquals("OPO", prompts.single().args[1])
        assertEquals("277", prompts.single().args[2])
        assertEquals(listOf("lis", "opo"), prompts.single().airportIds)
    }

    @Test
    fun openJawBetweenFarAirportsOrAfterAHugeGapIsNotAnOverlandQuestion() {
        assertTrue(detect(timed("a", waw, dxb, 0, 6 * hour), timed("b", bkk, waw, 2 * day, 2 * day + hour)).isEmpty())
        assertTrue(detect(timed("a", waw, cdg, 0, 3 * hour), timed("b", ory, waw, 60 * day, 60 * day + hour)).isEmpty())
    }

    @Test
    fun openJawNeedsKnownCoordinates() {
        val unknown = DiscoveryAirport("zzz", "ZZZ", null)
        assertTrue(detect(timed("a", waw, cdg, 0, 3 * hour), timed("b", unknown, waw, day, day + hour)).isEmpty())
    }

    private fun sight(
        id: String,
        tier: RarityTier?,
        unesco: Boolean,
        lat: Double,
        lon: Double,
        visited: Boolean = false,
        artKey: String? = null
    ) = DiscoverySight(id, "Sight $id", GeoCoordinate(lat, lon), tier, unesco, visited, artKey = artKey)

    @Test
    fun rareOrUnescoSightsNearAMultiDayStayAreSuggestedWithinOneHundredKilometres() {
        val stay = arrayOf(timed("a", waw, lis, 0, 4 * hour), timed("b", lis, waw, 3 * day, 3 * day + 4 * hour))
        val sights = listOf(
            sight("sintra", RarityTier.COMMON, true, 38.80, -9.38, artKey = "sight-sintra"),
            sight("epic", RarityTier.EPIC, false, 38.70, -9.20),
            sight("common", RarityTier.COMMON, false, 38.75, -9.15),
            sight("far", RarityTier.MYTHIC, true, 41.15, -8.61),
            sight("seen", RarityTier.MYTHIC, true, 38.69, -9.21, visited = true)
        )
        val prompts = detect(*stay, sights = sights)
        assertEquals(listOf("epic", "sintra"), prompts.mapNotNull { it.sightId })
        assertTrue(prompts.all { it.kind == DiscoveryPromptKind.NEARBY_WONDER })
        assertEquals("sight-sintra", prompts.single { it.sightId == "sintra" }.artKey)
        assertEquals("4080", prompts.first().args[3])
    }

    @Test
    fun shortStaysDoNotSuggestWonders() {
        val sights = listOf(sight("epic", RarityTier.EPIC, false, 38.70, -9.20))
        // Landing 4 h in, leaving 4 h later: the 1 h + 2 h buffers and 1 h on site already use the whole stay.
        assertTrue(detect(timed("a", waw, lis, 0, 4 * hour), timed("b", lis, waw, 8 * hour, 12 * hour), sights = sights).none { it.kind == DiscoveryPromptKind.NEARBY_WONDER })
    }

    @Test
    fun aLongEnoughLayoverFitsANearbySightButNotAFarOne() {
        val a = timed("a", waw, lis, 0, 4 * hour)
        val b = timed("b", lis, waw, 11 * hour, 15 * hour) // 7 h on the ground
        val near = sight("near", RarityTier.EPIC, false, 39.04, -9.13)   // ~30 km: about 47 min each way by car
        val far = sight("far", RarityTier.EPIC, false, 39.63, -9.13)     // ~95 km: about 106 min each way by car
        val ids = detect(a, b, sights = listOf(near, far)).filter { it.kind == DiscoveryPromptKind.NEARBY_WONDER }.mapNotNull { it.sightId }
        assertEquals(listOf("near"), ids)
    }

    @Test
    fun sightsBeyondOneHundredKilometresAreNeverAskedEvenWithDaysToSpare() {
        val a = timed("a", waw, lis, 0, 4 * hour)
        val b = timed("b", lis, waw, 10 * day, 10 * day + 4 * hour)
        val tooFar = sight("tooFar", RarityTier.MYTHIC, true, 39.80, -9.13) // ~115 km
        assertTrue(detect(a, b, sights = listOf(tooFar)).isEmpty())
    }

    @Test
    fun aOneDayDateOnlyStayIsTooVagueForASight() {
        val sights = listOf(sight("near", RarityTier.EPIC, false, 39.04, -9.13))
        assertTrue(detect(dateOnly("a", waw, lis, 100, 100), dateOnly("b", lis, waw, 101, 101), sights = sights).isEmpty())
    }

    @Test
    fun wondersPerStayAreCappedByRarityThenDistance() {
        val sights = (1..5).map { sight("s$it", RarityTier.RARE, false, 38.77 + it * 0.01, -9.13) } +
            sight("top", RarityTier.MYTHIC, false, 38.90, -9.13)
        val prompts = detect(timed("a", waw, lis, 0, 4 * hour), timed("b", lis, waw, 3 * day, 3 * day + 4 * hour), sights = sights)
        assertEquals(listOf("top", "s1", "s2"), prompts.mapNotNull { it.sightId })
    }

    @Test
    fun detectionIsDeterministicRegardlessOfInputOrder() {
        val a = timed("a", waw, dxb, 0, 6 * hour)
        val b = timed("b", dxb, bkk, 14 * hour, 20 * hour)
        assertEquals(detect(a, b), detect(b, a))
        assertEquals("BORDERLINE_LAYOVER|a|b", detect(b, a).single().key)
    }

    @Test
    fun sameDayDateOnlyFlightsAreChainedByAirportNotById() {
        val out = dateOnly("z-out", waw, dxb, 100, 100)
        val back = dateOnly("a-back", dxb, bkk, 100, 101)
        val prompts = detect(back, out)
        assertEquals(listOf("DATE_ONLY_LAYOVER|z-out|a-back"), prompts.map { it.key })
        assertEquals(listOf("DXB", "1970-04-11"), prompts.single().args)
    }

    @Test
    fun dateOnlyFlightLeavingAfterATimedLandingOnTheSameDayIsChainedNotSortedFirst() {
        val landing = timed("a", waw, dxb, 14 * hour, 20 * hour)
        val onward = dateOnly("b", dxb, bkk, 0, 1)
        val prompts = detect(landing, onward)
        assertEquals(listOf("DATE_ONLY_LAYOVER|a|b"), prompts.map { it.key })
    }

    @Test
    fun aStayOfOverThirtyDaysAsksAboutNoSights() {
        val near = sight("near", RarityTier.EPIC, true, 38.72, -9.13)
        assertEquals(listOf("near"), wondersAt(100.0, 30 * 24, near))
        assertTrue(wondersAt(100.0, 30 * 24 + 1, near).isEmpty())
    }

    @Test
    fun aLandingTreatedAsTransitAsksAboutNoSights() {
        val near = sight("near", RarityTier.EPIC, true, 38.72, -9.13)
        fun wonders(mode: String?, hours: Long) = DiscoveryPromptDetector.detect(
            listOf(timed("a", waw, lis, 0, 4 * hour).copy(stayMode = mode, stayDecided = mode != null), timed("b", lis, waw, (4 + hours) * hour, (8 + hours) * hour))
        ) { listOf(near) }.filter { it.kind == DiscoveryPromptKind.NEARBY_WONDER }
        assertTrue(wonders("TRANSIT", 20).isEmpty())
        assertTrue(wonders(null, 5).isEmpty())
        assertEquals(1, wonders(null, 20).size)
        assertEquals(1, wonders("COUNT", 5).size)
    }

    @Test
    fun aConnectionPromptSaysWhetherTheStayAlreadyCountsFromTheUsersLimit() {
        fun layover(hours: Long, threshold: Int) = DiscoveryPromptDetector.detect(
            listOf(timed("a", waw, dxb, 0, 6 * hour), timed("b", dxb, bkk, (6 + hours) * hour, (12 + hours) * hour)), threshold
        ) { emptyList() }.single { it.kind == DiscoveryPromptKind.BORDERLINE_LAYOVER }
        // 5 h with the default 6 h limit is transit; 7 h counts; a lower personal limit of 4 h counts the 5 h stay.
        assertEquals(false, layover(5, 360).countedByDefault)
        assertEquals(true, layover(7, 360).countedByDefault)
        assertEquals(true, layover(5, 240).countedByDefault)
        assertEquals(false, dateOnlyLayoverCountedByDefault())
    }

    private fun dateOnlyLayoverCountedByDefault() =
        detect(dateOnly("a", waw, dxb, 0, 1), dateOnly("b", dxb, bkk, 1, 1)).single { it.kind == DiscoveryPromptKind.DATE_ONLY_LAYOVER }.countedByDefault

    @Test
    fun anOnwardFlightFromAnotherAirportIsAStayNotATransitLandingSoSightsAreStillAsked() {
        val near = sight("near", RarityTier.EPIC, true, 49.02, 2.58)
        val departAt = 9 * hour + hour / 2
        // Landing at CDG and leaving 5.5 h later from nearby ORY: the canonical classifier calls that a STAY, whatever the transit limit.
        val openJaw = DiscoveryPromptDetector.detect(
            listOf(timed("a", waw, cdg, 0, 4 * hour), timed("b", ory, waw, departAt, departAt + 2 * hour))
        ) { listOf(near) }
        assertEquals(1, openJaw.count { it.kind == DiscoveryPromptKind.NEARBY_WONDER })
        // The same 5.5 h from the landing airport itself is transit: no sight question.
        val sameAirport = DiscoveryPromptDetector.detect(
            listOf(timed("a", waw, cdg, 0, 4 * hour), timed("b", cdg, waw, departAt, departAt + 2 * hour))
        ) { listOf(near) }
        assertEquals(0, sameAirport.count { it.kind == DiscoveryPromptKind.NEARBY_WONDER })
    }

    private fun wondersAt(radiusKm: Double, stayHours: Long, vararg sights: DiscoverySight, dismissed: Set<String> = emptySet()) =
        DiscoveryPromptDetector.detect(
            listOf(timed("a", waw, lis, 0, 4 * hour), timed("b", lis, waw, (4 + stayHours) * hour, (8 + stayHours) * hour)),
            DiscoveryPromptDetector.DEFAULT_TRANSIT_THRESHOLD_MINUTES, radiusKm, { it in dismissed }
        ) { sights.toList() }.filter { it.kind == DiscoveryPromptKind.NEARBY_WONDER }.mapNotNull { it.sightId }

    private val at200 = sight("at200", RarityTier.EPIC, false, 40.55, -9.13)  // ~198 km
    private val at300 = sight("at300", RarityTier.EPIC, false, 41.45, -9.13)  // ~298 km
    private val at500 = sight("at500", RarityTier.EPIC, false, 43.25, -9.13)  // ~498 km

    @Test
    fun aWiderRadiusReachesFurtherSightsButNeverBeyondItself() {
        assertTrue(wondersAt(100.0, 72, at200).isEmpty())
        assertEquals(listOf("at200"), wondersAt(200.0, 72, at200))
        assertTrue(wondersAt(200.0, 72, at300).isEmpty())
        assertEquals(listOf("at300"), wondersAt(300.0, 72, at300))
        assertEquals(listOf("at500"), wondersAt(500.0, 72, at500))
    }

    @Test
    fun twoHundredKilometresNeedsAboutTwelveHoursOfStay() {
        // ~446 min of driving in one day + 1 h + 2 h + 1 h = about 11.5 h.
        assertTrue(wondersAt(200.0, 10, at200).isEmpty())
        assertEquals(listOf("at200"), wondersAt(200.0, 13, at200))
    }

    @Test
    fun drivingIsCappedAtEightHoursADayAndLongTripsNeedRestNights() {
        // 300 km: ~11 h of driving does not fit one 8 h day, so it needs a night's rest: about 31 h in total.
        assertTrue(wondersAt(300.0, 24, at300).isEmpty())
        assertEquals(listOf("at300"), wondersAt(300.0, 36, at300))
        // 500 km: ~18.5 h of driving over three days: about 55 h in total.
        assertTrue(wondersAt(500.0, 48, at500).isEmpty())
        assertEquals(listOf("at500"), wondersAt(500.0, 60, at500))
    }

    @Test
    fun dismissedSightsDoNotUseUpThePerStayCap() {
        val sights = (1..4).map { sight("s$it", RarityTier.RARE, false, 38.77 + it * 0.01, -9.13) }.toTypedArray()
        assertEquals(listOf("s1", "s2", "s3"), wondersAt(100.0, 72, *sights))
        val dismissed = setOf("NEARBY_WONDER|s1")
        assertEquals(listOf("s2", "s3", "s4"), wondersAt(100.0, 72, *sights, dismissed = dismissed))
    }

    @Test
    fun aSightSeenFromSeveralTripsIsAskedAboutOnlyOnce() {
        val flights = listOf(
            timed("a", waw, lis, 0, 4 * hour), timed("b", lis, waw, 3 * day, 3 * day + 4 * hour),
            timed("c", waw, lis, 10 * day, 10 * day + 4 * hour), timed("d", lis, waw, 14 * day, 14 * day + 4 * hour)
        )
        val sights = listOf(sight("epic", RarityTier.EPIC, false, 38.70, -9.20))
        val prompts = DiscoveryPromptDetector.detect(flights) { sights }.filter { it.kind == DiscoveryPromptKind.NEARBY_WONDER }
        assertEquals(listOf("NEARBY_WONDER|epic"), prompts.map { it.key })
    }

    @Test
    fun aSightIsAskedFromTheAirportItIsNearestTo() {
        val opoNear = DiscoveryAirport("opo", "OPO", GeoCoordinate(41.24, -8.68))
        val flights = listOf(
            timed("a", waw, lis, 0, 4 * hour), timed("b", lis, opoNear, 3 * day, 3 * day + 2 * hour),
            timed("c", opoNear, waw, 6 * day, 6 * day + 4 * hour)
        )
        // Between the two airports, but closer to Lisbon.
        val sights = listOf(sight("mid", RarityTier.EPIC, false, 39.30, -9.00))
        val prompts = DiscoveryPromptDetector.detect(flights) { sights }.filter { it.kind == DiscoveryPromptKind.NEARBY_WONDER }
        assertEquals(1, prompts.size)
        assertEquals("a", prompts.single().flightId)
        assertEquals("LIS", prompts.single().args[1])
    }

    private fun landing(minuteOfDay: Int?, arrivalDay: Long = 5) =
        DiscoveryFlight("a", waw, lis, arrivalDay, arrivalDay, 0, arrivalDay * day + (minuteOfDay ?: 0) * 60_000L, arrivalMinuteOfDay = minuteOfDay)

    private fun suggestion(first: DiscoveryFlight, sights: List<DiscoverySight>, radiusKm: Double = 100.0) =
        DiscoveryPromptDetector.detect(
            listOf(first, timed("b", lis, waw, first.arrivalAtMillis!! + 3 * day, first.arrivalAtMillis!! + 3 * day + 4 * hour)),
            DiscoveryPromptDetector.DEFAULT_TRANSIT_THRESHOLD_MINUTES, radiusKm
        ) { sights }.single { it.kind == DiscoveryPromptKind.NEARBY_WONDER }

    @Test
    fun suggestedVisitIsOneHourAfterLandingPlusTheCarDrive() {
        val prompt = suggestion(landing(10 * 60), listOf(sight("near", RarityTier.EPIC, false, 39.04, -9.13))) // ~30 km
        assertEquals("1970-01-06", prompt.suggestedDate)
        assertEquals("11:33", prompt.suggestedTime)
        assertEquals(33, prompt.driveMinutes)
        // The hint quotes the landing itself, not the drive.
        assertEquals("1970-01-06", prompt.arrivalDate)
        assertEquals("10:00", prompt.arrivalTime)
    }

    @Test
    fun suggestedVisitRollsOverToTheNextDayAfterMidnight() {
        val prompt = suggestion(landing(23 * 60 + 30), listOf(sight("near", RarityTier.EPIC, false, 39.04, -9.13)))
        assertEquals("1970-01-07", prompt.suggestedDate)
        assertEquals("01:03", prompt.suggestedTime)
        assertEquals("1970-01-06", prompt.arrivalDate)
        assertEquals("23:30", prompt.arrivalTime)
    }

    @Test
    fun farSightSuggestionIncludesTheRestNightsOfALongDrive() {
        val prompt = suggestion(landing(8 * 60), listOf(sight("at300", RarityTier.EPIC, false, 41.45, -9.13)), 300.0)
        // 300 km: ~334 min one way fits one day, so no rest night: 08:00 + 1 h + about 5 h 32 min.
        assertEquals("1970-01-06", prompt.suggestedDate)
        assertEquals("14:32", prompt.suggestedTime)
    }

    @Test
    fun dateOnlyLandingSuggestsOnlyADateNeverATime() {
        val flights = listOf(dateOnly("a", waw, lis, 5, 5), dateOnly("b", lis, waw, 9, 9))
        val prompt = DiscoveryPromptDetector.detect(flights) { listOf(sight("near", RarityTier.EPIC, false, 39.04, -9.13)) }
            .single { it.kind == DiscoveryPromptKind.NEARBY_WONDER }
        assertEquals("1970-01-06", prompt.suggestedDate)
        assertEquals(null, prompt.suggestedTime)
        assertEquals("1970-01-06", prompt.arrivalDate)
        assertEquals(null, prompt.arrivalTime)
    }
}
