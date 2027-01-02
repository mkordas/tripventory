package io.tripventory.compose.aviation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.AircraftTypeDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.flight.AircraftCollectionBuilder
import io.tripventory.shared.flight.AviationAlbums
import io.tripventory.shared.flight.RichFlownFlight
import io.tripventory.shared.flight.toCatalogEntry
import io.tripventory.shared.offline.airports.AviationTrait
import io.tripventory.shared.resources.Utf8Properties
import org.jetbrains.skia.EncodedImageFormat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class AviationCollectionUiTest {
    @Test
    fun distinctIllustrationFamiliesAndWishlistReset() {
        val codes = listOf("BCS3", "A320", "A20N", "E190", "E295", "B734", "B738", "B38M", "AT76", "DH8D")
        assertEquals(codes.size, codes.map { AircraftIllustrationProfile.forIcao(it) }.distinct().size)
        val journal = CollectionJournal {}
        journal.toggleGoal("B788")
        journal.goalOnly = true
        journal.toggleGoal("B788")
        assertTrue(journal.goals.isEmpty() && !journal.goalOnly)
    }

    @Test
    fun vaultNavigationResetsItemFiltersWithoutConflatingTrophyAndItemRarity() {
        var route: io.tripventory.shared.domain.AppRoute? = null
        val journal = CollectionJournal { route = it }
        journal.ownership = AircraftOwnershipFilter.MISSING
        journal.tier = "EPIC"
        journal.query = "B78"
        journal.maker = "Boeing"
        journal.goalOnly = true
        journal.limit = 40
        journal.openCollected("airports")
        assertEquals(io.tripventory.shared.domain.AppRoute.FlightsCollection("airports"), route)
        assertEquals(AircraftOwnershipFilter.COLLECTED, journal.ownership)
        assertEquals(null, journal.tier)
        assertEquals("", journal.query)
        assertEquals(null, journal.maker)
        assertTrue(!journal.goalOnly)
        assertEquals(12, journal.limit)
    }

    private val enStrings = UiStrings(UiLanguages.fromTag("en"))
    private val plStrings = UiStrings(UiLanguages.fromTag("pl"))
    private val renderDir: File? = System.getenv("AVIATION_RENDER_DIR")?.takeIf { it.isNotBlank() }?.let {
        File(it).apply { mkdirs() }
    }

    private fun sampleState(): AviationCollectionState {
        val dtos = listOf(
            AircraftTypeDto("B788", "Boeing 787-8", 401, false, "Boeing", "787", "787-8", "JET", "IN_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS", 242, "REFERENCE_LAYOUT"),
            AircraftTypeDto("B789", "Boeing 787-9", 782, false, "Boeing", "787", "787-9", "JET", "IN_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS", 290, "REFERENCE_LAYOUT"),
            AircraftTypeDto("B78X", "Boeing 787-10", 146, false, "Boeing", "787", "787-10", "JET", "IN_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS", 330, "REFERENCE_LAYOUT"),
            AircraftTypeDto("A359", "Airbus A350-900", 520, false, "Airbus", "A350", "A350-900", "JET", "IN_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS", 440, "MAX_PASSENGERS"),
            AircraftTypeDto("A35K", "Airbus A350-1000", 90, false, "Airbus", "A350", "A350-1000", "JET", "IN_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS", 480, "MAX_PASSENGERS"),
            AircraftTypeDto("A388", "Airbus A380-800", 251, false, "Airbus", "A380", "A380-800", "JET", "OUT_OF_PRODUCTION", "SCHEDULED_PASSENGER", "ESSENTIALS", 853, "MAX_PASSENGERS"),
            AircraftTypeDto("CONC", "BAC/Aerospatiale Concorde", 20, true, "BAC/Aerospatiale", "Concorde", "Concorde", "JET", "OUT_OF_PRODUCTION", "HISTORICAL", "LEGACY", 100, "REFERENCE_LAYOUT"),
        )
        val entries = dtos.map { it.toCatalogEntry() }
        val byIcao = entries.associateBy { it.icao }
        val airports = listOf(
            AirportSnapshotEntryDto("a-waw", "WAW", "EPWA", "Warsaw Chopin Airport", "Warsaw", "Poland", 52.1657, 20.9671, "Europe/Warsaw", "ACTIVE", annualPassengers = 21_000_000L, passengersYear = 2025, rarityTier = "COMMON"),
            AirportSnapshotEntryDto("a-jfk", "JFK", "KJFK", "John F. Kennedy Intl", "New York", "United States", 40.6413, -73.7781, "America/New_York", "ACTIVE", annualPassengers = 62_000_000L, passengersYear = 2025, rarityTier = "COMMON"),
            AirportSnapshotEntryDto("a-inn", "INN", "LOWI", "Innsbruck Airport", "Innsbruck", "Austria", 47.2602, 11.3440, "Europe/Vienna", "ACTIVE", annualPassengers = 850_000L, passengersYear = 2025, rarityTier = "RARE", aviationTraits = listOf(AviationTrait.SPECIAL_APPROACH.name)),
        )
        val airportsByIata = airports.associateBy { it.iataCode }
        val flown = listOf(
            RichFlownFlight("f1", "B788", "SP-LRA", "WAW", "JFK", "LO", "LOT Polish Airlines", "2024-05-10"),
            RichFlownFlight("f2", "B788", "SP-LRA", "JFK", "WAW", "LO", "LOT Polish Airlines", "2024-05-18"),
            RichFlownFlight("f3", "B789", "SP-LSA", "WAW", "JFK", "LO", "LOT Polish Airlines", "2025-07-04"),
            RichFlownFlight("f4", "A388", "D-AIMA", "JFK", "WAW", "LH", "Lufthansa", "2026-03-14"),
        )
        val records = AircraftCollectionBuilder.buildRecords(flown, byIcao, airportsByIata)
        val recMap = records.associateBy { it.typeCode }
        val families = AircraftCollectionBuilder.buildFamilies(entries, recMap)
        val airlines = AircraftCollectionBuilder.buildAirlines(flown)
        val acAlbums = AviationAlbums.buildAircraftAlbums(entries, recMap.keys)
        val apAlbums = AviationAlbums.buildAirportAlbums(airports, setOf("a-waw", "a-jfk", "a-inn"))
        val summary = AircraftCollectionBuilder.buildSummary(flown, records, airlines, acAlbums + apAlbums)
        return AviationCollectionState(
            loading = false,
            catalogueAvailable = true,
            catalogEntries = entries,
            catalogByIcao = byIcao,
            flownFlights = flown,
            aircraftRecords = records,
            aircraftRecordsByIcao = recMap,
            families = families,
            airlines = airlines,
            airports = airports,
            airportsByIata = airportsByIata,
            visitedAirportIds = setOf("a-waw", "a-jfk", "a-inn"),
            aircraftAlbums = acAlbums,
            airportAlbums = apAlbums,
            summary = summary,
        )
    }

    @Test
    fun allSevenLocalesContainAllAviationKeysWithStrictParsing() {
        val locales = listOf("en", "pl", "de", "es", "fr", "it", "pt")
        val baseDir = File("src/commonMain/composeResources/files/i18n")
        val parsed = locales.associateWith { lang ->
            val file = File(baseDir, "$lang.properties")
            assertTrue(file.exists(), "Missing locale file: ${file.path}")
            Utf8Properties.parseStrict(file.readText(Charsets.UTF_8))
        }
        val enKeys = parsed["en"]!!.keys.filter { it.startsWith("aviation.") }.toSet()
        assertTrue(enKeys.size >= 120, "Expected >= 120 aviation keys, found ${enKeys.size}")
        for (lang in locales) {
            val langKeys = parsed[lang]!!.keys.filter { it.startsWith("aviation.") }.toSet()
            assertEquals(enKeys, langKeys, "Aviation i18n mismatch for locale $lang")
        }
    }

    @Test
    fun rendersCollectionAndPassportAcrossPhoneDesktopAndLargeText() {
        val state = sampleState()
        val dreamliner = state.families.first { it.family == "787" }
        val b788Entry = state.catalogByIcao["B788"]!!
        val b788Record = state.aircraftRecordsByIcao["B788"]!!
        val concordeEntry = state.catalogByIcao["CONC"]!!

        renderScene("collection-phone-390x844", 390, 844, 1f, enStrings) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlightsModeBar(FlightsMode.COLLECTION, onSelect = {})
                AircraftCollectionSection(state, onOpenAircraft = {})
            }
        }.use { ctx ->
            assertNotNull(ctx.findByTag("flights-mode-bar"))
            assertNotNull(ctx.findByTag("aircraft-collection-section"))
            assertNotNull(ctx.findByTag("aircraft-card-B788"))
        }

        renderScene("collection-desktop-1280x800", 1280, 800, 1f, enStrings) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                FlightsModeBar(FlightsMode.COLLECTION, onSelect = {})
                AircraftCollectionSection(state, onOpenAircraft = {})
            }
        }.use { ctx ->
            assertNotNull(ctx.findByTag("aircraft-card-A388"))
        }

        renderScene("collection-airports-390x844", 390, 844, 1f, plStrings) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AirportCollectionSection(state, onOpenAirport = {})
            }
        }.use { ctx ->
            assertNotNull(ctx.findByTag("airport-collection-section"))
            assertNotNull(ctx.findByTag("rarest-airport-card-INN"))
        }

        renderScene("passport-b788-phone-390x844", 390, 844, 1f, enStrings) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AircraftPassportHeroArt("B788", b788Entry.tier, collected = true, isLegacy = false, modifier = Modifier.fillMaxWidth().height(190.dp))
                AircraftPassportPersonalSection(b788Record, state.airportsByIata, onOpenAirport = {})
                AircraftPassportFamilySection(dreamliner, "B788", onOpenAircraft = {})
                AircraftPassportSpecsSection(b788Entry)
            }
        }.use { ctx ->
            assertNotNull(ctx.findByTag("aircraft-passport-personal"))
            assertNotNull(ctx.findByTag("aircraft-passport-family"))
            assertNotNull(ctx.findByTag("aircraft-passport-specs"))
        }

        renderScene("passport-concorde-missing-360x740-200pct", 360, 740, 2.0f, enStrings) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AircraftPassportHeroArt("CONC", concordeEntry.tier, collected = false, isLegacy = true, modifier = Modifier.fillMaxWidth().height(190.dp))
                AircraftPassportPersonalSection(null, state.airportsByIata, onOpenAirport = {})
                AircraftPassportSpecsSection(concordeEntry)
            }
        }.use { ctx ->
            assertNotNull(ctx.findByTag("aircraft-passport-personal"))
        }
    }

    private class SceneCtx(private val scene: ImageComposeScene, private val roots: List<SemanticsNode>) : AutoCloseable {
        fun findByTag(tag: String): SemanticsNode? {
            val stack = ArrayDeque(roots)
            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) return node
                stack.addAll(node.children)
            }
            return null
        }
        override fun close() = scene.close()
    }

    private fun renderScene(
        name: String,
        width: Int,
        height: Int,
        fontScale: Float,
        strings: UiStrings,
        content: @androidx.compose.runtime.Composable () -> Unit,
    ): SceneCtx {
        val scene = ImageComposeScene(width = width, height = height, density = Density(1f, fontScale)) {
            CompositionLocalProvider(LocalUiStrings provides strings) {
                TripventoryTheme {
                    androidx.compose.material3.Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        content()
                    }
                }
            }
        }
        val image = scene.render(nanoTime = 1_000_000_000L)
        if (renderDir != null) {
            val data = image.encodeToData(EncodedImageFormat.PNG) ?: error("Failed to encode $name")
            File(renderDir, "$name.png").writeBytes(data.bytes)
        }
        return SceneCtx(scene, scene.semanticsOwners.map { it.unmergedRootSemanticsNode })
    }
}
