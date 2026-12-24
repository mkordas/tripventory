package io.tripventory.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.tripventory.compose.motion.LocalMotionAppInForeground
import io.tripventory.compose.motion.LocalMotionForegroundState
import io.tripventory.compose.motion.MotionForegroundState
import io.tripventory.compose.motion.MobileVectorPlaybackMode
import io.tripventory.compose.motion.MobileVectorPlaybackSmokeHost
import org.junit.After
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

    @After
    fun restoreFrameClock() {
        composeRule.mainClock.autoAdvance = true
    }

    private fun hasNonEmptyContentDescription(): SemanticsMatcher =
        SemanticsMatcher("has non-empty contentDescription") { node ->
            node.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }
                ?.any { it.isNotBlank() } == true
        }

    /**
     * Compose's auto-advancing test clock can run the entire finite timeline during
     * click-to-idle synchronization. Drive a bounded amount of actual frame time instead.
     */
    private fun startAndAdvance(tag: String = "motion-play") {
        composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag(tag).performClick()
        composeRule.mainClock.advanceTimeBy(1_200)
        val pause = composeRule.onNodeWithTag("motion-pause")
        // Replay can be in settings below the transport on narrow screens. The playing
        // state is still asserted, while Play itself proves the visible transport control.
        if (tag == "motion-replay") pause.assertExists() else pause.assertIsDisplayed()
        composeRule.onNodeWithTag("motion-counter").assertTextContains("0:01", substring = true)
    }

    /** The CI emulator disables system animations; the user control must respect that policy. */
    private fun verifyReducedMotion() {
        val reduced = composeRule.onNodeWithTag("motion-reduced").performScrollTo().assertIsDisplayed()
        val config = reduced.fetchSemanticsNode().config
        if (config.getOrElseNullable(SemanticsProperties.Disabled) { null } != null) {
            reduced.assertIsNotEnabled().assertIsSelected()
        } else {
            if (config.getOrElseNullable(SemanticsProperties.Selected) { null } != true) reduced.performClick()
            reduced.assertIsSelected()
        }
    }

    private fun assertPausedAndFrameStable() {
        composeRule.mainClock.advanceTimeBy(96)
        composeRule.onNodeWithTag("motion-play").assertExists()
        val before = composeRule.onNodeWithTag("motion-counter").fetchSemanticsNode()
            .config[SemanticsProperties.Text].map { it.text }
        composeRule.mainClock.advanceTimeBy(1_500)
        val after = composeRule.onNodeWithTag("motion-counter").fetchSemanticsNode()
            .config[SemanticsProperties.Text].map { it.text }
        org.junit.Assert.assertEquals(before, after)
        composeRule.mainClock.autoAdvance = true
        composeRule.onNodeWithTag("motion-play").performScrollTo().assertIsDisplayed()
    }

    /** Scroll physically while the test clock remains manual; performScrollTo requires auto-advance. */
    private fun switchAccountWhilePlaying() {
        val account = composeRule.onNodeWithTag("mobile-motion-switch-account")
        repeat(5) {
            if (!account.isDisplayed()) {
                composeRule.onNodeWithTag("mobile-motion-smoke-host").performTouchInput { swipeDown() }
                composeRule.mainClock.advanceTimeBy(200)
            }
        }
        account.assertIsDisplayed()
        composeRule.onNodeWithTag("motion-pause").assertExists()
        account.performClick()
        composeRule.mainClock.advanceTimeBy(96)
        composeRule.onNodeWithTag("motion-play").assertExists()
        composeRule.onNodeWithTag("motion-counter").assertTextContains("0:00", substring = true)
        composeRule.mainClock.advanceTimeBy(1_500)
        composeRule.onNodeWithTag("motion-counter").assertTextContains("0:00", substring = true)
        composeRule.mainClock.autoAdvance = true
        composeRule.onNodeWithTag("motion-play").performScrollTo().assertIsDisplayed()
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
        startAndAdvance()

        composeRule.runOnUiThread { inForeground = false }
        assertPausedAndFrameStable()

        composeRule.runOnIdle { inForeground = true }
        composeRule.onNodeWithTag("motion-play").assertIsDisplayed()

        // Open settings to verify replay, reduced motion, details transcript and no-export disclosure.
        composeRule.onNodeWithTag("motion-settings-toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("motion-no-export").performScrollTo().assertIsDisplayed()
        verifyReducedMotion()
        composeRule.onNodeWithTag("motion-details-toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("motion-scene-details").performScrollTo().assertIsDisplayed()
        startAndAdvance("motion-replay")

        // Account switch resets active playback state.
        switchAccountWhilePlaying()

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
        startAndAdvance()
        // Both notifications arrive before the next composition/frame.
        composeRule.runOnUiThread {
            lifecycle.update(false)
            lifecycle.update(true)
        }
        assertPausedAndFrameStable()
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
        startAndAdvance()

        composeRule.runOnUiThread { inForeground = false }
        assertPausedAndFrameStable()

        composeRule.runOnIdle { inForeground = true }
        composeRule.onNodeWithTag("motion-play").performScrollTo().assertIsDisplayed()

        // Reduced motion and semantic details disclosure, while playback is paused.
        verifyReducedMotion()
        composeRule.onNodeWithTag("motion-details-toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("motion-scene-details").performScrollTo().assertIsDisplayed()
        startAndAdvance("motion-replay")

        // Account switch resets active playback state and counter.
        switchAccountWhilePlaying()

        composeRule.onNodeWithText("Export MP4", ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithText("Download video", ignoreCase = true).assertDoesNotExist()
    }
}
