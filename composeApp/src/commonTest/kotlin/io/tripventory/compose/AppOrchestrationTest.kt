package io.tripventory.compose

import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.SyncSummary
import kotlin.test.Test
import kotlin.test.assertEquals

class AppOrchestrationTest {
    private val everything = listOf(AppLoad.FLIGHTS, AppLoad.DASHBOARD, AppLoad.STATISTICS)

    @Test
    fun `sync message prefers conflicts, then applied, then remaining`() {
        assertEquals(SyncMessage(UiText.SYNC_CONFLICTS, 2), syncMessage(SyncSummary(applied = 5, conflicts = 2, remaining = 3)))
        assertEquals(SyncMessage(UiText.SYNC_APPLIED, 5), syncMessage(SyncSummary(applied = 5, conflicts = 0, remaining = 3)))
        assertEquals(SyncMessage(UiText.SYNC_REMAINING, 3), syncMessage(SyncSummary(applied = 0, conflicts = 0, remaining = 3)))
    }

    @Test
    fun `an empty sync says done without a count`() {
        assertEquals(SyncMessage(UiText.SYNC_DONE, null), syncMessage(SyncSummary(0, 0, 0)))
    }

    @Test
    fun `sync message renders its count into the localized text`() {
        val strings = UiStrings(UiLanguages.fromCode("en", "en"))
        assertEquals(strings.text(UiText.SYNC_APPLIED, 4), syncMessage(SyncSummary(4, 0, 0)).render(strings))
        assertEquals(strings.text(UiText.SYNC_DONE), syncMessage(SyncSummary(0, 0, 0)).render(strings))
    }

    @Test
    fun `sync reloads everything only when something was applied`() {
        assertEquals(everything, reloadsAfterSync(SyncSummary(applied = 1, conflicts = 0, remaining = 0)))
        assertEquals(everything, reloadsAfterSync(SyncSummary(applied = 3, conflicts = 1, remaining = 2)))
        assertEquals(emptyList(), reloadsAfterSync(SyncSummary(applied = 0, conflicts = 2, remaining = 1)))
        assertEquals(emptyList(), reloadsAfterSync(SyncSummary(0, 0, 0)))
    }

    @Test
    fun `a flight change reloads flights then dashboard then statistics`() {
        assertEquals(everything, reloadsAfterFlightChange())
    }

    @Test
    fun `restoring from trash reloads flights then dashboard then statistics`() {
        assertEquals(everything, reloadsAfterTrashRestore())
    }

    @Test
    fun `only Overview loads on open`() {
        assertEquals(listOf(AppLoad.DASHBOARD, AppLoad.STATISTICS), loadsOnOpen(AppDestination.OVERVIEW))
        listOf(AppDestination.FLIGHTS, AppDestination.ROAD_TRIPS, AppDestination.EXPLORE, AppDestination.ALBUM).forEach {
            assertEquals(emptyList(), loadsOnOpen(it), it.name)
        }
    }

    @Test
    fun `routes map to their destination and back`() {
        assertEquals(AppDestination.FLIGHTS, AppRoute.FlightDetail("f1").destination())
        assertEquals(AppDestination.FLIGHTS, AppRoute.FlightImport.destination())
        assertEquals(AppDestination.ROAD_TRIPS, AppRoute.Explore("visits").destination())
        for (section in listOf("ledger", "collections", "countries")) {
            assertEquals(AppDestination.OVERVIEW, AppRoute.Explore(section).destination())
        }
        val album = AppRoute.StampAlbum("country", "PER")
        assertEquals(AppDestination.ALBUM, album.destination())
        assertEquals(AppDestination.ALBUM, AppRoute.EntityCard("p1", album = album).destination())
        AppDestination.entries.forEach { assertEquals(it, it.route().destination(), it.name) }
    }
}
