package io.tripventory.compose.motion

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.achievements.AccountScopedAchievements
import io.tripventory.compose.motion.composition.MotionCompositionPreparation
import io.tripventory.compose.motion.composition.MotionCompositionRegistry
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.compose.motion.scenes.MotionSceneText
import io.tripventory.compose.wrapped.WrappedVideoPanel
import io.tripventory.compose.wrapped.WrappedVideoPreferences
import io.tripventory.shared.domain.motion.MotionCanonical
import io.tripventory.shared.domain.motion.MotionColor
import io.tripventory.shared.domain.motion.MotionComposition
import io.tripventory.shared.domain.motion.MotionCompositionBindings
import io.tripventory.shared.domain.motion.MotionCompositionLimits
import io.tripventory.shared.domain.motion.MotionCompositionScene
import io.tripventory.shared.domain.motion.MotionCounterValue
import io.tripventory.shared.domain.motion.MotionDocumentResult
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionGeometry
import io.tripventory.shared.domain.motion.MotionNode
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.motion.MotionPlacement
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionScriptDecoder
import io.tripventory.shared.domain.motion.MotionTextSpan
import io.tripventory.shared.domain.motion.MotionTextStyle
import io.tripventory.shared.domain.motion.MotionTransition
import io.tripventory.shared.domain.motion.StoryContext
import io.tripventory.shared.domain.motion.StoryContextKind
import io.tripventory.shared.domain.wrapped.WrappedCountry
import io.tripventory.shared.domain.wrapped.WrappedCountryDefinition
import io.tripventory.shared.domain.wrapped.WrappedFlight
import io.tripventory.shared.domain.wrapped.WrappedFormat
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedMotionCoverage
import io.tripventory.shared.domain.wrapped.WrappedPlace
import io.tripventory.shared.domain.wrapped.WrappedReadCoverage
import io.tripventory.shared.domain.wrapped.WrappedSetProgress
import io.tripventory.shared.domain.wrapped.WrappedTrip

enum class MobileVectorPlaybackMode { V1, V2 }

/** Synthetic-only v1 (30 fps) and v2 (60 fps) scenes for mobile playback smoke verification. */
internal object MobileVectorPlaybackFixtures {
    fun syntheticV1Input(accountNamespace: String): WrappedInput {
        val flightsCount = if (accountNamespace == "account-b") 4 else 2
        val coverage = WrappedMotionCoverage(
            timedFlights = WrappedReadCoverage.CACHED,
            countries = WrappedReadCoverage.CACHED,
            countryDefinition = WrappedCountryDefinition(setOf("UN"), true, false, 360, false),
            places = WrappedReadCoverage.CACHED,
            trips = WrappedReadCoverage.CACHED,
        )
        return WrappedInput(
            flights = List(flightsCount) { index ->
                WrappedFlight(2025, 4 + index, "KRK", "FRA", distanceKm = 800.0)
            },
            countries = listOf(
                WrappedCountry("Poland", "2025-05-01", mapKey = "POL", flagEmoji = "\uD83C\uDDF5\uD83C\uDDF1"),
                WrappedCountry("France", "2025-06-01", mapKey = "FRA", flagEmoji = "\uD83C\uDDEB\uD83C\uDDF7"),
            ),
            countriesTotal = 195,
            places = listOf(WrappedPlace("synthetic-place", "Synthetic landmark", 2025)),
            trips = listOf(WrappedTrip("Synthetic road trip", "CAR", 2025)),
            setProgress = listOf(WrappedSetProgress("un-193", "achievement.family.un193.title", 2, 193, null)),
            trophies = 1,
            motionCoverage = coverage,
            videoFlightCountsByYear = mapOf(2025 to flightsCount.toLong()),
            videoFlightDistancesByYear = mapOf(2025 to flightsCount * 800.0),
        )
    }

    fun syntheticV2Composition(
        format: MotionFormat = MotionFormat.STORY_9_16,
        locale: String = "en",
        accountNamespace: String = "account-a",
    ): Pair<MotionDocumentResult.Composition, MotionFactSnapshot> {
        val routeDistance = if (accountNamespace == "account-b") 12800 else 6400
        val title = if (accountNamespace == "account-b") "Account B vector recap" else "Account A vector recap"
        val script = MotionComposition(
            schemaVersion = MotionCompositionLimits.SCHEMA_VERSION,
            capabilityVersion = MotionCompositionLimits.CAPABILITY_VERSION,
            revision = 1,
            purpose = MotionPurpose.EDITORIAL_PUBLIC,
            format = format,
            locale = locale,
            fps = MotionOutputProfile.NATIVE_FPS,
            seed = if (accountNamespace == "account-b") 17L else 7L,
            context = StoryContext(StoryContextKind.EDITORIAL_TOPIC, ref = "mobile-smoke"),
            privacy = MotionPrivacyPolicy(),
            scenes = listOf(
                MotionCompositionScene(
                    id = "intro",
                    frames = 360,
                    background = MotionColor.SURFACE,
                    nodes = listOf(
                        MotionNode(
                            id = "card",
                            content = MotionNodeContent.Shape(MotionGeometry.Rect(radius = 28), MotionColor.ACCENT),
                            placement = MotionPlacement(width = 840, height = 220, x = 80, y = 180),
                        ),
                        MotionNode(
                            id = "headline",
                            content = MotionNodeContent.Text(
                                spans = listOf(MotionTextSpan.Editorial(title, MotionTextStyle.HIGHLIGHT)),
                                mandatory = true,
                            ),
                            placement = MotionPlacement(width = 800, height = 160, x = 100, y = 210),
                        ),
                        MotionNode(
                            id = "distance",
                            content = MotionNodeContent.Counter(MotionCounterValue(routeDistance, 30, 180, "km")),
                            placement = MotionPlacement(width = 760, height = 140, x = 120, y = 460),
                        ),
                    ),
                ),
                MotionCompositionScene(
                    id = "finale",
                    frames = 300,
                    transition = MotionTransition.FADE,
                    transitionFrames = 30,
                    background = MotionColor.SURFACE,
                    nodes = listOf(
                        MotionNode(
                            id = "stat",
                            content = MotionNodeContent.StatCard("Synthetic route", routeDistance, "km", "great-circle"),
                            placement = MotionPlacement(width = 760, height = 180, x = 120, y = 260),
                        ),
                        MotionNode(
                            id = "outro",
                            content = MotionNodeContent.Text(
                                spans = listOf(MotionTextSpan.Key("motion.story.end", MotionTextStyle.EMPHASIS)),
                                mandatory = true,
                            ),
                            placement = MotionPlacement(width = 800, height = 160, x = 100, y = 520),
                        ),
                    ),
                ),
            ),
        )
        val json = MotionCanonical.toCanonicalJson(script)
        val decoded = MotionScriptDecoder.decodeVersioned(json, bindings = MotionCompositionBindings())
        check(decoded is MotionDocumentResult.Composition) { "Synthetic v2 composition failed validation: $decoded" }
        val snapshot = MotionFactSnapshot(
            purpose = script.purpose,
            locale = script.locale,
            privacy = script.privacy,
            facts = emptyList(),
        )
        return decoded to snapshot
    }
}

