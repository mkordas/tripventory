package io.tripventory.compose.aircraft

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.motion.LocalMotionAppInForeground
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.flight.FleetEntry
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class AircraftUiTest {
    @BeforeTest fun setup() = registerSkikoComposeImplementation()
    @AfterTest fun cleanup() = clearSkikoComposeImplementation()

    private val studio = AircraftGallery.studio
    private val strings = UiStrings(UiLanguages.fromTag("pl"))
    private var now = 0L

    private fun SemanticsNode.tree(): Sequence<SemanticsNode> = sequenceOf(this) + children.asSequence().flatMap { it.tree() }
    private fun ImageComposeScene.nodes() = semanticsOwners.flatMap { it.unmergedRootSemanticsNode.tree().toList() }
    private fun ImageComposeScene.tag(tag: String) = nodes().filter { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
    private fun ImageComposeScene.run(frames: Int): Image {
        repeat(frames) { render(now).close(); now += 16_000_000L; Thread.sleep(6) }
        return render(now)
    }
    /** Lets background drawing finish. */
    private fun ImageComposeScene.settle(): Image { run(40).close(); Thread.sleep(150); return run(30) }
    private fun save(image: Image, name: String) {
        val file = File("build/aircraft-gallery/$name.png").apply { parentFile.mkdirs() }
        file.writeBytes(checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes)
    }
    private fun pixels(image: Image) = Bitmap.makeFromImage(image).let { b -> IntArray(b.width * b.height) { b.getColor(it % b.width, it / b.width) } }

    private fun flight(type: String?, carrier: String?, number: String = "") = SavedFlightOption("synthetic", number, "", "COMPLETED", departureZone = "UTC", arrivalZone = "UTC",
        scheduledDepartureLocal = "2025-05-01T10:00", aircraftTypeCode = type, carrierCode = carrier)

    private fun scene(width: Int, height: Int, foreground: () -> Boolean = { true }, content: @androidx.compose.runtime.Composable () -> Unit) =
        ImageComposeScene(width * 2, height * 2, Density(2f)) {
            TripventoryTheme { CompositionLocalProvider(LocalMotionAppInForeground provides foreground()) { androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Box(Modifier.padding(16.dp)) { content() } } } }
        }

    @Test
    fun theAircraftOfAFlightTurnsWithTheFingerAndComesBack() {
        val scene = scene(390, 330) { FlightAircraftPortrait(flight("B788", "LO"), strings) }
        try {
            val rest = scene.settle()
            save(rest, "ui-portrait")
            val stage = scene.tag("flight-aircraft-stage").single()
            val text = stage.config.getOrNull(SemanticsProperties.ContentDescription)?.single().orEmpty()
            assertTrue("LOT" in text && "787" in text, text)
            assertEquals(2, stage.config.getOrNull(SemanticsActions.CustomActions)?.size, "Turning works without a drag")
            val box = stage.boundsInRoot
            assertTrue(box.width >= 48 && box.height >= 48)
            scene.sendPointerEvent(PointerEventType.Press, box.center)
            for (i in 1..12) { scene.sendPointerEvent(PointerEventType.Move, box.center + Offset(i * 18f, 0f)); scene.run(1).close() }
            val turned = scene.run(20)
            save(turned, "ui-portrait-turned")
            assertFalse(pixels(rest).contentEquals(pixels(turned)), "The drag did nothing")
            scene.sendPointerEvent(PointerEventType.Release, box.center + Offset(216f, 0f))
            scene.run(160).close()
            assertContentEquals(pixels(rest), pixels(scene.settle()), "It does not return to its first pose")
        } finally { scene.close() }
    }

    @Test
    fun anUnknownTypeShowsTheTailAloneAndNothingKnownShowsNothing() {
        val scene = scene(390, 330) { FlightAircraftPortrait(flight("DEMO-AIRCRAFT", "LO"), strings) }
        try {
            save(scene.settle(), "ui-portrait-unknown")
            val texts = scene.nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { t -> t.text } }
            assertTrue(strings.text(UiTextAviation.AIRCRAFT_NOTE_TYPE) in texts, "$texts")
        } finally { scene.close() }
        val empty = scene(390, 330) { FlightAircraftPortrait(flight(null, null), strings) }
        try { empty.settle().close(); assertTrue(empty.tag("flight-aircraft-portrait").isEmpty()) } finally { empty.close() }
    }

    @Test
    fun openingAndClosingAFlightManyTimesKeepsNothingAlive() {
        var open by mutableStateOf(true)
        val scene = scene(390, 330) { if (open) FlightAircraftPortrait(flight("A388", "EK"), strings) }
        try {
            scene.settle().close()
            val before = studio.bytes
            repeat(12) { open = false; scene.run(3).close(); open = true; scene.run(6).close() }
            open = false
            scene.settle().close()
            assertTrue(scene.tag("flight-aircraft-stage").isEmpty())
            assertTrue(studio.bytes <= before, "Shared parts grew from $before to ${studio.bytes}")
            assertFalse(scene.hasInvalidations(), "A closed profile still asks for frames")
        } finally { scene.close() }
    }

    @Test
    fun cardsDrawOnlyWhatIsVisibleOnceAndThenRest() {
        AircraftThumbnails.clear()
        val types = studio.catalogue.types.all.filter { it.operators.isNotEmpty() }.take(60)
        val shelf = AircraftShelf.build(studio, types.map { FleetEntry(it.icao, it.icao, null, 1, emptyList()) }, emptyList())
        assertEquals(60, shelf.looks.size)
        var y = 0
        lateinit var scroll: androidx.compose.foundation.ScrollState
        val scene = scene(390, 800) {
            scroll = rememberScrollState()
            Column(Modifier.verticalScroll(scroll)) { for (look in shelf.looks.values) AircraftCardLayout(studio, look, strings) { androidx.compose.material3.Text(look.description(strings)) } }
        }
        try {
            val before = AircraftThumbnails.drawn
            save(scene.settle(), "ui-cards")
            val first = AircraftThumbnails.drawn - before
            assertTrue(first in 2..8, "$first pictures for the first screen")
            assertFalse(scene.hasInvalidations(), "Resting cards still ask for frames")
            // A fast scroll through everything draws far from everything, and the last screen is complete.
            while (y < scroll.maxValue) { y += 1200; kotlinx.coroutines.runBlocking { scroll.scrollTo(y) }; scene.run(1).close() }
            scene.settle().close()
            val all = AircraftThumbnails.drawn - before
            assertTrue(all < 60, "$all")
            assertTrue(AircraftThumbnails.bytes <= AircraftThumbnails.LIMIT_BYTES)
            kotlinx.coroutines.runBlocking { scroll.scrollTo(0) }
            scene.settle().close()
            assertTrue(AircraftThumbnails.drawn - before - all <= first, "The first screen may be drawn again only when it was forgotten")
        } finally { scene.close() }
    }

    @Test
    fun airlinesAreListedByFlightsWithTheirAircraft() {
        fun flown(type: String, airline: String, day: Int) = AircraftFlight(studio.resolver.type(type), airline, "2025-01-0$day")
        val flights = listOf(flown("A388", "emirates", 1), flown("B738", "ryanair", 2), flown("B738", "ryanair", 3), flown("A21N", "wizz-air", 4), flown("B788", "lot-polish-airlines", 5), flown("E195", "lot-polish-airlines", 6), flown("E195", "lot-polish-airlines", 7))
        val shelf = AircraftShelf.build(studio, emptyList(), flights)
        assertEquals(listOf("lot-polish-airlines", "ryanair", "emirates", "wizz-air"), shelf.airlines.map { it.slug })
        assertEquals("E195", shelf.airlines[0].look.type?.icao)
        val phone = scene(390, 900) { PersonalAirlinesShelf(studio, shelf.airlines, strings) }
        try { save(phone.settle(), "ui-airlines"); assertEquals(1, phone.tag("airline-card-ryanair").size) } finally { phone.close() }
        val wide = scene(760, 640) { PersonalAirlinesShelf(studio, shelf.airlines, strings) }
        try { save(wide.settle(), "ui-airlines-wide") } finally { wide.close() }
    }
}
