package io.tripventory.compose.timelinefilm

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.motion.LocalMotionAppInForeground
import io.tripventory.compose.story.StoryApi
import io.tripventory.shared.api.ExchangeFile
import io.tripventory.shared.api.ExchangePreview
import io.tripventory.shared.api.SavedJourneyDto
import io.tripventory.shared.api.SavedJourneyMemberDto
import io.tripventory.shared.api.StoryCommitRequestDto
import io.tripventory.shared.api.StoryCommitResponseDto
import io.tripventory.shared.api.StoryJourneyDraftDto
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.api.StoryVisitDraftDto
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.domain.timeline.TimelineDemo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The page with an invented file, an invented account and an encoder that writes nothing. */
@OptIn(InternalComposeUiApi::class)
class TimelineScreenTest {
    @BeforeTest fun start() { registerSkikoComposeImplementation(); runBlocking { UiLanguages.fromTag("pl").let { UiStrings.ensureLoaded(it); TerritoryNames.ensureLoaded(it) } } }
    @AfterTest fun stop() = clearSkikoComposeImplementation()

    private class Recorder(private val able: Boolean = true, private val ignoreCancel: Boolean = false) : TimelineRecorder {
        val log = mutableListOf<String>()
        var finish: CompletableDeferred<Unit>? = null
        var saveGate: CompletableDeferred<Unit>? = null
        override suspend fun able() = able
        override suspend fun record(frames: Int, draw: (Int, androidx.compose.ui.graphics.Canvas) -> Unit, progress: (Int) -> Unit): TimelineVideo {
            log += "start $frames"
            draw(frames - 1, androidx.compose.ui.graphics.Canvas(ImageBitmap(1080, 1920))); progress(40)
            try { finish?.await() } catch (e: kotlinx.coroutines.CancellationException) { log += "cancelled"; if (!ignoreCancel) throw e }
            return object : TimelineVideo {
                override val bytes = 24_000_000L
                override val canShare = true
                override suspend fun save(name: String, valid: () -> Boolean): Boolean {
                    if (saveGate != null) {
                        log += "handoff-wait"
                        try { saveGate?.await() } catch (e: kotlinx.coroutines.CancellationException) { if (!ignoreCancel) throw e }
                    }
                    return valid().also { if (it) log += "save $name" }
                }
                override suspend fun share(name: String, valid: () -> Boolean) = valid().also { if (it) log += "share $name" }
                override fun release() { log += "release" }
            }
        }
    }

