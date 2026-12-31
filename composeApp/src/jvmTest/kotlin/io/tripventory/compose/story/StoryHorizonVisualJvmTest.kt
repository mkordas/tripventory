package io.tripventory.compose.story

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import io.tripventory.compose.TravelDataApi
import io.tripventory.shared.api.StoryFlightDraftDto
import io.tripventory.shared.api.StoryMissingFlightDto
import io.tripventory.shared.api.StoryReconstructionDto
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.overview.FirstAtlasEntry
import io.tripventory.compose.platform.StoryRecorderError
import io.tripventory.compose.platform.StoryRecordingState
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Verifies real Skia rendering, height- and width-aware responsive geometry, minimum 48 dp touch
 * targets, modifier width caps, and voice-unsupported promotion across Travel Story entry and
 * recording screens. Writes actual PNG frames when `-Dstory.renderDir=<path>` is provided.
 */
class StoryHorizonVisualJvmTest {
    private val enStrings = UiStrings(UiLanguages.fromTag("en"))
    private val plStrings = UiStrings(UiLanguages.fromTag("pl"))
    private val renderDir: File? = System.getenv("STORY_RENDER_DIR")?.takeIf { it.isNotBlank() }?.let {
        File(it).apply { mkdirs() }
    }

    @Test
    fun `first atlas entry adapts cleanly across all target viewports and font scales`() {
        runBlocking { WorldMapData.ensureLoaded() }
        val viewports = listOf(
            Triple("entry-320x640", 320, 640),
            Triple("entry-360x740", 360, 740),
            Triple("entry-375x812", 375, 812),
            Triple("entry-390x844", 390, 844),
            Triple("entry-412x915", 412, 915),
            Triple("entry-430x932", 430, 932),
            Triple("entry-600x960", 600, 960),
            Triple("entry-840x1180", 840, 1180),
            Triple("entry-1280x800", 1280, 800),
            Triple("entry-1440x1000", 1440, 1000),
            Triple("entry-landscape-844x390", 844, 390),
        )

        val errors = mutableListOf<String>()
        for ((name, w, h) in viewports) {
            renderAndVerify(name, w, h, fontScale = 1f, strings = enStrings) {
                FirstAtlasEntry(
                    onImportFlights = {},
                    onAddFlight = {},
                    onMarkPlace = {},
                    onSkip = {},
                    onStartVoiceStory = {},
                    onStartTextStory = {},
                    viewportHeight = h.dp
                )
            }.use { ctx ->
                val voice = ctx.findByTag("first-atlas-story-voice")
                val text = ctx.findByTag("first-atlas-story-text")
                val import = ctx.findByTag("first-atlas-import")
                val manual = ctx.findByTag("first-atlas-add-manual")
                val skip = ctx.findByTag("first-atlas-skip")
                if (voice == null || text == null || import == null || manual == null || skip == null) {
                    errors += "$name missing required control"
                    return@use
                }
                if (voice.boundsInRoot.height < 48f) errors += "$name voice target < 48dp (${voice.boundsInRoot.height})"
                if (manual.boundsInRoot.height < 48f) errors += "$name manual target < 48dp (${manual.boundsInRoot.height})"
                if (skip.boundsInRoot.height < 48f) errors += "$name skip target < 48dp (${skip.boundsInRoot.height})"
                if (w == 600) {
                    val rowRight = maxOf(text.boundsInRoot.right, import.boundsInRoot.right)
                    val rowLeft = minOf(text.boundsInRoot.left, import.boundsInRoot.left)
                    if (rowRight - rowLeft > 441f) errors += "600dp tablet actions exceeded 440dp cap: ${rowRight - rowLeft}"
                }
                for (node in listOf(voice, text, import, manual, skip)) {
                    if (node.boundsInRoot.left < -1f || node.boundsInRoot.right > w + 1f) {
                        errors += "$name horizontally clipped: ${node.boundsInRoot}"
                    }
                }
            }
        }
        assertTrue(errors.isEmpty(), errors.joinToString("\n"))

        // Verify 130%, 150%, 200% font scales and long PL copy on 390x844 phone.
        for ((name, fs, strings) in listOf(
            Triple("entry-390-fs130", 1.3f, enStrings),
            Triple("entry-390-fs150", 1.5f, enStrings),
            Triple("entry-390-fs200", 2.0f, enStrings),
            Triple("entry-390-pl", 1.0f, plStrings),
        )) {
            renderAndVerify(name, 390, 844, fontScale = fs, strings = strings) {
                FirstAtlasEntry(
                    onImportFlights = {},
                    onAddFlight = {},
                    onMarkPlace = {},
                    onSkip = {},
                    onStartVoiceStory = {},
                    onStartTextStory = {},
                    viewportHeight = 844.dp
                )
            }.use { ctx ->
                val text = ctx.findByTag("first-atlas-story-text")!!
                val import = ctx.findByTag("first-atlas-import")!!
                if (fs >= 1.3f) {
                    // Stacked tiles must share the same left edge and sit vertically separated.
                    assertEquals(text.boundsInRoot.left, import.boundsInRoot.left, 2f, "$name tiles must stack at >=1.3x")
                    assertTrue(import.boundsInRoot.top >= text.boundsInRoot.bottom - 1f, "$name tiles overlap")
                }
                assertTrue(text.boundsInRoot.right <= 391f && import.boundsInRoot.right <= 391f, "$name horizontal overflow")
            }
        }
    }

