package io.tripventory.android

import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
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
        composeRule.onNodeWithText("Collect the world.").assertIsDisplayed()
        composeRule.onNodeWithText("Add a flight").assertIsDisplayed()
        composeRule.onNodeWithText("Origin airport").assertExists()
        composeRule.onNodeWithText("Destination airport").assertExists()
        composeRule.onNodeWithText("Departure date").assertExists()
        composeRule.onNodeWithText("Search flights").assertIsDisplayed()
    }

    @Test
    fun roadTripCaptureAndHistoricalEntryControlsExistInTheSharedAndroidUi() {
        composeRule.onNodeWithText("Trips").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("road-trip-record-button").assertExists()
        composeRule.onNodeWithTag("road-trip-city-search").assertExists()
        composeRule.onNodeWithTag("road-trip-save-historical").assertExists()
        composeRule.onNodeWithTag("trip-travel-mode-picker").performClick()
        composeRule.onNodeWithText("Ferry").assertIsDisplayed()
        composeRule.onNodeWithText("On foot").assertIsDisplayed()
    }

    @Test
    fun originFieldAcceptsTextWithoutCrashingTheHost() {
        composeRule.onNodeWithTag("origin-airport-field").performTextInput("KRK")
        composeRule.onNodeWithText("KRK").assertExists()
    }
}
