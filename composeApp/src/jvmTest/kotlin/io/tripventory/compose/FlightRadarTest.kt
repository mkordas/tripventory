package io.tripventory.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.*
import io.tripventory.compose.globe.*
import io.tripventory.shared.flight.*
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.SavedFlightOption
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Instant

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FlightRadarTest {
    @BeforeTest fun start() = registerSkikoComposeImplementation()
    @AfterTest fun stop() = clearSkikoComposeImplementation()

    @Test fun measuredFixExpiresAndPredictionsRemainSeparate() {
        val now = 2000000L
        val fix = RadarPositionDto(46.0, 3.0, now, 89.0)
        val active = RadarLegDto("ZZ101", "BIO", "MXP", now - 60_000, status = "DEPARTED", position = fix)
        val next = RadarLegDto("ZZ102", "MXP", "KRK", now + 60_000, status = "SCHEDULED")
        val coords = mapOf("BIO" to GeoCoordinate(43.3, -2.91), "MXP" to GeoCoordinate(45.63, 8.73),
            "KRK" to GeoCoordinate(50.07, 19.78))
        val map = FlightRouteMapBuilder.build(listOf(active, next).map { FlightRouteInput("PLANNED", it.from, it.to) }) { coords[it] }
        assertNull(currentRadarLeg(listOf(active), now - 1))
        assertNull(currentRadarLeg(listOf(active), now + 300000))
        assertNull(currentRadarLeg(listOf(active.copy(status = "ARRIVED")), now))
        assertNull(currentRadarLeg(listOf(active, active), now))
        val own = "KRK" to "LIS"
        assertEquals(listOf("MXP", "KRK", "LIS"), radarAhead(listOf(next, active.copy(position = null)), own, now + 900000, now))
        assertEquals(listOf("MXP", "KRK"), radarAhead(listOf(next.copy(status = null, stand = now + 100000)), own, now - 1, now))
        assertEquals(listOf("MXP"), radarAhead(listOf(next.copy(from = "WAW"), active), own, now + 900000, now))
        val current = currentRadarLeg(listOf(next, active), now + 299999)
        assertEquals(active, current)
        val scene = radarGlobeScene(map, "MXP" to "KRK", current, "A20N", null)
        assertEquals(GlobeVector.of(46.0, 3.0), scene.aircraft?.position)
        assertEquals(89.0, scene.aircraft?.headingDegrees)
        assertEquals(3, scene.markers.size)
        val ahead = scene.routes.single { it.kind == GlobeRouteKind.REMAINING }
        assertTrue(GlobeVector.angle(ahead.points.first(), scene.aircraft!!.position) < 0.00001)
        assertTrue(GlobeVector.angle(ahead.points.last(), GlobeVector.of(coords.getValue("MXP"))) < 0.00001)
        assertFalse(scene.routes.any { it.kind == GlobeRouteKind.RECORDED || it.kind == GlobeRouteKind.LIVE })
        val missing = radarGlobeScene(map, "BIO" to "MXP", null, null, null)
        assertNull(missing.aircraft)
        assertEquals(2, missing.routes.size)
    }

    @Test fun openSelectAndCollapse() {
        kotlinx.coroutines.runBlocking { GlobeGeography.ensureLoaded() }
        for ((width, locale) in listOf(390 to "pl", 360 to "pl", 412 to "de", 1024 to "en", 320 to "pl")) {
            val now = Clock.System.now().toEpochMilliseconds()
            val out = now + 5400000
            val flight = SavedFlightOption("test", "ZZ102", "MXP → KRK", "PLANNED",
                departureZone = "Europe/Rome", arrivalZone = "Europe/Warsaw", originIata = "MXP",
                destinationIata = "KRK", scheduledDepartureInstant = Instant.fromEpochMilliseconds(out).toString(),
                aircraftTypeCode = "A20N")
            val past = flight.copy(id = "past", status = "COMPLETED", actualAircraftRegistration = "SYN-TH",
                scheduledDepartureLocal = "2024-01-02T09:00", routeLabel = "KRK > MXP")
            val session = FlightPulseSession(listOf(flight, past))
            val stand = out - (if (width == 320) 25 else 54) * 60000L
            val older = listOf("LIS" to "MAD", "MAD" to "CDG", "CDG" to "BIO").mapIndexed { i, (from, to) ->
                RadarLegDto("ZZ${98+i}", from, to, now - (4-i)*7200000L, stand = now - (4-i)*7200000L + 5400000, status = "ARRIVED")
            }
            val active = RadarLegDto("ZZ101", "BIO", "MXP", now - 1200000L, stand = stand, status = "DEPARTED",
                position = RadarPositionDto(44.75, 2.6, now - 20000L, 78.0))
            val data = FlightDetailTimesDto(registration = "SYN-TH", aircraftModel = "A320neo",
                receivedAtUtc = Instant.fromEpochMilliseconds(now).toString(),
                rotations = listOf(PulseRotationDto("ZZ101", "BIO", "MXP", "SYN-TH", stand, stand, stand, stand)),
                radar = AircraftRadarDto("AERODATABOX", now, legs = older + active, inbound = true, turnLow = 30, turnTypical = 35, turnHigh = 40))
            session.record(flight, data)
            fun airport(code: String, city: String, lat: Double, lon: Double) = AirportSnapshotEntryDto(
                code, code, name = city, cityName = city, latitude = lat, longitude = lon,
                timeZoneId = "Europe/Rome", lifecycleStatus = "ACTIVE")
            val airports = listOf(airport("LIS", "Lisboa", 38.77, -9.13), airport("MAD", "Madrid", 40.47, -3.56),
                airport("CDG", "Paris", 49.01, 2.55), airport("BIO", "Bilbao", 43.30, -2.91),
                airport("MXP", "Milano", 45.63, 8.73), airport("KRK", "Kraków", 50.07, 19.78)).associateBy { it.iataCode }
            val density = Density(1f, if (width == 320) 2f else 1f)
            val strings = UiStrings(UiLanguages.fromTag(locale))
            var expanded by mutableStateOf(false)
            val scene = ImageComposeScene(width, if (width == 320) 3150 else if (width == 1024) 1100 else 1570, density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalPulseSession provides session, LocalUiStrings provides strings, LocalDensity provides density) {
                        Surface(Modifier.fillMaxSize()) {
                            Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
                                PulseRotation(flight, airports, strings, expanded, { expanded = it }, null)
                            }
                        }
                    }
                }
            }
            try {
                var t = 0L
                fun render(state: String) {
                    repeat(5) { t += 16666667; scene.render(t).close() }
                    val dir = System.getenv("TRIPVENTORY_RADAR_STILLS")?.let(::File) ?: return
                    dir.mkdirs()
                    scene.render(t).use {
                        File(dir, "$width-$state.png").writeBytes(checkNotNull(it.encodeToData(EncodedImageFormat.PNG)).bytes)
                    }
                }
                fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }
                fun nodes() = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.all() }
                fun click(tag: String) {
                    val node = nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                    assertTrue(node.config[SemanticsActions.OnClick].action!!.invoke())
                }
                render("closed")
                assertTrue(nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text)?.any {
                    it.text.contains(if (width == 320) "-10 min" else "19 min")
                } == true })
                click("pulse-rotation")
                render("open")
                fun selectedRoutes() = nodes().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }
                    .mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }.filter { it == "radar-own" || it.startsWith("radar-leg-") }
                assertTrue(selectedRoutes() == listOf("radar-leg-0"))
                click("radar-locate")
                render("locate")
                click("radar-zoom-fit")
                click("radar-range-1")
                render("recent")
                assertFalse(nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "radar-leg-2" })
                click("radar-flat")
                render("flat")
                click("flight-map-3d")
                render("globe")
                assertTrue(nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "radar-globe" })
                click("radar-range-3")
                render("three")
                click("radar-own")
                render("selected")
                assertTrue(selectedRoutes() == listOf("radar-own"))
                assertTrue(nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "radar-map-MXP-KRK" })
                click("radar-leg-0")
                render("inbound")
                assertTrue(nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "radar-map-BIO-MXP" })
                click("radar-history")
                render("history")
                assertTrue(nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text)?.any {
                    it.text.contains("ZZ102") && it.text.contains("2024-01-02")
                } == true })
                click("pulse-rotation")
                assertFalse(expanded)
                session.record(flight, data.copy(registration = "SYN-B", assignmentChanged = true, radar = null,
                    rotations = emptyList(), receivedAtUtc = Instant.fromEpochMilliseconds(now + 1).toString()))
                render("swap")
                session.record(flight, data.copy(registration = null, radar = null, rotations = emptyList(),
                    receivedAtUtc = Instant.fromEpochMilliseconds(now + 2).toString()))
                render("waiting")
                session.record(flight, null)
                render("offline")
            } finally { scene.close() }
        }
    }
}
