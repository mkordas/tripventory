package io.tripventory.compose.explore

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreAreaLink
import io.tripventory.shared.explore.ExploreAreaLinkBuildResult
import io.tripventory.shared.explore.ExploreExportCodec
import io.tripventory.shared.explore.ExploreExportFormat
import io.tripventory.shared.explore.ExploreExportOptions
import io.tripventory.shared.explore.ExploreExportScope
import io.tripventory.shared.explore.ExploreFilter
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreSort
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.ExploreStatusFilter
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.UnescoKind
import io.tripventory.shared.explore.WantEpisode
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ExploreShareMenuTest {

    private val matterhorn = ExplorePlace(
        id = "11111111-1111-1111-1111-111111111111",
        name = "Matterhorn",
        lat = 45.976574,
        lon = 7.658452,
        categoryCode = "PEAK",
        unescoKind = null,
        rarity = RarityTier.EPIC,
        prominence = 10,
        countryIso3 = listOf("CHE", "ITA"),
        setCodes = listOf("WORLD_PEAKS_VOLCANOES"),
        artKey = "matterhorn",
        componentCount = 1,
        componentPoints = emptyList(),
        autoVisit = AutoVisitMode.SUGGEST,
    )

    private val eiffelTower = ExplorePlace(
        id = "22222222-2222-2222-2222-222222222222",
        name = "Eiffel Tower",
        lat = 48.858370,
        lon = 2.294481,
        categoryCode = "LANDMARK",
        unescoKind = UnescoKind.CULTURAL,
        rarity = RarityTier.COMMON,
        prominence = 1,
        countryIso3 = listOf("FRA"),
        setCodes = listOf("WORLD_ICONS_250"),
        artKey = "eiffel-tower",
        componentCount = 1,
        componentPoints = emptyList(),
        autoVisit = AutoVisitMode.AUTO,
    )

    @Test
    fun locationDerivedCenterBlocksClipboardWriteUntilExplicitlyConfirmed() = runTest {
        val writes = mutableListOf<String>()
        val initial = ExploreShareMenuState.initial("acct-a")
        val blocked = initial.buildAreaLink(
            center = GeoPoint(52.2297, 21.0122),
            zoom = 12.0,
            filter = ExploreFilter(status = ExploreStatusFilter.WANT),
            sort = ExploreSort.PROMINENCE,
            isLocationDerivedCenter = true,
            webBaseUrl = "https://example.invalid",
        )
        assertIs<ExploreAreaLinkBuildResult.RequiresLocationCenterConfirmation>(blocked)
        assertFalse(performAreaLinkCopy(blocked) { writes += it; true })
        assertTrue(writes.isEmpty(), "Clipboard must not be written before deliberate confirmation")

        val confirmed = initial.copy(confirmedLocationCenter = GeoPoint(52.2297, 21.0122))
        val ready = confirmed.buildAreaLink(
            center = GeoPoint(52.2297, 21.0122),
            zoom = 12.0,
            filter = ExploreFilter(status = ExploreStatusFilter.WANT),
            sort = ExploreSort.PROMINENCE,
            isLocationDerivedCenter = true,
            webBaseUrl = "https://example.invalid",
        )
        assertIs<ExploreAreaLinkBuildResult.Ready>(ready)
        assertTrue(performAreaLinkCopy(ready) { writes += it; true })
        assertEquals(1, writes.size)
        assertFalse(writes.single().contains("WANT"))
        val changedCenter = confirmed.buildAreaLink(
            center = GeoPoint(52.23, 21.0122), zoom = 12.0, filter = ExploreFilter(),
            sort = ExploreSort.PROMINENCE, isLocationDerivedCenter = true, webBaseUrl = null,
        )
        assertIs<ExploreAreaLinkBuildResult.RequiresLocationCenterConfirmation>(changedCenter)
        assertFalse(performAreaLinkCopy(changedCenter) { writes += it; true })
        assertEquals(1, writes.size)

    }

    @Test
    fun cancelAndEmptySelectionPerformZeroFileWrites() {
        val savedFiles = mutableListOf<String>()
        val saveStub: (String, String, String) -> Boolean = { name, _, _ ->
            savedFiles += name
            true
        }
        // Empty Dream Map never writes a file even if handoff is attempted.
        val emptyPreview = ExploreExportCodec.buildExport(
            places = listOf(matterhorn),
            state = ExploreState.EMPTY,
            options = ExploreExportOptions(scope = ExploreExportScope.DREAM_MAP, format = ExploreExportFormat.GPX),
        )
        assertEquals(0, emptyPreview.exportedCount)
        assertFalse(performLocalExportHandoff(emptyPreview, saveStub))
        assertFalse(performLocalExportHandoff(null, saveStub))
        assertTrue(savedFiles.isEmpty(), "Cancel or empty export must not write any file")
    }

    @Test
    fun crossAccountIsolationResetsShareStateAndPreventsExportLeakage() {
        val places = listOf(matterhorn, eiffelTower)
        val accountAState = ExploreState(
            footprintBeenIds = setOf(eiffelTower.id),
            wantEpisodesByPlace = mapOf(
                matterhorn.id to listOf(
                    WantEpisode("ep-a", matterhorn.id, LocalDate(2026, 4, 1))
                )
            ),
        )
        val accountBState = ExploreState.EMPTY
        val delayedA = ExploreStoreSnapshot(accountNamespace = "acct-a", state = accountAState)
        assertEquals(accountAState, delayedA.exportStateFor("acct-a", known = true))
        assertEquals(null, delayedA.exportStateFor("acct-b", known = true))
        assertEquals(null, delayedA.exportStateFor("acct-a", known = false))

        val menuA = ExploreShareMenuState.initial("acct-a").copy(
            confirmedLocationCenter = GeoPoint(52.2297, 21.0122),
            exportOptions = ExploreExportOptions(scope = ExploreExportScope.BOTH, format = ExploreExportFormat.KML, includeDates = true),
            notice = "Export ready",
        )
        val menuB = ExploreShareMenuState.initial("acct-b")
        assertEquals(null, menuB.confirmedLocationCenter)
        assertFalse(menuB.exportOptions.includeDates)
        assertEquals(null, menuB.notice)
        assertTrue(menuA.accountNamespace != menuB.accountNamespace)

        val exportA = ExploreExportCodec.buildExport(places, accountAState, menuA.exportOptions)
        val exportB = ExploreExportCodec.buildExport(places, accountBState, menuB.exportOptions)
        assertEquals(2, exportA.exportedCount)
        assertEquals(0, exportB.exportedCount)
        assertFalse(exportB.content.contains("Matterhorn"))
        assertFalse(exportB.content.contains("Eiffel Tower"))
    }

    @Test
    fun viewModelApplyAreaLinkPositionsCameraAndStripsPrivateFilters() {
        val vm = ExploreViewModel("acct-test")
        vm.markLocationDerivedCenter()
        vm.camera.moveTo(GeoPoint(52.2297, 21.0122), 12.0)
        vm.openHuntLens(setOf(matterhorn.id))
        assertTrue(vm.uiState.value.locationDerivedCenter)
        assertTrue(vm.uiState.value.huntLensActive)

        val link = ExploreAreaLink(
            center = GeoPoint(45.97657, 7.65845),
            zoom = 11.0,
            filter = ExploreFilter(
                status = ExploreStatusFilter.BEEN,
                unescoKinds = setOf(UnescoKind.NATURAL),
                ids = setOf(eiffelTower.id),
            ),
            sort = ExploreSort.DATE_INKED,
        )
        vm.applyAreaLink(link)

        val state = vm.uiState.value
        assertFalse(state.locationDerivedCenter)
        assertFalse(ExploreViewModel("fresh-account").uiState.value.locationDerivedCenter)
        assertFalse(state.huntLensActive)
        assertEquals(ExploreStatusFilter.ALL, state.query.filter.status)
        assertTrue(state.query.filter.ids.isEmpty())
        assertEquals(setOf(UnescoKind.NATURAL), state.query.filter.unescoKinds)
        assertEquals(ExploreSort.PROMINENCE, state.query.sort)
        assertTrue(abs(vm.camera.center.lat - 45.97657) < 1e-4)
        assertTrue(abs(vm.camera.center.lon - 7.65845) < 1e-4)
        assertTrue(abs(vm.camera.zoom - 11.0) < 1e-4)
    }

    @Test
    fun allSevenLocalesDefineShareAndExportStrings() {
        val keys = listOf(
            UiTextWorld.EXPLORE_SHARE_EXPORT,
            UiTextWorld.EXPLORE_SHARE_TITLE,
            UiTextWorld.EXPLORE_SHARE_TAB_AREA,
            UiTextWorld.EXPLORE_SHARE_TAB_EXPORT,
            UiTextWorld.EXPLORE_SHARE_AREA_HINT,
            UiTextWorld.EXPLORE_SHARE_AREA_STRIPPED,
            UiTextWorld.EXPLORE_SHARE_LOCATION_WARNING,
            UiTextWorld.EXPLORE_SHARE_LOCATION_CONFIRM,
            UiTextWorld.EXPLORE_SHARE_COPY_LINK,
            UiTextWorld.EXPLORE_SHARE_LINK_COPIED,
            UiTextWorld.EXPLORE_SHARE_LINK_TOO_LONG,
            UiTextWorld.EXPLORE_SHARE_LINK_COPY_FAILED,
            UiTextWorld.EXPLORE_EXPORT_LOCAL_NOTE,
            UiTextWorld.EXPLORE_EXPORT_SCOPE_DREAM,
            UiTextWorld.EXPLORE_EXPORT_SCOPE_BEEN,
            UiTextWorld.EXPLORE_EXPORT_SCOPE_BOTH,
            UiTextWorld.EXPLORE_EXPORT_INCLUDE_STATUS,
            UiTextWorld.EXPLORE_EXPORT_INCLUDE_DATES,
            UiTextWorld.EXPLORE_EXPORT_APPROX_COORDS,
            UiTextWorld.EXPLORE_EXPORT_PREVIEW_TITLE,
            UiTextWorld.EXPLORE_EXPORT_PREVIEW_COUNT,
            UiTextWorld.EXPLORE_EXPORT_PREVIEW_SKIPPED,
            UiTextWorld.EXPLORE_EXPORT_PREVIEW_EMPTY,
            UiTextWorld.EXPLORE_EXPORT_ACTION,
            UiTextWorld.EXPLORE_EXPORT_SAVED,
            UiTextWorld.EXPLORE_EXPORT_FAILED,
            UiTextWorld.EXPLORE_EXPORT_STATE_LOADING,
        )
        for (language in UiLanguages.supported) {
            val strings = UiStrings(language)
            for (key in keys) {
                val resolved = strings.text(key, "sample")
                assertTrue(resolved.isNotBlank() && resolved != key, "Missing $key in ${language.code}")
            }
        }
    }
}
