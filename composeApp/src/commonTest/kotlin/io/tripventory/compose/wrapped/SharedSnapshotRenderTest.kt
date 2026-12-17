package io.tripventory.compose.wrapped

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PublicRedactedSnapshotDto
import io.tripventory.shared.api.WrappedSnapshotSummaryDto
import io.tripventory.shared.domain.wrapped.toSharedSlide
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedSnapshotRenderTest {
    @Test
    fun `shared snapshot link uses a single web origin`() {
        assertEquals("https://tripventory.app/#/s/tvs_snap_token", sharedSnapshotLink("https://tripventory.app", "tvs_snap_token"))
        assertEquals("https://tripventory.app/#/s/tvs_snap_token", sharedSnapshotLink("https://tripventory.app/", "tvs_snap_token"))
        assertNull(sharedSnapshotLink(null, "tvs_snap_token"))
    }

    @Test
    fun `every shared card label resolves in all locales`() {
        val dto = PublicRedactedSnapshotDto(PrivacyScopeDto.WRAPPED_SUMMARY, "t", 2025, "2025-12-01",
            wrappedSummary = WrappedSnapshotSummaryDto(2025, 12, 195, 6.2, 30, 45000, 20, 70, 8, 410))
        val slide = dto.toSharedSlide()!!
        UiLanguages.supported.forEach { lang ->
            val strings = UiStrings(lang)
            val model = slide.toRenderModel(strings)
            val labels = listOfNotNull(model.heroLabel) + model.tiles.map { it.label }
            assertTrue(labels.none { it.startsWith("wrapped.") }, "${lang.code}: $labels")
            assertEquals(7, model.tiles.size, lang.code)
        }
    }
}