    @Test
    fun `voice unsupported promotes text hero button without duplicate tile`() {
        runBlocking { WorldMapData.ensureLoaded() }
        renderAndVerify("entry-390-no-voice", 390, 844, fontScale = 1f, strings = enStrings) {
            FirstAtlasEntry(
                onImportFlights = {},
                onAddFlight = {},
                onMarkPlace = {},
                onSkip = {},
                onStartVoiceStory = null,
                onStartTextStory = {},
                viewportHeight = 844.dp
            )
        }.use { ctx ->
            assertNull(ctx.findByTag("first-atlas-story-voice"), "Dead mic must not render when voice is unsupported")
            assertNotNull(ctx.findByTag("first-atlas-story-text"), "Promoted text hero must render")
            assertNotNull(ctx.findByTag("first-atlas-import"), "Import flights must remain available")
            assertEquals(1, ctx.countByTag("first-atlas-story-text"), "No duplicate text-entry actions allowed")
        }
    }

    @Test
    fun `recording controls show recognition and stay reachable above a long transcript`() {
        runBlocking { WorldMapData.ensureLoaded() }
        val viewports = listOf(Triple(320, 640, 2f), Triple(360, 740, 1f), Triple(1440, 900, 1f))
        for ((width, height, scale) in viewports) {
            for (state in listOf(StoryRecordingState.RECORDING, StoryRecordingState.PAUSED, StoryRecordingState.STOPPED)) {
                renderAndVerify("recording-$state-pl-$width", width, height, fontScale = scale, strings = plStrings) {
                    StoryRecordingScreen(
                        recordingState = state,
                        elapsedSeconds = 83,
                        amplitude = 0f,
                        transcriptPreview = "Pamiętam podróż do Sieny. ".repeat(80),
                        recorderError = null,
                        backgroundNotice = null,
                        completedChunksCount = 2,
                        onPause = {}, onResume = {}, onStop = {}, onFinish = {}, onDiscardConfirmed = {}, onPasteInstead = {}
                    )
                }.use { ctx ->
                    assertEquals(0, ctx.countByTag("story-record-sync-status"))
                    val finish = checkNotNull(ctx.findByTag("story-record-finish"))
                    val label = finish.children.single {
                        it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == "Rozpoznaj"
                    }
                    assertTrue(label.boundsInRoot.width > 0 && label.boundsInRoot.height > 0, "Hidden label at $width")
                    val actions = mutableListOf("discard", "finish", "paste-instead")
                    if (state != StoryRecordingState.STOPPED) {
                        actions += "stop"
                        actions += if (state == StoryRecordingState.PAUSED) "resume" else "pause"
                    }
                    for (action in actions) {
                        val bounds = checkNotNull(ctx.findByTag("story-record-$action")).boundsInRoot
                        assertTrue(bounds.width >= 48f && bounds.height >= 48f, "$state $action too small $bounds")
                        assertTrue(bounds.left >= 0 && bounds.right <= width && bounds.top >= 0 && bounds.bottom <= height,
                            "$state $action clipped $bounds")
                    }
                }
            }
        }
    }

