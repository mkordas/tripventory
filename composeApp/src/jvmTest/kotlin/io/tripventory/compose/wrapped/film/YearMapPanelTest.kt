package io.tripventory.compose.wrapped.film

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.motion.LocalMotionAppInForeground
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.TravelAnalyticsItemDto
import io.tripventory.shared.api.TravelAnalyticsItemsDto
import io.tripventory.shared.api.TravelAnalyticsPeriodRequest
import io.tripventory.shared.api.TravelAnalyticsRangeDto
import io.tripventory.shared.domain.wrapped.TravelFilmOutput
import io.tripventory.shared.domain.wrapped.TravelFilmQuality
import io.tripventory.shared.domain.wrapped.YearMapFilmFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What can leave the film on a device with and without a cleared encoder. The encoder here is synthetic and writes no video. */
@OptIn(InternalComposeUiApi::class)
class YearMapPanelTest {
    @BeforeTest fun start() = registerSkikoComposeImplementation()
    @AfterTest fun stop() = clearSkikoComposeImplementation()

    private class Encoder(private val able: (TravelFilmOutput) -> Boolean = { true }) : FilmVideoExporter {
        val log = mutableListOf<String>()
        val finish = CompletableDeferred<Boolean>()
        override fun supports(output: TravelFilmOutput) = able(output)
        override suspend fun export(name: String, share: Boolean, current: () -> Boolean, createFrames: () -> FilmVideoFrames, onHandoff: () -> Unit, progress: (Int) -> Unit): Boolean {
            val frames = createFrames()
            frames.draw(frames.count - 1, ImageBitmap(54, 96))
            log += "$name share=$share frames=${frames.count} ${frames.output.quality} ${frames.output.fps} current=${current()}"
            progress(40)
            try { return finish.await() } catch (e: kotlinx.coroutines.CancellationException) { log += "cancelled current=${current()}"; throw e }
        }
    }

    private class Screen(val scene: ImageComposeScene) {
        private var time = 0L
        private fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap { all(it) }
        fun nodes(): List<SemanticsNode> = scene.semanticsOwners.flatMap { all(it.unmergedRootSemanticsNode) }
        fun find(tag: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        fun frames(n: Int) = repeat(n) { time += 16_666_667; scene.render(time).close(); Thread.sleep(2) }
        fun until(tag: String): SemanticsNode { repeat(400) { find(tag)?.let { return it }; frames(1); Thread.sleep(10) }; error("$tag never appeared") }
        fun click(tag: String) { assertNotNull(until(tag).config.getOrNull(SemanticsActions.OnClick), tag).action!!.invoke(); frames(6) }
        fun text(tag: String) = until(tag).config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString()
        fun enabled(tag: String) = SemanticsProperties.Disabled !in until(tag).config
    }

    private var online = true
    private var twice = false
    private var dense = false
    private val saved = mutableListOf<Pair<String, ByteArray>>()

