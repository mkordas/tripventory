package io.tripventory.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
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
import kotlinx.coroutines.test.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.foundation.ScrollState
import kotlin.time.Instant

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FlightRadarTest {
    @Test fun terminalBatchHydratesAndRecoversOnExplicitRetry() = runTest {
        val flight = SavedFlightOption("test", "ZZ102", "MXP – KRK", "PLANNED", departureZone = "Europe/Rome", arrivalZone = "Europe/Warsaw")
        val session = FlightPulseSession(listOf(flight), timeSource = testScheduler.timeSource)
        val data = FlightDetailTimesDto(receivedAtUtc = "2030-01-03T18:35:00Z", registration = "SYN-A")
        for (code in listOf(400,404,null)) {
            var calls = 0
            session.monitor {
                calls++
                if (code != null) throw ApiCallException(code, "terminal")
                null
            }
            assertTrue(session.hydrated)
            assertTrue(session.failed(flight.id))
            assertNull(session[flight])
            assertEquals(1,calls)
            val saved = session.saved
            session.retryBatch()
            assertEquals(saved + 1, session.saved)
            session.monitor { PulseBatchDto() }
            assertFalse(session.failed(flight.id))
            session.record(flight,data)
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun delayedFirstFetchAndConfirmedSecondDateStayPending() = runTest {
        val flight = SavedFlightOption("test", "ZZ102", "MXP – KRK", "PLANNED", departureZone = "Europe/Rome", arrivalZone = "Europe/Warsaw")
        for (lag in listOf(14999L,15001L,60000L)) {
            val session = FlightPulseSession(listOf(flight), timeSource = testScheduler.timeSource)
            val action = currentTime
            val fetched = action + 6200
            val data = FlightDetailTimesDto(receivedAtUtc="2030-01-03T18:35:00Z",registration="SYN-A")
            session.manualPending(flight,FlightDetailTimesDto(radarPending=true))
            val loop = launch {
                session.monitor {
                    if (currentTime < fetched) delay(fetched-currentTime)
                    PulseBatchDto(listOf(PulseStateDto(flight.id,flight.rowVersion,preferences=PulsePreferencesDto(enabled=true),
                        reading=data.copy(radarPending=currentTime < fetched+lag))))
                }
            }
            advanceTimeBy(15000); runCurrent()
            assertTrue(session.pending(flight.id))
            assertFalse(session.failed(flight.id))
            if (lag == 60000L) {
                advanceTimeBy(14999)
                assertTrue(session.pending(flight.id))
                advanceTimeBy(1)
                runCurrent()
                assertTrue(session.failed(flight.id))
                loop.cancel()
                continue
            }
            advanceUntilIdle()
            assertTrue(loop.isCompleted)
            assertFalse(session.failed(flight.id))
            assertFalse(session.pending(flight.id))
            assertEquals(data,session[flight]?.detail)
            assertTrue(currentTime-fetched in lag..lag+2000)
            println("Radar action-to-visible-ms=${currentTime-action} fetched-to-visible-ms=${currentTime-fetched} lag=$lag")
        }
    }

    @BeforeTest fun start() = registerSkikoComposeImplementation()
    @AfterTest fun stop() = clearSkikoComposeImplementation()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun batchRestoresWithoutSessionRestart() = runTest {
        val flight = SavedFlightOption("test", "ZZ102", "MXP – KRK", "PLANNED", departureZone = "Europe/Rome", arrivalZone = "Europe/Warsaw")
        val session = FlightPulseSession(listOf(flight), timeSource = testScheduler.timeSource)
        val data = FlightDetailTimesDto(receivedAtUtc = "2030-01-03T18:35:00Z", registration = "SYN-A")
        fun batch(reading: FlightDetailTimesDto) = PulseBatchDto(listOf(PulseStateDto(flight.id, flight.rowVersion,
            preferences = PulsePreferencesDto(enabled = true), monitoringAvailable = true, reading = reading)))
        var requests = 0
        val loop = launch {
            session.monitor(jitter = { 0L }) {
                when (++requests) {
                    1 -> throw ApiCallException(503, "busy").also { it.retryAfterMillis = 3000 }
                    2 -> batch(data)
                    3 -> { delay(12000); error("timeout expected") }
                    4 -> batch(data.copy(receivedAtUtc = "2030-01-03T18:36:00Z", radarPending = true))
                    5, 6 -> { delay(11000); error("timeout expected") }
                    7 -> batch(data.copy(receivedAtUtc = "2030-01-03T18:36:00Z", registration = "SYN-B", assignmentRevision = 1))
                    else -> PulseBatchDto()
                }
            }
        }
        advanceTimeBy(2999); runCurrent()
        assertFalse(session.hydrated)
        assertEquals(1, requests)
        advanceTimeBy(1); runCurrent()
        assertEquals("SYN-A", session[flight]?.registration)
        advanceTimeBy(70000); runCurrent()
        assertTrue(session.hydrated)
        assertEquals("SYN-A", session[flight]?.registration)
        advanceTimeBy(1000); runCurrent()
        assertTrue(session.pending(flight.id))
        advanceTimeBy(15000); runCurrent()
        assertTrue(session.failed(flight.id))
        advanceTimeBy(10000); runCurrent()
        assertEquals("SYN-B", session[flight]?.registration)
        assertFalse(session.failed(flight.id))
        advanceTimeBy(60000); runCurrent()
        assertTrue(loop.isCompleted)
        assertEquals(8, requests)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun cancellationAndRevocationStopReads() = runTest {
        val flight = SavedFlightOption("test", "ZZ102", "MXP – KRK", "PLANNED", departureZone = "Europe/Rome", arrivalZone = "Europe/Warsaw")
        val session = FlightPulseSession(listOf(flight), timeSource = testScheduler.timeSource)
        session.record(flight, FlightDetailTimesDto(receivedAtUtc = "2030-01-03T18:35:00Z", registration = "SYN-A"))
        var calls = 0
        val loop = launch { session.monitor { calls++; throw ApiCallException(503, "busy") } }
        runCurrent()
        loop.cancel()
        advanceUntilIdle()
        assertTrue(loop.isCancelled)
        assertEquals(1, calls)
        assertNotNull(session[flight])
        session.monitor { calls++; throw ApiCallException(403, "revoked") }
        assertNull(session[flight])
        assertEquals(2, calls)
    }

    @Test fun radarClockPreservesMinutesAcrossMidnightAndUnknownZones() {
        val stamp = Instant.parse("2030-01-03T23:42:00Z").toEpochMilliseconds()
        assertEquals(stamp + 60000, nextRadarMinute(stamp, stamp + 8000))
        assertEquals(stamp + 300000, nextRadarMinute(stamp, stamp + 299999))
        assertEquals("2030-01-04 00:42", pulseTime(stamp, "Europe/Warsaw"))
        val dst = Instant.parse("2030-03-31T01:00:00Z").toEpochMilliseconds()
        assertEquals("2030-03-31 01:59", pulseTime(dst - 60000, "Europe/Rome"))
        assertEquals("2030-03-31 03:00", pulseTime(dst, "Europe/Rome"))
        assertEquals("23:42 UTC", pulseTime(stamp, "Unknown/Zone").substringAfter(' '))
    }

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

    @Test fun serverExpiryWithUnchangedObservationRemovesPrivateProjection() {
        val flight = SavedFlightOption("test", "ZZ102", "MXP – KRK", "PLANNED", departureZone = "Europe/Rome", arrivalZone = "Europe/Warsaw")
        val session = FlightPulseSession(listOf(flight))
        val data = FlightDetailTimesDto(segmentVersion = flight.rowVersion, registration = "SYN-TH",
            receivedAtUtc = "2030-01-03T17:34:00Z", assignmentRevision = 3)
        val state = PulseStateDto(flight.id, flight.rowVersion, revision = 4,
            preferences = PulsePreferencesDto(enabled = true), reading = data)
        session.applyState(flight, state)
        session.applyBatchRow(flight, state.copy(reading = null), atRequest = null)
        assertEquals("SYN-TH", session[flight]?.registration)
        session.record(flight, data.copy(assignmentRevision = 1, registration = "SYN-B", receivedAtUtc = "2030-01-03T17:35:00Z"))
        assertEquals("SYN-TH", session[flight]?.registration)
        session.applyState(flight, state.copy(reading = data.copy(registration = null)))
        assertNull(session[flight]?.registration)
        session.applyState(flight, state.copy(reading = null))
        assertNull(session[flight])
    }

    @Test fun pendingCanResolveAtTheSameNumberObservation() {
        val flight = SavedFlightOption("flight", "ZZ102", "MXP – KRK", "PLANNED", departureZone = "Europe/Rome", arrivalZone = "Europe/Warsaw")
        val session = FlightPulseSession(listOf(flight))
        val data = FlightDetailTimesDto(segmentVersion = flight.rowVersion, registration = "SYN-TH",
            receivedAtUtc = "2030-01-03T17:34:00Z", assignmentRevision = 3, radarPending = true)
        val state = PulseStateDto(flight.id, flight.rowVersion, revision = 4,
            preferences = PulsePreferencesDto(enabled = true), reading = data)
        session.applyState(flight, state)
        val before = session[flight]
        assertTrue(session.pending(flight.id))
        val result = data.copy(radarPending = false, radar = AircraftRadarDto("PULSE", 100, emptyList(), false))
        session.applyBatchRow(flight, state.copy(reading = result), before)
        session.applyBatchRow(flight, state, before)
        assertFalse(session.pending(flight.id))
        assertEquals(result, session[flight]?.detail)
        session.record(flight, FlightDetailTimesDto(radarPending = true))
        assertEquals(result, session[flight]?.detail)
        session.applyState(flight, state.copy(reading = null))
        assertTrue(session.failed(flight.id))
        session.applyState(flight, state.copy(revision = 5, preferences = PulsePreferencesDto(), reading = null))
        assertFalse(session.failed(flight.id))
        assertFalse(session.pending(flight.id))
        assertNull(session[flight])
    }

    @Test fun privatePanelsRespectSharingAndPendingCorrection() {
        val flight = SavedFlightOption("flight","ZZ102","MXP – KRK","PLANNED",departureZone="Europe/Rome",
            arrivalZone="Europe/Warsaw",originIata="MXP",destinationIata="KRK")
        val session = FlightPulseSession(listOf(flight)).apply { hydrated = true }
        val context = FlightShareContextDto(ShareableFlightLegDto("flight","ZZ102",originIata="MXP",destinationIata="KRK"),
            personalArrivalConfirmedAt="2030-01-03T17:35:00Z")
        val type = io.tripventory.compose.flight.share.FlightShareApi::class.java
        val share = type.cast(java.lang.reflect.Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "context" -> context
                "equals" -> proxy === args?.firstOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "synthetic"
                else -> error(method.name)
            }
        })
        java.awt.EventQueue.invokeAndWait {
            for (width in listOf(360,1024)) {
                var sharing by mutableStateOf(false)
                var blocked by mutableStateOf(false)
                val scene = ImageComposeScene(width, 1200, Density(1f)) {
                    TripventoryTheme {
                        CompositionLocalProvider(LocalPulseSession provides session) {
                            Column {
                                FlightDetailPanels(flight,emptyMap(),UiStrings(UiLanguages.fromTag("en")),null,null,
                                    share.takeIf { sharing },blocked,false,{})
                            }
                        }
                    }
                }
                try {
                    var t = 0L
                    fun verify() {
                        repeat(6) { t += 16666667; scene.render(t).close() }
                        fun count(node: SemanticsNode, tag: String): Int =
                            (if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) 1 else 0) +
                                node.children.sumOf { count(it,tag) }
                        fun total(tag: String) = scene.semanticsOwners.sumOf { count(it.unmergedRootSemanticsNode,tag) }
                        assertEquals(if (blocked) 0 else 1,total("pulse-rotation"))
                        assertEquals(if (sharing) 1 else 0,total("fly-personal-arrival-card"))
                    }
                    verify()
                    sharing = true
                    verify()
                    blocked = true
                    verify()
                    sharing = false
                    verify()
                } finally { scene.close() }
            }
        }
    }

    @Test fun openSelectAndCollapse() {
        kotlinx.coroutines.runBlocking { assertTrue(GlobeGeography.ensureLoaded().isNotEmpty()) }
        // Keep scene creation, pointer dispatch and disposal on the same UI thread.
        java.awt.EventQueue.invokeAndWait { reviewScenes() }
    }

    private fun reviewScenes() {
        val report = System.getenv("TRIPVENTORY_RADAR_STILLS")?.let(::File)
            ?: File("build/reports/tests/radar").takeIf { System.getenv("CI") == "true" }
        val gallery = mutableListOf<String>()
        for ((width, locale) in listOf(390 to "pl", 360 to "pl", 412 to "de", 1024 to "en", 320 to "pl")) {
            val now = Instant.parse("2030-01-03T17:35:00Z").toEpochMilliseconds()
            var clock by mutableLongStateOf(now)
            val scroll = ScrollState(0)
            val out = now + 3300000
            val flight = SavedFlightOption("test", "ZZ102", "MXP → KRK", "PLANNED",
                departureZone = "Europe/Rome", arrivalZone = "Europe/Warsaw", originIata = "MXP",
                destinationIata = "KRK", scheduledDepartureInstant = Instant.fromEpochMilliseconds(out).toString(),
                aircraftTypeCode = "A20N")
            val past = flight.copy(id = "past", status = "COMPLETED", actualAircraftRegistration = "SYN-TH",
                scheduledDepartureLocal = "2024-01-02T09:00", routeLabel = "KRK – MXP")
            val session = FlightPulseSession(listOf(flight, past, past.copy(id = "duplicate")))
            assertEquals(past.radarEventKey(), past.copy(id = "duplicate").radarEventKey())
            var disconnected by mutableStateOf(false)
            val stand = out - (if (width == 320) 25 else 54) * 60000L
            val older = listOf("LIS" to "MAD", "MAD" to "CDG", "CDG" to "BIO").mapIndexed { i, (from, to) ->
                RadarLegDto("ZZ${98+i}", from, to, now - (4-i)*7200000L, stand = now - (4-i)*7200000L + 5400000, status = "ARRIVED")
            }
            val active = RadarLegDto("ZZ101", "BIO", "MXP", now - 1200000L, stand = stand, status = "DEPARTED",
                position = RadarPositionDto(44.75, 2.6, now - 8000L, 78.0))
            val data = FlightDetailTimesDto(registration = "SYN-TH", aircraftModel = "A320neo",
                assignedAt = now - 60000L, receivedAtUtc = Instant.fromEpochMilliseconds(now - 60000L).toString(),
                rotations = listOf(PulseRotationDto("ZZ101", "BIO", "MXP", "SYN-TH", stand, stand, stand, stand)),
                radar = AircraftRadarDto("AERODATABOX", now, decisionVersion = 1, predecessor = 3, active = 3, legs = older + active, inbound = true, turnLow = 30, turnTypical = 35, turnHigh = 40))
            session.record(flight, data)
            fun airport(code: String, city: String, lat: Double, lon: Double) = AirportSnapshotEntryDto(
                code, code, name = city, cityName = city, latitude = lat, longitude = lon,
                timeZoneId = "Europe/Rome", lifecycleStatus = "ACTIVE")
            val airports = listOf(airport("LIS", "Lisboa", 38.77, -9.13), airport("MAD", "Madrid", 40.47, -3.56),
                airport("CDG", "Paris", 49.01, 2.55), airport("BIO", "Bilbao", 43.30, -2.91),
                airport("MXP", if (width == 320) "Milano Malpensa" else "Milano", 45.63, 8.73), airport("KRK", "Kraków", 50.07, 19.78)).associateBy { it.iataCode }
            val density = Density(1f, if (width == 320) 2f else 1f)
            val strings = UiStrings(UiLanguages.fromTag(locale))
            var expanded by mutableStateOf(false)
            val scene = ImageComposeScene(width, if (width == 320) 940 else if (width == 1024) 1000 else 844, density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalOffline provides disconnected, LocalPulseNow provides { clock }, LocalPulseSession provides session, LocalUiStrings provides strings, LocalDensity provides density) {
                        Surface(Modifier.fillMaxSize()) {
                            Column(Modifier.verticalScroll(scroll).padding(8.dp)) {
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
                    val dir = report ?: return
                    val shots = when (width) {
                        320 -> setOf("closed", "open", "map", "bottom")
                        360 -> setOf("flat", "swap", "uncertain", "no-model", "parked")
                        390 -> setOf("waiting", "offline", "cached", "pending", "error", "unknown", "disputed", "old-fix", "closed", "open", "stale-status", "old", "conflict", "history")
                        412 -> setOf("open")
                        else -> setOf("open")
                    }
                    if (state !in shots) return
                    val folder = File(dir, "jvm/${width}dp/dark/$locale/${density.fontScale}x")
                    folder.mkdirs()
                    scene.render(t).use {
                        assertEquals(width, it.width)
                        assertEquals(when (width) { 320 -> 940; 1024 -> 1000; else -> 844 }, it.height)
                        val png = File(folder, "$state.png")
                        png.writeBytes(checkNotNull(it.encodeToData(EncodedImageFormat.PNG)).bytes)
                        assertTrue(png.length() > 5000)
                        gallery += png.relativeTo(dir).invariantSeparatorsPath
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
                    it.text.replace('\u00a0', ' ').contains(if (width == 320) "10 min" else "19 min")
                } == true })
                click("pulse-rotation")
                render("open")
                fun selectedRoutes() = nodes().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }
                    .mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }.filter { it == "radar-own" || it.startsWith("radar-leg-") }
                assertTrue(selectedRoutes() == listOf("radar-leg-0"))
                if (width == 320) {
                    scroll.dispatchRawDelta(900f)
                    render("map")
                    scroll.dispatchRawDelta(-10000f)
                }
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
                render("expanded-history")
                scroll.dispatchRawDelta(10000f)
                render("history")
                render("bottom")
                scroll.dispatchRawDelta(-10000f)
                assertTrue(nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text)?.any {
                    it.text.contains("ZZ102") && it.text.contains("2024-01-02")
                } == true })
                if (width == 360) {
                    val middle = active.copy(stand = out - 35 * 60000L)
                    val radar = data.radar!!.copy(legs = older + middle, turnLow = 25, turnHigh = 45)
                    fun sample(result: AircraftRadarDto, seconds: Long) {
                        session.record(flight, data.copy(radar = result, rotations = emptyList(),
                            receivedAtUtc = Instant.fromEpochMilliseconds(now - seconds * 1000).toString()))
                    }
                    sample(radar, 45)
                    render("uncertain")
                    sample(radar.copy(turnTypical = null), 40)
                    render("no-model")
                    sample(radar.copy(active = null, legs = older + middle.copy(status = "ARRIVED",
                        stand = now - 120000, position = null)), 30)
                    render("parked")
                }
                if (width == 1024) {
                    fun positionText() = nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == "radar-position" }
                        .config[SemanticsProperties.Text].single().text.replace('\u00a0', ' ')
                    assertFalse(positionText().contains(active.number))
                    val previous = active.copy(departure = now - 86400000L, stand = now - 81000000L,
                        status = "ARRIVED", position = null)
                    session.record(flight, data.copy(receivedAtUtc = Instant.fromEpochMilliseconds(now - 3000).toString(),
                        radar = data.radar!!.copy(legs = listOf(previous, active), predecessor = 1, active = 1)))
                    render("repeat-active")
                    click("radar-leg-1")
                    render("repeat-history")
                    assertTrue(positionText().contains("ZZ101 · BIO – MXP · " + pulseTime(active.departure!!, flight.departureZone)))
                    // Two visits to the same route must keep distinct selection and time.
                    val five = listOf("BIO", "MXP", "BIO", "MXP", "BIO", "MXP").zipWithNext().mapIndexed { i, (from, to) ->
                        val dep = now - (5 - i) * 7200000L
                        RadarLegDto("ZZ101", from, to, dep, stand = dep + 5400000, status = "ARRIVED")
                    }
                    session.record(flight, data.copy(receivedAtUtc = Instant.fromEpochMilliseconds(now - 2000).toString(),
                        radar = data.radar!!.copy(legs = five, predecessor = 4, active = null)))
                    render("five-available")
                    click("radar-range-5")
                    render("five-visible")
                    click("radar-leg-4")
                    render("repeat-pair")
                    assertEquals(listOf("radar-leg-4"), selectedRoutes())
                    val utc = nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == "radar-utc" }
                    assertTrue(utc.config[SemanticsActions.RequestFocus].action!!.invoke())
                    render("zone-focus")
                    scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyDown))
                    scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyUp))
                    render("repeat-pair-utc")
                    assertTrue(nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text)?.any {
                        it.text.replace('\u00a0', ' ').contains("07:35 UTC")
                    } == true })
                    click("radar-range-1")
                    render("one-visible")
                    assertEquals(listOf("radar-leg-0"), selectedRoutes())
                    assertFalse(nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "radar-leg-1" })
                }
                if (width == 390) {
                    disconnected = true
                    session.record(flight, data.copy(receivedAtUtc = Instant.fromEpochMilliseconds(now - 4000).toString(),
                        radar = data.radar!!.copy(historyUntil = now + 52000L)))
                    render("cached")
                    assertTrue(nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "radar-globe" })
                    clock = now + 52000L
                    render("offline-expired")
                    assertFalse(nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "radar-globe" })
                    clock = now
                    disconnected = false
                    session.record(flight, data.copy(radar = data.radar!!.copy(legs = older + active.copy(
                        updated = now, position = active.position!!.copy(reportedAt = now - 300000))),
                        receivedAtUtc = Instant.fromEpochMilliseconds(now - 3000).toString()))
                    render("old-fix")
                }
                val stale = data.copy(receivedAtUtc = Instant.fromEpochMilliseconds(now - 1000).toString(),
                    radar = data.radar!!.copy(inbound = false, reason = "STALE", predecessor = null,
                        legs = older + active.copy(updated = now - 23 * 60000)))
                session.record(flight, stale)
                render("stale-status")
                fun has(tag: String) = nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                assertTrue(has("radar-locate"))
                assertFalse(has("pulse-forecast"))
                clock = now + 292000L
                render("old")
                assertFalse(has("radar-locate"))
                clock = now
                session.record(flight, data.copy(receivedAtUtc = Instant.fromEpochMilliseconds(now).toString(),
                    radar = data.radar!!.copy(reason = "CONFLICT", inbound = false, active = null)))
                render("conflict")
                assertEquals(listOf("radar-own"), selectedRoutes())
                assertFalse(has("radar-locate"))
                click("pulse-rotation")
                assertFalse(expanded)
                clock = now + 2
                session.record(flight, data.copy(registration = "SYN-B", assignmentChanged = true, radar = null,
                    rotations = emptyList(), receivedAtUtc = Instant.fromEpochMilliseconds(now + 1).toString()))
                render("swap")
                session.record(flight, data.copy(registration = null, radar = null, rotations = emptyList(),
                    receivedAtUtc = Instant.fromEpochMilliseconds(now + 2).toString()))
                render("waiting")
                session.record(flight, null)
                disconnected = true
                render("offline")
                disconnected = false
                session.fail(flight.id)
                render("error")
                session.manualPending(flight, FlightDetailTimesDto(radarPending = true))
                render("pending")
                assertTrue(session.pending(flight.id))
                assertTrue(nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text)?.any {
                    it.text == strings.text("flight.radar_pending")
                } == true })
                session.record(flight, data.copy(radar = null, rotations = emptyList()))
                click("pulse-rotation")
                render("unknown")
                assertFalse(has("radar-map-MXP-KRK"))
                session.record(flight, data.copy(radarMatch = "SCHEDULE", receivedAtUtc = Instant.fromEpochMilliseconds(now).toString()))
                render("disputed")
                assertFalse(has("radar-locate"))
            } finally { scene.close() }
        }
        if (report != null) {
            assertEquals(25, gallery.distinct().size)
            File(report, "index.html").writeText(
                """<!doctype html><meta charset="utf-8"><title>Aircraft Radar · Compose JVM</title>
                <style>body{background:#121928;color:white;font:16px system-ui}a{color:#ade}img{max-width:100%}</style>
                <h1>Aircraft Radar · Compose JVM</h1>""" + gallery.joinToString("") {
                    """<figure><a href="$it">$it<br><img src="$it"></a></figure>"""
                }
            )
        }
    }
}
