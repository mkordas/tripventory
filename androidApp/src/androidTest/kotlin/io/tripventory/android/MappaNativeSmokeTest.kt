package io.tripventory.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.tripventory.compose.mappamundi.MappaNativeSmokeHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MappaNativeSmokeTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun largePolishMappaControlsAndCountrySelectionOnAndroidEmulator() {
        rule.setContent { MappaNativeSmokeHost() }
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodesWithTag("mappa-mode-atlas").fetchSemanticsNodes().size == 1
        }
        fun node(tag: String) = rule.onNodeWithTag(tag)
        val px48 = 48f * InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        fun visible(tag: String, touch: Boolean = true): SemanticsNodeInteraction {
            val result = node(tag).performScrollTo().assertIsDisplayed()
            val actual = result.fetchSemanticsNode()
            val frame = actual.boundsInRoot
            val root = node("mappa-native-smoke-scroll").fetchSemanticsNode().boundsInRoot
            assertTrue("$tag has clipped geometry: $frame in $root",
                frame.width + 1f >= actual.size.width && frame.height + 1f >= actual.size.height &&
                    frame.left >= root.left - 1f && frame.right <= root.right + 1f &&
                    frame.top >= root.top - 1f && frame.bottom <= root.bottom + 1f)
            if (touch) {
                val hit = actual.touchBoundsInRoot
                assertTrue("$tag is not an accessible touch target: $hit",
                    hit.width >= px48 - 1f && hit.height >= px48 - 1f &&
                        hit.left >= root.left - 1f && hit.right <= root.right + 1f &&
                        hit.top >= root.top - 1f && hit.bottom <= root.bottom + 1f)
            }
            return result
        }
        fun tap(tag: String) { visible(tag).performTouchInput { click(center) } }
        for (tag in listOf("mappa-mode-atlas", "mappa-mode-bubbles", "mappa-mode-globe",
            "mappa-dots", "mappa-out", "mappa-fit", "mappa-in", "mappa-visits", "mappa-days", "mappa-discoveries")) visible(tag)
        tap("mappa-mode-bubbles")
        node("mappa-mode-bubbles").assertIsSelected()
        visible("mappa-view", touch = false).assertTextContains("Kartogram Dorlinga")
        tap("mappa-mode-atlas")
        visible("mappa-view", touch = false).assertTextContains("Dryfujące kontynenty")
        tap("mappa-days")
        node("mappa-days").assertIsSelected()
        assertEquals(listOf("Italy, 13 dni, Powszechna"),
            visible("mappa-row-ITA").fetchSemanticsNode().config[SemanticsProperties.ContentDescription])
        tap("mappa-visits")
        node("mappa-visits").assertIsSelected()
        assertEquals(listOf("Italy, 3 wizyty, Powszechna"),
            visible("mappa-row-ITA").fetchSemanticsNode().config[SemanticsProperties.ContentDescription])
        tap("mappa-row-ITA")
        visible("mappa-country-measure", touch = false).assertTextContains("3 wizyty od 2006 roku")
        tap("overview-country-close")
        node("mappa-country-measure").assertDoesNotExist()
    }
}
