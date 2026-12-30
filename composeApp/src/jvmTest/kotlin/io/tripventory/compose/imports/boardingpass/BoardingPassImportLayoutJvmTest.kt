package io.tripventory.compose.imports.boardingpass

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.imports.FlightImportHub
import io.tripventory.compose.imports.ocr.BoardingPassAdapter
import io.tripventory.compose.motion.LocalMotionForegroundState
import io.tripventory.compose.motion.MotionForegroundState
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.bcbp.PassFields
import io.tripventory.shared.domain.bcbp.PassengerHint
import org.jetbrains.skia.EncodedImageFormat
import java.awt.EventQueue
import java.io.File
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Drives the real section with a fake native capture. Set BOARDING_PASS_RENDER_DIR to keep the frames. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class BoardingPassImportLayoutJvmTest {
    @BeforeTest fun register() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    private val airports = listOf(airport("KRK", "Kraków"), airport("WAW", "Warszawa"), airport("LIS", "Lisboa")).associateBy { it.iataCode }

    private val ciEvidenceFrames = setOf(
        "conflict-phone", "ready-phone", "editing-phone",
        "hub-conflict-phone", "hub-ready-phone", "hub-conflict-wide", "hub-ready-wide",
    )

    private inner class Screen(
        adapter: BoardingPassAdapter?, code: String = "en", private val width: Int = 390, height: Int = 2600, font: Float = 1f,
        private val hub: TravelDataApi? = null,
    ) : AutoCloseable {
        val lifecycle = MotionForegroundState(true)
        val strings = UiStrings(UiLanguages.fromTag(code))
        var shown by mutableStateOf(true)
        var csv: String? = null
        var manual = 0
        private var loginGeneration by mutableStateOf(io.tripventory.compose.GoogleLoginGeneration("synthetic-a"))
        var account: String
            get() = loginGeneration.subject
            set(value) { loginGeneration = io.tripventory.compose.GoogleLoginGeneration(value) }
        private var time = 0L
        private val scene = ImageComposeScene(width, height, Density(1f, font)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings, LocalMotionForegroundState provides lifecycle) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                            val expected = loginGeneration
                            val login = remember(expected) { BoardingPassLogin(expected) { loginGeneration === expected } }
                            if (hub != null) FlightImportHub(hub, account, null, airports, null, null, null, null, adapter, login)
                            else if (shown) BoardingPassImportSection(adapter, airports, true, { csv = it }, { manual++ }, login)
                        }
                    }
                }
            }
        }

        init { settle() }
        fun settle() { repeat(5) { time += 120_000_000L; scene.render(time).close() } }
        fun nodes(): List<SemanticsNode> = buildList {
            fun visit(node: SemanticsNode) { add(node); node.children.forEach(::visit) }
            scene.semanticsOwners.forEach { visit(it.unmergedRootSemanticsNode) }
        }
        fun find(tag: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        fun merged(tag: String): SemanticsNode {
            fun search(node: SemanticsNode): SemanticsNode? =
                if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) node else node.children.firstNotNullOfOrNull(::search)
            return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { search(it.rootSemanticsNode) }, tag)
        }
        fun enabled(tag: String) = assertNotNull(find(tag), tag).config.getOrNull(SemanticsProperties.Disabled) == null
        fun tap(tag: String) {
            val node = assertNotNull(find(tag), "Missing $tag")
            assertTrue(enabled(tag), "Disabled $tag")
            assertNotNull(node.config.getOrNull(SemanticsActions.OnClick)?.action, tag)()
            settle()
        }
        fun type(tag: String, text: String) {
            assertNotNull(find(tag)?.config?.getOrNull(SemanticsActions.SetText)?.action, tag)(AnnotatedString(text))
            settle()
        }
        fun year(leg: Int, year: Int) { tap("boarding-pass-leg-$leg-year"); tap("boarding-pass-leg-$leg-year-year-$year") }

        fun check(name: String) {
            val layouts = mutableListOf<TextLayoutResult>()
            nodes().forEach { node ->
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                val clickable = node.config.getOrNull(SemanticsActions.OnClick) != null
                if (clickable) {
                    assertTrue(node.boundsInRoot.left >= 0f && node.boundsInRoot.right <= width, "$name: outside the screen ${node.config}")
                    if (node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("boarding-pass") == true)
                        assertTrue(node.touchBoundsInRoot.height >= 47f, "$name: small target ${node.config}")
                }
            }
            assertTrue(layouts.isNotEmpty(), name)
            // hasVisualOverflow also reports short text that simply does not fill its line, so measure the lines.
            layouts.forEach { text ->
                val clipped = text.didOverflowHeight ||
                    (0 until text.lineCount).any { text.getLineRight(it) - text.getLineLeft(it) > text.size.width + 1f }
                assertFalse(clipped, "$name: clipped ${text.layoutInput.text} at ${text.size}")
            }
            // The existing JVM reports artifact retains a small, explicitly synthetic
            // visual evidence set. Keep the optional local directory for all layout frames.
            val output = System.getenv("BOARDING_PASS_RENDER_DIR")?.takeIf(String::isNotBlank)?.let(::File)
                ?: if (name in ciEvidenceFrames && System.getenv("GITHUB_ACTIONS") == "true") {
                    System.getenv("GITHUB_WORKSPACE")?.takeIf(String::isNotBlank)?.let {
                        File(it, "composeApp/build/reports/tests/boarding-pass-evidence")
                    }
                } else null
            output?.let { dir ->
                scene.render(time).use { image ->
                    dir.apply { mkdirs() }.resolve("$name.png").writeBytes(assertNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes)
                }
            }
        }
        override fun close() = scene.close()
    }

    @Test
    fun nothingIsShownWithoutAnAdapter() = Screen(null).use { screen ->
        assertTrue(screen.nodes().none { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("boarding-pass") == true })
    }

    @Test
    fun conflictingPassIsResolvedConfirmedAndHandedOver() {
        val fake = FakeCapture()
        Screen(fake).use { screen ->
            screen.check("idle-phone")
            screen.tap("boarding-pass-choose")
            screen.check("reading-phone")
            fake.finish(barcode(PassFields("KRK", "WAW", "LO3912", 73), passenger = PassengerHint.MATCH), PassFields("KRK", "LIS", "LO3912"))
            screen.settle()
            screen.check("conflict-phone")
            screen.tap("boarding-pass-passenger")
            assertFalse(screen.enabled("boarding-pass-leg-0-flown"))
            screen.tap("boarding-pass-leg-0-to-printed")
            assertNull(screen.find("boarding-pass-leg-0-to-conflict"))
            screen.year(0, 2025)
            assertNotNull(screen.find("boarding-pass-leg-0-date-resolved"))
            assertFalse(screen.enabled("boarding-pass-continue"))
            screen.tap("boarding-pass-leg-0-flown")
            assertTrue(screen.enabled("boarding-pass-continue"))
            // Leaving the app and coming back keeps the review and its edits.
            screen.lifecycle.update(false); screen.settle(); screen.lifecycle.update(true); screen.settle()
            screen.check("ready-phone")
            screen.tap("boarding-pass-leg-0-flight")
            screen.type("boarding-pass-leg-0-flight-input", "lo 3913")
            assertFalse(screen.enabled("boarding-pass-continue"), "An edit withdraws the confirmation")
            screen.check("editing-phone")
            screen.tap("boarding-pass-leg-0-flight-done")
            screen.tap("boarding-pass-leg-0-flown")
            screen.tap("boarding-pass-continue")
            assertEquals("Date,From,To,Flight_Number\n2025-03-14,KRK,LIS,LO3913\n", screen.csv)
            assertNull(screen.find("boarding-pass-review"))
        }
    }

    @Test
    fun backgroundingStopsReadingAndDisposalForgetsTheReview() {
        val fake = FakeCapture()
        Screen(fake).use { screen ->
            screen.tap("boarding-pass-choose")
            assertTrue(fake.choosePhoto())
            // Both changes land before the next frame, so a plain "is it in front" check would miss them.
            screen.lifecycle.update(false); screen.lifecycle.update(true); screen.settle()
            assertTrue("cancel" in fake.events)
            assertNotNull(screen.find("boarding-pass-error"))
            screen.check("stopped-phone")
            screen.tap("boarding-pass-manual")
            assertEquals(1, screen.manual)
            fake.scan.stopped()
            screen.tap("boarding-pass-choose")
            fake.finish(barcode(PassFields("KRK", "WAW")))
            screen.settle()
            assertNotNull(screen.find("boarding-pass-review"))
            screen.shown = false; screen.settle()
            screen.shown = true; screen.settle()
            assertNull(screen.find("boarding-pass-review"))
            assertNotNull(screen.find("boarding-pass-choose"))
        }
    }

    @Test
    fun changingAPickedDateKeepsThePickerOpen() {
        for (width in listOf(390, 1280)) {
            val fake = FakeCapture()
            Screen(fake, width = width).use { screen ->
                screen.tap("boarding-pass-choose")
                fake.finish(barcode(PassFields("KRK", "WAW", "LO3912", 73)))
                screen.settle()
                val date = "boarding-pass-leg-0-date"
                for (step in listOf("", "-year-2025", "-month-3", "-day-20")) screen.tap(date + step)
                assertNull(screen.find("$date-day-20"), "Picking the day closes the picker")
                for (step in listOf("", "-step-month", "-month-4")) screen.tap(date + step)
                assertNotNull(screen.find("$date-day-21"), "Picker lost at $width")
                screen.tap("$date-day-21")
                screen.tap("boarding-pass-leg-0-flown")
                screen.tap("boarding-pass-passenger")
                screen.tap("boarding-pass-continue")
                assertEquals("Date,From,To,Flight_Number\n2025-04-21,KRK,WAW,LO3912\n", screen.csv)
            }
        }
    }

    @Test
    fun tilesAreSpokenWithTheirValues() {
        val fake = FakeCapture()
        Screen(fake).use { screen ->
            screen.tap("boarding-pass-choose")
            fake.finish(barcode(PassFields("KRK", "QQQ", "LO3912", 73)))
            screen.settle()
            for ((tag, value) in listOf("from" to "KRK", "to" to "QQQ", "flight" to "LO3912")) {
                val tile = screen.merged("boarding-pass-leg-0-$tag").config
                assertNull(tile.getOrNull(SemanticsProperties.ContentDescription), "A description would replace the text")
                assertTrue(tile.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }, tag)
            }
        }
    }

    @Test
    fun importScreenSendsConfirmedRowsToThePreviewOnly() {
        val fake = FakeCapture()
        val calls = mutableListOf<Pair<String, Any?>>()
        Screen(fake, hub = recordingApi(calls)).use { screen ->
            screen.confirmOneFlight(fake)
            assertTrue(calls.isEmpty(), "Nothing leaves the device before the user continues: $calls")
            screen.tap("boarding-pass-continue")
            assertEquals(listOf<Pair<String, Any?>>("previewFlightCsv" to "Date,From,To,Flight_Number\n2025-03-14,KRK,WAW,LO3912\n"), calls)
            assertNotNull(screen.find("boarding-pass-choose"))
        }
    }

    @Test
    fun syntheticConflictAndConfirmedReviewInsideImportHub() {
        for ((name, width) in listOf("phone" to 390, "wide" to 1280)) {
            val fake = FakeCapture()
            val calls = mutableListOf<Pair<String, Any?>>()
            // Full-content JVM scenes: inspect the real import hub and review
            // together, without claiming native device or normal Web viewport proof.
            Screen(fake, width = width, hub = recordingApi(calls)).use { screen ->
                screen.tap("boarding-pass-choose")
                fake.finish(barcode(PassFields("KRK", "WAW", "LO3912", 73), passenger = PassengerHint.MATCH),
                    PassFields("KRK", "LIS", "LO3912"))
                screen.settle()
                assertNotNull(screen.find("boarding-pass-review"))
                assertNotNull(screen.find("boarding-pass-leg-0-to-conflict"))
                assertFalse(screen.enabled("boarding-pass-continue"))
                assertTrue(calls.isEmpty())
                screen.check("hub-conflict-$name")
                screen.tap("boarding-pass-passenger")
                screen.tap("boarding-pass-leg-0-to-printed")
                screen.year(0, 2025)
                screen.tap("boarding-pass-leg-0-flown")
                assertTrue(screen.enabled("boarding-pass-continue"))
                assertNull(screen.find("boarding-pass-leg-0-to-conflict"))
                assertTrue(calls.isEmpty(), "Visual proof must not send anything")
                screen.check("hub-ready-$name")
            }
        }
    }

    // Keep login changes, disposal and manual frames on the same thread as desktop text field callbacks.
    @Test
    fun accountSwitchOnTheImportScreenDropsReviewAndCapture() = EventQueue.invokeAndWait {
        val fake = FakeCapture()
        val calls = mutableListOf<Pair<String, Any?>>()
        Screen(fake, hub = recordingApi(calls)).use { screen ->
            screen.confirmOneFlight(fake)
            screen.account = "synthetic-b"; screen.settle()
            assertNull(screen.find("boarding-pass-review"))
            screen.tap("boarding-pass-choose")
            assertTrue(fake.choosePhoto())
            screen.account = "synthetic-a"; screen.settle()
            assertEquals("cancel", fake.events.last())
            fake.scan.stopped(); screen.settle()
            assertNull(screen.find("boarding-pass-review"))
            assertNotNull(screen.find("boarding-pass-choose"))
            assertTrue(calls.isEmpty(), "$calls")
        }
    }

    @Test
    fun sameSubjectNewLoginRejectsOldConfirmationAndLateNativeResultBeforeDisposal() = EventQueue.invokeAndWait {
        val fake = FakeCapture()
        val calls = mutableListOf<Pair<String, Any?>>()
        Screen(fake, hub = recordingApi(calls)).use { screen ->
            screen.confirmOneFlight(fake)
            val oldContinue = assertNotNull(screen.find("boarding-pass-continue")?.config
                ?.getOrNull(SemanticsActions.OnClick)?.action)
            // Change the real generation before another frame, while the old UI action still exists.
            screen.account = screen.account
            oldContinue()
            screen.settle()
            assertTrue(calls.isEmpty())
            assertNull(screen.find("boarding-pass-review"))
            screen.tap("boarding-pass-choose")
            assertTrue(fake.choosePhoto())
            assertTrue(fake.decodeBarcode(barcode(PassFields("KRK", "WAW", "LO3912", 73))))
            screen.account = screen.account
            fake.scan.stopped()
            screen.settle()
            assertTrue("release" in fake.events)
            assertNull(screen.find("boarding-pass-review"))
            assertTrue(calls.isEmpty())
        }
    }

    private fun Screen.confirmOneFlight(fake: FakeCapture) {
        tap("boarding-pass-choose")
        fake.finish(barcode(PassFields("KRK", "WAW", "LO3912", 73)))
        settle()
        year(0, 2025)
        tap("boarding-pass-leg-0-flown")
        tap("boarding-pass-passenger")
        assertTrue(enabled("boarding-pass-continue"))
    }

    /** Records every call and fails it, as an offline server would. */
    private fun recordingApi(calls: MutableList<Pair<String, Any?>>): TravelDataApi =
        Proxy.newProxyInstance(TravelDataApi::class.java.classLoader, arrayOf(TravelDataApi::class.java)) { proxy, method, args ->
            when (method.name) {
                "equals" -> proxy === args?.singleOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "RecordingApi"
                else -> { calls += method.name to args?.firstOrNull(); throw IllegalStateException("SYNTH offline") }
            }
        } as TravelDataApi

    @Test
    fun severalFlightsFitNarrowWideAndDoubleText() {
        for (code in UiLanguages.supported.map { it.code }) {
            for ((name, width, font) in listOf(Triple("phone", 360, 1f), Triple("large-text", 360, 2f), Triple("wide", 1280, 1f))) {
                val fake = FakeCapture()
                Screen(fake, code, width, if (font > 1f) 7000 else 3200, font).use { screen ->
                    screen.check("idle-$name-$code")
                    screen.tap("boarding-pass-choose")
                    fake.finish(barcode(
                        PassFields("KRK", "WAW", "LO3912", 365), PassFields("WAW", "QQQ", null, 1), PassFields("KRK", "WAW", "LO3912", 365),
                        PassFields("LIS", null, "TP123", 366), passenger = PassengerHint.OTHER_NAME,
                    ))
                    screen.settle()
                    screen.year(0, 2024)
                    screen.tap("boarding-pass-leg-1-suggested")
                    screen.year(2, 2024)
                    screen.year(3, 2023)
                    for (tag in listOf("leg-1-to-unknown", "leg-2-duplicate", "leg-2-order", "leg-3-day-invalid")) assertNotNull(screen.find("boarding-pass-$tag"), tag)
                    assertNotNull(screen.find("boarding-pass-leg-1-date-resolved"))
                    screen.check("several-$name-$code")
                }
            }
        }
    }
}

private fun airport(code: String, city: String) =
    AirportSnapshotEntryDto(geoEntityId = "synthetic-$code", iataCode = code, name = city, cityName = city, lifecycleStatus = "ACTIVE")
