package io.tripventory.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Device-level smoke tests for the actual shared Compose screen hosted by MainActivity. */
@RunWith(AndroidJUnit4::class)
class AddFlightScreenSmokeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun addFlightScreenAndAccessibleFieldsAreVisible() {
        // The route is kept in memory for the whole test process, so every test selects its own screen first.
        composeRule.onNodeWithTag("navigation-flights").performClick()
        composeRule.onNodeWithTag("open-flight-editor").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Origin airport", substring = true).fetchSemanticsNode()
        composeRule.onNodeWithText("Departure date").fetchSemanticsNode()
        composeRule.onNodeWithTag("origin-airport-field").performTextInput("KRK")
        composeRule.onNodeWithText("Destination airport").fetchSemanticsNode()
    }

    @Test
    fun addFlightReturnsToCaptureFormAfterScrolling() {
        composeRule.onNodeWithTag("navigation-overview").performClick()
        composeRule.onNodeWithTag("global-quick-capture").performClick()
        composeRule.onNodeWithTag("quick-capture-add-flight").performClick()
        composeRule.onNodeWithTag("origin-airport-field").assertIsDisplayed().assertIsFocused()
    }

    @Test
    fun roadTripCaptureAndHistoricalEntryControlsExistInTheSharedAndroidUi() {
        composeRule.onNodeWithTag("navigation-road_trips").performClick()
        composeRule.onNodeWithTag("main-scroll-list").performScrollToNode(hasText("Trips"))
        composeRule.onAllNodesWithText("Trips").get(0).assertIsDisplayed()
        val record = composeRule.onNodeWithTag("road-trip-record-button")
        record.assertDoesNotExist()
        composeRule.onNodeWithTag("road-trip-show-record").assertIsDisplayed().performClick()
        record.assertIsEnabled()
        composeRule.onNode(
            hasContentDescription("Dismiss") and hasAnyAncestor(hasTestTag("road-trip-record-card"))
        ).performClick()
        record.assertDoesNotExist()
        composeRule.onNodeWithTag("road-trip-show-record").assertIsDisplayed()
        // Compact windows start with a single action. Wide windows already show the fields.
        val editor = composeRule.onNodeWithTag("road-trip-editor")
        if (hasClickAction().matches(editor.fetchSemanticsNode())) {
            composeRule.onNodeWithTag("road-trip-city-search").assertDoesNotExist()
            composeRule.onNodeWithTag("main-scroll-list").performScrollToNode(hasTestTag("road-trip-editor"))
            editor.assertIsDisplayed().performClick()
        }
        composeRule.onNodeWithTag("road-trip-city-search").fetchSemanticsNode()
        composeRule.onNodeWithTag("road-trip-dates").fetchSemanticsNode()
        // The mode is a compact drop-down: open it, see another option, pick one, and the field shows the choice.
        composeRule.onNodeWithTag("main-scroll-list").performScrollToNode(hasTestTag("trip-mode"))
        composeRule.onNodeWithTag("trip-mode").assertIsDisplayed().performClick()
        // Expose the menu option inside the popup scroll container on shorter phone windows.
        composeRule.onNodeWithTag("trip-mode-HIKING").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("trip-mode-FERRY").performScrollTo().performClick()
        // The dropdown anchor owns the action, its child owns the selected label.
        composeRule.onNode(
            hasText("Ferry") and hasAnyAncestor(hasTestTag("trip-mode")),
            useUnmergedTree = true
        ).assertIsDisplayed()
    }

    @Test
    fun exploreUsesAtlasAfterZoomAndPanWithoutACartoKey() {
        composeRule.onNodeWithTag("navigation-explore").performClick()
        val map = composeRule.onNodeWithTag("explore-sight-map")
        map.assertIsDisplayed()
        // Go beyond the raster handover and use a real gesture on the packaged Atlas.
        repeat(4) { composeRule.onNodeWithTag("explore-map-zoom-in").performClick() }
        composeRule.onNodeWithTag("explore-map-zoom-out").assertIsEnabled()
        map.performTouchInput { swipeLeft() }
        map.assertIsDisplayed()
        composeRule.onNodeWithTag("explore-map-attribution").assertDoesNotExist()
    }

    @Test
    fun originFieldAcceptsTextWithoutCrashingTheHost() {
        composeRule.onNodeWithTag("navigation-flights").performClick()
        composeRule.onNodeWithTag("open-flight-editor").performClick()
        composeRule.onNodeWithTag("origin-airport-field").performTextInput("KRK")
        composeRule.onNodeWithText("KRK").fetchSemanticsNode()
    }
}
