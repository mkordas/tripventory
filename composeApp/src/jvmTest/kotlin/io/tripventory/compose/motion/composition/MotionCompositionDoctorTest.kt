package io.tripventory.compose.motion.composition

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.shared.domain.motion.MotionCanonical
import io.tripventory.shared.domain.motion.MotionColor
import io.tripventory.shared.domain.motion.MotionComposition
import io.tripventory.shared.domain.motion.MotionCompositionBindings
import io.tripventory.shared.domain.motion.MotionCompositionLimits
import io.tripventory.shared.domain.motion.MotionCompositionScene
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionNode
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.motion.MotionPlacement
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionScriptDecoder
import io.tripventory.shared.domain.motion.MotionTextSpan
import io.tripventory.shared.domain.motion.StoryContext
import io.tripventory.shared.domain.motion.StoryContextKind
import io.tripventory.shared.domain.motion.doctor.MotionDoctorPreflightCoverageState
import io.tripventory.shared.domain.motion.doctor.MotionDoctorPreflightStatus
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class MotionCompositionDoctorTest {
    private val density = Density(1f)
    private val direction = LayoutDirection.Ltr
    private val env by lazy {
        MotionSceneEnvironment(
            { key, _ -> fixtureText[key] },
            TextMeasurer(createFontFamilyResolver(), density, direction), density, null,
        )
    }
    private val fixtureText = mapOf(
        "motion.fixture.title" to "Scenic route",
        "motion.fixture.long" to "Bardzo długa zlokalizowana nazwa trasy do sprawdzenia w chronionym obszarze bezpieczeństwa i czytelności, obejmująca wiele słów oraz format liczbowy, aby wymusić zawijanie i przepełnienie ramki tekstowej.",
    )

    @BeforeTest fun backend() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    @Test
    fun measuredGlyphsPassBothFormatsAndReducedMotion() {
        for (format in MotionFormat.entries) {
            val source = script(format)
            val report = preflight(source)
            assertEquals(MotionDoctorPreflightStatus.PASS, report.status, report.toString())
            assertEquals(1200, report.checkedFrames)
            assertEquals(
                MotionDoctorPreflightCoverageState.CHECKED,
                report.coverage.single { it.check == "layout.glyphBounds" }.state,
            )
            val registry = MotionCompositionRegistry()
            val ready = prepare(source)
            val first = registry.preflight(ready, MotionOutputProfile.native(format), emptyMap())
            assertEquals(first.cacheKey, registry.preflight(ready, MotionOutputProfile.native(format), emptyMap()).cacheKey)
            assertFalse(first.cacheKey == report.cacheKey, "distinct preparations must not reuse a layout report")
        }
    }

    @Test
    fun longLocaleOverflowIsMeasuredWithoutExportingAuthoredText() {
        val source = script(locale = "pl", key = "motion.fixture.long")
        val report = preflight(source)
        assertTrue(
            report.findings.any {
                it.ruleCode == "MD-LAYOUT-GLYPH_OVERFLOW" &&
                    it.severity == io.tripventory.shared.domain.motion.doctor.MotionDoctorPreflightSeverity.ERROR
            },
            // Include the bounded, redacted findings on CI failure, not the source text.
            report.toString(),
        )
        assertEquals(MotionDoctorPreflightStatus.BLOCKED, report.status, report.toString())
        assertFalse(report.toString().contains("zlokalizowana"))
    }

    @Test
    fun cancellationIsBoundedAndExplicitlyIncomplete() {
        var calls = 0
        val report = preflight(script()) { _, _ -> calls++ < 10 }
        assertEquals(MotionDoctorPreflightStatus.INCOMPLETE, report.status)
        assertEquals(20, report.checkedFrames)
        assertEquals(1200, report.totalFrames)
    }

    private fun script(
        format: MotionFormat = MotionFormat.STORY_9_16,
        locale: String = "en",
        key: String = "motion.fixture.title",
    ) = MotionComposition(
        2, MotionCompositionLimits.CAPABILITY_VERSION, 1, MotionPurpose.EDITORIAL_PUBLIC, format, locale,
        seed = 532, context = StoryContext(StoryContextKind.EDITORIAL_TOPIC, ref = "travel"),
        privacy = MotionPrivacyPolicy(),
        scenes = listOf(
            MotionCompositionScene(
                "scene", 600, background = MotionColor.SURFACE,
                nodes = listOf(
                    MotionNode(
                        "title", MotionNodeContent.Text(listOf(MotionTextSpan.Key(key))),
                        placement = MotionPlacement(
                            // The renderer shrinks text to 12 px. The long-locale fixture must still
                            // overflow at that minimum, rather than merely start too large.
                            if (key == "motion.fixture.long") 100 else 800,
                            if (key == "motion.fixture.long") 20 else 200, x = 100, y = 300,
                        ),
                    )
                ),
            )
        ),
    )

    private fun preflight(
        source: MotionComposition,
        shouldContinue: (frame: Int, checkedFrames: Int) -> Boolean = { _, _ -> true },
    ) = MotionCompositionRegistry().preflight(
        prepare(source),
        MotionOutputProfile.native(source.format),
        emptyMap(),
        shouldContinue = shouldContinue,
    )

    private fun prepare(source: MotionComposition): MotionCompositionPreparation.Ready {
        val document = assertIs<io.tripventory.shared.domain.motion.MotionDocumentResult.Composition>(
            MotionScriptDecoder.decodeVersioned(
                MotionCanonical.toCanonicalJson(source), bindings = MotionCompositionBindings(),
            )
        )
        return assertIs<MotionCompositionPreparation.Ready>(
            MotionCompositionRegistry().prepare(
                document, env, MotionFactSnapshot(
                    purpose = source.purpose, locale = source.locale, privacy = source.privacy, facts = emptyList(),
                )
            )
        )
    }
}
