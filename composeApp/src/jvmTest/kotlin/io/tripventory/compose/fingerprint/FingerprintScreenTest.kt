package io.tripventory.compose.fingerprint

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.tripventory.compose.KtorTravelDataApi
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.compose.countryprofile.LocalOpenCountryProfile
import io.tripventory.compose.motion.LocalMotionAppInForeground
import io.tripventory.shared.api.TravelFingerprintCountryDto
import io.tripventory.shared.api.TravelFingerprintDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.time.Clock
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Overview section and the full view, in their states and sizes. Set `TRIPVENTORY_FINGERPRINT_STILLS` to keep pictures. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FingerprintScreenTest {
    @BeforeTest fun start() = registerSkikoComposeImplementation()
    @AfterTest fun stop() = clearSkikoComposeImplementation()

    private val today = Clock.System.todayIn(TimeZone.currentSystemDefault())

    /** Invented history: the last country was visited a few days ago, the first two have no date. */
    private fun history(count: Int, undated: Int = 0): TravelFingerprintDto {
        val continents = listOf("EU", "AF", "AS", "NA", "SA", "OC")
        return TravelFingerprintDto(FingerprintFixtures.world(count).mapIndexed { i, key ->
            val day = if (i == count - 1) today.minus(4, DateTimeUnit.DAY) else LocalDate(2004, 5, 1).plus(i * 50, DateTimeUnit.DAY)
            TravelFingerprintCountryDto("id-$key", key, mapKey = key, isoAlpha3 = key, continent = continents[(i / 5) % 6], flagEmoji = "🏳️",
                firstFrom = day.toString().takeIf { i >= undated }, firstUntil = day.toString().takeIf { i >= undated }, orderCertain = i >= undated,
                visits = 1 + i % 4, milestone = 25.takeIf { i == 24 })
        }, "v1")
    }

    private class Panel(val scene: ImageComposeScene, val host: TravelFingerprintHost, val routes: List<AppRoute>, val profiles: List<String>) {
        private var time = 0L
        fun nodes(): List<SemanticsNode> {
            fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }
            return scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.all() }
        }
        fun find(tag: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        fun frames(n: Int) = repeat(n) { time += 16_666_667; scene.render(time).close(); Thread.sleep(1) }
        fun until(tag: String): SemanticsNode {
            repeat(400) { find(tag)?.let { return it }; frames(1); Thread.sleep(8) }
            error("$tag never appeared: ${nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }}")
        }
        fun untilGone(tag: String) { repeat(400) { if (find(tag) == null) return; frames(1); Thread.sleep(8) }; error("$tag stays") }
        fun click(tag: String) { assertNotNull(until(tag).config.getOrNull(SemanticsActions.OnClick), tag).action!!.invoke(); frames(3) }
        fun texts(tag: String): String {
            fun SemanticsNode.words(): List<String> = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + children.flatMap { it.words() }
            return until(tag).words().joinToString("\n")
        }
        fun spoken(tag: String) = until(tag).config.getOrNull(SemanticsProperties.ContentDescription)!!.joinToString()
        fun settle() { repeat(400) { frames(1); if (!host.view.isMoving) { frames(3); Thread.sleep(250); frames(3); return } }; error("still moving") }
        fun save(name: String) {
            val dir = System.getenv("TRIPVENTORY_FINGERPRINT_STILLS")?.takeIf { it.isNotBlank() }?.let(::File) ?: return
            dir.mkdirs()
            scene.render(time).use { image -> File(dir, "$name.png").writeBytes(checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes) }
        }
    }

    private val nothing = KtorTravelDataApi(HttpClient(MockEngine { error("nothing else is read") }), "https://api.tripventory.test")
    private fun api(answer: () -> TravelFingerprintDto?): TravelDataApi = object : TravelDataApi by nothing {
        override suspend fun travelFingerprint() = answer()
    }

    private fun panel(width: Int, height: Int, data: TravelFingerprintDto? = history(41), before: TravelFingerprintDto? = null, full: Boolean = false, scale: Float = 1f,
                      locale: String = "en", pixels: Float = 1f, error: Throwable? = null, disconnected: Boolean = false, demo: Boolean = false, bar: AppRoute? = null, check: Panel.() -> Unit) {
        val density = Density(pixels, scale)
        val routes = mutableListOf<AppRoute>()
        val profiles = mutableListOf<String>()
        val strings = UiStrings(UiLanguages.fromTag(locale))
        val cache = OfflineReadCache(MapSettings(), "synthetic")
        val host = TravelFingerprintHost(cache) { routes += it }
        runBlocking {
            if (before != null) { host.load(api { before }, false); host.build(strings) }
            host.load(api { error?.let { throw it }; data }, disconnected)
            host.build(strings)
        }
        val scene = ImageComposeScene((width * pixels).toInt(), (height * pixels).toInt(), density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings, LocalMotionAppInForeground provides true,
                    io.tripventory.compose.LocalDemoPrivateActionsBlocked provides demo,
                    LocalTravelFingerprint provides host, LocalOpenCountryProfile provides { key -> profiles += key }) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        if (bar != null) Box { FingerprintNewsBar(bar, 0.dp, waiting = false) }
                        else if (full) Box { TravelFingerprintScreen() }
                        else LazyColumn(contentPadding = PaddingValues(if (width >= 840) 40.dp else 16.dp)) { travelFingerprintItem() }
                    }
                }
            }
        }
        try { Panel(scene, host, routes, profiles).check() } finally { scene.close() }
    }

    @Test
    fun theOverviewShowsTheWholeLifeAndOpensIt() = panel(390, 760) {
        assertEquals("41 countries · 6 continents", texts("travel-fingerprint-summary"))
        assertEquals("Travel Fingerprint. 41 countries, 6 continents.", spoken("travel-fingerprint-artwork"))
        assertNull(find("travel-fingerprint-news"), "the first sight of a history is quiet")
        click("travel-fingerprint-open")
        assertEquals(listOf<AppRoute>(AppRoute.TravelFingerprint), routes)
    }

    @Test
    fun everyWidthKeepsTheSectionReadable() {
        for ((width, height) in listOf(360 to 720, 390 to 760, 412 to 800, 800 to 700, 1280 to 760)) panel(width, height, history(133), pixels = 2f) {
            until("travel-fingerprint-summary"); settle(); save("overview-$width")
            val art = until("travel-fingerprint-artwork").boundsInRoot
            val words = until("travel-fingerprint-summary").boundsInRoot
            assertTrue(art.width in 300f..1290f && art.right <= width * 2f && words.right <= width * 2f, "$width")
            if (width >= 800) assertTrue(words.left >= art.right, "a wide window sets the words beside the piece")
        }
    }

    @Test
    fun anEmptyOrUnknownHistoryAddsNothing() {
        panel(390, 600, history(0)) { frames(5); assertNull(find("overview-band-travel-fingerprint")) }
        panel(390, 600, data = null) { frames(5); assertNull(find("overview-band-travel-fingerprint")) }
        panel(390, 600, error = ApiCallException(404, "none")) { frames(5); assertNull(find("overview-band-travel-fingerprint")) }
    }

    @Test
    fun aFailureOffersAnotherTryAndASavedCopySaysHowOldItIs() {
        panel(390, 600, error = ApiCallException(503, "later")) { until("travel-fingerprint-failed"); click("travel-fingerprint-retry"); assertEquals(1, host.reloads) }
        panel(390, 900, before = history(41), error = ApiCallException(503, "later")) {
            until("travel-fingerprint-summary")
            until("travel-fingerprint-copy-note")
            assertNotNull(host.savedCopyFrom)
        }
    }

    @Test
    fun liveArtworkBecomesAnHonestlyDatedCopyWhenDisconnectedAndFreshAgainOnReconnect() = panel(
        390, 900, history(41), full = true,
    ) {
        until("travel-fingerprint-canvas")
        val previous = assertNotNull(host.piece)
        assertNull(host.savedCopyFrom)
        runBlocking {
            assertFalse(host.load(api { error("Offline must not call the server") }, true))
        }
        val stamp = assertNotNull(host.savedCopyFrom)
        assertSame(previous, host.piece)
        until("travel-fingerprint-copy-note")
        runBlocking {
            assertFalse(host.load(api { throw ApiCallException(503, "synthetic unavailable") }, false))
        }
        assertEquals(stamp, host.savedCopyFrom)
        assertSame(previous, host.piece)
        runBlocking {
            assertTrue(host.load(api { history(41) }, false))
        }
        assertNull(host.savedCopyFrom)
        assertSame(previous, host.piece, "Identical confirmed history must not flash a blank artwork")
        untilGone("travel-fingerprint-copy-note")
    }

    @Test
    fun confirmedRemovalRetiresTheOldArtworkAndShareBeforeRebuilding() = panel(
        390, 844, history(41), full = true,
    ) {
        until("travel-fingerprint-canvas")
        val old = assertNotNull(host.piece)
        click("travel-fingerprint-share")
        until("travel-fingerprint-share-preview")
        runBlocking { assertTrue(host.load(api { history(0) }, false)) }
        assertNull(host.piece)
        assertFalse(host.canExport(old))
        untilGone("travel-fingerprint-share-preview")
        untilGone("travel-fingerprint-canvas")
        until("travel-fingerprint-empty")
        assertEquals(0, host.source?.countries?.size)
        runBlocking { assertTrue(host.load(api { history(40) }, false)) }
        assertNull(host.piece, "No earlier piece can stand in for changed private facts")
        runBlocking { host.build(UiStrings(UiLanguages.fromTag("en"))) }
        assertEquals(40, host.piece?.size)
        until("travel-fingerprint-canvas")
    }

    @Test
    fun removedHistoryCannotRenderDuringDelayedLedgerReceipt() = runBlocking {
        val storage = object : io.tripventory.shared.offline.OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var block = false
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() {
                if (block) { entered.complete(Unit); release.await() }
            }
        }
        val host = TravelFingerprintHost(OfflineReadCache(storage, "removed-history"))
        assertTrue(host.load(api { history(41) }, false))
        host.build(UiStrings(UiLanguages.fromTag("en")))
        val previous = assertNotNull(host.piece)
        storage.block = true
        val refresh = async { host.load(api { history(0) }, false) }
        storage.entered.await()
        assertNull(host.source)
        assertNull(host.piece, "The old countries are retired before any receipt suspends")
        assertFalse(host.canExport(previous))
        storage.release.complete(Unit)
        assertTrue(refresh.await())
        assertEquals(0, host.source?.countries?.size)
    }

    @Test
    fun hidingTheOverviewWithdrawsAnExistingOfferButKeepsItsUnseenReveal() = runBlocking {
        val host = TravelFingerprintHost(OfflineReadCache(MapSettings(), "hidden-overview"))
        val grown = history(41)
        assertTrue(host.load(api { grown.copy(countries = grown.countries.dropLast(1)) }, false))
        assertTrue(host.load(api { grown }, false))
        val news = assertNotNull(host.news)
        assertEquals(news, host.offer)
        host.watchNews(false)
        assertNull(host.offer)
        assertEquals(news, host.news, "Hiding the section is not a receipt for viewing the reveal")
        host.watchNews(true)
        assertNull(host.offer, "Do not replay a previously withdrawn notification")
        assertEquals(news, host.news)
    }

    @Test
    fun authoritativeRefusalRemovesPreviouslyVisibleArtworkAndExportAuthorization() = panel(
        390, 844, history(41), full = true,
    ) {
        until("travel-fingerprint-canvas")
        val previous = assertNotNull(host.piece)
        assertTrue(host.canExport(previous))
        runBlocking { host.load(api { throw ApiCallException(403, "synthetic refusal") }, false) }
        assertNull(host.source)
        assertNull(host.piece)
        assertTrue(!host.canExport(previous))
        untilGone("travel-fingerprint-canvas")
        until("travel-fingerprint-failed")
        runBlocking { host.load(api { history(40) }, false); host.build(UiStrings(UiLanguages.fromTag("en"))) }
        assertTrue(!host.canExport(previous))
        assertEquals(40, host.piece?.size)
        assertNull(host.news, "recovery starts a new quiet ledger baseline")
        until("travel-fingerprint-canvas")
    }

    @Test
    fun retiredLoginCannotRenderExportOrPersistItsLateFingerprint() = runBlocking {
        val cache = OfflineReadCache(MapSettings(), "same-subject-login")
        val strings = UiStrings(UiLanguages.fromTag("en"))
        var ownerCurrent = true
        val host = TravelFingerprintHost(cache, ownerCurrent = { ownerCurrent })
        host.load(api { history(40) }, false)
        host.build(strings)
        val previous = assertNotNull(host.piece)
        assertTrue(host.canExport(previous))
        val entered = CompletableDeferred<Unit>()
        val late = CompletableDeferred<TravelFingerprintDto>()
        val pending = async {
            host.load(object : TravelDataApi by nothing {
                override suspend fun travelFingerprint(): TravelFingerprintDto {
                    entered.complete(Unit)
                    return late.await()
                }
            }, false)
        }
        entered.await()
        ownerCurrent = false // generation changed before account UI is recomposed
        assertNull(host.source)
        assertNull(host.piece)
        assertTrue(!host.canExport(previous))
        late.complete(history(41)); pending.await()
        val retained = cache.load(OfflineReadCache.KEY_TRAVEL_FINGERPRINT,
            io.tripventory.shared.api.TravelFingerprintCacheDto.serializer())
        assertEquals(40, retained?.result?.countries?.size, "Late retired response must not enter the same-account cache")
        assertNull(host.news)
        assertNull(host.latest)
        val renewedHost = TravelFingerprintHost(cache, ownerCurrent = { true })
        renewedHost.load(api { history(42) }, false)
        renewedHost.build(strings)
        assertEquals(42, renewedHost.piece?.size)
        assertTrue(!host.canExport(previous))
    }

    @Test
    fun aNewCountryIsRevealedOnceAndCanBeWatchedAgain() = panel(390, 860, history(41), before = history(41).let { it.copy(countries = it.countries.dropLast(1)) }) {
        assertEquals(listOf("id-CHN").size, host.news?.countryIds?.size)
        until("travel-fingerprint-news")
        assertTrue("Your fingerprint just changed." in texts("travel-fingerprint-news"))
        until("travel-fingerprint-skip")
        for (i in 0 until 6) { frames(45); save("reveal-$i") }
        settle()
        assertEquals(41f, host.view.count)
        assertNull(host.news)
        click("travel-fingerprint-replay-news")
        assertNotNull(host.view.performance)
        click("travel-fingerprint-skip"); settle()
        assertEquals(41f, host.view.count)
    }

    @Test
    fun anImportOfOldFlightsIsCountedAlongAndEndsWithEverybody() {
        val all = history(41)
        val news = all.countries.filterIndexed { i, _ -> i % 4 == 2 }
        panel(390, 860, all, before = all.copy(countries = all.countries - news.toSet())) {
            until("travel-fingerprint-skip")
            assertEquals(news.map { it.geoEntityId }, host.latest?.countryIds)
            val seen = linkedSetOf<Int>()
            var i = 0
            while (host.view.performance != null && i++ < 600) { host.view.pose.arrival?.landed?.let(seen::add); frames(1) }
            assertTrue(seen.size > 5 && seen.last() == news.size, "$seen")
            settle()
            assertEquals(41f, host.view.count)
            assertNull(host.view.pose.arrival)
            until("travel-fingerprint-replay-news")
        }
    }

    @Test
    fun theFullViewExplainsACountryAndLeadsToTheCountry() = panel(390, 844, history(41, undated = 2), full = true) {
        until("travel-fingerprint-canvas"); settle(); save("full-phone")
        click("travel-fingerprint-list-open"); save("full-phone-list")
        assertTrue("2" in texts("travel-fingerprint-list"))
        click("travel-fingerprint-row-3"); settle(); save("full-phone-focus")
        assertEquals("Country #3", texts("travel-fingerprint-number"))
        assertTrue("First visit: August 9, 2004" in texts("travel-fingerprint-info"), texts("travel-fingerprint-info"))
        click("travel-fingerprint-open-country")
        assertEquals(1, profiles.size)
        click("travel-fingerprint-previous")
        val uncertain = texts("travel-fingerprint-info")
        assertTrue("First visit date unknown" in uncertain && "do not prove" in uncertain, uncertain)
        click("travel-fingerprint-info-close"); settle()
        assertNull(find("travel-fingerprint-info"))
        click("travel-fingerprint-back")
        assertEquals(listOf<AppRoute>(AppRoute.Overview), routes)
    }

    @Test
    fun timeRunsForwardStopsAndGoesBack() = panel(390, 844, history(41), full = true) {
        click("travel-fingerprint-play"); frames(60)
        assertTrue(host.view.playing && host.view.count < 41f)
        click("travel-fingerprint-pause")
        val at = host.view.count
        frames(20); assertEquals(at, host.view.count)
        click("travel-fingerprint-calendar"); frames(3)
        assertNull(find("travel-fingerprint-year-2005"))
        click("travel-fingerprint-year-picker")
        click("travel-fingerprint-year-2005"); frames(5)
        untilGone("travel-fingerprint-year-2005")
        assertEquals("2005", texts("travel-fingerprint-year-picker"))
        assertEquals("2005", texts("travel-fingerprint-counter").substringAfter("· "))
        save("full-phone-2005")
        click("travel-fingerprint-reset"); settle()
        assertEquals(41f, host.view.count)
    }

    @Test
    fun theArtworkCanStandAlone() = panel(390, 844, full = true) {
        click("travel-fingerprint-clean"); settle()
        assertNull(find("travel-fingerprint-back"))
        click("travel-fingerprint-controls")
        assertNotNull(find("travel-fingerprint-back"))
    }

    @Test
    fun demoCanExploreTheArtworkWithoutExportingIt() = panel(390, 844, full = true, demo = true) {
        until("travel-fingerprint-canvas")
        until("travel-fingerprint-list-open")
        assertNull(find("travel-fingerprint-share"))
        assertNull(find("travel-fingerprint-share-panel"))
    }

    @Test
    fun everyDesignCanBeChosenAndTheLoopSaysWhatItIs() = panel(390, 1400, full = true) {
        click("travel-fingerprint-share")
        assertNull(find("travel-fingerprint-canvas"), "the picture takes the place of the piece")
        for (design in FingerprintDesign.entries) { click("travel-fingerprint-design-${design.id}"); frames(2); save("share-${design.id}") }
        click("travel-fingerprint-material-black"); click("travel-fingerprint-format-1x1"); frames(2); save("share-black-square")
        click("travel-fingerprint-design-loop"); frames(3)
        assertTrue("15 seconds" in texts("travel-fingerprint-share-panel"))
        assertNotNull(find("travel-fingerprint-save-loop"))
        assertNull(find("travel-fingerprint-send"))
    }

    @Test
    fun largeTextSmallAndWideWindowsKeepTheirControls() {
        panel(360, 740, full = true, scale = 2f, locale = "de") { until("travel-fingerprint-play"); settle(); save("full-large-text"); assertTrue(until("travel-fingerprint-canvas").size.height > 180) }
        panel(844, 390, full = true) { until("travel-fingerprint-play"); settle(); save("full-landscape") }
        panel(1280, 800, history(133), full = true, pixels = 2f) { until("travel-fingerprint-play"); settle(); save("full-desktop"); click("travel-fingerprint-turn"); frames(150); click("travel-fingerprint-turn"); save("full-desktop-side") }
        panel(360, 760, scale = 2f, locale = "pl") { until("travel-fingerprint-open"); settle(); save("overview-large-text") }
    }

    private fun without(count: Int) = history(41).let { it.copy(countries = it.countries.dropLast(count)) }

    @Test
    fun aBarOffersNewCountriesOnceAndLeadsToTheFullView() {
        panel(390, 760, history(41), before = without(1), bar = AppRoute.Flights) {
            assertTrue(texts("travel-fingerprint-bar-text").startsWith("New country: "), texts("travel-fingerprint-bar-text")); save("bar-one")
            click("travel-fingerprint-bar-open")
            assertEquals(listOf<AppRoute>(AppRoute.TravelFingerprint), routes)
            runBlocking { host.reveal(reducedMotion = false) }; frames(3)
            assertNull(find("travel-fingerprint-bar"), "watching the reveal takes the offer back")
        }
        panel(360, 760, history(41), before = without(12), bar = AppRoute.FlightImport, scale = 2f, locale = "pl") {
            assertTrue("12" in texts("travel-fingerprint-bar-text")); save("bar-large-text")
            click("travel-fingerprint-bar-close"); assertNull(find("travel-fingerprint-bar"))
            assertNotNull(host.news, "the Overview keeps the reveal for later")
            runBlocking { host.load(api { history(41) }, false) }
            assertNull(host.offer, "the same news are not offered twice")
        }
    }

    @Test
    fun theBarStaysAwayFromImmersivePlacesAndFromAFirstSight() {
        panel(390, 760, history(41), before = without(1), bar = AppRoute.TravelStory()) { frames(120); assertNull(find("travel-fingerprint-bar")) }
        panel(390, 760, history(41), bar = AppRoute.Flights) { assertNull(host.offer); frames(120); assertNull(find("travel-fingerprint-bar")) }
    }

    @Test
    fun theFullViewPlaysWaitingNewsAtOnce() = panel(390, 844, history(41), before = without(3), full = true) {
        until("travel-fingerprint-skip"); frames(100); save("full-reveal")
        assertNotNull(host.view.performance); assertNull(host.news)
        settle(); until("travel-fingerprint-replay-news"); save("full-reveal-after")
        assertEquals(41f, host.view.count)
    }
}
