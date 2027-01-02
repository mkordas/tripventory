package io.tripventory.android

import android.app.KeyguardManager
import android.graphics.Bitmap
import android.os.PowerManager
import android.view.KeyEvent
import android.view.WindowInsets
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.platform.io.PlatformTestStorageRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real native window insets and Back input on MainActivity, not a Compose-only fake host. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30)
class AndroidBackAndInsetsSmokeTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun systemBackRestoresFocusedImportAndExploreAndClosesFlightToolsFirst() {
        // ActivityScenario can report RESUMED before the splash/launcher transition
        // has handed native input to our window. Do not inject semantics or Back until
        // the actual Activity is the foreground input owner.
        awaitNativeInputOwner("startup", timeoutMillis = 15_000)
        rule.onNodeWithTag("navigation-overview").performClick()
        rule.onNodeWithTag("navigation-explore").performClick()
        rule.onNodeWithTag("navigation-explore").assertIsSelected()
        assertExploreTopSafeArea()
        rule.onNodeWithTag("explore-sight-map").assertIsDisplayed()
        captureNativeEvidence("explore-status-bar")

        // Open the actual settings gear and return through Android's Back;
        // repeat using the in-app button to ensure it is not added back to history.
        repeat(2) { attempt ->
            rule.onNodeWithTag("navigation-options").assertIsDisplayed().performClick()
            rule.onNodeWithTag("settings-screen").assertIsDisplayed()
            if (attempt == 0) pressSystemBack()
            else rule.onNodeWithTag("settings-back").assertIsDisplayed().performClick()
            // Key injection may return before Android dispatches Back to the Compose owner.
            // Observe the actual transition without sending another Back or bypassing the UI.
            rule.waitUntil(timeoutMillis = 5_000L) {
                rule.onAllNodes(hasTestTag("settings-screen")).fetchSemanticsNodes().isEmpty()
            }
            rule.onNodeWithTag("settings-screen").assertDoesNotExist()
            rule.onNodeWithTag("navigation-explore").assertIsSelected()
            assertExploreTopSafeArea()
        }

        rule.onNodeWithTag("navigation-flights").performClick()
        rule.onNodeWithTag("navigation-flights").assertIsSelected()
        rule.onNodeWithTag("open-flight-import").assertIsDisplayed().performClick()
        rule.onNodeWithTag("flight-import-back").assertIsDisplayed()
        // Focused phone routes remove global navigation but the real scroll viewport,
        // not just its first child's padding, must clear the actual status bar.
        rule.onNodeWithTag("navigation-flights").assertDoesNotExist()
        assertTopSafeArea("flight-import-back")
        captureNativeEvidence("focused-import-status-bar")
        rule.onNodeWithTag("main-scroll-list").performTouchInput { swipeUp() }
        assertSafeViewport()
        captureNativeEvidence("focused-import-scrolled")
        pressSystemBack()
        rule.onNodeWithTag("flight-import-back").assertDoesNotExist()
        rule.onNodeWithTag("navigation-flights").assertIsSelected()
        rule.onNodeWithTag("flight-history-header").assertIsDisplayed()

        val tools = rule.onNode(hasTestTag("flight-airport-tools-action") or hasTestTag("flight-airport-tools-focused"))
        tools.assertIsDisplayed().assertTextEquals("Airport tools").performClick()
        tools.assertTextEquals("Close")
        pressSystemBack()
        rule.onNodeWithTag("navigation-flights").assertIsSelected()
        tools.assertIsDisplayed().assertTextEquals("Airport tools")

        // Open the real add-flight editor. If Android has opened its keyboard,
        // Back first belongs to the IME; the next Back must close the editor,
        // never navigate away from Flights.
        rule.onNodeWithTag("open-flight-editor").assertIsDisplayed().performClick()
        rule.onNodeWithTag("origin-airport-field").assertIsDisplayed()
        val keyboardWasVisible = rule.runOnIdle {
            rule.activity.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
        }
        pressSystemBack()
        rule.onNodeWithTag("navigation-flights").assertIsSelected()
        if (keyboardWasVisible && rule.onAllNodes(hasTestTag("origin-airport-field")).fetchSemanticsNodes().isNotEmpty()) {
            pressSystemBack()
            rule.onNodeWithTag("navigation-flights").assertIsSelected()
        }
        rule.onNodeWithTag("origin-airport-field").assertDoesNotExist()
        rule.onNodeWithTag("open-flight-editor").assertIsDisplayed()

        // Back now returns to the previous tab, rather than looping into
        // the import or closing the activity while there is still route history.
        pressSystemBack()
        rule.onNodeWithTag("navigation-explore").assertIsSelected()
        assertExploreTopSafeArea()
        rule.onNodeWithTag("explore-sight-map").assertIsDisplayed()
        pressSystemBack()
        rule.onNodeWithTag("navigation-overview").assertIsSelected()
        rule.onNodeWithTag("explore-phone-header").assertDoesNotExist()
        rule.onNodeWithTag("explore-phone-toolbar").assertDoesNotExist()

