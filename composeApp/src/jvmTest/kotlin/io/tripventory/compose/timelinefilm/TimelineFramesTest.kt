package io.tripventory.compose.timelinefilm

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
import io.tripventory.shared.domain.timeline.TimelineCraft
import io.tripventory.shared.domain.timeline.TimelineEdits
import io.tripventory.shared.domain.timeline.TimelineMode
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(androidx.compose.ui.InternalComposeUiApi::class)
class TimelineFramesTest {
    /** Workers draw frames side by side and in any order, and a preview jumps about. A picture must depend on its number alone. */
    @Test fun aFrameDoesNotKnowWhatWasDrawnBefore() = runBlocking {
        registerSkikoComposeImplementation()
        val english = UiLanguages.fromTag("en")
        UiStrings.ensureLoaded(english); TerritoryNames.ensureLoaded(english)
        val plan = checkNotNull(TimelineFilmHost.plan(TimelineFilmHost.read(null), TimelineEdits()))
        val film = TimelineFilm(plan, TimelineWords(UiStrings(english), TimelinePlaceNames.load(english)), TimelineScenery(TimelineGlobe(WorldMapData.ensureLoaded()), TimelineModels.load()))
        fun painter() = film.painter(TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr, 64), TravelFilmFrameSource.filmFonts(), null)
        fun pixels(draw: (Canvas) -> Unit) = IntArray(FILM_WIDTH * FILM_HEIGHT).also { out -> ImageBitmap(FILM_WIDTH, FILM_HEIGHT).also { draw(Canvas(it)) }.readPixels(out) }
        val used = painter(); val frames = listOf(0, 80, 140, 700, 1_300, plan.finale + 30, plan.end + 40)
        val seen = frames.shuffled(kotlin.random.Random(3)).associateWith { n -> pixels { used.film(it, n) } }
        for (n in frames) {
            assertTrue(pixels { painter().film(it, n) } contentEquals seen.getValue(n), "Frame $n")
            assertTrue(seen.getValue(n).distinct().size > 500, "Frame $n is empty")
        }
    }

    @Test fun everyRideHasItsModel() = runBlocking {
        val models = TimelineModels.load()
        for (mode in TimelineMode.entries) for (km in listOf(1.0, 300.0, 1_000.0, 3_000.0, 5_000.0, 8_000.0, 12_000.0)) assertTrue(TimelineCraft.of(mode, km) in models.names, "$mode $km")
        assertEquals(models.names, TimelineMode.entries.flatMap { m -> listOf(1.0, 300.0, 1_000.0, 3_000.0, 5_000.0, 8_000.0, 12_000.0).map { TimelineCraft.of(m, it) } }.toSet(), "No model is shipped for nothing")
    }
}