    private fun screen(encoder: FilmVideoExporter?, width: Int = 390, check: Screen.() -> Unit) {
        val api = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TravelDataApi::class.java)) { self, method, args ->
            fun row(key: String, status: String, day: String) = TravelAnalyticsItemDto("COUNTRY", status, entityId = key, stays = 1, staysAtLeast = false, firstDay = day, lastDay = day)
            fun repeatedRow(key: String, parity: Int): TravelAnalyticsItemDto {
                val start = kotlinx.datetime.LocalDate(2026, 1, 1).toEpochDays()
                val visits = (0 until 365).filter { it % 2 == parity }.map { day ->
                    kotlinx.datetime.LocalDate.fromEpochDays(start + day).toString().let { TravelAnalyticsRangeDto(it, it) }
                }
                return row(key, "NEW", visits.first().from).copy(stays = visits.size, lastDay = visits.last().to, visits = visits)
            }
            when (method.name) {
                "equals" -> self === args[0]
                "hashCode" -> System.identityHashCode(self)
                "countriesProgress" -> if (!online) throw java.io.IOException("offline") else CountryProgressDto(0, emptyList(), listOf("JPN", "ITA").map { CountryItemDto(it, it, mapKey = it) })
                "travelAnalyticsItems" -> TravelAnalyticsItemsDto(if ((args[0] as TravelAnalyticsPeriodRequest).year != null) if (dense) listOf(repeatedRow("JPN", 0), repeatedRow("ITA", 1)) else listOf(row("JPN", "NEW", "2026-03-04").let { if (twice) it.copy(stays = 2, lastDay = "2026-11-20", visits = listOf("2026-03-04", "2026-11-20").map { d -> TravelAnalyticsRangeDto(d, d) }) else it }, row("ITA", "REVISITED", "2026-05-02")) else listOf(row("ITA", "NEW", "2019-03-04")))
                else -> throw UnsupportedOperationException(method.name)
            }
        } as TravelDataApi
        val scene = ImageComposeScene(width, 2400, Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides UiStrings(UiLanguages.fromTag("pl")), LocalMotionAppInForeground provides true, LocalFilmVideoExporter provides encoder) {
                    Box(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { YearMapPanel(api, 2026, {}, { name, _, bytes, _ -> saved += name to bytes; true }) }
                }
            }
        }
        try { Screen(scene).check() } finally { scene.close() }
    }

    @Test fun withoutAnEncoderNothingPromisesAVideoOnThePhone() = screen(null) {
        until("year-map-save-cover")
        for (tag in listOf("year-map-save-video", "year-map-share-video", "year-map-4k", "year-map-profile")) assertNull(find(tag), tag)
        click("year-map-computer")
        assertTrue("2160 × 3840" in text("year-map-profile"))
        click("year-map-save-file")
        assertEquals("Projekt zapisany. Wideo jeszcze nie powstało.", text("year-map-result"))
        assertEquals("tripventory-year-on-the-map-2026.json", saved.single().first)
        assertEquals(3, assertNotNull(YearMapFilmFile.decode(saved.single().second.decodeToString())).film.let { it.inYear + it.newCount!! })
        // A new choice is a new film, so the message about the older file is gone.
        click("year-map-total"); until("year-map-save-cover")
        assertNull(find("year-map-result"))
        click("year-map-save-cover")
        assertEquals("tripventory-year-on-the-map-2026.png", saved.last().first)
    }

    @Test fun aClearedEncoderGetsTheWholeFilmAndCanBeStopped() {
        val encoder = Encoder()
        screen(encoder) {
            click("year-map-save-video")
            assertTrue("40%" in text("year-map-video-progress"))
            assertFalse(enabled("year-map-1080p"))
            click("year-map-video-cancel"); until("year-map-save-video")
            assertEquals(listOf("tripventory-year-on-the-map-2026.mp4 share=false frames=900 ULTRA_HD 60 current=true", "cancelled current=false"), encoder.log)
            assertTrue("anulowano" in text("year-map-result"))
            // Hiding something ends a video that would still show it.
            click("year-map-share-video"); until("year-map-video-progress")
            click("year-map-figures"); until("year-map-save-video")
            assertEquals("cancelled current=false", encoder.log.last())
            encoder.finish.complete(true)
            click("year-map-share-video"); until("year-map-result")
            assertTrue("tripventory-year-on-the-map-2026-figures.mp4 share=true frames=600" in encoder.log.last(), encoder.log.last())
        }
    }

    @Test fun aDeviceThatCannotMakeTheProfileSaysSo() = screen(Encoder { it.quality == TravelFilmQuality.FULL_HD }) {
        assertFalse(enabled("year-map-save-video"))
        assertFalse(enabled("year-map-share-video"))
        click("year-map-1080p")
        assertTrue(enabled("year-map-save-video"))
        assertTrue("1080 × 1920" in text("year-map-profile"))
    }

    @Test fun thePersonChoosesWhetherACountryComesBack() {
        fun Screen.spoken() = until("year-map-preview").config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()
        screen(null) {
            until("year-map-preview")
            assertFalse(enabled("year-map-repeats"))
            assertTrue("nie widać ponownej wizyty" in text("year-map-note-repeats"))
        }
        twice = true
        screen(null) {
            // As before, each country once; the other film is one tap away.
            assertFalse("Listopad" in spoken())
            click("year-map-repeats"); until("year-map-preview")
            assertTrue("Japonia, Listopad, powrót" in spoken(), spoken())
            assertTrue("2 kraje w tym roku" in spoken(), spoken())
            click("year-map-computer"); click("year-map-save-file")
            assertEquals(listOf("JPN" to 11), assertNotNull(YearMapFilmFile.decode(saved.last().second.decodeToString())).film.repeats.map { it.key to it.month })
            click("year-map-once"); until("year-map-preview")
            assertFalse("Listopad" in spoken())
        }
    }

    @Test fun denseHistoryKeepsTheOnceProjectAvailable() {
        dense = true
        screen(null) {
            until("year-map-preview")
            assertFalse(enabled("year-map-repeats"))
            assertTrue("Za dużo ponownych wizyt" in text("year-map-note-repeats"))
            click("year-map-computer"); click("year-map-save-file")
            val file = assertNotNull(YearMapFilmFile.decode(saved.last().second.decodeToString()))
            assertEquals(2, file.film.inYear)
            assertTrue(file.film.repeats.isEmpty())
        }
    }

    @Test fun aColdStartWithoutAConnectionSaysSoAndRecovers() {
        online = false
        screen(null) {
            until("year-map-failed")
            assertNull(find("year-map-preview"))
            online = true
            click("year-map-retry")
            until("year-map-preview")
        }
    }
}
