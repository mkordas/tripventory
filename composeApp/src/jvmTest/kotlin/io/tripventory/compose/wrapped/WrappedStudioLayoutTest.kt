package io.tripventory.compose.wrapped

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.TravelAnalyticsItemDto
import io.tripventory.shared.api.TravelAnalyticsItemsDto
import io.tripventory.shared.api.TravelAnalyticsPeriodRequest
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.wrapped.film.TravelFilmFixture
import io.tripventory.shared.domain.wrapped.TravelFilmHistory
import io.tripventory.shared.domain.wrapped.WrappedAirport
import io.tripventory.shared.domain.wrapped.WrappedCountry
import io.tripventory.shared.domain.wrapped.WrappedFlight
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedMotionCoverage
import io.tripventory.shared.domain.wrapped.WrappedReadCoverage
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.lang.reflect.Proxy
import io.tripventory.compose.motion.LocalMotionAppInForeground
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The whole Studio at the widths and text sizes that the repository requires, with synthetic journeys. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class WrappedStudioLayoutTest {
    @BeforeTest fun start() = registerSkikoComposeImplementation()
    @AfterTest fun stop() = clearSkikoComposeImplementation()

    private val input = WrappedInput(
        flights = List(6) { WrappedFlight(2026, it + 1, "KRK", "FRA", "LH1363", airline = "Lufthansa", aircraftType = "A320", distanceKm = 800.0) },
        airports = listOf(WrappedAirport("KRK", "Kraków"), WrappedAirport("FRA", "Frankfurt")),
        countries = listOf(WrappedCountry("Poland"), WrappedCountry("Germany")), countriesVisited = 2,
        motionCoverage = WrappedMotionCoverage(timedFlights = WrappedReadCoverage.CACHED), videoFlightCountsByYear = mapOf(2026 to 6L), travelFilms = TravelFilmHistory(mapOf(2026 to TravelFilmFixture.year)),
    )

    private class Studio(val scene: ImageComposeScene, val width: Int) {
        private var time = 0L
        fun nodes(): List<SemanticsNode> {
            fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }
            return scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.all() }
        }
        fun find(tag: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        fun frames(n: Int) = repeat(n) { time += 16_666_667; scene.render(time).close(); Thread.sleep(2) }
        fun until(tag: String): SemanticsNode {
            repeat(400) { find(tag)?.let { return it }; frames(1); Thread.sleep(10) }
            save("missing-$tag")
            error("$tag never appeared among ${nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }}")
        }
        fun click(tag: String) { assertNotNull(until(tag).config.getOrNull(SemanticsActions.OnClick), tag).action!!.invoke(); frames(4) }
        fun top(tag: String) = until(tag).boundsInRoot.top
        fun save(name: String) {
            val dir = System.getenv("TRIPVENTORY_FILM_STILLS")?.takeIf { it.isNotBlank() }?.let(::File) ?: return
            dir.mkdirs()
            scene.render(time).use { image -> File(dir, "studio-$name.png").writeBytes(checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes) }
        }
        /** Nothing leaves the screen and no text is cut. */
        fun assertFits(name: String) {
            for (node in nodes()) {
                val layouts = mutableListOf<TextLayoutResult>()
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                for (layout in layouts) assertTrue(!layout.didOverflowHeight && (0 until layout.lineCount).none { layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width + 1 },
                    "$name: ${layout.layoutInput.text}")
                assertTrue(node.boundsInRoot.right <= width + 0.5f, "$name: ${node.config} leaves the screen")
            }
        }
    }

    private fun studio(width: Int, height: Int, scale: Float = 1f, locale: String = "pl", owner: Boolean = false, check: Studio.() -> Unit) {
        val api = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TravelDataApi::class.java)) { self, method, arguments ->
            when (method.name) {
                "editorialMotionAccess" -> owner
                "countriesProgress" -> CountryProgressDto(0, emptyList(), listOf("JPN", "ITA", "PER", "FRA").map { CountryItemDto("id-$it", it, mapKey = it) })
                "travelAnalyticsItems" -> {
                    fun row(key: String, status: String, day: String) = TravelAnalyticsItemDto("COUNTRY", status, entityId = "id-$key", stays = 1, staysAtLeast = false, firstDay = day, lastDay = day)
                    val period = arguments[0] as TravelAnalyticsPeriodRequest
                    TravelAnalyticsItemsDto(if (period.year != null) listOf(row("JPN", "NEW", "2026-03-04"), row("ITA", "REVISITED", "2026-05-02"), row("PER", "NEW", "2026-09-01"))
                        else listOf(row("ITA", "NEW", "2019-03-04"), row("FRA", "NEW", "2018-03-04")))
                }
                "equals" -> self === arguments[0]
                "hashCode" -> System.identityHashCode(self)
                else -> throw UnsupportedOperationException(method.name)
            }
        } as TravelDataApi
        val density = Density(1f, scale)
        val scene = ImageComposeScene(width, height, density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides UiStrings(UiLanguages.fromTag(locale)), LocalMotionAppInForeground provides true) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { WrappedStudioScreen(input, api, onBack = {}) }
                    }
                }
            }
        }
        try { Studio(scene, width).check() } finally { scene.close() }
    }

    @Test
    fun videoActionAnnouncesBothTheStoryAndTheFormatAtLargeText() {
        val density = Density(1f, 2f)
        val scene = ImageComposeScene(320, 320, density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides UiStrings(UiLanguages.fromTag("pl"))) {
                    Box(Modifier.padding(16.dp)) {
                        MotionShareAction(true, MotionShareLabels.JOURNEY, "flight-share-video", activityStory("flight"))
                        CompositionLocalProvider(io.tripventory.compose.LocalDemoPrivateActionsBlocked provides true) {
                            MotionShareAction(true, MotionShareLabels.JOURNEY, "demo-flight-share-video", activityStory("flight"))
                        }
                    }
                }
            }
        }
        try {
            with(Studio(scene, 320)) {
                val button = until("flight-share-video")
                assertEquals(listOf("Udostępnij tę podróż, Film"), button.config.getOrNull(SemanticsProperties.ContentDescription))
                assertNotNull(button.config.getOrNull(SemanticsActions.OnClick))
                assertNull(find("demo-flight-share-video"))
                assertFits("flight share")
                save("flight-share")
            }
        } finally { scene.close() }
    }

    private fun Studio.tour(name: String) {
        until("wrapped-preview"); frames(4)
        save("$name-cards"); assertFits("$name cards")
        click("wrapped-tab-video")
        until("motion-scrub"); frames(4)
        save("$name-recap"); assertFits("$name recap")
        if (width < 760) click("motion-settings-toggle")
        save("$name-recap-settings"); assertFits("$name recap settings")
        click("wrapped-video-travel-film")
        until("travel-film-scrub"); frames(4)
        save("$name-film"); assertFits("$name film")
        assertNull(find("wrapped-period-lifetime"), "A film tells one year.")
        assertEquals(true, until("wrapped-period-2026").config.getOrNull(SemanticsProperties.Selected))
        click("wrapped-video-year-map")
        until("year-map-scrub"); frames(4)
        save("$name-year-map"); assertFits("$name year map")
        assertNull(find("travel-film-preview"))
        assertNull(find("wrapped-period-lifetime"))
        assertTrue(top("year-map-preview") < top("year-map-scrub"))
        fun spoken() = until("year-map-preview").config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()
        val whole = spoken()
        assertTrue("4" in whole && "Peru" in whole, whole)
        click("year-map-total")
        assertTrue("4" !in spoken(), spoken())
        click("year-map-figures")
        assertTrue("Peru" !in spoken(), spoken())
        assertNull(find("year-map-privacy-earlier"))
        frames(4); save("$name-year-map-figures"); assertFits("$name year map figures")
        click("year-map-figures"); click("year-map-total")
        click("year-map-transcript"); frames(4); assertFits("$name year map transcript")
        click("year-map-play"); frames(30)
        until("year-map-pause")
        click("wrapped-video-travel-film")
        until("travel-film-scrub"); frames(4)
    }

    @Test
    fun aPhoneShowsThePictureBeforeTheSettings() = studio(390, 1500) {
        tour("phone")
        assertTrue(top("travel-film-preview") < top("travel-film-scrub") && top("travel-film-scrub") < top("travel-film-summary"))
        click("wrapped-tab-cards")
        assertTrue(top("wrapped-preview") < top("wrapped-share") && top("wrapped-share") < top("wrapped-controls"))
    }

    @Test
    fun aDesktopPutsTheSettingsBesideThePicture() = studio(1180, 1000, owner = true) {
        tour("wide")
        val stage = until("travel-film-preview").boundsInRoot
        assertTrue(until("travel-film-scrub").boundsInRoot.bottom <= 1000f, "Picture and player share one screen.")
        assertTrue(until("travel-film-save-file").boundsInRoot.left > stage.right)
    }

    @Test
    fun longWordsAndLargeTextStillFit() {
        studio(360, 3600, locale = "de") { tour("small-de") }
        studio(360, 5200, scale = 2f) { tour("large-pl") }
    }
}
