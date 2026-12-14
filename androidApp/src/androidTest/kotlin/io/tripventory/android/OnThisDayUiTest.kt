package io.tripventory.android

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.tripventory.compose.timeline.LogbookApi
import io.tripventory.compose.timeline.OnThisDaySection
import io.tripventory.shared.api.LogbookPageDto
import io.tripventory.shared.api.OnThisDayEntryDto
import io.tripventory.shared.api.OnThisDayPageDto
import io.tripventory.shared.domain.AppRoute
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OnThisDayUiTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun highlightsExpandCollapseAndOpenRecord() {
        var opened: AppRoute? = null
        val api = MemoryApi()
        rule.setContent { OnThisDaySection(api, onOpen = { opened = it }) }
        rule.onAllNodesWithTag("logbook-on-this-day-entry").assertCountEquals(3)
        rule.onAllNodesWithTag("logbook-on-this-day-entry")[0].performClick()
        rule.runOnIdle { assertEquals(AppRoute.EntityCard("p0"), opened) }
        rule.onNodeWithTag("logbook-on-this-day-more").performClick()
        rule.onNodeWithTag("logbook-on-this-day-expanded").assertIsDisplayed()
        rule.onNodeWithTag("logbook-on-this-day-less").performClick()
        rule.onAllNodesWithTag("logbook-on-this-day-entry").assertCountEquals(3)
    }

    @Test
    fun failedFirstRequestOffersRetryAndRecovers() {
        val api = MemoryApi(failFirst = true)
        rule.setContent { OnThisDaySection(api) }
        rule.onNodeWithTag("logbook-on-this-day-retry").performClick()
        rule.onAllNodesWithTag("logbook-on-this-day-entry").assertCountEquals(3)
        rule.onNodeWithTag("logbook-on-this-day-retry").assertDoesNotExist()
    }

    private class MemoryApi(private var failFirst: Boolean = false) : LogbookApi {
        override suspend fun page(cursor: String?, year: Int?, limit: Int) = LogbookPageDto(emptyList())

        override suspend fun onThisDay(date: String, cursor: String?, limit: Int): OnThisDayPageDto {
            if (failFirst) {
                failFirst = false
                error("Simulated unavailable server")
            }
            val year = date.substringBefore('-').toInt()
            val records = (0..3).map { index ->
                OnThisDayEntryDto("a$index", "VISIT", "${year - index - 1}${date.substring(4)}", index + 1,
                    "Place $index", geoEntityId = "p$index", targetId = "p$index")
            }
            return OnThisDayPageDto(date, records.take(3), records)
        }
    }
}