    @Test
    fun `renders orbital horizon hero recording and writing states for visual review`() {
        runBlocking { WorldMapData.ensureLoaded() }
        renderAndVerify("horizon-390x200", 390, 200, fontScale = 1f, strings = enStrings) {
            EarthHorizonArt(height = 200.dp, modifier = Modifier.fillMaxWidth())
        }.close()
        renderAndVerify("horizon-1440x320", 1440, 320, fontScale = 1f, strings = enStrings) {
            EarthHorizonArt(height = 320.dp, modifier = Modifier.fillMaxWidth())
        }.close()
        renderAndVerify("recording-390x844", 390, 844, fontScale = 1f, strings = enStrings) {
            StoryRecordingScreen(
                recordingState = StoryRecordingState.RECORDING,
                elapsedSeconds = 83,
                amplitude = 0.55f,
                transcriptPreview = "",
                recorderError = null,
                backgroundNotice = null,
                onPause = {}, onResume = {}, onStop = {}, onFinish = {}, onDiscardConfirmed = {}, onPasteInstead = {}
            )
        }.close()
        renderAndVerify("recording-paused-390x844", 390, 844, fontScale = 1f, strings = enStrings) {
            StoryRecordingScreen(
                recordingState = StoryRecordingState.PAUSED,
                elapsedSeconds = 83,
                amplitude = 0f,
                transcriptPreview = "In 1997 I went to Italy with my parents...",
                recorderError = null,
                backgroundNotice = null,
                completedChunksCount = 2,
                onPause = {}, onResume = {}, onStop = {}, onFinish = {}, onDiscardConfirmed = {}, onPasteInstead = {}
            )
        }.close()
        renderAndVerify("recording-unavailable-390x844", 390, 844, fontScale = 1f, strings = enStrings) {
            StoryRecordingScreen(
                recordingState = StoryRecordingState.IDLE,
                elapsedSeconds = 0,
                amplitude = 0f,
                transcriptPreview = "",
                recorderError = StoryRecorderError.UNAVAILABLE,
                backgroundNotice = null,
                onPause = {}, onResume = {}, onStop = {}, onFinish = {}, onDiscardConfirmed = {}, onPasteInstead = {}
            )
        }.close()
        renderAndVerify("story-write-390x844", 390, 844, fontScale = 1f, strings = enStrings) {
            TravelStoryScreen(
                transcript = "",
                booking = false,
                aiAvailable = true,
                voiceSupported = true,
                hasActiveDraft = false,
                processingStageKey = null,
                errorMessage = null,
                onTranscriptChanged = {}, onBookingChanged = {}, onStartVoice = {},
                onReconstruct = {}, onCancelProcessing = {}, onResumeDraft = {}, onDiscardDraft = {}, onBack = {}
            )
        }.close()
        renderAndVerify("entry-no-voice-wide-1280x800", 1280, 800, fontScale = 1f, strings = enStrings) {
            FirstAtlasEntry(
                onImportFlights = {},
                onAddFlight = {},
                onMarkPlace = {},
                onSkip = {},
                onStartVoiceStory = null,
                onStartTextStory = {},
                viewportHeight = 800.dp
            )
        }.close()
        renderAndVerify("recording-wide-1280x800", 1280, 800, fontScale = 1f, strings = enStrings) {
            StoryRecordingScreen(
                recordingState = StoryRecordingState.RECORDING,
                elapsedSeconds = 125,
                amplitude = 0.6f,
                transcriptPreview = "",
                recorderError = null,
                backgroundNotice = null,
                onPause = {}, onResume = {}, onStop = {}, onFinish = {}, onDiscardConfirmed = {}, onPasteInstead = {}
            )
        }.close()
        renderAndVerify("story-write-wide-1280x800", 1280, 800, fontScale = 1f, strings = enStrings) {
            TravelStoryScreen(
                transcript = "In 1994 I visited Siena and Assisi. Later, when I was 18, I cycled to Venice and returned by coach.",
                booking = false,
                aiAvailable = true,
                voiceSupported = true,
                hasActiveDraft = false,
                processingStageKey = null,
                errorMessage = null,
                onTranscriptChanged = {}, onBookingChanged = {}, onStartVoice = {},
                onReconstruct = {}, onCancelProcessing = {}, onResumeDraft = {}, onDiscardDraft = {}, onBack = {}
            )
        }.close()
        renderAndVerify("story-processing-390x844", 390, 844, fontScale = 1f, strings = enStrings) {
            TravelStoryScreen(
                transcript = "In 1994 I visited Siena and Assisi.",
                booking = false,
                aiAvailable = true,
                voiceSupported = true,
                hasActiveDraft = false,
                processingStageKey = UiTextStory.STAGE_MATCHING,
                errorMessage = null,
                onTranscriptChanged = {}, onBookingChanged = {}, onStartVoice = {},
                onReconstruct = {}, onCancelProcessing = {}, onResumeDraft = {}, onDiscardDraft = {}, onBack = {}
            )
        }.close()
    }