/**
 * Self-contained synthetic smoke host for Android emulator and iOS simulator tests (TV-541).
 * Exercises real shared v1 (30 fps) and v2 (60 fps) vector playback, lifecycle auto-pause,
 * reduced motion, semantic transcript and account switching with zero network or MP4 APIs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MobileVectorPlaybackSmokeHost(
    initialMode: MobileVectorPlaybackMode = MobileVectorPlaybackMode.V1,
    initialAccount: String = "account-a",
) {
    val english = UiLanguages.supported.first()
    var loadedVersion by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        UiStrings.ensureLoaded(english)
        loadedVersion++
    }
    val uiStrings = remember(loadedVersion) { UiStrings(english) }
    var mode by remember { mutableStateOf(initialMode) }
    var account by remember { mutableStateOf(initialAccount) }

    CompositionLocalProvider(LocalUiStrings provides uiStrings) {
        TripventoryTheme {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .safeDrawingPadding()
                        .padding(16.dp)
                        .testTag("mobile-motion-smoke-host"),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = mode == MobileVectorPlaybackMode.V1,
                            onClick = { mode = MobileVectorPlaybackMode.V1 },
                            label = { Text("v1 · 30 fps") },
                            modifier = Modifier.testTag("mobile-motion-mode-v1"),
                        )
                        FilterChip(
                            selected = mode == MobileVectorPlaybackMode.V2,
                            onClick = { mode = MobileVectorPlaybackMode.V2 },
                            label = { Text("v2 · 60 fps") },
                            modifier = Modifier.testTag("mobile-motion-mode-v2"),
                        )
                        OutlinedButton(
                            onClick = { account = if (account == "account-a") "account-b" else "account-a" },
                            modifier = Modifier.testTag("mobile-motion-switch-account"),
                        ) {
                            Text("Account: $account")
                        }
                    }

                    // Keep the synthetic account/mode controls outside the scrollable player.
                    // A native swipe can continue decelerating after the header is reported
                    // hittable; a tap then misses the old moving target. The real player still
                    // scrolls and uses the same account-keyed production lifecycle.
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    ) {
                        AccountScopedAchievements(account) {
                            when (mode) {
                                MobileVectorPlaybackMode.V1 -> {
                                    val input = remember(account) { MobileVectorPlaybackFixtures.syntheticV1Input(account) }
                                    var prefs by remember(account) { mutableStateOf(WrappedVideoPreferences()) }
                                    WrappedVideoPanel(
                                        input = input,
                                        year = 2025,
                                        format = WrappedFormat.STORY_9_16,
                                        rangeMode = false,
                                        explorerRankEnabled = false,
                                        preferences = prefs,
                                        onPreferencesChange = { prefs = it },
                                        settings = {},
                                    )
                                }
                                MobileVectorPlaybackMode.V2 -> {
                                    val measurer = rememberTextMeasurer(cacheSize = 64)
                                    val density = LocalDensity.current
                                    val direction = LocalLayoutDirection.current
                                    val fonts = collectorFontFamily()
                                    val env = remember(uiStrings, measurer, density, fonts, direction) {
                                        MotionSceneEnvironment(
                                            MotionSceneText { key, _ -> uiStrings.text(key).takeUnless { it == key } },
                                            measurer,
                                            density,
                                            fonts,
                                            direction,
                                        )
                                    }
                                    val preparation = remember(account, env) {
                                        val (doc, snapshot) = MobileVectorPlaybackFixtures.syntheticV2Composition(accountNamespace = account)
                                        MotionCompositionRegistry().prepare(doc, env, snapshot)
                                    }
                                    when (preparation) {
                                        is MotionCompositionPreparation.Ready -> MotionCompositionPlayer(
                                            renderer = preparation.renderer,
                                            accountNamespace = account,
                                            fps = MotionOutputProfile.NATIVE_FPS,
                                        )
                                        is MotionCompositionPreparation.Unsupported -> Text(
                                            preparation.detail,
                                            modifier = Modifier.testTag("motion-empty"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
