package io.tripventory.compose

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

import io.tripventory.compose.flight.preview.*
import io.tripventory.shared.api.*
import io.tripventory.shared.offline.places.*
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.explore.*
import io.tripventory.shared.flight.preview.*
import kotlin.time.Instant

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class BestWindowCardJvmTest {
    @BeforeTest fun setup() = registerSkikoComposeImplementation()
    @AfterTest fun cleanup() = clearSkikoComposeImplementation()

    private val departure = Instant.parse("2032-12-21T20:00:00Z")
    private val arrival = Instant.parse("2032-12-21T22:00:00Z")
    private val a = GeoPoint(0.0, -5.0)
    private val b = GeoPoint(0.0, 5.0)
    private val route = PreviewInput("TEST", PreviewAirport("AAA", a), PreviewAirport("BBB", b),
        listOf(PreviewPathPart(listOf(a, b))), PreviewPathKind.GREAT_CIRCLE)
    private val strings = UiStrings(UiLanguages.fromTag("en"))

    private fun peak(id: String, latitude: Double) = ExplorePlace(
        id, id, latitude, 0.0, "PEAK", null, null, 100, emptyList(), emptyList(), null, 0, emptyList(), AutoVisitMode.OFF
    )

    @Test
    fun unpreparedOfflineFlightNeedsBothAirportsAndNoWrites() = runBlocking {
        val data = mutableMapOf<String, String>()
        val storage = object : OfflineCacheStorage {
            override fun getStringOrNull(key: String) = data[key]
            override fun putString(key: String, value: String) { data[key] = value }
            override fun remove(key: String) { data.remove(key) }
        }
        val cache = OfflineReadCache(storage)
        val dto = DateOnlyFlightDto("TEST", "PLANNED", originIata = "AAA", destinationIata = "BBB", departureDate = "2099-12-21")
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()), listOf(dto))
        val store = PlaceLocalStore(storage)
        val peak = PlaceSnapshotEntryDto(
            geoEntityId = "TEST-peak", entityType = "ATTRACTION", name = "Test peak",
            latitude = -0.35, longitude = 0.0, categoryCode = "PEAK", worldSetCodes = listOf("WORLD_UNESCO"),
            explore = ExploreMetadata(prominence = 1, unescoRef = "TEST", unescoKind = "NATURAL"),
        )
        store.save(PlaceSnapshotDto(
            version = "TEST", places = listOf(peak),
            exploreEdition = ExploreEdition(activeAttractionCount = 1, unescoKindsByRef = mapOf("TEST" to "NATURAL")),
        ))
        val catalogue = PlaceOfflineCatalogue(store, PlaceCatalogSync({ error("Unexpected fetch") }, store))
        val before = data.toMap()
        fun airport(code: String, lon: Double) = AirportSnapshotEntryDto(
            code, code, name = code, latitude = 0.0, longitude = lon, timeZoneId = "UTC", lifecycleStatus = "ACTIVE"
        )
        val airports = mapOf("AAA" to airport("AAA", -5.0), "BBB" to airport("BBB", 5.0))
        val flight = dto.toSavedOption()
        assertNull(loadWindow(flight.copy(rowVersion = 2), airports, cache, null, "en"))
        assertNull(loadWindow(flight.copy(destinationIata = "AAA"), airports, cache, null, "en"))
        assertNull(loadWindow(flight, airports - "BBB", cache, null, "en"))
        assertNull(loadWindow(flight.copy(scheduledDepartureLocal = "2001-01-01"), airports, cache, null, "en"))
        val model = assertNotNull(loadWindow(flight, airports, cache, null, "en"))
        assertEquals(route, model.input)
        assertNull(model.advice)
        val offline = assertNotNull(loadWindow(flight, airports, cache, catalogue, "en"))
        assertEquals("TEST-peak", assertNotNull(offline.advice).rightSights.single().place.id)
        assertEquals(before, data)

        // The same route may have an old prepared pack with a revised departure
        // but no original schedule. It cannot revive a timed flight that has left.
        val oldPack = FlightJourneyDto(
            flightId = flight.id, status = "PLANNED", positionSource = "ESTIMATED", phase = "PLANNED",
            origin = FlightJourneyAirportDto("AAA", "AAA", latitude = 0.0, longitude = -5.0),
            destination = FlightJourneyAirportDto("BBB", "BBB", latitude = 0.0, longitude = 5.0),
            revisedDepartureUtc = "2099-12-21T12:00:00Z",
            progress = FlightJourneyProgressDto(distanceBasis = "GREAT_CIRCLE"), evaluatedAtUtc = departure.toString(),
        )
        cache.save(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer()), listOf(oldPack))
        assertTrue(cache.confirmsPersisted(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer()), listOf(oldPack)))
        val past = flight.copy(dateOnly = false, scheduledDepartureInstant = "2001-01-01T10:00:00Z")
        assertNull(loadWindow(past, airports, cache, catalogue, "en"))

        for (status in listOf("CANCELLED", "COMPLETED", "DIVERTED")) {
            val prepared = FlightJourneyDto(
                flightId = flight.id, status = status, positionSource = "ESTIMATED", phase = "PLANNED",
                origin = FlightJourneyAirportDto("AAA", "AAA", latitude = 0.0, longitude = -5.0),
                destination = FlightJourneyAirportDto("BBB", "BBB", latitude = 0.0, longitude = 5.0),
                progress = FlightJourneyProgressDto(distanceBasis = "GREAT_CIRCLE"), evaluatedAtUtc = departure.toString(),
            )
            cache.save(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer()), listOf(prepared))
            assertTrue(cache.confirmsPersisted(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer()), listOf(prepared)))
            val unchanged = assertNotNull(loadWindow(flight, airports, cache, catalogue, "en"))
            assertEquals(route, unchanged.input, "An unrelated terminal timed pack cannot override a current date-only plan")
            assertNull(unchanged.input.utcBounds)
        }
    }

    @Test
    fun windowAndHandoffIgnoreRevisedTimesOfStaleOrSyntheticPacks() = runBlocking {
        val cache = OfflineReadCache(io.tripventory.compose.autovisit.MapSettings(), "preview-pack")
        val dep = "2099-06-18T10:00:00Z"
        val arr = "2099-06-18T12:00:00Z"
        fun time(raw: String) = FlightTimeDto(raw.removeSuffix("Z"), "UTC", "+00:00", raw)
        val dto = FlightActivityDto("flight", "PLANNED", FlightCandidateDto(
            "MANUAL", "id", "LO3004", "LO", "LO", "AAA", "BBB", time(dep), time(arr), null, "MANUAL",
        ), dep, rowVersion = 2)
        val flight = dto.toSavedOption()
        fun airport(code: String, point: GeoPoint) = AirportSnapshotEntryDto(
            code, code, name = code, latitude = point.lat, longitude = point.lon,
            timeZoneId = "UTC", lifecycleStatus = "ACTIVE")
        val airports = mapOf("AAA" to airport("AAA", a), "BBB" to airport("BBB", b))
        val points = mapOf("AAA" to a, "BBB" to b)
        val pack = FlightJourneyDto("flight", "LO3004", "PLANNED", "ESTIMATED", "SCHEDULED",
            origin = FlightJourneyAirportDto("AAA", "AAA", latitude = a.lat, longitude = a.lon),
            destination = FlightJourneyAirportDto("BBB", "BBB", latitude = b.lat, longitude = b.lon),
            scheduledDepartureUtc = dep, scheduledArrivalUtc = arr,
            revisedDepartureUtc = "2099-06-18T11:00:00Z", revisedArrivalUtc = "2099-06-18T13:00:00Z",
            progress = FlightJourneyProgressDto(distanceBasis = "SCHEDULE_ESTIMATE"), evaluatedAtUtc = dep)
        val historyCodec = ListSerializer(FlightActivityDto.serializer())
        val packCodec = ListSerializer(FlightJourneyDto.serializer())
        cache.save(OfflineReadCache.KEY_FLIGHTS, historyCodec, listOf(dto))
        for (candidate in listOf(pack, pack.copy(isSynthetic = true), pack.copy(scheduledArrivalUtc = "2099-06-18T14:00:00Z"))) {
            cache.save(OfflineReadCache.KEY_FLIGHT_PACKS, packCodec, listOf(candidate))
            assertTrue(cache.confirmsPersisted(OfflineReadCache.KEY_FLIGHT_PACKS, packCodec, listOf(candidate)))
            val model = assertNotNull(loadWindow(flight, airports, cache, null, "en"))
            val handoff = assertNotNull(io.tripventory.compose.explore.handoffInput(dto, candidate) { points[it] })
            assertEquals(handoff, model.input)
            assertEquals(if (candidate == pack) pack.revisedDepartureUtc else dep, model.deadline.toString())
        }
        val landed = pack.copy(phase = "LANDED")
        cache.save(OfflineReadCache.KEY_FLIGHT_PACKS, packCodec, listOf(landed))
        assertTrue(cache.confirmsPersisted(OfflineReadCache.KEY_FLIGHT_PACKS, packCodec, listOf(landed)))
        assertNull(loadWindow(flight, airports, cache, null, "en"), "A matching landed pack may not offer upcoming advice")
        cache.remove(OfflineReadCache.KEY_FLIGHTS)
        assertNull(loadWindow(flight, airports, cache, null, "en"), "A prepared pack alone cannot resurrect history")
        cache.save(OfflineReadCache.KEY_FLIGHTS, historyCodec, listOf(dto))
        cache.save(OfflineReadCache.KEY_FLIGHT_PACKS, packCodec, listOf(pack))
        assertTrue(cache.confirmsPersisted(OfflineReadCache.KEY_FLIGHT_PACKS, packCodec, listOf(pack)))
        assertNotNull(loadWindow(flight, airports, cache, null, "en"))
        val scope = OfflineReadCache.flightJourneyReadScope(flight.id)
        assertTrue(cache.resolvePrivateRead(scope, cache.beginPrivateRead(scope), false))
        assertNull(loadWindow(flight, airports, cache, null, "en"), "A per-flight refusal may not reopen preview from history")
    }

    @Test
    fun switchingFlightDiscardsPendingComputation() {
        val first = SavedFlightOption("TEST", "AB123", "AAA → BBB", "PLANNED", departureZone = "UTC", arrivalZone = "UTC")
        val selected = androidx.compose.runtime.mutableStateOf(first)
        val pending = CompletableDeferred<WindowModel>()
        val scene = ImageComposeScene(width = 360, height = 900, density = Density(1f)) {
            val flight = selected.value
            TripventoryTheme {
                WindowContent(flight, strings, null) {
                    if (flight == first) pending.await() else null
                }
            }
        }
        try {
            scene.render(0L).close()
            selected.value = first.copy(id = "TEST-2")
            scene.render(32_000_000L).close()
            pending.complete(WindowModel(departure, null, route, null))
            scene.render(64_000_000L).close()
            assertNull(findByTag(scene, "flight-best-window"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun airportDateBoundaryHandlesSkippedAndRepeatedMidnight() {
        assertEquals(Instant.parse("2024-09-08T04:00:00Z"),
            airportDayStart(kotlinx.datetime.LocalDate.parse("2024-09-08"), "America/Santiago"))
        assertEquals(Instant.parse("2024-11-03T04:00:00Z"),
            airportDayStart(kotlinx.datetime.LocalDate.parse("2024-11-03"), "America/Havana"))
        assertNull(airportDayStart(kotlinx.datetime.LocalDate.parse("2024-09-08"), "Unknown/TEST"))
    }

    @Test
    fun expiryUsesRevisionsAndInclusiveCalendarPeriods() {
        val flight = SavedFlightOption("TEST", "AB123", "AAA → BBB", "PLANNED",
            departureZone = "UTC", arrivalZone = "UTC", scheduledDepartureInstant = departure.toString())
        assertEquals(departure, flight.windowDeadline("UTC", null))
        assertEquals(arrival, flight.windowDeadline("UTC", arrival.toString()))
        for (status in listOf("CANCELLED", "COMPLETED", "DIVERTED")) {
            assertNull(flight.copy(status = status).windowDeadline("UTC", null))
        }
        assertNull(flight.copy(actualDepartureLocal = "2032-12-21T19:00").windowDeadline("UTC", null))
        val date = flight.copy(dateOnly = true, scheduledDepartureLocal = "2032-12-21")
        val zone = "Europe/Zurich"
        assertEquals(Instant.parse("2032-12-21T23:00:00Z"), date.windowDeadline(zone, null))
        assertEquals(Instant.parse("2032-12-31T23:00:00Z"),
            date.copy(departureSpanEnd = "2032-12-31").windowDeadline(zone, null))
    }

    @Test
    fun winterDarknessAndUnknownTimeDoNotShareClockLabels() {
        val catalogue = WindowAdviceCatalogue(listOf(peak("TEST-peak", -0.35)), emptyList())
        val winter = route.copy(utcBounds = PreviewUtcBounds(departure, arrival))
        val night = catalogue.advice(winter)
        assertEquals(WindowAdviceVerdict.NO_SIGHTS, night.verdict)
        assertEquals("Known sights pass in darkness", night.verdictText(strings, route.pathKind))
        val unknown = catalogue.advice(route)
        assertEquals(WindowAdviceVerdict.FIRM, unknown.verdict)
        assertEquals("Planned route: right side", unknown.verdictText(strings, PreviewPathKind.FILED))
        var opened: String? = null
        val current = androidx.compose.runtime.mutableStateOf(WindowModel(departure, "UTC", winter, night))
        val scene = ImageComposeScene(width = 360, height = 1800, density = Density(1f)) {
            TripventoryTheme { WindowPanel(current.value, strings) { opened = it } }
        }
        try {
            scene.render(0L).close()
            assertNull(findByTag(scene, "flight-best-window-sight-TEST-peak"))
            current.value = WindowModel(departure, "UTC", route, unknown)
            scene.render(32_000_000L).close()
            val panel = semanticText(assertNotNull(findByTag(scene, "flight-best-window")))
            assertTrue("Flight time unknown" in panel && "UTC" !in panel && !Regex("[0-9]:[0-9]").containsMatchIn(panel))
            assertNull(findByTag(scene, "flight-best-window-sun"))
            val sight = assertNotNull(findByTag(scene, "flight-best-window-sight-TEST-peak"))
            sight.config[SemanticsActions.OnClick].action?.invoke()
            assertEquals("TEST-peak", opened)
            current.value = current.value.copy(advice = null)
            scene.render(64_000_000L).close()
            assertTrue(strings.text("flight_journey.no_catalogue") in semanticText(assertNotNull(findByTag(scene, "flight-best-window"))))
        } finally {
            scene.close()
        }
    }

    @Test
    fun germanVerdictsFitAtDoubleTextSize() {
        val de = UiStrings(UiLanguages.fromTag("de"))
        val advice = WindowAdviceCatalogue(listOf(peak("Nordgipfel", 0.54), peak("Südgipfel", -0.11)), emptyList()).advice(route)
        assertEquals(WindowAdviceVerdict.DEPENDS, advice.verdict)
        for (width in listOf(360, 412)) {
            val density = Density(1f, 2f)
            val state = androidx.compose.runtime.mutableStateOf(advice)
            val scene = ImageComposeScene(width = width, height = 2400, density = density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density) {
                        WindowPanel(WindowModel(departure, null, route, state.value), de, null)
                    }
                }
            }
            try {
                for (verdict in WindowAdviceVerdict.entries) {
                    state.value = advice.copy(verdict = verdict)
                    scene.render(verdict.ordinal * 32_000_000L).close()
                    val node = assertNotNull(findByTag(scene, "flight-best-window-verdict"))
                    assertEquals(state.value.verdictText(de, route.pathKind), semanticText(node))
                    val spoken = node.config[SemanticsProperties.ContentDescription].single()
                    assertTrue(spoken.contains(de.text("window.estimated")))
                    assertTrue(spoken.contains(semanticText(node)))
                    assertTrue(node.boundsInRoot.width > 0 && node.boundsInRoot.right <= width)
                    assertTrue(assertNotNull(findByTag(scene, "flight-best-window-note")).boundsInRoot.bottom < 2400)
                }
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun germanWindowCardsAtPhoneWidthsAndLargeText() {
        val de = UiStrings(UiLanguages.fromTag("de"))
        val zurich = GeoPoint(47.4581, 8.5555)
        val nice = GeoPoint(43.6584, 7.2159)
        val alpine = PreviewInput(
            "TEST-ZRH-NCE", PreviewAirport("ZRH", zurich), PreviewAirport("NCE", nice),
            listOf(PreviewPathPart(listOf(zurich, nice))), PreviewPathKind.GREAT_CIRCLE,
            PreviewUtcBounds(Instant.parse("2032-06-17T10:00:00Z"), Instant.parse("2032-06-17T11:20:00Z")),
        )
        val uncertain = route.copy(utcBounds = PreviewUtcBounds(
            Instant.parse("2032-06-18T11:00:00Z"), Instant.parse("2032-06-18T13:00:00Z"),
        ))
        val cases = listOf(
            Triple("zrh-nce", alpine, listOf(
                peak("Matterhorn", 45.9763).copy(lon = 7.6586),
                peak("Mont Blanc", 45.8326).copy(lon = 6.8652),
            )),
            Triple("depends", uncertain, listOf(peak("Nordgipfel", 0.54), peak("Südgipfel", -0.11))),
        )
        for ((name, input, peaks) in cases) {
            val advice = WindowAdviceCatalogue(peaks, emptyList()).advice(input)
            if (input == uncertain) assertEquals(WindowAdviceVerdict.DEPENDS, advice.verdict)
            val zone = if (input == alpine) "Europe/Zurich" else "UTC"
            val model = WindowModel(input.utcBounds!!.departureUtc, zone, input, advice)
            for ((width, scale) in listOf(412 to 1f, 360 to 2f, 412 to 2f)) {
                val density = Density(1f, scale)
                // Include phone gutters. A tall surface captures the entire vertically scrollable card.
                val scene = ImageComposeScene(width = width, height = 2000, density = density) {
                    TripventoryTheme {
                        CompositionLocalProvider(LocalDensity provides density) {
                            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(horizontal = 16.dp)) {
                                WindowPanel(model, de) {}
                            }
                        }
                    }
                }
                try {
                    scene.render(0L).close()
                    scene.render(32_000_000L).use { frame ->
                        val card = assertNotNull(findByTag(scene, "flight-best-window")).boundsInRoot
                        assertTrue(card.left >= 16 && card.right <= width - 16 && card.bottom < 2000)
                        assertTrue(assertNotNull(findByTag(scene, "flight-best-window-note")).boundsInRoot.bottom < card.bottom)
                        val visible = advice.leftSights + advice.rightSights
                        assertTrue(visible.any { findByTag(scene, "flight-best-window-sight-${it.place.id}") != null })
                        System.getenv("TRIPVENTORY_WINDOW_PREVIEW_DIR")?.takeIf { it.isNotBlank() }?.let { dir ->
                            val png = checkNotNull(frame.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG))
                            png.use {
                                java.io.File(dir).apply { mkdirs() }.resolve("$name-$width-${scale.toInt()}x.png").writeBytes(it.bytes)
                            }
                        }
                    }
                } finally {
                    scene.close()
                }
            }
        }
    }

    private fun semanticText(node: SemanticsNode): String =
        (node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text } +
            " " + node.children.joinToString(" ") { semanticText(it) }).trim()
    private fun findByTag(scene: ImageComposeScene, tag: String): SemanticsNode? =
        scene.semanticsOwners.firstNotNullOfOrNull { findByTag(it.unmergedRootSemanticsNode, tag) }

    private fun findByTag(node: SemanticsNode, tag: String): SemanticsNode? {
        if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) return node
        for (child in node.children) {
            findByTag(child, tag)?.let { return it }
        }
        return null
    }
}