    @Test
    fun `four flights remain editable and missing routes prevent saving`() {
        val noNetwork = java.lang.reflect.Proxy.newProxyInstance(
            TravelDataApi::class.java.classLoader, arrayOf(TravelDataApi::class.java)
        ) { _, method, _ -> error("Unexpected API call ${method.name}") } as TravelDataApi
        val flights = listOf("KRK", "BER", "OSL", "BER", "KRK").zipWithNext().mapIndexed { i, (from, to) ->
            StoryFlightDraftDto(
                clientKey = "sf-$i", originAirportId = from, destinationAirportId = to,
                originIata = from, destinationIata = to, timePrecision = "DATE_ONLY",
                originLabel = if (from == "KRK") "Kraków" else if (from == "BER") "Berlin" else "Oslo",
                destinationLabel = if (to == "KRK") "Kraków" else if (to == "BER") "Berlin" else "Oslo",
                departureDate = if (i < 2) "2018-01-12" else "2018-02-06"
            )
        }
        assertEquals("Zapisz 1 lot", plStrings.flightSaveLabel(1))
        assertEquals("Zapisz 4 loty", plStrings.flightSaveLabel(4))
        assertEquals("Zapisz 14 lotów", plStrings.flightSaveLabel(14))
        assertEquals("Zapisz 22 loty", plStrings.flightSaveLabel(22))
        for ((width, height, scale) in listOf(Triple(390, 844, 1f), Triple(320, 640, 2f), Triple(1280, 800, 1f))) {
            for (missing in listOf(false, true)) {
                val draft = StoryReconstructionDto(
                    standaloneFlights = if (missing) flights.dropLast(1) else flights,
                    missingFlights = if (missing) {
                        listOf(StoryMissingFlightDto("missing-4", "Berlin", "Kraków", "2018-02-06"))
                    } else emptyList()
                )
                var toggled: String? = null
                var skipped: String? = null
                renderAndVerify("review-$width-missing-$missing", width, height, scale, plStrings) {
                    StoryReviewScreen(
                        reconstruction = draft, saving = false, saveError = null, passengerNameMatches = null,
                        onToggleJourneyIncluded = {}, onToggleVisitIncluded = { _, _ -> },
                        onToggleJustTheTown = { _, _ -> }, onPickCandidate = { _, _, _ -> },
                        onUpdateJourney = { _, _ -> }, onUpdateVisit = { _, _ -> },
                        onToggleFlightIncluded = { _, key -> toggled = key }, onUpdateFlight = { _, _ -> },
                        onToggleMissingFlight = { skipped = it },
                        onAddFlight = { _, _ -> }, onRemoveAssumption = {}, onAcceptBirthYear = {},
                        travelDataApi = noNetwork, onAcceptTravelBase = {}, reviewBaseId = null, onSkipQuestion = {},
                        onOpenSuggestions = {}, onPassengerConfirmedChanged = {}, onEditTranscript = {}, onSave = {}
                    )
                }.use { ctx ->
                    val save = checkNotNull(ctx.findByTag("story-save-btn"))
                    assertEquals(missing, save.config.contains(SemanticsProperties.Disabled))
                    assertTrue(save.boundsInRoot.bottom <= height && save.boundsInRoot.height >= 48)
                    if (missing) {
                        assertNotNull(ctx.findByTag("story-missing-flights"))
                        ctx.click("story-skip-missing-4")
                        assertEquals("missing-4", skipped)
                    }
                    if (!missing && scale == 1f) {
                        val last = checkNotNull(ctx.findByTag("story-edit-flight-sf-3"))
                        assertTrue(last.boundsInRoot.height >= 48 && last.boundsInRoot.bottom < save.boundsInRoot.top)
                        val toggle = checkNotNull(ctx.findByTag("story-toggle-flight-sf-0"))
                        assertTrue(toggle.config[SemanticsActions.OnClick].action!!.invoke())
                        assertEquals("sf-0", toggled)
                    }
                }
            }
        }
    }

