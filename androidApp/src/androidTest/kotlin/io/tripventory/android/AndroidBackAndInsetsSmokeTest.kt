package io.tripventory.android

import android.view.KeyEvent
import android.view.WindowInsets
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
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
        rule.onNodeWithTag("navigation-overview").performClick()
        rule.onNodeWithTag("navigation-explore").performClick()
        rule.onNodeWithTag("navigation-explore").assertIsSelected()
        assertTopSafeArea("explore-phone-header")
        rule.onNodeWithTag("explore-sight-map").assertIsDisplayed()

        rule.onNodeWithTag("navigation-flights").performClick()
        rule.onNodeWithTag("navigation-flights").assertIsSelected()
        rule.onNodeWithTag("open-flight-import").assertIsDisplayed().performClick()
        rule.onNodeWithTag("flight-import-back").assertIsDisplayed()
        // Focused phone routes remove global navigation but the real scroll viewport,
        // not just its first child's padding, must clear the actual status bar.
        rule.onNodeWithTag("navigation-flights").assertDoesNotExist()
        assertTopSafeArea("flight-import-back")
        rule.onNodeWithTag("main-scroll-list").performTouchInput { swipeUp() }
        assertSafeViewport()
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

        // A second Back returns to the previous tab, rather than looping into
        // the import or closing the activity while there is still route history.
        pressSystemBack()
        rule.onNodeWithTag("navigation-explore").assertIsSelected()
        assertTopSafeArea("explore-phone-header")
        rule.onNodeWithTag("explore-sight-map").assertIsDisplayed()
        pressSystemBack()
        rule.onNodeWithTag("navigation-overview").assertIsSelected()
        rule.onNodeWithTag("explore-phone-header").assertDoesNotExist()

        // Root Back belongs to Android itself. Do not send an extra exit key into
        // the instrumentation runner: verify that no application callback captures it.
        val activity = rule.activity
        rule.runOnIdle { assertFalse(activity.onBackPressedDispatcher.hasEnabledCallbacks()) }
    }

    private fun pressSystemBack() {
        // Inject the Android key through Instrumentation, never call a Compose
        // destination callback or its in-app Back button.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        rule.waitForIdle()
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
