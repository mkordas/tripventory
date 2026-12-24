package io.tripventory.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.tripventory.compose.motion.LocalMotionAppInForeground
import io.tripventory.compose.motion.LocalMotionForegroundState
import io.tripventory.compose.motion.MotionForegroundState
import io.tripventory.compose.motion.MobileVectorPlaybackMode
import io.tripventory.compose.motion.MobileVectorPlaybackSmokeHost
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TV-541: Android emulator smoke tests for shared live vector playback (v1 30 fps and v2 60 fps),
 * reduced motion, semantic transcript, foreground/background auto-pause, account switching,
 * and explicit absence of MP4 export/download controls.
 */
@RunWith(AndroidJUnit4::class)
class MobileVectorPlaybackSmokeTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun hasNonEmptyContentDescription(): SemanticsMatcher =
        SemanticsMatcher("has non-empty contentDescription") { node ->
            node.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }
                ?.any { it.isNotBlank() } == true
        }

    @Test
    fun v1PlaybackControlsTranscriptLifecycleAndAccountSwitch() {
        var inForeground by mutableStateOf(true)
        composeRule.setContent {
            CompositionLocalProvider(LocalMotionAppInForeground provides inForeground) {
                MobileVectorPlaybackSmokeHost(initialMode = MobileVectorPlaybackMode.V1)
            }
        }

        composeRule.onNodeWithTag("motion-preview")
            .assertIsDisplayed()
            .assert(hasNonEmptyContentDescription())
        composeRule.onNodeWithTag("motion-counter").assertTextContains("0:00", substring = true)

        // Start playback, then verify backgrounding pauses cleanly.
        composeRule.onNodeWithTag("motion-play").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("motion-pause").assertIsDisplayed()

        composeRule.runOnIdle { inForeground = false }
        composeRule.onNodeWithTag("motion-play").assertIsDisplayed()

        composeRule.runOnIdle { inForeground = true }
        composeRule.onNodeWithTag("motion-play").assertIsDisplayed()

        // Open settings to verify replay, reduced motion, details transcript and no-export disclosure.
        composeRule.onNodeWithTag("motion-settings-toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("motion-no-export").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("motion-reduced").performScrollTo().performClick()
        composeRule.onNodeWithTag("motion-details-toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("motion-scene-details").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("motion-replay").performScrollTo().performClick()
        composeRule.onNodeWithTag("motion-pause").performScrollTo().assertIsDisplayed()

        // Account switch resets active playback state.
        composeRule.onNodeWithTag("mobile-motion-switch-account").performScrollTo().performClick()
        composeRule.onNodeWithTag("motion-play").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("motion-counter").assertTextContains("0:00", substring = true)

        // No mobile export or video download button in TV-541.
        composeRule.onNodeWithText("Export MP4", ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithText("Download video", ignoreCase = true).assertDoesNotExist()
    }

    @Test
    fun shortBackgroundCyclePausesV1() = verifyShortBackgroundCycle(MobileVectorPlaybackMode.V1)

    @Test
    fun shortBackgroundCyclePausesV2() = verifyShortBackgroundCycle(MobileVectorPlaybackMode.V2)

    private fun verifyShortBackgroundCycle(mode: MobileVectorPlaybackMode) {
        val lifecycle = MotionForegroundState(true)
        composeRule.setContent {
            CompositionLocalProvider(LocalMotionForegroundState provides lifecycle) {
                MobileVectorPlaybackSmokeHost(initialMode = mode)
            }
        }
        composeRule.onNodeWithTag("motion-play").performScrollTo().performClick()
        composeRule.onNodeWithTag("motion-pause").assertIsDisplayed()
        // Both notifications arrive before the next composition/frame.
        composeRule.runOnIdle {
            lifecycle.update(false)
            lifecycle.update(true)
        }
        composeRule.onNodeWithTag("motion-play").assertIsDisplayed()
    }

    @Test
    fun v2CompositionPlaybackLifecycleReducedMotionAndAccountSwitch() {
        var inForeground by mutableStateOf(true)
        composeRule.setContent {
            CompositionLocalProvider(LocalMotionAppInForeground provides inForeground) {
                MobileVectorPlaybackSmokeHost(initialMode = MobileVectorPlaybackMode.V2)
            }
        }

        composeRule.onNodeWithTag("motion-v2-player").assertIsDisplayed()
        composeRule.onNodeWithTag("motion-preview")
            .assertIsDisplayed()
            .assert(hasNonEmptyContentDescription())
        composeRule.onNodeWithTag("motion-counter").assertTextContains("0:00", substring = true)
        composeRule.onNodeWithTag("motion-no-export").performScrollTo().assertIsDisplayed()

        // Play -> pause on background -> return stays paused.
        composeRule.onNodeWithTag("motion-play").performScrollTo().performClick()
        composeRule.onNodeWithTag("motion-pause").assertIsDisplayed()

        composeRule.runOnIdle { inForeground = false }
        composeRule.onNodeWithTag("motion-play").assertIsDisplayed()

        composeRule.runOnIdle { inForeground = true }
        composeRule.onNodeWithTag("motion-replay").performScrollTo().performClick()
        composeRule.onNodeWithTag("motion-pause").assertIsDisplayed()

        // Reduced motion and semantic details disclosure.
        composeRule.onNodeWithTag("motion-reduced").performScrollTo().performClick()
        composeRule.onNodeWithTag("motion-details-toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("motion-scene-details").performScrollTo().assertIsDisplayed()

        // Account switch resets playback state and counter.
        composeRule.onNodeWithTag("mobile-motion-switch-account").performScrollTo().performClick()
        composeRule.onNodeWithTag("motion-play").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("motion-counter").assertTextContains("0:00", substring = true)

        composeRule.onNodeWithText("Export MP4", ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithText("Download video", ignoreCase = true).assertDoesNotExist()
    }
}
