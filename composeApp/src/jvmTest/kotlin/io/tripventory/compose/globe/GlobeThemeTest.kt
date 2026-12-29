package io.tripventory.compose.globe

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.flight.journey.shortKey
import io.tripventory.compose.map.flightRouteGlobeScene
import io.tripventory.compose.wrapped.film.TravelFilmFixture
import io.tripventory.compose.wrapped.film.flag
import io.tripventory.compose.wrapped.film.style
import io.tripventory.shared.domain.wrapped.TravelFilmTheme
import io.tripventory.shared.flight.FlightRouteInput
import io.tripventory.shared.flight.FlightRouteMapBuilder
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlobeThemeTest {
    private val themes = GlobeStyle.entries.filter { it.theme != null }
    private val phone = GlobeFrames.viewport(390, 560, 1f)

    private fun contrast(a: Color, b: Color): Float {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + 0.05f) / (dark + 0.05f)
    }

    /** Average brightness of the middle of the picture. */
    private fun Image.middle(): Double {
        val pixels = Bitmap.makeFromImage(this)
        var sum = 0.0
        var n = 0
        for (x in width / 3 until width * 2 / 3 step 3) for (y in height / 3 until height * 2 / 3 step 3) { sum += Color(pixels.getColor(x, y)).luminance(); n++ }
        return sum / n
    }

    @Test
    fun wordsCanBeReadOnEverySky() {
        for (style in themes) {
            val palette = style.palette
            val sky = palette.sky ?: listOf(palette.space)
            // Words stand in the upper half; the horizon covers the rest.
            val upper = if (sky.size == 1) sky else listOf(sky.first(), lerp(sky[0], sky[1], 0.5f), sky[1])
            for (at in upper) for (type in listOf(palette.type, palette.quietType) + palette.tints) assertTrue(contrast(type, at) >= 3.0f, "$style $type on $at: ${contrast(type, at)}")
            for (at in upper) for (type in listOf(palette.type, palette.quietType)) assertTrue(contrast(type, at) >= 4.5f, "$style $type on $at: ${contrast(type, at)}")
        }
    }

    @Test
    fun everyThemeKeepsItsLightWhereverTheCameraLooks() {
        val short = GlobeFrames.journey(GlobeFrames.KRK, GlobeFrames.CDG, 0.45, sun = GlobeFrames.sun("2025-01-15T00:30:00Z"))
        val far = GlobeFrames.journey(GlobeFrames.AKL, GlobeFrames.LAX, 0.35, sun = GlobeFrames.sun("2025-01-15T00:30:00Z"))
        for (scene in listOf(short, far)) {
            val light = themes.associateWith { GlobeFrames.render(scene, GlobeFrames.fitted(scene, phone), phone, style = it).middle() }
            assertTrue(light.getValue(GlobeStyle.DAY) > 2 * light.getValue(GlobeStyle.NIGHT), "$light")
        }
    }

    @Test
    fun aThemeIgnoresTheHourAndTheOtherStylesDoNot() {
        fun picture(style: GlobeStyle, at: String): List<Byte> {
            val scene = GlobeScene(subsolarPoint = GlobeFrames.sun(at))
            return checkNotNull(GlobeFrames.render(scene, GlobeCameraPose(GlobeVector.of(50.0, 10.0), 1.0), GlobeFrames.viewport(120, 120, 1f), style = style).peekPixels()).buffer.bytes.toList()
        }
        for (style in GlobeStyle.entries) assertEquals(style.theme != null, picture(style, "2025-06-15T11:30:00Z") == picture(style, "2025-06-15T23:30:00Z"), "$style")
    }

    @Test
    fun everyFilmThemeIsAlsoAStyleOfTheFlightGlobes() {
        assertEquals(themes.toSet(), TravelFilmTheme.entries.map { it.style }.toSet())
        for (language in listOf("en", "pl", "de", "fr", "es", "pt", "it")) {
            val names = GlobeStyle.entries.map { UiStrings(UiLanguages.fromTag(language)).text(it.shortKey()) }
            assertEquals(names.size, names.filter { it.isNotBlank() && "flight_journey" !in it }.distinct().size, "$language $names")
        }
    }

    @Test
    fun flagsBelongToTheirAirports() {
        val ends = mapOf("KRK" to GlobeFrames.KRK, "CDG" to GlobeFrames.CDG)
        val map = FlightRouteMapBuilder.build(listOf(FlightRouteInput("COMPLETED", "KRK", "CDG")), coordinateOf = ends::get)
        val poland = assertNotNull(TravelFilmFixture.KRK.flag())
        assertEquals(listOf(poland, null), flightRouteGlobeScene(map) { if (it == "KRK") poland else null }.markers.map { it.flag })
        assertTrue(flightRouteGlobeScene(map).markers.all { it.flag == null }, "Nobody asked for flags")
        assertNull(GlobeFlag.of(null, null, null))
        assertEquals("KOSOVO", GlobeFlag.of(null, "KOSOVO", null)?.artwork, "A country without an emoji has its own artwork")
    }

    /** Stills for a person to look at. */
    @Test
    fun themeGallery() {
        if (System.getenv("TRIPVENTORY_GLOBE_FRAMES").isNullOrBlank()) return
        val phone = GlobeFrames.viewport(390, 700, 1.5f, top = 72, bottom = 84)
        val short = GlobeFrames.journey(GlobeFrames.KRK, GlobeFrames.CDG, 0.45, GlobeRouteKind.LIVE, GlobeFrames.sun("2025-06-15T09:20:00Z"), labels = "KRK" to "CDG").let { scene ->
            scene.copy(markers = listOf(scene.markers[0].copy(flag = TravelFilmFixture.KRK.flag()), scene.markers[1].copy(flag = GlobeFlag("\uD83C\uDDEB\uD83C\uDDF7", null))))
        }
        val atlantic = GlobeFrames.journey(GlobeFrames.LHR, GlobeFrames.JFK, 0.5, labels = "LHR" to "JFK")
        for (style in themes) for ((name, scene) in listOf("live" to short, "path" to atlantic))
            GlobeFrames.save(GlobeFrames.render(scene, GlobeFrames.fitted(scene, phone), phone, 1.5f, style = style), "theme-${style.name.lowercase()}-$name")
        GlobeFrames.save(GlobeFrames.render(short, GlobeFrames.fitted(short, phone), phone, 1.5f, shaders = false, style = GlobeStyle.DAY), "theme-day-live-old-device")
    }

    @Test
    fun aNewDeviceKnowsTheFlagsOfAllIsoCountries() {
        for (alpha2 in java.util.Locale.getISOCountries()) {
            val expected = alpha2.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
            assertEquals(expected, isoFlagEmoji(java.util.Locale.of("", alpha2).isO3Country), alpha2)
        }
        val bundled = mapOf("POL" to "Poland", "KOSOVO" to "Kosovo")
        assertEquals(mapOf("Poland" to GlobeFlag.of(isoFlagEmoji("POL"), "POL", null), "Kosovo" to GlobeFlag.of(null, "KOSOVO", null)),
            globeFlags(setOf("Poland", "Kosovo", "Nowhere"), emptyList(), bundled))
    }
}