    @Test
    fun flightPickerClosesAfterOneDayAndNeverOffersAnEndDate() {
        val flight = StoryFlightDraftDto("date-test", originAirportId = "a", destinationAirportId = "b",
            originIata = "KRK", destinationIata = "BER", departureDate = "2018-01-12", timePrecision = "DATE_ONLY")
        val tag = "story-flight-date-test"
        var applied: StoryFlightDraftDto? = null
        renderAndVerify("flight-single-date", 390, 1400, 1f, plStrings) {
            StoryFlightEditor(flight, onApply = { applied = it }, onCancel = {})
        }.use { ctx ->
            ctx.click("$tag-date")
            assertNotNull(ctx.findByTag("$tag-date-step-day"))
            assertNull(ctx.findByTag("$tag-date-step-end"))
            ctx.click("$tag-date-day-14")
            assertNull(ctx.findByTag("$tag-date-step-day"))
            assertNull(ctx.findByTag("$tag-date-step-end"))
            ctx.click("$tag-apply")
            assertEquals("2018-01-14", applied?.departureDate)
        }
    }

    @Test
    fun incompleteLeapDayRequiresAValidYear() {
        val flight = StoryFlightDraftDto("leap", originAirportId = "a", destinationAirportId = "b",
            originIata = "KRK", destinationIata = "BER", yearUnknown = true, knownMonthDay = "02-29", timePrecision = "DATE_ONLY")
        var applied: StoryFlightDraftDto? = null
        renderAndVerify("flight-missing-year", 390, 1400, 1f, plStrings) {
            StoryFlightEditor(flight, onApply = { applied = it }, onCancel = {})
        }.use { ctx ->
            val tag = "story-flight-leap"
            ctx.setText("$tag-year", "2023")
            assertTrue(requireNotNull(ctx.findByTag("$tag-apply")).config.contains(SemanticsProperties.Disabled))
            ctx.setText("$tag-year", "2024")
            ctx.click("$tag-apply")
            assertEquals("2024-02-29", applied?.departureDate)
            assertNull(applied?.knownMonthDay)
        }
    }

    private class RenderContext(
        private val scene: ImageComposeScene,
        private val roots: List<SemanticsNode>
    ) : AutoCloseable {
        private var frame = 1_000_000_000L

        fun setText(tag: String, text: String) {
            val node = requireNotNull(findByTag(tag))
            check(node.config[SemanticsActions.SetText].action!!.invoke(androidx.compose.ui.text.AnnotatedString(text)))
            frame += 32_000_000L
            scene.render(nanoTime = frame)
        }

        fun click(tag: String) {
            val node = requireNotNull(findByTag(tag)) { "Missing control $tag" }
            check(node.config[SemanticsActions.OnClick].action!!.invoke())
            frame += 32_000_000L
            scene.render(nanoTime = frame)
        }

        fun findByTag(tag: String): SemanticsNode? = walk().firstOrNull {
            it.config.getOrNull(SemanticsProperties.TestTag) == tag
        }

        fun countByTag(tag: String): Int = walk().count {
            it.config.getOrNull(SemanticsProperties.TestTag) == tag
        }

        private fun walk(): Sequence<SemanticsNode> = sequence {
            val stack = ArrayDeque(roots)
            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                yield(node)
                stack.addAll(node.children)
            }
        }

        override fun close() = scene.close()
    }

    private fun renderAndVerify(
        name: String,
        width: Int,
        height: Int,
        fontScale: Float,
        strings: UiStrings,
        content: @androidx.compose.runtime.Composable () -> Unit
    ): RenderContext {
        val scene = ImageComposeScene(width = width, height = height, density = Density(1f, fontScale)) {
            CompositionLocalProvider(LocalUiStrings provides strings) {
                TripventoryTheme {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        content()
                    }
                }
            }
        }
        // Settle initial LaunchedEffect/WorldMapData composition.
        val image = scene.render(nanoTime = 1_000_000_000L)
        if (renderDir != null) {
            val data = image.encodeToData(EncodedImageFormat.PNG)
                ?: error("Failed to encode PNG for $name")
            File(renderDir, "$name.png").writeBytes(data.bytes)
        }
        val roots = scene.semanticsOwners.map { it.unmergedRootSemanticsNode }
        return RenderContext(scene, roots)
    }
}
