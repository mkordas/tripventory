package io.tripventory.android

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.tripventory.compose.FlightRadarSmokeHost
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FlightRadarDeviceTest {
    @get:Rule val rule = createComposeRule()

    @Test fun radarOnCompactAndWidePhones() {
        val state = mutableStateOf(360 to "inbound")
        rule.setContent { FlightRadarSmokeHost(state.value.first.takeIf { it > 0 }, state.value.second) }
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
        for (width in listOf(360, 412, 0)) {
            val scenarios = if (width == 0) listOf("inbound", "cached", "disabled", "error", "pending")
                else listOf("inbound", "unknown", "swap", "offline", "parked")
            for (scenario in scenarios) {
                rule.runOnIdle { state.value = width to scenario }
                val panel = rule.onNodeWithTag("radar-test-$scenario")
                rule.waitUntil(timeoutMillis = 30_000) { panel.isDisplayed() }
                val card = rule.onNodeWithTag("pulse-rotation")
                card.assertIsDisplayed()
                fun shot(name: String) {
                    val bitmap = panel.captureToImage().asAndroidBitmap()
                    check(bitmap.width > 0 && bitmap.height > 0)
                    if (output != null) File(output, "radar-$width-$name.png").outputStream().use {
                        check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                shot(scenario)
                when (scenario) {
                    "unknown" -> {
                        card.assertTextContains("No confirmed previous flight").performClick()
                        rule.onNodeWithTag("radar-history").assertDoesNotExist()
                        rule.onNodeWithTag("radar-locate").assertDoesNotExist()
                        shot("unknown-open")
                    }
                    "offline" -> card.assertTextContains("You’re offline").assertIsNotEnabled()
                    "disabled" -> card.assertTextContains("Monitoring is off")
                    "pending" -> card.assertTextContains("Checking the assignment")
                    "error" -> card.assertTextContains("Couldn’t update aircraft data")
                    "cached" -> {
                        card.assertTextContains("You’re offline").performClick()
                        rule.onNodeWithTag("radar-locate").assertDoesNotExist()
                        shot("cached-open")
                        rule.onNodeWithTag("radar-history").performScrollTo().assertIsDisplayed()
                        rule.onNodeWithTag("radar-locate").assertDoesNotExist()
                        shot("cached-scrolled")
                    }
                    "swap" -> card.assertTextContains("Aircraft changed")
                }
                if (scenario == "inbound" || scenario == "parked") {
                    card.performClick()
                    rule.onNodeWithTag("radar-globe").performScrollTo().assertIsDisplayed()
                    if (scenario == "inbound") {
                        rule.onNodeWithTag("radar-locate").performClick()
                    } else {
                        rule.onNodeWithTag("radar-locate").assertDoesNotExist()
                    }
                    shot("$scenario-open")
                    rule.onNodeWithTag("radar-flat").performScrollTo().performClick()
                    rule.onNodeWithTag("flight-map-3d").performScrollTo().performClick()
                    rule.onNodeWithTag("radar-history").performScrollTo().performClick()
                    rule.onNodeWithTag("radar-history-row-0").performScrollTo().assertIsDisplayed()
                    shot("$scenario-history")
                }
            }
        }
    }
}
