package io.tripventory.compose.founder

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.LocalAccountReadCache
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.explore.SightScoreProfile
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineReadCache
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Behaviour of the founder surfaces, with captures under `build/founder/` for visual review. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class FounderScreensJvmTest {
    @BeforeTest fun start() = registerSkikoComposeImplementation()
    @AfterTest fun stop() = clearSkikoComposeImplementation()

    private val api = FakeFounderApi()
    private var voice: FounderVoiceTools? = null
    private val visited = mutableListOf<AppRoute>()
    private val scope = FounderScope(api, { visited += it }, { visited += AppRoute.Overview })
    private val score = SightScore(910, 820, 760, 900, 880, "Sample reason", "Sample source")
    private val places = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TravelDataApi::class.java)) { self, method, arguments ->
        when (method.name) {
            "equals" -> self === arguments[0]
            "hashCode" -> 1
            "entityDetail" -> EntityDetailDto("00000000-0000-4000-8000-000000000002", "ATTRACTION", "Cima Capi", "ACTIVE")
            else -> emptyList<Any>()
        }
    } as TravelDataApi

    private inner class Screen(width: Int, height: Int, language: String, fontScale: Float, cache: OfflineReadCache?, content: @Composable () -> Unit) : AutoCloseable {
        private var clock = 0L
        // Keep recomposition, effects and rendering on one thread. A detached row must never
        // be placed while the Studio switches from its queue to the editor.
        private val dispatcher = StandardTestDispatcher()
        val scene = ImageComposeScene(width, height, density = Density(1f, fontScale), coroutineContext = dispatcher) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides UiStrings(UiLanguages.fromTag(language)), LocalFounder provides scope, LocalFounderVoice provides (voice ?: FounderVoiceTools({ false }, { io.tripventory.compose.platform.createPlatformStoryAudioSession(it) }, { error("no player") })),
                    LocalAccountReadCache provides cache?.let { "account" to it }) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
                }
            }
        }
        init { settle() }
        fun settle() = repeat(40) {
            dispatcher.scheduler.runCurrent()
            clock += 50_000_000L
            scene.render(clock).close()
            dispatcher.scheduler.runCurrent()
        }
        fun advanceTimeBy(milliseconds: Long) {
            dispatcher.scheduler.advanceTimeBy(milliseconds)
            settle()
        }
        fun nodes(): List<SemanticsNode> = scene.semanticsOwners.flatMap { walk(it.unmergedRootSemanticsNode) }
        private fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::walk)
        fun tag(tag: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        fun texts(root: SemanticsNode) = walk(root).flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        fun texts(): List<String> = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        fun shows(text: String) = texts().any { text in it }
        fun click(tag: String) {
            assertNotNull(tag(tag), "No $tag in ${texts()}").config.getOrNull(SemanticsActions.OnClick)!!.action!!.invoke()
            settle()
        }
        fun type(tag: String, text: String) {
            val field = assertNotNull(tag(tag), tag)
            (listOf(field) + walk(field)).firstNotNullOf { it.config.getOrNull(SemanticsActions.SetText) }.action!!.invoke(AnnotatedString(text))
            settle()
        }
        fun enabled(tag: String) = assertNotNull(tag(tag), tag).config.getOrNull(SemanticsProperties.Disabled) == null
        fun save(name: String) {
            val bytes = scene.render(clock + 1).encodeToData(EncodedImageFormat.PNG)!!.bytes
            File("build/founder").also { it.mkdirs() }.resolve("$name.png").writeBytes(bytes)
        }
        override fun close() = scene.close()
    }

    private fun screen(route: AppRoute.Founder, width: Int = 390, height: Int = 2400, language: String = "en", fontScale: Float = 1f, cache: OfflineReadCache? = null) =
        Screen(width, height, language, fontScale, cache) { FounderHost(route, places, 1040.dp) }

    @Test
    fun `the score is drawn once and its author is one separate button`() {
        for ((language, byline) in listOf("en" to "Rated by Michał Kordas · Founder", "pl" to "Ocenił Michał Kordas · twórca Tripventory")) {
            Screen(390, 1400, language, 1f, null) { Column(Modifier.padding(16.dp)) { SightScoreProfile(score) } }.use { page ->
                assertEquals(1, page.texts().count { it == byline })
                val total = UiStrings(UiLanguages.fromTag(language)).decimal(score.displayedTenths(null) / 10.0, 1)
                val ranked = assertNotNull(page.tag("sight-score-ranked-total"))
                assertEquals(listOf(total), page.texts(ranked))
                page.save("byline-phone-$language")
                page.click("founder-byline")
                assertNotNull(page.tag("founder-author-sheet"))
                page.save("author-sheet-phone-$language")
                page.click("founder-author-profile")
                assertEquals<AppRoute>(AppRoute.Founder(), visited.last())
            }
        }
    }

    @Test
    fun `the methodology remains available without a dead profile link`() {
        api.published = false
        Screen(390, 1400, "en", 1f, null) { FounderByline() }.use { page ->
            page.click("founder-byline")
            assertNotNull(page.tag("founder-author-sheet"))
            assertNull(page.tag("founder-author-profile"))
        }
    }

    @Test
    fun `the detail breakdown repeats neither the header total nor its byline`() {
        for (airport in listOf(false, true)) {
            Screen(390, 1400, "en", 1f, null) {
                SightScoreProfile(score, showSummary = false, showAuthor = false, airport = airport)
            }.use { page ->
                assertNotNull(page.tag("sight-score-profile"))
                assertNull(page.tag("sight-score-ranked-total"))
                assertNull(page.tag("founder-byline"))
            }
        }
    }

    @Test
    fun `an unpublished candidate has no author line`() {
        Screen(390, 1200, "en", 1f, null) { SightScoreProfile(score, showAuthor = false) }.use { assertNull(it.tag("founder-byline")) }
    }

    @Test
    fun `a place note leads with one observation one tip and two labels and never repeats the score`() {
        Screen(390, 1100, "en", 1f, null) { Column(Modifier.padding(16.dp)) { FounderPlacePanel("x") } }.use { page ->
            assertTrue(page.shows("Sample verdict") && page.shows("Sample tip"))
            assertFalse(page.shows("Sample first impression") || page.shows("yes, half a day"))
            assertFalse(page.shows("I walked this trail"))
            page.save("take-phone")
            page.click("founder-take-more")
            assertTrue(page.shows("Sample first impression") && page.shows("I walked this trail · Jun 2025"))
            page.save("take-phone-expanded")
        }
        api.place = api.place.copy(texts = emptyList(), marks = emptyList(), facts = emptyList())
        Screen(390, 300, "en", 1f, null) { FounderPlacePanel("x") }.use { assertNull(it.tag("founder-take")) }
    }

    @Test
    fun `disconnect hides live editorial content and a fresh read is required after reconnect`() {
        val previous = OfflineMode.disconnected.value
        try {
            OfflineMode.disconnected.value = false
            Screen(390, 1400, "en", 1f, null) {
                Column { FounderByline(); FounderPlacePanel("x") }
            }.use { page ->
                assertNotNull(page.tag("founder-take"))
                page.click("founder-byline")
                assertNotNull(page.tag("founder-author-profile"))
                val before = api.calls.toList()
                OfflineMode.disconnected.value = true
                page.settle()
                assertNotNull(page.tag("founder-author-sheet"))
                assertNull(page.tag("founder-author-profile"))
                assertNull(page.tag("founder-take"))
                assertEquals(before, api.calls)
                api.published = false
                api.place = api.place.copy(texts = emptyList(), marks = emptyList(), facts = emptyList())
                OfflineMode.disconnected.value = false
                page.settle()
                assertNull(page.tag("founder-author-profile"))
                assertNull(page.tag("founder-take"))
                assertEquals(2, api.calls.count { it == "profile" })
                assertEquals(2, api.calls.count { it == "place" })
            }
        } finally {
            OfflineMode.disconnected.value = previous
        }
    }

    @Test
    fun `direct profile guide and compare drop results offline and revalidate on reconnect`() {
        val prior = OfflineMode.disconnected.value
        try {
            OfflineMode.disconnected.value = false
            api.founderAccount = true
            screen(AppRoute.Founder()).use { page ->
                assertTrue(page.shows("Sample opening line"))
                assertNotNull(page.tag("founder-studio-open"))
                OfflineMode.disconnected.value = true
                page.settle()
                assertFalse(page.shows("Sample opening line"))
                assertNull(page.tag("founder-studio-open"))
                assertNotNull(page.tag("founder-offline"))
                api.published = false
                api.founderAccount = false
                OfflineMode.disconnected.value = false
                page.settle()
                assertFalse(page.shows("Sample opening line"))
                assertNull(page.tag("founder-studio-open"))
            }
            api.published = true
            screen(AppRoute.Founder("collection", "worth-flying-for"), height = 1800).use { page ->
                assertNotNull(page.tag("founder-guide"))
                val before = api.calls.count { it == "guide" }
                OfflineMode.disconnected.value = true
                page.settle()
                assertNull(page.tag("founder-guide"))
                assertEquals(before, api.calls.count { it == "guide" })
                api.published = false
                OfflineMode.disconnected.value = false
                page.settle()
                assertNull(page.tag("founder-guide"))
                assertEquals(before + 1, api.calls.count { it == "guide" })
            }
            api.published = true
            screen(AppRoute.Founder("compare"), height = 1200).use { page ->
                assertNotNull(page.tag("founder-compare-yours"))
                OfflineMode.disconnected.value = true
                page.settle()
                assertNull(page.tag("founder-compare-yours"))
                api.failNext = io.tripventory.compose.ApiCallException(403, "Denied")
                OfflineMode.disconnected.value = false
                page.settle()
                assertNull(page.tag("founder-compare-yours"))
            }
        } finally {
            OfflineMode.disconnected.value = prior
        }
    }

    @Test
    fun `revoked Studio access hides editor after reconnect without losing a just typed draft`() {
        val prior = OfflineMode.disconnected.value
        val cache = OfflineReadCache(io.tripventory.compose.autovisit.MapSettings(), "founder-disconnect-test")
        try {
            OfflineMode.disconnected.value = false
            api.founderAccount = true
            screen(AppRoute.Founder("studio"), height = 3000, cache = cache).use { page ->
                page.click("founder-page-worth-flying-for")
                page.type("founder-field-title", "Unsent synthetic edit")
                val before = api.calls.count { it == "overview" }
                OfflineMode.disconnected.value = true
                page.settle()
                assertNull(page.tag("founder-field-title"))
                assertNotNull(page.tag("founder-offline"))
                assertEquals("Unsent synthetic edit", FounderDraftStore(cache).read("s1", "en")?.texts?.get("TITLE"))
                api.founderAccount = false
                OfflineMode.disconnected.value = false
                page.settle()
                assertNotNull(page.tag("founder-studio-denied"))
                assertNull(page.tag("founder-field-title"))
                assertEquals(before, api.calls.count { it == "overview" })
            }
        } finally {
            cache.clearAll()
            OfflineMode.disconnected.value = prior
        }
    }

    @Test
    fun `active founder filters refresh even when the filter sheet is not shown`() {
        val prior = OfflineMode.disconnected.value
        val pick = io.tripventory.shared.explore.ExploreFounderFacet.PICK
        val observed = mutableListOf<Map<io.tripventory.shared.explore.ExploreFounderFacet, Set<String>>>()
        api.marked = io.tripventory.shared.api.FounderMarkedPlacesDto(picks = listOf("synthetic"))
        try {
            OfflineMode.disconnected.value = false
            Screen(390, 350, "en", 1f, null) { rememberFounderPlaces(true) { observed += it } }.use { page ->
                assertEquals(setOf("synthetic"), observed.last().getValue(pick))
                val before = api.calls.count { it == "marks" }
                OfflineMode.disconnected.value = true
                page.settle()
                assertTrue(observed.last().getValue(pick).isEmpty())
                assertEquals(before, api.calls.count { it == "marks" })
                api.marked = io.tripventory.shared.api.FounderMarkedPlacesDto()
                OfflineMode.disconnected.value = false
                page.settle()
                assertEquals(before + 1, api.calls.count { it == "marks" })
                assertTrue(observed.last().getValue(pick).isEmpty())
            }
        } finally {
            OfflineMode.disconnected.value = prior
        }
    }

    @Test
    fun `the profile shows published content and hides the Studio from everyone else`() {
        screen(AppRoute.Founder()).use { page ->
            assertTrue(page.shows("Sample opening line"))
            assertNull(page.tag("founder-studio-open"))
            page.click("founder-map-toggle")
            assertTrue(page.shows("Norway"))
            page.save("profile-phone-en")
            page.click("founder-open-lake-garda")
            assertEquals<AppRoute>(AppRoute.Founder("journey", "lake-garda"), visited.last())
        }
        api.published = false
        screen(AppRoute.Founder(), height = 800).use { page -> assertNotNull(page.tag("screen-state-empty")); page.save("profile-unpublished") }
        api.failNext = null
        api.published = true
    }

    @Test
    fun `a failed page can be retried`() {
        api.failNext = ApiCallException(503, "Service busy.")
        screen(AppRoute.Founder("story", "could-live"), height = 800).use { page ->
            page.save("guide-error")
            page.click("screen-state-retry-action")
            assertTrue(page.shows("Sample story"))
        }
    }

    @Test
    fun `a collection reports the real progress and the real save result`() {
        screen(AppRoute.Founder("collection", "worth-flying-for"), height = 1200).use { page ->
            assertTrue(page.shows("Visited: 1 of 3"))
            page.click("founder-save-all")
            assertTrue(page.shows("Added: 1. Already saved: 1. Cannot be saved: 1."))
            page.save("collection-phone")
        }
    }

    @Test
    fun `copying a journey needs a first day and a retry reuses its request`() {
        screen(AppRoute.Founder("journey", "lake-garda"), height = 1800).use { page ->
            page.click("founder-copy")
            assertFalse(page.enabled("founder-copy-confirm"))
            page.save("journey-copy-phone")
            page.click("founder-copy-start")
            page.click("founder-copy-start-today")
            api.failNext = ApiCallException(503, "Service busy.")
            page.click("founder-copy-confirm")
            assertNotNull(page.tag("founder-copy-pending"))
            page.click("founder-copy-confirm")
            assertNotNull(page.tag("founder-copy-done"))
            assertEquals(2, api.copies.size)
            assertEquals(api.copies[0], api.copies[1])
            assertEquals(listOf(1, 2, 3), api.copies[0].positions)
            assertEquals("v1", api.copies[0].version)
            page.save("journey-copied-phone")
        }
    }

    @Test
    fun `a lost answer is repeated with the same request after a restart and never for another account`() {
        val settings = io.tripventory.compose.autovisit.MapSettings()
        val cache = OfflineReadCache(settings, "account-a")
        val journey = AppRoute.Founder("journey", "lake-garda")
        screen(journey, cache = cache).use { page ->
            page.click("founder-copy")
            page.click("founder-copy-stop-2")
            page.click("founder-copy-start")
            page.click("founder-copy-start-today")
            api.failNext = ApiCallException(503, "Service busy.")
            page.click("founder-copy-confirm")
        }
        // Published anew meanwhile. The copy the server may already hold is settled first.
        api.version = "v2"
        screen(journey, cache = OfflineReadCache(settings, "account-b")).use { assertNull(it.tag("founder-copy-form")) }
        screen(journey, cache = cache).use { page ->
            assertNotNull(page.tag("founder-copy-pending"))
            page.click("founder-copy-confirm")
            assertNotNull(page.tag("founder-copy-done"))
        }
        assertEquals(api.copies[0], api.copies[1])
        assertEquals(listOf(1, 3), api.copies[1].positions)
        assertNull(FounderCopyStore(cache).read("lake-garda"))
    }

    @Test
    fun `a changed journey saves nothing shows the difference and asks for a new choice`() {
        screen(AppRoute.Founder("journey", "lake-garda"), height = 1500).use { page ->
            page.click("founder-copy")
            page.click("founder-copy-start")
            page.click("founder-copy-start-today")
            api.version = "v2"
            api.stops = listOf(api.stops[1].copy(position = 1), api.stops[2].copy(position = 2), api.longStops[4].copy(position = 3))
            api.failNext = ApiCallException(409, "The journey has changed.", conflict = io.tripventory.shared.api.FOUNDER_GUIDE_CHANGED)
            page.click("founder-copy-confirm")
            assertNull(page.tag("founder-copy-done"))
            assertTrue(page.shows("Removed: Riva del Garda") && page.shows("Added: Malcesine"))
            assertFalse(page.shows("Moved:"))
            assertFalse(page.enabled("founder-copy-confirm"))
            page.save("journey-changed-phone")
            page.click("founder-copy-stop-1")
            page.click("founder-copy-confirm")
            assertNotNull(page.tag("founder-copy-done"))
            assertEquals(listOf(1) to "v2", api.copies.last().let { it.positions to it.version })
            assertTrue(api.copies[0].requestId != api.copies[1].requestId)
        }
    }

    @Test
    fun `copy conflict withdrawn guide never leaks old choices and reconnect does not revive them`() {
        val prior = OfflineMode.disconnected.value
        try {
            OfflineMode.disconnected.value = false
            screen(AppRoute.Founder("journey", "lake-garda"), height = 1500).use { page ->
                page.click("founder-copy")
                page.click("founder-copy-start")
                page.click("founder-copy-start-today")
                api.published = false
                api.failNext = ApiCallException(409, "The journey has changed.", conflict = io.tripventory.shared.api.FOUNDER_GUIDE_CHANGED)
                page.click("founder-copy-confirm")
                assertNull(page.tag("founder-copy-form"))
                assertNull(page.tag("founder-copy-done"))
                assertFalse(page.shows("Riva del Garda"))
                assertEquals(1, api.copies.size)
                OfflineMode.disconnected.value = true
                page.settle()
                api.published = true
                api.version = "v2"
                OfflineMode.disconnected.value = false
                page.settle()
                assertNotNull(page.tag("founder-copy"))
                assertNull(page.tag("founder-copy-form"))
                assertNull(page.tag("founder-copy-changed"))
                assertEquals(1, api.copies.size)
            }
        } finally {
            OfflineMode.disconnected.value = prior
        }
    }

    @Test
    fun `copy conflict followed by rejected reload discards reselect state before retry`() {
        val prior = OfflineMode.disconnected.value
        val initialStops = api.stops
        try {
            OfflineMode.disconnected.value = false
            for (status in listOf(403, 503)) {
                api.stops = initialStops
                api.version = "v1"
                val previousCopies = api.copies.size
                screen(AppRoute.Founder("journey", "lake-garda"), height = 1500).use { page ->
                    page.click("founder-copy")
                    page.click("founder-copy-start")
                    page.click("founder-copy-start-today")
                    api.version = "v2"
                    api.stops = initialStops.drop(1).mapIndexed { index, stop -> stop.copy(position = index + 1) }
                    api.failNext = ApiCallException(409, "The journey has changed.", conflict = io.tripventory.shared.api.FOUNDER_GUIDE_CHANGED)
                    api.guideFailure = ApiCallException(status, "Guide unavailable.")
                    page.click("founder-copy-confirm")
                    assertNull(page.tag("founder-guide"))
                    assertFalse(page.shows("Riva del Garda"))
                    assertEquals(previousCopies + 1, api.copies.size)
                    api.guideFailure = null
                    page.click("screen-state-retry-action")
                    assertNotNull(page.tag("founder-copy"))
                    assertNull(page.tag("founder-copy-form"))
                    assertNull(page.tag("founder-copy-changed"))
                    assertFalse(page.shows("Riva del Garda"))
                    assertEquals(previousCopies + 1, api.copies.size)
                }
            }
        } finally {
            api.guideFailure = null
            OfflineMode.disconnected.value = prior
        }
    }

    /** What the founder reads before he decides: his own drafts in their real length, in both languages and at large text. */
    @Test
    fun `captures with the shipped drafts`() {
        for (language in listOf("en", "pl")) {
            api.real = language
            api.place = io.tripventory.shared.api.FounderPlaceDto("x", language, ShippedDrafts.texts("madonna-della-corona", language),
                listOf(io.tripventory.shared.api.FounderMarkDto("FOUNDERS_PICK", editorial = true)))
            screen(AppRoute.Founder(), height = 3600, language = language).use { it.save("real-profile-phone-$language") }
            screen(AppRoute.Founder(), width = 1280, height = 1800, language = language).use { it.save("real-profile-desktop-$language") }
            Screen(390, 620, language, 1f, null) { Column(Modifier.padding(16.dp)) { FounderPlacePanel("x") } }.use { it.save("real-note-phone-$language") }
            screen(AppRoute.Founder("journey", "lake-garda"), height = 1900, language = language).use { page ->
                page.save("real-journey-phone-$language")
                page.click("founder-copy-end"); page.save("real-journey-copy-phone-$language")
            }
            screen(AppRoute.Founder("collection", "garda-from-above"), height = 1300, language = language).use { it.save("real-collection-phone-$language") }
            screen(AppRoute.Founder("story", "three-hours-in-milan"), height = 1000, language = language).use { it.save("real-story-phone-$language") }
        }
        Screen(390, 1850, "pl", 2f, null) { Column(Modifier.padding(16.dp)) { FounderPlacePanel("x") } }.use { it.save("real-note-phone-pl-200") }
        screen(AppRoute.Founder(), height = 6400, language = "pl", fontScale = 2f).use { it.save("real-profile-phone-pl-200") }
    }

    @Test
    fun `a traveller can hide his notes and the choice is saved with the account`() {
        kotlinx.coroutines.runBlocking { scope.loadPreference() }
        screen(AppRoute.Founder()).use { page -> page.click("founder-visibility") }
        assertTrue(api.preference.hidden)
        Screen(390, 300, "en", 1f, null) { FounderPlacePanel("x") }.use { assertNull(it.tag("founder-take")) }
    }

    @Test
    fun `a proposed text is read first and taken one by one`() {
        api.founderAccount = true
        val mine = listOf(io.tripventory.shared.api.FounderTextDto("SURPRISE", "My own words."))
        api.pack = io.tripventory.shared.api.FounderPackDto("2026-12", listOf(
            io.tripventory.shared.api.FounderPackItemDto("limone-sul-garda", "PLACE_TAKE", "Limone sul Garda", "x", true, listOf(
                io.tripventory.shared.api.FounderPackTextDto("pl", ShippedDrafts.texts("limone-sul-garda", "pl"), mine, replaces = true, expectedRowVersion = 4),
                io.tripventory.shared.api.FounderPackTextDto("en", ShippedDrafts.texts("limone-sul-garda", "en")))),
            io.tripventory.shared.api.FounderPackItemDto("somewhere", "PLACE_TAKE", "Somewhere", null, false, listOf(
                io.tripventory.shared.api.FounderPackTextDto("en", mine)))))
        screen(AppRoute.Founder("studio"), height = 4600).use { page ->
            assertFalse("pack" in api.calls)
            page.click("founder-pack-open")
            page.click("founder-pack-toggle-somewhere")
            assertFalse(page.enabled("founder-pack-take-en"))
            page.click("founder-pack-toggle-somewhere")
            page.click("founder-pack-toggle-limone-sul-garda")
            assertTrue(page.shows("My own words."))
            page.save("studio-phone-pack")
            page.click("founder-pack-take-pl")
            assertEquals(Triple("limone-sul-garda", "pl", true to 4L), api.taken.single().let { Triple(it.first, it.second, it.third.replace to it.third.expectedRowVersion) })
        }
    }

    @Test
    fun `an invited editor sees no approval and no public figures`() {
        api.founderAccount = true
        api.canPublish = false
        screen(AppRoute.Founder("studio"), height = 3400).use { page ->
            assertNull(page.tag("founder-metrics"))
            page.click("founder-page-worth-flying-for")
            assertNotNull(page.tag("founder-editor-role"))
            assertNull(page.tag("founder-withdraw"))
        }
    }

    @Test
    fun `the comparison labels gaps as the viewer's own map`() {
        screen(AppRoute.Founder("compare"), height = 1100).use { page ->
            assertTrue(page.shows("Only on your map: 1") && page.shows("Only on Michał’s map: 2"))
            assertNull(page.tag("founder-taste"))
            page.save("compare-phone")
        }
        api.taste = io.tripventory.shared.api.FounderTasteDto(3, 14)
        screen(AppRoute.Founder("compare"), height = 1100).use { page ->
            assertTrue(page.shows("21% in common") && page.shows("3 of 14 different places"))
        }
    }

    @Test
    fun `a copied plan is deleted only after confirmation`() {
        Screen(390, 700, "en", 1f, null) { Column(Modifier.padding(16.dp)) { TravelPlansCard() } }.use { page ->
            page.save("plans-phone")
            page.click("travel-plan-delete")
            assertFalse("deletePlan" in api.calls)
            page.click("travel-plan-delete-confirm")
            assertTrue("deletePlan" in api.calls)
            assertNull(page.tag("travel-plans"))
        }
    }

    @Test
    fun `the Studio stays closed for other accounts`() {
        screen(AppRoute.Founder("studio"), height = 600).use { page ->
            assertNotNull(page.tag("founder-studio-denied"))
            assertFalse("overview" in api.calls)
        }
    }

    @Test
    fun `a draft is saved approved and published in separate steps`() {
        api.founderAccount = true
        screen(AppRoute.Founder("studio"), height = 3400).use { page ->
            page.save("studio-phone-queue")
            page.click("founder-page-worth-flying-for")
            page.type("founder-field-title", "Edited title")
            assertNull(page.tag("founder-approve"))
            page.click("founder-save")
            assertEquals("Edited title", api.savedDraft!!.texts.first { it.field == "TITLE" }.body)
            page.save("studio-phone-editor")
            page.click("founder-approve")
            assertEquals("s-1", api.approved!!.expectedStopsVersion)
            assertFalse("publish" in api.calls)
            page.save("studio-phone-approved")
            page.click("founder-publish")
            assertEquals(listOf("saveDraft", "approve", "publish"), api.calls.filter { it in setOf("saveDraft", "approve", "publish") })
        }
        screen(AppRoute.Founder("studio"), width = 1280, height = 1500, language = "pl").use { page -> page.click("founder-page-worth-flying-for"); page.save("studio-desktop-pl") }
    }

    @Test
    fun `unsaved text survives a restart and a newer version is never overwritten silently`() {
        api.founderAccount = true
        val cache = OfflineReadCache(io.tripventory.compose.autovisit.MapSettings(), "founder-test")
        screen(AppRoute.Founder("studio"), height = 3000, cache = cache).use { page ->
            page.click("founder-page-worth-flying-for")
            page.type("founder-field-title", "Typed offline")
            page.advanceTimeBy(450)
        }
        api.subject = api.subject.copy(revisions = api.subject.revisions + io.tripventory.shared.api.FounderRevisionDto("r7", "en", 2, "DRAFT", 7,
            listOf(io.tripventory.shared.api.FounderTextDto("TITLE", "Saved elsewhere"))))
        screen(AppRoute.Founder("studio"), height = 3000, cache = cache).use { page ->
            page.click("founder-page-worth-flying-for")
            assertNotNull(page.tag("founder-conflict"))
            assertTrue(page.shows("Saved elsewhere"))
            assertFalse(page.enabled("founder-save"))
            page.save("studio-phone-conflict")
            page.click("founder-keep-mine")
            page.click("founder-save")
            assertEquals(7, api.savedDraft!!.expectedRowVersion)
            assertEquals("Typed offline", api.savedDraft!!.texts.first { it.field == "TITLE" }.body)
        }
        cache.clearAll()
        assertNull(FounderDraftStore(cache).read("s1", "en"))
    }

    @Test
    fun `a voice reminder stays on the device can be heard and is deleted`() {
        api.founderAccount = true
        val played = mutableListOf<String>()
        val recorder = object : io.tripventory.compose.platform.StoryAudioSession by io.tripventory.compose.platform.createPlatformStoryAudioSession() {
            lateinit var chunk: (io.tripventory.compose.platform.StoryAudioChunk) -> Unit
            override fun start(onChunk: (io.tripventory.compose.platform.StoryAudioChunk) -> Unit, onStarted: (Boolean) -> Unit, initialChunkIndex: Int) { chunk = onChunk; onStarted(true) }
            override fun finish(onComplete: () -> Unit) { chunk(io.tripventory.compose.platform.StoryAudioChunk(0, "audio/mp4", "AAAA", 7)); onComplete() }
        }
        voice = FounderVoiceTools({ true }, { recorder }, {
            object : io.tripventory.compose.platform.VoicePlayer {
                override fun play(mimeType: String, base64: String, onEnd: (Boolean) -> Unit) { played += base64; onEnd(true) }
                override fun stop() = Unit
            }
        })
        val settings = io.tripventory.compose.autovisit.MapSettings()
        val cache = OfflineReadCache(settings, "founder")
        screen(AppRoute.Founder("studio"), height = 3000, cache = cache).use { page ->
            page.click("founder-page-worth-flying-for")
            page.click("founder-voice-record")
            page.click("founder-voice-stop")
            page.click("founder-voice-play")
            page.save("studio-phone-voice")
        }
        assertEquals(listOf("AAAA"), played)
        assertNull(api.savedDraft)
        assertNull(FounderVoiceStore(OfflineReadCache(settings, "someone-else")).read("s1|en"))
        screen(AppRoute.Founder("studio"), height = 3000, cache = cache).use { page ->
            page.click("founder-page-worth-flying-for")
            page.click("founder-voice-delete")
            assertNotNull(page.tag("founder-voice-record"))
        }
        assertNull(FounderVoiceStore(cache).read("s1|en"))
        FounderVoiceStore(cache).write("s1|en", FounderVoiceDraft(1, emptyList()))
        cache.clearAll()
        assertNull(FounderVoiceStore(cache).read("s1|en"))
    }

    @Test
    fun `a place review shows the rating key and blocks visit claims without evidence`() {
        api.founderAccount = true
        api.visitProven = false
        api.place = api.place.copy(marks = emptyList())
        screen(AppRoute.Founder("studio", "00000000-0000-4000-8000-000000000002"), height = 3200).use { page ->
            assertTrue(page.shows("sight:cima-capi") && page.shows("No confirmed visit here"))
            assertFalse(page.enabled("founder-mark-been_there"))
            assertTrue(page.enabled("founder-mark-founders_pick"))
            assertTrue("create" !in api.calls)
            page.save("studio-phone-place")
        }
        api.visitProven = true
        screen(AppRoute.Founder("studio", "00000000-0000-4000-8000-000000000002"), height = 3200).use { page ->
            assertFalse(page.enabled("founder-mark-trail_tested"))
            page.type("founder-field-best_for", "People with experience.")
            page.click("founder-firsthand-best_for")
            page.click("founder-save")
            assertEquals(false, api.savedDraft!!.texts.single { it.field == "BEST_FOR" }.firsthand)
        }
    }
}