        // Root Back belongs to Android itself. Do not send an extra exit key into
        // the instrumentation runner: verify that no application callback captures it.
        val activity = rule.activity
        rule.runOnIdle { assertFalse(activity.onBackPressedDispatcher.hasEnabledCallbacks()) }
    }

    /** Full emulator frame, including the OS status bar, after real geometry assertions.
     * Capture is explicit CI-only opt-in: never capture a developer's personal device by default.
     * AndroidX TestStorage lets AGP collect the PNGs before uninstalling the test app.
     */
    private fun captureNativeEvidence(view: String) {
        if (InstrumentationRegistry.getArguments().getString("tripventoryNativeChromeEvidence") != "true") return
        rule.waitForIdle()
        val bitmap = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        try {
            PlatformTestStorageRegistry.getInstance().openOutputFile("tripventory-native-chrome-$view.png").use {
                assertTrue("Native full-screen PNG must be written", bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun awaitNativeInputOwner(stage: String, timeoutMillis: Long = 5_000) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var lastState = "unobserved"
        try {
            rule.waitUntil(timeoutMillis = timeoutMillis) {
                val activity = rule.activity
                var ready = false
                instrumentation.runOnMainSync {
                    val lifecycle = activity.lifecycle.currentState
                    val focused = activity.hasWindowFocus()
                    val visible = activity.window.decorView.isShown
                    val keyguard = activity.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked
                    val interactive = activity.getSystemService(PowerManager::class.java)?.isInteractive
                    lastState = "lifecycle=$lifecycle, focused=$focused, visible=$visible, finishing=${activity.isFinishing}, " +
                        "destroyed=${activity.isDestroyed}, keyguardLocked=$keyguard, interactive=$interactive"
                    ready = lifecycle.isAtLeast(Lifecycle.State.RESUMED) && focused && visible &&
                        !activity.isFinishing && !activity.isDestroyed
                }
                ready
            }
        } catch (failure: ComposeTimeoutException) {
            val foreground = runCatching { instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString() }.getOrNull()
            throw AssertionError("Native input owner not ready at $stage: $lastState; accessibility foreground=$foreground", failure)
        }
    }

    private fun pressSystemBack() {
        val activity = rule.activity
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // The application must own the real key every time. Never send a second
        // Back, request window focus or invoke the Compose navigation callback.
        awaitNativeInputOwner("system Back")
        rule.runOnIdle {
            assertTrue("System Back must have an enabled application callback before the key",
                activity.onBackPressedDispatcher.hasEnabledCallbacks())
        }
        // Inject exactly one Android key through Instrumentation, never call a Compose
        // destination callback or its in-app Back button.
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        rule.waitForIdle()
        instrumentation.runOnMainSync {
            assertTrue("System Back must keep MainActivity alive while route history exists",
                !activity.isFinishing && !activity.isDestroyed &&
                    activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        }
    }

    private fun assertSafeViewport(): Rect {
        val activity = rule.activity
        val safeTop = rule.runOnIdle {
            val decor = activity.window.decorView
            val insets = checkNotNull(decor.rootWindowInsets)
            assertTrue("The emulator must show the real status bar", insets.isVisible(WindowInsets.Type.statusBars()))
            val bars = insets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout())
            assertTrue("Native status bar must occupy nonzero space", bars.top > 0)
            val origin = IntArray(2)
            decor.getLocationInWindow(origin)
            origin[1] + bars.top.toFloat()
        }
        val viewport = rule.onNodeWithTag("main-scroll-list").assertIsDisplayed().fetchSemanticsNode().boundsInWindow
        assertTrue("The real list viewport must be below the status bar: $viewport, safe top $safeTop",
            viewport.top >= safeTop - 1f && viewport.height > 0f)
        return viewport
    }

    /** The compact Explore layout uses one toolbar on ordinary phones; only
     * narrow widths or enlarged text use the separate title/action row.
     * Determine which physical row is expected from the actual laid-out
     * screen, then retain the full native safe-inset geometry assertions. */
    private fun assertExploreTopSafeArea() {
        val mapScreen = rule.onNodeWithTag("explore-map-screen").assertIsDisplayed().fetchSemanticsNode()
        val density = rule.activity.resources.displayMetrics.density
        val widthDp = mapScreen.size.width / density
        val fontScale = rule.activity.resources.configuration.fontScale
        assertTrue("This smoke test requires the phone Explore layout: ${widthDp}dp", widthDp < 840f)
        if (widthDp < 336f || fontScale > 1.15f) {
            assertTopSafeArea("explore-phone-header")
        } else {
            // Verify that a redundant title row was not retained when the
            // settings and capture actions fit in the actual toolbar.
            rule.onNodeWithTag("explore-phone-header").assertDoesNotExist()
            assertTopSafeArea("explore-phone-toolbar")
        }
        rule.onNodeWithTag("explore-phone-toolbar").assertIsDisplayed()
        // The settings action itself must be visible after each route return.
        // This is the real action used for subsequent native Back assertions.
        rule.onNodeWithTag("navigation-options").assertIsDisplayed()
    }

    private fun assertTopSafeArea(tag: String) {
        val viewport = assertSafeViewport()
        val headerNode = rule.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode()
        val header = headerNode.boundsInWindow
        val density = rule.activity.resources.displayMetrics.density
        assertTrue("The whole top control must fit in the safe list viewport: $header, $viewport",
            header.top >= viewport.top - 1f && header.bottom <= viewport.bottom + 1f &&
                header.left >= viewport.left - 1f && header.right <= viewport.right + 1f &&
                header.height > 0f && header.height >= headerNode.size.height - 1f &&
                header.width >= headerNode.size.width - 1f)
        // These compact routes use only 8dp of local list padding. Allow
        // rounding, but never a second status-bar inset or an obscured control.
        assertTrue("Top control has duplicated inset/padding: $header, $viewport",
            header.top - viewport.top <= 14f * density)
    }
}
