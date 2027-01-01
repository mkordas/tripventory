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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Behaviour of the founder surfaces, with captures under `build/founder/` for visual review. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FounderScreensJvmTest {
    @BeforeTest fun start() = registerSkikoComposeImplementation()
    @AfterTest fun stop() = clearSkikoComposeImplementation()

    private val api = FakeFounderApi()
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
        val scene = ImageComposeScene(width, height, density = Density(1f, fontScale)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides UiStrings(UiLanguages.fromTag(language)), LocalFounder provides scope,
                    LocalAccountReadCache provides cache?.let { "account" to it }) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
                }
            }
        }
        init { settle() }
        fun settle() = repeat(40) { clock += 50_000_000L; scene.render(clock).close(); if (it % 10 == 0) Thread.sleep(5) }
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
        for ((language, byline) in listOf("en" to "By Michał Kordas · Founder", "pl" to "Autor oceny · Michał Kordas")) {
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
    fun `an unpublished candidate has no author line`() {
        Screen(390, 1200, "en", 1f, null) { SightScoreProfile(score, showAuthor = false) }.use { assertNull(it.tag("founder-byline")) }
    }

    @Test
    fun `a place note leads with three texts and two labels and never repeats the score`() {
        Screen(390, 1100, "en", 1f, null) { Column(Modifier.padding(16.dp)) { FounderPlacePanel("x") } }.use { page ->
            assertTrue(page.shows("Sample verdict") && page.shows("Sample tip") && page.shows("yes, half a day"))
            assertFalse(page.shows("Sample first impression"))
            assertFalse(page.shows("Trail tested"))
            page.save("take-phone")
            page.click("founder-take-more")
            assertTrue(page.shows("Sample first impression") && page.shows("Trail tested · Jun 2025"))
            page.save("take-phone-expanded")
        }
        api.place = api.place.copy(texts = emptyList(), marks = emptyList(), facts = emptyList())
        Screen(390, 300, "en", 1f, null) { FounderPlacePanel("x") }.use { assertNull(it.tag("founder-take")) }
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
        screen(AppRoute.Founder(), width = 1280, height = 1600, language = "pl").use { it.save("profile-desktop-pl") }
        screen(AppRoute.Founder(), height = 3600, language = "pl", fontScale = 2f).use { it.save("profile-phone-pl-200") }
        api.published = false
        scope.pages.clear()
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
            page.click("founder-copy-confirm")
            assertNotNull(page.tag("founder-copy-done"))
            assertEquals(2, api.copies.size)
            assertEquals(api.copies[0], api.copies[1])
            assertEquals(listOf(1, 2, 3), api.copies[0].positions)
            page.save("journey-copied-phone")
        }
    }

    @Test
    fun `the comparison labels gaps as the viewer's own map`() {
        screen(AppRoute.Founder("compare"), height = 1100).use { page ->
            assertTrue(page.shows("Only on your map: 1") && page.shows("Only on Michał’s map: 2"))
            page.save("compare-phone")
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
            Thread.sleep(450); page.settle()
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
    }
}
