package io.tripventory.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performClick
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
        composeRule.onNodeWithText("Add a flight").assertIsDisplayed()
        composeRule.onNodeWithText("Origin airport").fetchSemanticsNode()
        composeRule.onNodeWithText("Destination airport").fetchSemanticsNode()
        composeRule.onNodeWithText("Departure date").fetchSemanticsNode()
        composeRule.onNodeWithText("Search flights").assertIsDisplayed()
    }

    @Test
    fun addFlightReturnsToCaptureFormAfterScrolling() {
        composeRule.onNodeWithTag("main-scroll-list").performScrollToNode(hasText("Search airports"))
        composeRule.onNodeWithTag("global-add-flight").performClick()
        composeRule.onNodeWithTag("origin-airport-field").assertIsDisplayed()
    }

    @Test
    fun roadTripCaptureAndHistoricalEntryControlsExistInTheSharedAndroidUi() {
        composeRule.onNodeWithTag("navigation-road_trips").performClick()
        composeRule.onNodeWithTag("main-scroll-list").performScrollToNode(hasText("Trips"))
        composeRule.onAllNodesWithText("Trips").get(0).assertIsDisplayed()
        composeRule.onNodeWithTag("road-trip-record-button").fetchSemanticsNode()
        composeRule.onNodeWithTag("road-trip-city-search").fetchSemanticsNode()
        composeRule.onNodeWithTag("road-trip-save-historical").fetchSemanticsNode()
        composeRule.onNodeWithTag("trip-travel-mode-picker").performClick()
        composeRule.onNodeWithText("Ferry").assertIsDisplayed()
        composeRule.onNodeWithText("On foot").assertIsDisplayed()
    }

    @Test
    fun originFieldAcceptsTextWithoutCrashingTheHost() {
        composeRule.onNodeWithTag("origin-airport-field").performTextInput("KRK")
        composeRule.onNodeWithText("KRK").fetchSemanticsNode()
    }
}
