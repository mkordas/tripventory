package io.tripventory.compose.timelinefilm

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.motion.host.TimelineFilmHost
import io.tripventory.compose.motion.host.TravelFilmFrameSource
import io.tripventory.shared.domain.timeline.TimelineEdits
import io.tripventory.shared.domain.timeline.TimelineFacts
import io.tripventory.shared.domain.timeline.TimelinePlanner
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(androidx.compose.ui.InternalComposeUiApi::class)
class TimelineFramesTest {
    /** The film keeps sea, light and shade from picture to picture. Nobody may see that. */
    @Test fun keptLightLooksLikeFreshLight() = runBlocking {
        registerSkikoComposeImplementation()
        val english = UiLanguages.fromTag("en")
        UiStrings.ensureLoaded(english); TerritoryNames.ensureLoaded(english)
        val atlas = TimelineWorldAtlas.load()
        val facts = TimelineFacts(TimelineFilmHost.read(null), atlas, TimelineEdits())
        val plan = TimelinePlanner.plan(facts)
        val painter = TimelineFilmPainter(TimelineFilmScript(plan, WorldMapData.ensureLoaded(), atlas), TimelineWords(UiStrings(english), TimelinePlaceNames.load(english)), { null },
            TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr, 64), TravelFilmFrameSource.filmFonts(), null)
        fun pixels(draw: (Canvas) -> Unit) = IntArray(FILM_WIDTH * FILM_HEIGHT).also { out -> ImageBitmap(FILM_WIDTH, FILM_HEIGHT).also { draw(Canvas(it)) }.readPixels(out) }
        for (start in listOf(0, 40, 120, 330, 620, 660, 712)) for (n in start until start + 4) {
            val fresh = pixels { painter.draw(it, Size(FILM_WIDTH.toFloat(), FILM_HEIGHT.toFloat()), n) }
            val film = pixels { painter.film(it, n) }
            var worst = 0
            for (i in fresh.indices) for (shift in 0..16 step 8) worst = maxOf(worst, abs((fresh[i] ushr shift and 255) - (film[i] ushr shift and 255)))
            assertTrue(worst <= 2, "Frame $n differs by $worst")
        }
    }
}