    /** What the server keeps, in memory: the same answers to the same operation, and versions of entries. */
    private class Account {
        val calls = mutableListOf<String>()
        val visits = mutableListOf<VisitEpisodeDto>()
        val journeys = mutableListOf<SavedJourneyDto>()
        val files = mutableListOf<String>()
        private val done = mutableMapOf<String, StoryCommitResponseDto>()
        private val versions = mutableMapOf<String, Map<String, Long>>()
        private val undone = mutableMapOf<String, io.tripventory.shared.api.TimelineUndoResultDto>()
        var breakOnce = false
        var undoBeforeReplay = false
        private inline fun <reified T> proxy(crossinline answer: (String, Array<Any?>) -> Any?): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { self, method, args ->
            when (method.name) { "equals" -> self === args[0]; "hashCode" -> System.identityHashCode(self); "toString" -> "fake"; else -> try { answer(method.name, args ?: emptyArray()) } catch (e: InvocationTargetException) { throw e.targetException } }
        } as T
        val travels = proxy<TravelDataApi> { name, args -> calls += name; when (name) { "listVisits" -> visits.toList(); "deleteVisit" -> visits.removeAll { it.id == args[0] }.let { }; else -> throw UnsupportedOperationException(name) } }
        val stories = proxy<StoryApi> { name, args -> calls += name; when (name) {
            "previewExchange" -> preview(args[0] as ExchangeFile)
            "commitTimeline" -> commit(args[0] as StoryCommitRequestDto)
            "timelineReceipts" -> done.values.map { io.tripventory.shared.api.TimelineImportReceiptDto(it.operationId, "2027-01-02", it.createdVisitIds.size, it.createdJourneyIds.size, undone[it.operationId]) }
            "undoTimeline" -> undo(args[0] as String)
            "listJourneys" -> journeys.toList()
            "deleteJourney" -> { val j = journeys.first { it.id == args[0] }; journeys.remove(j); if (args[1] == true) visits.removeAll { v -> j.members.any { it.activityId == v.activityId } } }
            else -> throw UnsupportedOperationException(name)
        } }
        private fun preview(file: ExchangeFile): ExchangePreview {
            val text = Base64.decode(file.base64).decodeToString(); files += text
            val journeys = Json.parseToJsonElement(text).jsonObject.getValue("journeys").jsonArray.mapIndexed { j, journey ->
                StoryJourneyDraftDto("j$j", journey.jsonObject.getValue("title").jsonPrimitive.content, visits = journey.jsonObject.getValue("visits").jsonArray.mapIndexed { i, v ->
                    val place = v.jsonObject.getValue("place").jsonObject; val time = v.jsonObject["time"]?.jsonObject
                    val name = place.getValue("name").jsonPrimitive.content
                    StoryVisitDraftDto("j$j-$i", name, geoEntityId = "geo-$name", displayName = name, needsResolution = false,
                        time = StoryTimeDto(startsOn = time?.get("startsOn")?.jsonPrimitive?.content, endsOn = time?.get("endsOn")?.jsonPrimitive?.content))
                })
            }
            return ExchangePreview(journeys, "operation-${text.hashCode()}")
        }
        private fun commit(request: StoryCommitRequestDto): StoryCommitResponseDto {
            assertTrue(request.standaloneFlights.isEmpty() && request.journeys.all { it.flights.isEmpty() }, "A flight must never come from positions")
            val answer = done[request.operationId]?.let { old -> if (request.operationId in undone) old.copy(replayed = true, createdVisitIds = emptyList(), createdJourneyIds = emptyList(), timelineUndone = true) else old.copy(replayed = true) } ?: run {
                val made = request.journeys.map { j ->
                    val rows = j.visits.map { v -> VisitEpisodeDto("v${visits.size}-${v.clientKey}-${done.size}", "a${v.clientKey}-${done.size}", v.geoEntityId!!, v.displayName!!, "DATE_RANGE", v.time.startsOn, v.time.endsOn, source = "TRAVEL_STORY", rowVersion = 1) }
                    visits += rows
                    SavedJourneyDto("journey-${j.clientKey}-${done.size}", "ja-${j.clientKey}", j.title, members = rows.map { SavedJourneyMemberDto(it.id, it.activityId, "VISIT", displayName = it.placeName) }) to rows
                }
                journeys += made.map { it.first }
                StoryCommitResponseDto(request.operationId, made.map { it.first.id }, made.flatMap { it.second }.map { it.id })
            }.also { made ->
                if (request.operationId !in done) {
                    done[request.operationId] = made
                    versions[request.operationId] = visits.filter { it.id in made.createdVisitIds }.associate { it.id to it.rowVersion }
                }
            }
            if (breakOnce) { breakOnce = false; if (undoBeforeReplay) undo(request.operationId); throw java.io.IOException("the answer was lost") }
            return answer
        }
        private fun undo(id: String): io.tripventory.shared.api.TimelineUndoResultDto = undone[id] ?: run {
            val receipt = done.getValue(id)
            val original = versions.getValue(id)
            val present = visits.filter { it.id in original }
            val removable = present.filter { original[it.id] == it.rowVersion }
            val removed = removable.mapTo(hashSetOf()) { it.id }
            val empty = journeys.filter { it.id in receipt.createdJourneyIds && it.members.all { m -> m.memberId in removed } }
            visits.removeAll { it.id in removed }
            journeys.removeAll { it in empty }
            io.tripventory.shared.api.TimelineUndoResultDto(id, removable.size, present.size-removable.size, original.size-present.size,
                empty.size, receipt.createdJourneyIds.size-empty.size).also { undone[id] = it }
        }

    }

