package io.tripventory.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.flight.preview.FlownPastContent
import io.tripventory.compose.flight.preview.FlownPastModel
import io.tripventory.compose.flight.preview.FlownPastPanel
import io.tripventory.compose.flight.preview.loadFlownPast
import io.tripventory.compose.flight.preview.windowDeadline
import io.tripventory.shared.api.ExploreEdition
import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.FlightJourneyAirportDto
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.api.FlightJourneyProgressDto
import io.tripventory.shared.api.FlightTrackPointDto
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FlownPastCardJvmTest {
    @BeforeTest fun setup() = registerSkikoComposeImplementation()
    @AfterTest fun cleanup() = clearSkikoComposeImplementation()

    private val strings = UiStrings(UiLanguages.fromTag("en"))
    private val origin = FlightJourneyAirportDto("ZRH", "Zurich", latitude = 47.4647, longitude = 8.5492, timeZoneId = "Europe/Zurich")
    private val destination = FlightJourneyAirportDto("NCE", "Nice", latitude = 43.6584, longitude = 7.2159, timeZoneId = "Europe/Paris")
    private val divertedDest = FlightJourneyAirportDto("LYS", "Lyon", latitude = 45.7256, longitude = 5.0811, timeZoneId = "Europe/Paris")

    private fun memoryStorage(): Pair<MutableMap<String, String>, OfflineCacheStorage> {
        val data = mutableMapOf<String, String>()
        val storage = object : OfflineCacheStorage {
            override fun getStringOrNull(key: String) = data[key]
            override fun putString(key: String, value: String) { data[key] = value }
            override fun remove(key: String) { data.remove(key) }
        }
        return data to storage
    }

    private fun catalogueOf(storage: OfflineCacheStorage, places: List<PlaceSnapshotEntryDto>): PlaceOfflineCatalogue {
        val store = PlaceLocalStore(storage)
        store.save(
            PlaceSnapshotDto(
                version = "TEST-FP",
                places = places,
                exploreEdition = ExploreEdition(
                    activeAttractionCount = places.size,
                    unescoKindsByRef = places.mapNotNull { it.explore?.unescoRef?.let { ref -> ref to "NATURAL" } }.toMap(),
                ),
            ),
        )
        return PlaceOfflineCatalogue(store, PlaceCatalogSync({ error("Unexpected network fetch") }, store))
    }

    private fun peakDto(id: String, name: String, lat: Double, lon: Double, prominence: Int = 200) =
        PlaceSnapshotEntryDto(
            geoEntityId = id,
            entityType = "ATTRACTION",
            name = name,
            latitude = lat,
            longitude = lon,
            categoryCode = "PEAK",
            worldSetCodes = listOf("WORLD_UNESCO"),
            explore = ExploreMetadata(prominence = prominence, unescoRef = "REF-$id", unescoKind = "NATURAL"),
        )

    private fun journey(
        flightId: String = "TEST-1",
        status: String = "COMPLETED",
        archiveState: String = "SAVED",
        positionSource: String = "LIVE_OBSERVED",
        isSynthetic: Boolean = false,
        dest: FlightJourneyAirportDto = destination,
        actualDest: FlightJourneyAirportDto? = null,
        track: List<FlightTrackPointDto> = completeAlpineTrack(),
        scheduledDep: String = "2026-06-15T10:00:00Z",
        actualArr: String? = "2026-06-15T11:05:00Z",
    ) = FlightJourneyDto(
        flightId = flightId,
        flightNumber = "LX562",
        status = status,
        positionSource = positionSource,
        phase = "LANDED",
        providerCode = "WINGBITS",
        origin = origin,
        destination = dest,
        actualDestination = actualDest,
        flownTrack = track,
        scheduledDepartureUtc = scheduledDep,
        actualArrivalUtc = actualArr,
        progress = FlightJourneyProgressDto(distanceBasis = "RECORDED_TRACK"),
        evaluatedAtUtc = "2026-06-15T11:10:00Z",
        archiveState = archiveState,
        isSynthetic = isSynthetic,
    )

    private fun savedFlight(
        id: String = "TEST-1",
        status: String = "COMPLETED",
        destIata: String = "NCE",
        actualDestIata: String? = null,
        scheduledDep: String? = "2026-06-15T10:00:00Z",
        actualArrLocal: String? = "2026-06-15T13:05",
    ) = SavedFlightOption(
        id = id,
        flightNumber = "LX562",
        routeLabel = "ZRH → ${actualDestIata ?: destIata}",
        status = status,
        departureZone = "Europe/Zurich",
        arrivalZone = "Europe/Paris",
        originIata = "ZRH",
        destinationIata = destIata,
        actualDestinationIata = actualDestIata,
        scheduledDepartureInstant = scheduledDep,
        actualArrivalLocal = actualArrLocal,
    )

    private fun completeAlpineTrack(altitudeMeters: Int? = 10_200): List<FlightTrackPointDto> = listOf(
        FlightTrackPointDto("2026-06-15T10:05:00Z", 47.4647, 8.5492, altitudeMeters = altitudeMeters),
        FlightTrackPointDto("2026-06-15T10:12:00Z", 47.0500, 8.4000, altitudeMeters = altitudeMeters),
        FlightTrackPointDto("2026-06-15T10:20:00Z", 46.5500, 8.2100, altitudeMeters = altitudeMeters),
        FlightTrackPointDto("2026-06-15T10:28:00Z", 46.0000, 7.9900, altitudeMeters = altitudeMeters),
        FlightTrackPointDto("2026-06-15T10:36:00Z", 45.4500, 7.7800, altitudeMeters = altitudeMeters),
        FlightTrackPointDto("2026-06-15T10:44:00Z", 44.8000, 7.5600, altitudeMeters = altitudeMeters),
        FlightTrackPointDto("2026-06-15T10:52:00Z", 44.1500, 7.3600, altitudeMeters = altitudeMeters),
        FlightTrackPointDto("2026-06-15T11:00:00Z", 43.6584, 7.2159, altitudeMeters = altitudeMeters),
    )

    private fun alpinePlaces(): List<PlaceSnapshotEntryDto> = listOf(
        peakDto("eiger", "Eiger", 46.5775, 8.0053, prominence = 202),
        peakDto("jungfrau", "Jungfrau", 46.5369, 7.9625, prominence = 203),
        peakDto("matterhorn", "Matterhorn", 45.9766, 7.6585, prominence = 13),
        peakDto("mont-blanc", "Mont Blanc", 45.8326, 6.8652, prominence = 197),
        peakDto("monte-rosa", "Monte Rosa", 45.9369, 7.8669, prominence = 240),
        peakDto("piz-bernina", "Piz Bernina", 46.3822, 9.9081, prominence = 280),
        peakDto("grand-combin", "Grand Combin", 45.9375, 7.2994, prominence = 230),
    )

    @Test
    fun completeTrackCapsAtFiveSightsAndWritesNothing() = runBlocking {
        val (data, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        val catalogue = catalogueOf(storage, alpinePlaces())
        cache.save(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer()), listOf(journey()))
        val before = data.toMap()

        val model = assertNotNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        assertFalse(model.hasGaps)
        assertTrue(model.hasObservedAltitude)
        val sights = assertNotNull(model.sights)
        assertEquals(5, sights.size)
        assertTrue(sights.zipWithNext().all { (a, b) -> a.score >= b.score })
        assertEquals(before, data)

        // Verify BestWindowCard stays hidden once landed even if status is still PLANNED.
        assertNull(savedFlight(status = "PLANNED", actualArrLocal = "2026-06-15T13:05").windowDeadline("UTC", null))
    }

    @Test
    fun gapOverBestSightOmitsItAndShowsGapNotice() = runBlocking {
        val (_, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        val places = listOf(
            // Best sight sits right beside the missing middle leg (46.60 -> 45.40, > 10 min gap).
            peakDto("best-in-gap", "Gap Peak", 46.0000, 7.8000, prominence = 10),
            peakDto("south-ok", "South Peak", 44.5000, 7.7500, prominence = 200),
        )
        val catalogue = catalogueOf(storage, places)
        val gappedTrack = listOf(
            FlightTrackPointDto("2026-06-15T10:00:00Z", 47.4647, 8.5492, altitudeMeters = 10_000),
            FlightTrackPointDto("2026-06-15T10:08:00Z", 46.6500, 8.2300, altitudeMeters = 10_000),
            // 25-minute gap crossing lat 46.00 (Gap Peak must NOT be bridged or listed!)
            FlightTrackPointDto("2026-06-15T10:33:00Z", 45.3500, 7.7500, altitudeMeters = 10_000),
            FlightTrackPointDto("2026-06-15T10:41:00Z", 44.5000, 7.4500, altitudeMeters = 10_000),
            FlightTrackPointDto("2026-06-15T10:49:00Z", 43.6584, 7.2159, altitudeMeters = 10_000),
        )
        cache.save(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer()), listOf(journey(track = gappedTrack)))

        val model = assertNotNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        assertTrue(model.hasGaps)
        val ids = assertNotNull(model.sights).map { it.place.id }
        assertFalse("best-in-gap" in ids, "Sight inside track gap must not be bridged")
        assertTrue("south-ok" in ids, "Sight along intact contiguous part should still appear")
    }

    @Test
    fun divertedFlightUsesActualDestinationAndTrack() = runBlocking {
        val (_, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        val catalogue = catalogueOf(storage, listOf(peakDto("divert-peak", "Divert Peak", 46.20, 6.45, prominence = 100)))
        val divertedTrack = listOf(
            FlightTrackPointDto("2026-06-15T10:00:00Z", 47.4647, 8.5492, altitudeMeters = 8_000),
            FlightTrackPointDto("2026-06-15T10:10:00Z", 46.8500, 7.3500, altitudeMeters = 8_000),
            FlightTrackPointDto("2026-06-15T10:20:00Z", 46.2500, 6.2000, altitudeMeters = 8_000),
            FlightTrackPointDto("2026-06-15T10:30:00Z", 45.7256, 5.0811, altitudeMeters = 8_000),
        )
        cache.save(
            OfflineReadCache.KEY_FLIGHT_PACKS,
            ListSerializer(FlightJourneyDto.serializer()),
            listOf(journey(status = "DIVERTED", actualDest = divertedDest, track = divertedTrack)),
        )
        val flight = savedFlight(status = "DIVERTED", destIata = "NCE", actualDestIata = "LYS")
        val model = assertNotNull(loadFlownPast(flight, cache, catalogue, "en"))
        assertEquals(listOf("divert-peak"), assertNotNull(model.sights).map { it.place.id })

        // Mismatched actual destination rejects stale saved track.
        assertNull(loadFlownPast(flight.copy(actualDestinationIata = "GVA"), cache, catalogue, "en"))
    }

    @Test
    fun restrictedEstimatedSyntheticAndMissingTrackReturnNull() = runBlocking {
        val (_, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        val catalogue = catalogueOf(storage, alpinePlaces())
        val flight = savedFlight()

        // No saved track
        assertNull(loadFlownPast(flight, cache, catalogue, "en"))

        val rejected = listOf(
            journey(archiveState = "RESTRICTED"),
            journey(archiveState = "SESSION"),
            journey(archiveState = "NONE"),
            journey(positionSource = "ESTIMATED"),
            journey(positionSource = "UNAVAILABLE"),
            journey(isSynthetic = true),
            journey(track = completeAlpineTrack().take(1)),
            journey(status = "CANCELLED"),
        )
        for (pack in rejected) {
            cache.save(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer()), listOf(pack))
            assertNull(loadFlownPast(flight, cache, catalogue, "en"), "Expected null for $pack")
        }

        // Not landed yet
        cache.save(
            OfflineReadCache.KEY_FLIGHT_PACKS,
            ListSerializer(FlightJourneyDto.serializer()),
            listOf(journey(status = "IN_FLIGHT", actualArr = null).copy(phase = "CRUISE")),
        )
        assertNull(loadFlownPast(flight.copy(status = "PLANNED", actualArrivalLocal = null), cache, catalogue, "en"))
    }

    @Test
    fun observedHeightIsNeverReplacedWithAssumedCruiseHeight() = runBlocking {
        val (_, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        // Peak ~90 km right of ZRH-NCE corridor. Horizon at 500 m is ~79.8 km (< 90 km).
        val catalogue = catalogueOf(storage, listOf(peakDto("far-peak", "Far Peak", 46.15, 6.86, prominence = 100)))

        // Low observed altitude: horizon < 90 km so sight is absent.
        cache.save(
            OfflineReadCache.KEY_FLIGHT_PACKS,
            ListSerializer(FlightJourneyDto.serializer()),
            listOf(journey(track = completeAlpineTrack(altitudeMeters = 500))),
        )
        val low = assertNotNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        assertTrue(assertNotNull(low.sights).isEmpty())

        // High observed altitude: horizon > 120 km so sight is included.
        cache.save(
            OfflineReadCache.KEY_FLIGHT_PACKS,
            ListSerializer(FlightJourneyDto.serializer()),
            listOf(journey(track = completeAlpineTrack(altitudeMeters = 10_200))),
        )
        val high = assertNotNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        assertEquals(listOf("far-peak"), assertNotNull(high.sights).map { it.place.id })

        // Missing observed altitude: never substituted with typical cruise height.
        cache.save(
            OfflineReadCache.KEY_FLIGHT_PACKS,
            ListSerializer(FlightJourneyDto.serializer()),
            listOf(journey(track = completeAlpineTrack(altitudeMeters = null))),
        )
        val missing = assertNotNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        assertFalse(missing.hasObservedAltitude)
        assertTrue(assertNotNull(missing.sights).isEmpty())
    }

    @Test
    fun switchingFlightDiscardsPendingLoad() {
        val first = savedFlight(id = "TEST-1")
        val selected = mutableStateOf(first)
        val pending = CompletableDeferred<FlownPastModel>()
        val scene = ImageComposeScene(width = 360, height = 900, density = Density(1f)) {
            val flight = selected.value
            TripventoryTheme {
                FlownPastContent(flight, strings, null) {
                    if (flight == first) pending.await() else null
                }
            }
        }
        try {
            scene.render(0L).close()
            selected.value = first.copy(id = "TEST-2")
            scene.render(32_000_000L).close()
            pending.complete(FlownPastModel(emptyList(), hasGaps = false, hasObservedAltitude = true))
            scene.render(64_000_000L).close()
            assertNull(findByTag(scene, "flight-flown-past"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun wordingCopyAndAllSevenLocalesMatchContract() {
        val requiredKeys = listOf(
            "flown_past.title",
            "flown_past.empty",
            "flown_past.gaps",
            "flown_past.missing_altitude",
            "flown_past.note",
        )
        val forbiddenEn = Regex("\\b(saw|seen|visited|visit)\\b", RegexOption.IGNORE_CASE)
        for (lang in UiLanguages.supported) {
            val s = UiStrings(lang)
            for (key in requiredKeys) {
                val value = s.text(key)
                assertTrue(value.isNotBlank() && value != key, "Missing $key in ${lang.code}")
                if (lang.code == "en") {
                    assertFalse(forbiddenEn.containsMatchIn(value), "Forbidden word in EN $key: $value")
                }
            }
        }
        assertTrue(strings.text("flown_past.title").contains("flew past", ignoreCase = true))
    }

    @Test
    fun rendersCompleteGappedAndLargeTextCards() = runBlocking {
        val (_, storage) = memoryStorage()
        val cache = OfflineReadCache(storage)
        val catalogue = catalogueOf(storage, alpinePlaces())
        cache.save(OfflineReadCache.KEY_FLIGHT_PACKS, ListSerializer(FlightJourneyDto.serializer()), listOf(journey()))
        val complete = assertNotNull(loadFlownPast(savedFlight(), cache, catalogue, "en"))
        val gapped = complete.copy(hasGaps = true)
        val emptyNoAlt = FlownPastModel(emptyList(), hasGaps = false, hasObservedAltitude = false)

        val en = UiStrings(UiLanguages.fromTag("en"))
        val pl = UiStrings(UiLanguages.fromTag("pl"))
        val de = UiStrings(UiLanguages.fromTag("de"))

        val cases = listOf(
            Triple("complete-en", complete, en),
            Triple("gapped-en", gapped, en),
            Triple("missing-alt-en", emptyNoAlt, en),
            Triple("complete-pl", complete, pl),
            Triple("gapped-de", gapped, de),
        )
        var opened: String? = null
        for ((name, model, localeStrings) in cases) {
            for ((width, scale) in listOf(412 to 1f, 360 to 2f)) {
                val density = Density(1f, scale)
                val canvasHeight = if (scale > 1f) 1400 else 640
                val scene = ImageComposeScene(width = width, height = canvasHeight, density = density) {
                    TripventoryTheme {
                        CompositionLocalProvider(LocalDensity provides density) {
                            Box(
                                Modifier
                                    .padding(16.dp),
                            ) {
                                FlownPastPanel(model, localeStrings) { opened = it }
                            }
                        }
                    }
                }
                try {
                    scene.render(0L).close()
                    scene.render(32_000_000L).use { frame ->
                        val card = assertNotNull(findByTag(scene, "flight-flown-past")).boundsInRoot
                        assertTrue(card.left >= 16 && card.right <= width - 16 && card.bottom < canvasHeight - 16)
                        if (model.sights.orEmpty().isNotEmpty() || model.hasObservedAltitude) {
                            val note = assertNotNull(findByTag(scene, "flight-flown-past-note")).boundsInRoot
                            assertTrue(note.bottom < card.bottom)
                        } else {
                            assertNull(findByTag(scene, "flight-flown-past-note"))
                        }
                        val text = semanticText(assertNotNull(findByTag(scene, "flight-flown-past")))
                        if (localeStrings.language.code == "en") {
                            assertFalse(Regex("\\b(saw|seen|visited|visit)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text))
                            assertFalse("%" in text, "Must not render score percentages: $text")
                        }
                        if (model.hasGaps) {
                            assertNotNull(findByTag(scene, "flight-flown-past-gaps"))
                        }
                        val firstSight = model.sights?.firstOrNull()
                        if (firstSight != null && name == "complete-en" && scale == 1f) {
                            val row = assertNotNull(findByTag(scene, "flight-flown-past-sight-${firstSight.place.id}"))
                            row.config[SemanticsActions.OnClick].action?.invoke()
                            assertEquals(firstSight.place.id, opened)
                            val desc = row.config[SemanticsProperties.ContentDescription].single()
                            assertTrue(desc.contains(firstSight.place.name) && desc.contains("km"))
                        }
                        System.getenv("TRIPVENTORY_FLOWN_PAST_PREVIEW_DIR")?.takeIf { it.isNotBlank() }?.let { dir ->
                            val png = checkNotNull(frame.encodeToData(EncodedImageFormat.PNG))
                            png.use {
                                File(dir).apply { mkdirs() }.resolve("$name-$width-${scale.toInt()}x.png").writeBytes(it.bytes)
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
