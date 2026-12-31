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

    @Test fun openSelectAndCollapse() {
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
            val data = FlightDetailTimesDto(registration = "SYN-TH", aircraftModel = "A320neo",
                receivedAtUtc = Instant.fromEpochMilliseconds(now).toString(),
                rotations = listOf(PulseRotationDto("ZZ101", "BIO", "MXP", "SYN-TH", stand, stand, stand, stand)),
                radar = AircraftRadarDto("PULSE", now, inbound = true, turnLow = 30, turnTypical = 35, turnHigh = 40))
            session.record(flight, data)
            fun airport(code: String, city: String, lat: Double, lon: Double) = AirportSnapshotEntryDto(
                code, code, name = city, cityName = city, latitude = lat, longitude = lon,
                timeZoneId = "Europe/Rome", lifecycleStatus = "ACTIVE")
            val airports = listOf(airport("BIO", "Bilbao", 43.30, -2.91),
                airport("MXP", "Milano", 45.63, 8.73), airport("KRK", "Kraków", 50.07, 19.78)).associateBy { it.iataCode }
            val density = Density(1f, if (width == 320) 2f else 1f)
            val strings = UiStrings(UiLanguages.fromTag(locale))
            var expanded by mutableStateOf(false)
            val scene = ImageComposeScene(width, if (width == 320) 2300 else 1024, density) {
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
                    .mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }.filter { it.startsWith("radar-") }
                assertTrue(selectedRoutes() == listOf("radar-leg-0"))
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