    private class Screen(val scene: ImageComposeScene) {
        private var time = 0L
        private fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap { all(it) }
        fun nodes(): List<SemanticsNode> = scene.semanticsOwners.flatMap { all(it.unmergedRootSemanticsNode) }
        fun find(tag: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        fun frames(n: Int) = repeat(n) { time += 16_666_667; scene.render(time).close(); Thread.sleep(2) }
        fun until(tag: String): SemanticsNode { repeat(900) { find(tag)?.let { return it }; frames(1); Thread.sleep(8) }; error("$tag never appeared: ${nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }}") }
        fun gone(tag: String) { repeat(600) { if (find(tag) == null) return; frames(1); Thread.sleep(8) }; error("$tag stayed") }
        fun click(tag: String) {
            var node = until(tag)
            repeat(200) { if (SemanticsProperties.Disabled in node.config) { frames(1); Thread.sleep(5); node = until(tag) } }
            assertNull(node.config.getOrNull(SemanticsProperties.Disabled), "$tag is disabled")
            assertNotNull(node.config.getOrNull(SemanticsActions.OnClick), tag).action!!.invoke(); frames(6)
        }
        fun text(tag: String): String = until(tag).let { n -> all(n).flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.joinToString(" ") }
        fun spoken() = until("timeline-preview").config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()
        fun enabled(tag: String) = SemanticsProperties.Disabled !in until(tag).config
        fun tags(prefix: String) = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }.filter { it.startsWith(prefix) }.distinct()
        fun shot(name: String) { System.getenv("TRIPVENTORY_TIMELINE_SHOTS")?.let { dir -> time += 16_666_667; scene.render(time).use { File(dir).mkdirs(); File(dir, "$name.png").writeBytes(it.encodeToData()!!.bytes) } } }
    }

    private class Memory(private val text: ByteArray) : TimelineSource {
        var reads = 0
        override val bytes = text.size.toLong()
        override suspend fun read(onPiece: suspend (ByteArray, Int) -> Unit) { reads++; var at = 0; while (at < text.size) { val n = minOf(65_536, text.size - at); onPiece(text.copyOfRange(at, at + n), n); at += n } }
    }

