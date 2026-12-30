package io.tripventory.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.tripventory.compose.explore.map.OsmBasemapSmokeHost
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OsmBasemapSmokeTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun syntheticGridTracksMarkerThenRevealsAtlas() {
        composeRule.setContent { OsmBasemapSmokeHost() }
        for (stage in listOf("Grid", "Pan", "Zoom", "Offline", "Denied")) {
            if (stage != "Grid") composeRule.onNodeWithTag("grid-next").performClick()
            val evidence = composeRule.onNodeWithTag("grid-$stage-OK")
            composeRule.waitUntil(timeoutMillis = 25_000) { evidence.isDisplayed() }
            if (stage == "Denied") {
                composeRule.onNodeWithTag("explore-map-attribution").assertDoesNotExist()
            } else {
                composeRule.onNodeWithTag("explore-map-attribution").assertIsDisplayed()
                    .assertTextContains("OpenStreetMap contributors", substring = true)
                    .assertTextContains("CARTO", substring = true)
            }
        }
    }
}
