package io.tripventory.compose

import io.tripventory.shared.api.DiscoveryPromptDto
import io.tripventory.shared.api.GpxLandmarkCandidateDto
import io.tripventory.shared.api.GpxPreviewDto
import io.tripventory.shared.api.GpxStopSuggestionDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiscoveryPromptLogicTest {
    private val en = UiStrings(UiLanguages.fromTag("en"))
    private fun prompt(kind: String, vararg args: String) = DiscoveryPromptDto("$kind|a|b", kind, "a", "b", null, null, false, args.toList())

    @Test
    fun `durations are language neutral`() {
        assertEquals("7 h 20 min", DiscoveryPromptLogic.duration(440))
        assertEquals("6 h", DiscoveryPromptLogic.duration(360))
        assertEquals("2 d 3 h", DiscoveryPromptLogic.duration(2 * 1_440 + 190))
        assertEquals("3 d", DiscoveryPromptLogic.duration(3 * 1_440))
    }

    @Test
    fun `only connection prompts can be answered in place`() {
        assertTrue(DiscoveryPromptLogic.canAnswerStay(prompt("BORDERLINE_LAYOVER")))
        assertTrue(DiscoveryPromptLogic.canAnswerStay(prompt("DATE_ONLY_LAYOVER")))
        assertFalse(DiscoveryPromptLogic.canAnswerStay(prompt("OPEN_JAW_GAP")))
        assertFalse(DiscoveryPromptLogic.canAnswerStay(prompt("NEARBY_WONDER")))
        assertFalse(DiscoveryPromptLogic.canAnswerStay(prompt("SOMETHING_NEW")))
    }

    @Test
    fun `messages fill their arguments and an unknown kind renders nothing`() {
        assertEquals(
            "You had about 8 h at FRA between two flights. Did you leave the airport, or was it just transit?",
            DiscoveryPromptLogic.message(en, prompt("BORDERLINE_LAYOVER", "FRA", "480"))
        )
        assertTrue(DiscoveryPromptLogic.message(en, prompt("NEARBY_WONDER", "Sintra", "LIS", "28", "4320")).contains("3 d"))
        assertEquals("", DiscoveryPromptLogic.message(en, prompt("SOMETHING_NEW")))
    }

    @Test
    fun `every locale translates every discovery key`() {
        val keys = listOf(
            UiTextDiscovery.TITLE, UiTextDiscovery.SUBTITLE, UiTextDiscovery.BORDERLINE_LAYOVER, UiTextDiscovery.DATE_ONLY_LAYOVER,
            UiTextDiscovery.OPEN_JAW_GAP, UiTextDiscovery.NEARBY_WONDER, UiTextDiscovery.ACTION_STAY, UiTextDiscovery.ACTION_TRANSIT,
            UiTextDiscovery.ACTION_OPEN, UiTextDiscovery.ACTION_DISMISS, UiTextDiscovery.DISMISSED_NOTICE, UiTextDiscovery.SAVED_NOTICE,
            UiTextDiscovery.LOAD_FAILED, UiTextDiscovery.ASK_MORE, UiTextDiscovery.NOTHING_MORE,
            UiTextDiscovery.ACTION_VISITED, UiTextDiscovery.ALL_DONE, UiTextDiscovery.PROGRESS, UiTextDiscovery.VISIT_TITLE, UiTextDiscovery.VISIT_HINT_SAME_DAY, UiTextDiscovery.VISIT_HINT_NEXT_DAY,
            UiTextDiscovery.VISIT_HINT_LATER, UiTextDiscovery.ACTION_ADD_FLIGHT, UiTextDiscovery.ACTION_ADD_TRIP, UiTextDiscovery.ACTION_ACCEPT,
            UiTextDiscovery.CARD_CLOSE, UiTextDiscovery.CARD_OPEN_FULL, UiTextDiscovery.NEARBY_WONDER_UNESCO, UiTextDiscovery.NEARBY_CONTEXT, UiTextDiscovery.NEARBY_INTERVAL, UiTextDiscovery.NEARBY_DISTANCE, UiTextDiscovery.TYPE_UNESCO, UiTextDiscovery.VISIT_HINT_DATE, UiTextDiscovery.VISIT_DATE, UiTextDiscovery.VISIT_SAVE, UiTextDiscovery.VISIT_SAVED,
            UiTextDiscovery.VISIT_DATE_INVALID
        )
        UiLanguages.supported.forEach { language ->
            val strings = UiStrings(language)
            keys.forEach { assertTrue(strings.text(it) != it, "${language.code} is missing $it") }
        }
    }

    private fun wonder(
        sightId: String? = "sight-1", date: String? = "2025-04-12", time: String? = "11:33", drive: Int? = 33,
        arrivalDate: String? = "2025-04-12", arrivalTime: String? = "10:00", category: String? = "PARK"
    ) = DiscoveryPromptDto(
        "NEARBY_WONDER|sight-1", "NEARBY_WONDER", "a", "b", sightId, category, false, listOf("Sintra", "LIS", "28", "4320"), date, time,
        arrivalDate, arrivalTime, drive
    )

    @Test
    fun `compact nearby context preserves airport identity and uses a short distance in every locale`() {
        UiLanguages.supported.forEach { language ->
            val strings = UiStrings(language)
            val segments = DiscoveryPromptLogic.nearbyContextSegments(strings, wonder())
            assertEquals(listOf(DiscoveryPromptLogic.Segment.Airport("LIS")), segments.filterIsInstance<DiscoveryPromptLogic.Segment.Airport>())
            assertTrue(segments.none { it is DiscoveryPromptLogic.Segment.Sight })
            val words = segments.filterIsInstance<DiscoveryPromptLogic.Segment.Words>().joinToString("") { it.text }
            assertTrue(words.contains("28") && words.contains("3 d"), language.code)
        }
        val words = DiscoveryPromptLogic.nearbyContextSegments(en, wonder()).filterIsInstance<DiscoveryPromptLogic.Segment.Words>().joinToString("") { it.text }
        assertTrue(words.contains("28 km"))
        assertTrue(!words.contains("straight line"))
    }

    @Test
    fun `only identical explicit flight intervals share context`() {
        val first = wonder()
        val interval = DiscoveryPromptLogic.nearbyInterval(first)
        assertTrue(interval != null)
        assertEquals(interval, DiscoveryPromptLogic.nearbyInterval(first.copy(sightId = "other", args = listOf("Other", "LIS", "50", "4320"))))
        assertTrue(interval != DiscoveryPromptLogic.nearbyInterval(first.copy(nextFlightId = "c")))
        assertTrue(interval != DiscoveryPromptLogic.nearbyInterval(first.copy(flightId = "other-flight")))
        assertTrue(interval != DiscoveryPromptLogic.nearbyInterval(first.copy(args = listOf("Sintra", "LIS", "28", "60"))))
        assertEquals(null, DiscoveryPromptLogic.nearbyInterval(first.copy(nextFlightId = null)))
        assertEquals(null, DiscoveryPromptLogic.nearbyInterval(first.copy(args = listOf("Sintra", "LIS", "28", "?"))))
        UiLanguages.supported.forEach { language ->
            val strings = UiStrings(language)
            val distance = DiscoveryPromptLogic.nearbyDistanceSegments(strings, first)
            assertEquals(listOf(DiscoveryPromptLogic.Segment.Airport("LIS")), distance.filterIsInstance<DiscoveryPromptLogic.Segment.Airport>())
            val words = distance.filterIsInstance<DiscoveryPromptLogic.Segment.Words>().joinToString("") { it.text }
            assertTrue(words.contains("28 km") && !words.contains("3 d"), language.code)
            if (language == en.language) assertEquals(listOf(DiscoveryPromptLogic.Segment.Words("About 28 km from "), DiscoveryPromptLogic.Segment.Airport("LIS")), distance)
            assertTrue(strings.text(UiTextDiscovery.NEARBY_INTERVAL, "3 d").contains("3 d"), language.code)
        }
    }

    @Test
    fun `visit confirmation sends the selected sight and exact day as a first visit`() {
        val request = DiscoveryPromptLogic.visitRequest(wonder(), "2020-05-02")
        assertEquals(wonder().sightId, request.geoEntityId)
        assertEquals("EXACT_DAY", request.precision)
        assertEquals("2020-05-02", request.startsOn)
        assertEquals("2020-05-02", request.endsOn)
        assertTrue(request.firstVisitOnly)
    }

    @Test
    fun `only a sight prompt with a sight id can register a visit`() {
        assertTrue(DiscoveryPromptLogic.canRegisterVisit(wonder()))
        assertFalse(DiscoveryPromptLogic.canRegisterVisit(wonder(sightId = null)))
        assertFalse(DiscoveryPromptLogic.canRegisterVisit(prompt("OPEN_JAW_GAP")))
        assertFalse(DiscoveryPromptLogic.canRegisterVisit(prompt("BORDERLINE_LAYOVER")))
    }

    @Test
    fun `the visit hint only states when the user landed and never shows route maths`() {
        val sameDay = DiscoveryPromptLogic.visitHint(en, wonder())!!
        assertEquals("You arrived at the airport on April 12, 2025 at 10:00, so you could have visited it the same day.", sameDay)
        assertFalse(sameDay.contains("car") || sameDay.contains("min"))
        val nextDay = DiscoveryPromptLogic.visitHint(en, wonder(date = "2025-04-13", time = "01:03", arrivalTime = "23:30"))!!
        assertTrue(nextDay.contains("April 12, 2025 at 23:30") && nextDay.contains("the next day"))
        val later = DiscoveryPromptLogic.visitHint(en, wonder(date = "2025-04-14"))!!
        assertTrue(later.contains("April 12, 2025 at 10:00") && later.contains("was April 14, 2025"))
        val dateOnly = DiscoveryPromptLogic.visitHint(en, wonder(time = null, arrivalTime = null))!!
        assertTrue(dateOnly.contains("April 12, 2025") && !dateOnly.contains(":"))
        assertEquals(null, DiscoveryPromptLogic.visitHint(en, wonder(date = null)))
    }

    @Test
    fun `airports and the sight name are split out as chips and the wording keeps its order`() {
        val segments = DiscoveryPromptLogic.segments(en, wonder())
        assertEquals(DiscoveryPromptLogic.Segment.Sight("Sintra", "sight-1"), segments.filterIsInstance<DiscoveryPromptLogic.Segment.Sight>().single())
        assertEquals(listOf("LIS"), segments.filterIsInstance<DiscoveryPromptLogic.Segment.Airport>().map { it.iata })
        val plain = segments.joinToString("") {
            when (it) {
                is DiscoveryPromptLogic.Segment.Words -> it.text
                is DiscoveryPromptLogic.Segment.Airport -> it.iata
                is DiscoveryPromptLogic.Segment.Sight -> it.name
            }
        }
        assertEquals(DiscoveryPromptLogic.message(en, wonder()), plain)
        val jaw = DiscoveryPromptLogic.segments(en, prompt("OPEN_JAW_GAP", "KRK", "WAW", "290"))
        assertEquals(listOf("KRK", "WAW"), jaw.filterIsInstance<DiscoveryPromptLogic.Segment.Airport>().map { it.iata })
    }

    @Test
    fun `an open jaw gap hands its two airports over as airport trip stops`() {
        val gap = DiscoveryPromptDto(
            "OPEN_JAW_GAP|a|b", "OPEN_JAW_GAP", "a", "b", null, null, false, listOf("LIS", "OPO", "277"),
            airportIds = listOf("lis-id", "opo-id")
        )
        assertTrue(DiscoveryPromptLogic.canAddAirportTrip(gap))
        val stops = DiscoveryPromptLogic.airportTripStops(gap)
        assertEquals(listOf("lis-id", "opo-id"), stops.map { it.geoEntityId })
        assertEquals(listOf("LIS", "OPO"), stops.map { it.name })
        assertEquals(listOf("AIRPORT", "AIRPORT"), stops.map { it.entityType })
        assertFalse(DiscoveryPromptLogic.canAddAirportTrip(gap.copy(airportIds = emptyList())))
        assertFalse(DiscoveryPromptLogic.canAddAirportTrip(prompt("BORDERLINE_LAYOVER", "WAW", "2")))
    }

    @Test
    fun `only open jaw prompts offer to fill the gap`() {
        assertTrue(DiscoveryPromptLogic.canFillGap(prompt("OPEN_JAW_GAP")))
        assertFalse(DiscoveryPromptLogic.canFillGap(prompt("BORDERLINE_LAYOVER")))
        assertFalse(DiscoveryPromptLogic.canFillGap(wonder()))
    }

    @Test
    fun `words keep their trailing space so punctuation next to a chip stays tight`() {
        assertEquals(listOf("Hello ", "big  ", "world."), words("Hello big  world."))
        assertEquals(listOf(". "), words(". "))
        assertEquals(emptyList(), words(""))
    }

    @Test
    fun `a UNESCO sight is always called one and keeps a pin of its own`() {
        val unesco = wonder().copy(unesco = true, sightCategory = "RUINS")
        assertTrue(DiscoveryPromptLogic.message(en, unesco).contains("UNESCO World Heritage Site Sintra"))
        assertFalse(DiscoveryPromptLogic.message(en, wonder()).contains("UNESCO"))
        assertEquals(io.tripventory.compose.icons.CollectibleCategory.RUINS, DiscoveryPromptLogic.pinOf(unesco))
        // A World Heritage Site without a finer category shows the UNESCO mark, never the generic pin.
        assertEquals(io.tripventory.compose.icons.CollectibleCategory.UNESCO, DiscoveryPromptLogic.pinOf(wonder().copy(unesco = true, sightCategory = "LANDMARK")))
        assertEquals(io.tripventory.compose.icons.CollectibleCategory.LANDMARK, DiscoveryPromptLogic.pinOf(wonder().copy(sightCategory = "LANDMARK")))
        assertTrue(DiscoveryPromptLogic.segments(en, unesco).filterIsInstance<DiscoveryPromptLogic.Segment.Sight>().single().unesco)
    }

    @Test
    fun `punctuation after a chip stays with the chip`() {
        val units = glueTrailingPunctuation(DiscoveryPromptLogic.segments(en, prompt("OPEN_JAW_GAP", "WAW", "CPH", "672")))
        val chips = units.filterIsInstance<SentenceUnit.Chip>()
        assertEquals(listOf("", ","), chips.map { it.trailing })
        assertFalse(units.filterIsInstance<SentenceUnit.Word>().any { it.text.trim() == "," })
    }

    @Test
    fun `flight context lists only prompts naming that flight, answerable first, in stable order`() {
        fun p(kind: String, key: String, flight: String, next: String?) = DiscoveryPromptDto(key, kind, flight, next)
        val all = listOf(
            p("OPEN_JAW_GAP", "z", "f1", "f2"),
            p("NEARBY_WONDER", "y", "f9", "f8"),
            p("DATE_ONLY_LAYOVER", "b", "f0", "f1"),
            p("BORDERLINE_LAYOVER", "a", "f1", "f2")
        )
        assertEquals(listOf("a", "b", "z"), DiscoveryPromptLogic.forFlight(all, "f1").map { it.key })
        assertEquals(listOf("a", "z"), DiscoveryPromptLogic.forFlight(all, "f2").map { it.key })
        assertTrue(DiscoveryPromptLogic.forFlight(all, "nope").isEmpty())
    }

    @Test
    fun `road trip and GPX context use only producer supplied source ids`() {
        fun source(kind: String, key: String, roadTripId: String?, gpxCandidateId: String?) =
            DiscoveryPromptDto(key, kind, "f1", "f2", roadTripId = roadTripId, gpxCandidateId = gpxCandidateId)
        val all = listOf(
            source("OPEN_JAW_GAP", "road-yes", "trip-1", null),
            source("OPEN_JAW_GAP", "road-no", "trip-2", null),
            source("NEARBY_WONDER", "gpx-yes", null, "candidate-1"),
            source("NEARBY_WONDER", "gpx-no", null, "candidate-2")
        )
        assertEquals(listOf("road-yes"), DiscoveryPromptLogic.forRoadTrip(all, "trip-1").map { it.key })
        assertEquals(listOf("gpx-yes"), DiscoveryPromptLogic.forGpxCandidates(all, setOf("candidate-1")).map { it.key })
        assertTrue(DiscoveryPromptLogic.forRoadTrip(all, "trip-3").isEmpty())
        assertTrue(DiscoveryPromptLogic.forGpxCandidates(all, emptySet()).isEmpty())
    }

    @Test
    fun `same landmark from an independent GPX preview is not a discovery source`() {
        val landmark = GpxLandmarkCandidateDto("geo-landmark", "Landmark", 0.1, 50.0, 19.0)
        val existing = DiscoveryPromptDto("key", "NEARBY_WONDER", "f1", "f2", sightId = landmark.geoEntityId)
        val legacy = existing.copy(gpxCandidateId = landmark.geoEntityId)
        fun preview(candidate: GpxLandmarkCandidateDto) = GpxPreviewDto(
            pointCount = 2,
            suggestions = listOf(GpxStopSuggestionDto("START", 50.0, 19.0, candidateLandmarks = listOf(candidate))),
        )

        val unrelated = DiscoveryPromptLogic.gpxDiscoverySourceIds(preview(landmark))
        assertTrue(DiscoveryPromptLogic.forGpxCandidates(listOf(existing, legacy), unrelated).isEmpty())
        val linked = existing.copy(gpxCandidateId = "producer-candidate")
        val related = DiscoveryPromptLogic.gpxDiscoverySourceIds(preview(landmark.copy(discoverySourceId = "producer-candidate")))
        assertEquals(listOf(linked), DiscoveryPromptLogic.forGpxCandidates(listOf(existing, legacy, linked), related))
    }

    @Test
    fun `default notes follow the servers decision for the gap and the users limit`() {
        fun connection(kind: String, counted: Boolean?) = prompt(kind).copy(countedByDefault = counted)
        assertEquals(UiTextDiscovery.CONTEXT_COUNTED, DiscoveryPromptLogic.defaultNote(connection("BORDERLINE_LAYOVER", true)))
        // A 5 h connection under the default 6 h limit is transit by default, even though it is only borderline.
        assertEquals(UiTextDiscovery.CONTEXT_TRANSIT, DiscoveryPromptLogic.defaultNote(connection("BORDERLINE_LAYOVER", false)))
        assertEquals(UiTextDiscovery.CONTEXT_TRANSIT, DiscoveryPromptLogic.defaultNote(connection("DATE_ONLY_LAYOVER", false)))
        assertEquals(null, DiscoveryPromptLogic.defaultNote(connection("BORDERLINE_LAYOVER", null)))
        assertEquals(null, DiscoveryPromptLogic.defaultNote(prompt("OPEN_JAW_GAP")))
    }
}