    private val history = Memory(TimelineDemo.export().text().encodeToByteArray())
    private val saved = mutableListOf<Pair<String, ByteArray>>()
    private var signIns = 0
    private fun screen(recorder: TimelineRecorder?, account: Account? = null, width: Int = 390, height: Int = 4200, places: Boolean = false, choices: List<TimelineSource?> = listOf(history), heldChooser: (((TimelineSource?) -> Unit) -> Unit)? = null, currentSession: () -> Boolean = { true }, check: Screen.() -> Unit) {
        val next = choices.iterator()
        val scene = ImageComposeScene(width, height, Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides UiStrings(UiLanguages.fromTag("pl")), LocalMotionAppInForeground provides true) {
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                        val page = androidx.compose.runtime.remember(account) { account?.let { TimelineAccount(it.stories, it.travels, null, {}, null) } }
                        TimelineScreen(rememberTimelineDesk(), page, places, {}, { signIns++ }, null, "https://example.test/timeline", { name, _, bytes, _ -> saved += name to bytes; true }, recorder, { done -> { if (heldChooser != null) heldChooser(done) else done(next.next()) } }, sessionCurrent = currentSession)
                    }
                }
            }
        }
        try { Screen(scene).check() } finally { scene.close() }
    }

    @Test fun aGuestGetsTheWholeFilmAndNothingAsksForAnAccount() {
        val recorder = Recorder()
        screen(recorder) {
            until("timeline-choose"); shot("1-start")
            click("timeline-choose"); until("timeline-save"); shot("2-film")
            assertTrue("2026" in spoken(), spoken())
            // The film says nothing about home and work.
            assertFalse("Łódź" in spoken(), spoken())
            click("timeline-save"); until("timeline-result")
            assertEquals(listOf("start 3600", "save tripventory-2026-60s.mp4"), recorder.log)
            click("timeline-share"); frames(10)
            // The same film is not made twice.
            assertEquals("share tripventory-2026-60s.mp4", recorder.log.last()); assertEquals(1, recorder.log.count { it.startsWith("start") })
            click("timeline-long"); frames(20)
            assertEquals("release", recorder.log.last())
            assertTrue("zmienił" in text("timeline-result"), text("timeline-result"))
            click("timeline-save"); frames(20)
            assertEquals(listOf("start 5400", "save tripventory-2026-90s.mp4"), recorder.log.takeLast(2))
            assertEquals(1, history.reads)
        }
    }

    @Test fun aDeviceWithoutAnEncoderSaysSoBeforeTheFileIsChosen() = screen(Recorder(able = false)) {
        repeat(40) { if (find("timeline-ability") == null || "MP4" !in text("timeline-ability")) frames(2) }
        assertTrue("MP4" in text("timeline-ability"), text("timeline-ability"))
        click("timeline-choose"); until("timeline-preview")
        assertNull(find("timeline-save")); assertNotNull(find("timeline-unable"))
        click("timeline-publish"); click("timeline-save-cover"); until("timeline-publish-result")
        assertEquals("tripventory-line-9x16.png", saved.single().first)
    }

    @Test fun hidingSomethingStopsTheFilmThatWouldShowIt() {
        val recorder = Recorder().apply { finish = CompletableDeferred() }
        screen(recorder) {
            click("timeline-choose"); click("timeline-save"); until("timeline-making")
            click("timeline-customise"); assertTrue("Włochy" in spoken())
            click("timeline-country-ITA"); gone("timeline-making")
            assertEquals("cancelled", recorder.log.last())
            // The production atlas cannot certify whole-country avoidance from
            // simplified polygons. It must refuse the entire export, not show
            // a partial line that may disclose the selected hidden country.
            until("timeline-empty")
            assertTrue("bezpiecznie" in text("timeline-empty"))
            for (tag in listOf("timeline-preview", "timeline-save", "timeline-share", "timeline-publish")) assertNull(find(tag))
            assertFalse(recorder.log.any { it.startsWith("save ") || it.startsWith("share ") })
            click("timeline-undo"); until("timeline-preview")
            assertTrue("Włochy" in spoken())
            // A single journey can be left out and comes back with the same tap.
            val italy = tags("timeline-trip-").first { "Włochy" in text(it) }
            click(italy); frames(10); assertFalse("Rzym" in spoken() && "Kwiecień" in spoken(), spoken())
            assertNotNull(find("timeline-save")); shot("3-customise")
            click(italy); frames(10); assertTrue("Kwiecień: Włochy" in spoken(), spoken())
        }
    }

    @Test fun aLateEncoderCannotSaveARevokedFilm() {
        val recorder = Recorder(ignoreCancel = true).apply { finish = CompletableDeferred() }
        screen(recorder) {
            click("timeline-choose"); click("timeline-save"); until("timeline-making")
            click("timeline-customise"); click("timeline-country-ITA"); gone("timeline-making"); frames(20)
            assertTrue("cancelled" in recorder.log)
            assertEquals(1, recorder.log.count { it == "release" })
            assertFalse(recorder.log.any { it.startsWith("save ") || it.startsWith("share ") })
            until("timeline-empty")
            for (tag in listOf("timeline-preview", "timeline-save", "timeline-share", "timeline-publish")) assertNull(find(tag))
            // Explicitly undo the exclusion, then start a genuinely fresh film.
            // The late encoder must never be reused or handed off.
            recorder.finish = null
            click("timeline-undo"); until("timeline-save")
            click("timeline-save"); until("timeline-result")
            assertEquals(2, recorder.log.count { it.startsWith("start ") })
            assertEquals(1, recorder.log.count { it.startsWith("save ") })
        }
    }

    @Test fun delayedPickerFromRevokedLoginNeverOpensItsSource() {
        var current = true
        var callback: ((TimelineSource?) -> Unit)? = null
        val source = Memory(TimelineDemo.export().text().encodeToByteArray())
        screen(Recorder(), heldChooser = { callback = it }, currentSession = { current }) {
            click("timeline-choose"); assertNotNull(callback)
            current = false
            callback?.invoke(source); frames(20)
            assertEquals(0, source.reads)
            assertNotNull(find("timeline-choose")); assertNull(find("timeline-preview"))
        }
    }

    @Test fun changingTheFilmWhileDeliveryWaitsRevokesFinalHandoff() {
        val recorder = Recorder(ignoreCancel = true).apply { saveGate = CompletableDeferred() }
        screen(recorder) {
            click("timeline-choose"); click("timeline-save"); frames(20)
            assertTrue("handoff-wait" in recorder.log)
            click("timeline-customise"); click("timeline-country-ITA"); frames(20)
            assertTrue("release" in recorder.log)
            assertFalse(recorder.log.any { it.startsWith("save ") || it.startsWith("share ") })
        }
    }

    @Test fun guestSignInKeepsHistoryButDifferentOrReissuedLoginClearsIt() {
        val fence = TimelineSessionFence()
        val a = io.tripventory.compose.GoogleLoginGeneration("a")
        val aAgain = io.tripventory.compose.GoogleLoginGeneration("a")
        val b = io.tripventory.compose.GoogleLoginGeneration("b")
        assertFalse(fence.bind(null, null))
        assertFalse(fence.bind("a", a))
        assertFalse(fence.bind("a", a))
        assertTrue(fence.bind("a", aAgain))
        assertTrue(fence.bind("b", b))
        assertTrue(fence.bind(null, null))
        fence.reset()
        assertFalse(fence.bind("a", a))
    }

    @Test fun anOldTicketCannotFinishANewerOperation() {
        val fence = TimelineExportFence()
        val old = assertNotNull(fence.begin())
        assertNull(fence.begin())
        fence.invalidate()
        val current = assertNotNull(fence.begin())
        fence.finish(old)
        assertFalse(fence.owns(old)); assertTrue(fence.owns(current))
        fence.finish(current)
        assertNotNull(fence.begin())
    }

    @Test fun theExampleIsNeverImported() = screen(Recorder(), Account()) {
        click("timeline-demo"); until("timeline-save")
        assertNotNull(find("timeline-demo-note")); assertNull(find("timeline-import"))
    }

    @Test fun aGuestIsToldWhatSigningInIsFor() = screen(Recorder()) {
        click("timeline-choose"); click("timeline-import"); shot("4-guest-import")
        click("timeline-sign-in"); assertEquals(1, signIns)
        assertNull(find("timeline-compare"))
    }

    @Test fun onlyChosenVisitsReachTheAccountAndOneTapTakesThemBack() {
        val account = Account()
        screen(Recorder(), account) {
            click("timeline-choose"); click("timeline-import"); frames(10)
            // Film only is the default, and opening the panel compares nothing.
            assertNull(find("timeline-compare")); assertTrue(account.files.isEmpty())
            click("timeline-mode-chosen"); until("timeline-compare")
            assertFalse(enabled("timeline-compare"))
            val rows = tags("timeline-visit-"); assertTrue(rows.size > 5)
            val rome = rows.filter { "Rzym" in text(it) }
            assertEquals(2, rome.size, "A real return is a second visit")
            rome.forEach { click(it) }
            click("timeline-compare"); until("timeline-add-visits"); shot("5-balance")
            assertEquals(1, account.files.size)
            for (secret in listOf("latLng", "placeId", "synthetic", "coordinates", "INFERRED", "FLYING", "51.77", "41.89")) assertFalse(secret in account.files.single(), secret)
            assertTrue(account.visits.isEmpty(), "Comparing saves nothing")
            assertTrue("2" in text("timeline-add-visits"))
            account.breakOnce = true // The answer is lost, the save is not.
            click("timeline-add-visits"); until("timeline-import-undo"); shot("6-added")
            assertEquals(listOf("2026-04-18" to "2026-04-20", "2026-10-16" to "2026-10-19"), account.visits.map { it.startsOn to it.endsOn })
            click("timeline-import-undo"); gone("timeline-import-undo")
            assertTrue(account.visits.isEmpty() && account.journeys.isEmpty())
            // The same batch can come back after an undo, although the server remembers its number.
            click("timeline-mode-film"); click("timeline-mode-chosen"); click("timeline-compare"); click("timeline-add-visits"); until("timeline-import-undo")
            assertEquals(2, account.visits.size)
            // Something the person wrote afterwards stays.
            account.visits[0] = account.visits[0].copy(notes = "mine", rowVersion = 2)
            click("timeline-import-undo"); gone("timeline-import-undo")
            assertEquals(listOf("mine"), account.visits.map { it.notes })
        }
    }

    @Test fun correctingAStayRequiresAnotherExplicitImportComparison() {
        val account = Account()
        screen(Recorder(), account, places = true) {
            click("timeline-choose"); click("timeline-import"); click("timeline-mode-chosen")
            click(tags("timeline-visit-").first()); click("timeline-compare"); until("timeline-add-visits")
            // Correct an actual row in the local findings drawer after comparing.
            click(tags("timeline-no-").first()); gone("timeline-add-visits")
            assertNotNull(find("timeline-compare")); assertTrue(account.visits.isEmpty())
            assertFalse(account.calls.contains("commitTimeline"))
        }
    }

    @Test fun anUndoneAmbiguousReceiptRequiresAnotherExplicitSaveTap() {
        val account = Account().apply { breakOnce = true; undoBeforeReplay = true }
        screen(Recorder(), account) {
            click("timeline-choose"); click("timeline-import"); click("timeline-mode-chosen")
            click(tags("timeline-visit-").first()); click("timeline-compare"); until("timeline-add-visits")
            click("timeline-add-visits"); until("timeline-import-message")
            assertTrue(account.visits.isEmpty())
            assertEquals(2, account.calls.count { it == "commitTimeline" }, "Retry uses the same undone operation, no automatic new operation")
            click("timeline-add-visits"); until("timeline-import-undo")
            assertEquals(1, account.visits.size)
        }
    }

    @Test fun receiptsSurviveANewScreenAndDrawerUndoUpdatesTheInlineResult() {
        val account = Account()
        screen(Recorder(), account) {
            click("timeline-choose"); click("timeline-import"); click("timeline-mode-chosen")
            click(tags("timeline-visit-").first()); click("timeline-compare"); click("timeline-add-visits"); until("timeline-import-undo")
            click("timeline-receipts"); repeat(30) { frames(2) }
            click(tags("timeline-receipt-undo-").single()); gone("timeline-import-undo")
            assertTrue(account.visits.isEmpty())
            click("timeline-mode-film"); click("timeline-mode-chosen"); click("timeline-compare"); click("timeline-add-visits"); until("timeline-import-undo")
            assertEquals(1, account.visits.size)
        }
        screen(Recorder(), account) {
            click("timeline-receipts"); repeat(40) { frames(2) }
            click(tags("timeline-receipt-undo-").single()); frames(20)
            assertTrue(account.visits.isEmpty())
            assertNotNull(find("timeline-choose")) // No source file was opened to recover the receipt.
        }
    }

    @Test fun whatIsAlreadyThereIsNotAddedAgain() {
        val account = Account()
        account.visits += VisitEpisodeDto("old", "old", "geo-Rome", "Rome", "EXACT_DAY", "2026-04-19", "2026-04-19", source = "MANUAL", notes = "kept", rowVersion = 4)
        account.visits += VisitEpisodeDto("vague", "vague", "geo-Athens", "Athens", "YEAR", "2026-01-01", "2026-12-31", source = "MANUAL", rowVersion = 1)
        screen(Recorder(), account) {
            click("timeline-choose"); click("timeline-import"); click("timeline-mode-all"); until("timeline-compare")
            assertFalse(enabled("timeline-compare"), "The gaps have to be seen first")
            click("timeline-gaps-seen"); click("timeline-compare"); until("timeline-balance")
            val balance = text("timeline-balance")
            // The vague year, and the one visit of the example whose own days are not known.
            assertTrue("już w historii: 1" in balance && "wymagają decyzji: 2" in balance, balance)
            click("timeline-add-visits"); until("timeline-import-undo")
            assertEquals(1, account.visits.count { it.geoEntityId == "geo-Athens" })
            assertEquals(2, account.visits.count { it.geoEntityId == "geo-Rome" }, "Only the October return is new")
            val size = account.visits.size
            click("timeline-mode-film"); click("timeline-mode-all"); click("timeline-gaps-seen"); click("timeline-compare"); until("timeline-balance")
            assertFalse(enabled("timeline-add-visits")); assertEquals(size, account.visits.size)
        }
    }

    @Test fun theYearOfTheFilmNeverMovesTheImportRange() = screen(Recorder(), Account(), choices = listOf(twoYears())) {
        click("timeline-choose"); click("timeline-import"); click("timeline-mode-chosen")
        val before = tags("timeline-visit-")
        assertTrue("2026" in spoken() && "Włochy" in spoken() && "Norwegia" !in spoken(), spoken())
        click("timeline-year-2025"); frames(10)
        assertTrue("2025" in spoken() && "Norwegia" in spoken(), spoken()); assertEquals(before, tags("timeline-visit-"))
        click("timeline-import-film-range"); frames(10)
        assertTrue(tags("timeline-visit-").size < before.size)
    }

    @Test fun findingsQuestionsAndASecondPhone() = screen(Recorder(), places = true, choices = listOf(history, history, second())) {
        click("timeline-choose"); until("timeline-recovered"); shot("7-found")
        assertNotNull(find("timeline-coverage")); assertNotNull(find("timeline-scrub"))
        click("timeline-add-file"); until("timeline-add-same")
        click("timeline-add-file"); until("timeline-add-accept")
        val before = spoken()
        assertFalse("Norwegia" in before)
        click("timeline-add-accept"); until("timeline-detach-1"); frames(20)
        assertTrue("Norwegia" in spoken(), spoken())
        click("timeline-detach-0"); frames(5)
        repeat(400) { if (spoken() != before && "Włochy" !in spoken()) return@screen; frames(1); Thread.sleep(5) }
        error("The first phone stayed: ${spoken()}")
    }

    private fun twoYears() = Memory(io.tripventory.shared.domain.timeline.TimelineSynthetic(60).apply {
        fun at(year: Int, month: Int, day: Int, hour: Int) = io.tripventory.shared.domain.timeline.TimelineSynthetic.at(year, month, day, hour)
        val home = 51.77 to 19.46
        for ((year, place) in listOf(2025 to (59.9139 to 10.7522), 2026 to (41.8925 to 12.4850))) {
            for (week in 0..5) for (d in 0..2) visit(at(year, 3, 2 + d, 20) + week * 7 * 86_400, 600, home.first, home.second, "INFERRED_HOME")
            move(at(year, 6, 10, 8), 150, "FLYING", home, place); visit(at(year, 6, 10, 13), 60 * 40, place.first, place.second); move(at(year, 6, 12, 8), 150, "FLYING", place, home)
            for (d in 0..3) visit(at(year, 6, 12 + d, 20), 600, home.first, home.second, "INFERRED_HOME")
        }
    }.text().encodeToByteArray())

    private fun second() = Memory(io.tripventory.shared.domain.timeline.TimelineSynthetic(60).apply {
        fun day(d: Int, h: Int) = io.tripventory.shared.domain.timeline.TimelineSynthetic.at(2026, 12, d, h)
        val home = 51.77 to 19.46
        val oslo = 59.9139 to 10.7522
        // This phone adds a complete journey in the gap between the first
        // phone's Thu/Fri work observations, not simultaneous home and Norway.
        visit(day(12, 5), 90, home.first, home.second, "INFERRED_HOME")
        move(day(12, 8), 160, "FLYING", 51.72 to 19.40, 60.19 to 11.10)
        visit(day(12, 12), 60 * 40, oslo.first, oslo.second)
        move(day(14, 8), 300, "IN_TRAIN", oslo, 60.3913 to 5.3221)
        visit(day(14, 14), 60 * 20, 60.3913, 5.3221)
        move(day(15, 13), 160, "FLYING", 60.29 to 5.22, 51.72 to 19.40)
        visit(day(15, 17), 600, home.first, home.second, "INFERRED_HOME")
        visit(day(21, 12), 600, home.first, home.second, "INFERRED_HOME")
    }.text().encodeToByteArray())

    @Test fun aBrokenFileSaysSoAndLeavesNothing() = screen(Recorder(), choices = listOf(Memory("{\"semanticSegments\": [{\"startTime\":".encodeToByteArray()), Memory("{\"a\":1}".encodeToByteArray()), null, history)) {
        click("timeline-choose"); assertTrue("uszkodzony" in text("timeline-problem"), text("timeline-problem"))
        click("timeline-choose"); frames(40); assertTrue("Osi czasu" in text("timeline-problem") || "Timeline" in text("timeline-problem"), text("timeline-problem"))
        click("timeline-choose"); click("timeline-choose"); until("timeline-save")
    }

    @Test fun wideScreen() = screen(Recorder(), Account(), width = 1280, height = 1500) {
        click("timeline-choose"); until("timeline-save"); shot("8-wide")
    }
}
