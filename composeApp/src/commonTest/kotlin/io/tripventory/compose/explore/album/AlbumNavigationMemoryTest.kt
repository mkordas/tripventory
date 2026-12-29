package io.tripventory.compose.explore.album

import io.tripventory.shared.explore.ExploreStatusFilter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AlbumNavigationMemoryTest {
    @Test
    fun detailReturnRetainsPageAndAnotherScopeOrAccountStartsFresh() {
        val firstAccount = AlbumNavigationMemory()
        firstAccount.countrySearch = "Poland"
        firstAccount.browseKind = AlbumScopeKind.COUNTRY
        val scope = AlbumScope(AlbumScopeKind.SET, "WORLD_UNESCO")
        val page = firstAccount.pageFor(scope)
        page.statusFilter = ExploreStatusFilter.BEEN
        page.searchQuery = "Colosseum"
        page.searching = true
        page.displayMode = AlbumDisplayMode.LIST
        page.groupByCountry = true
        assertSame(page, firstAccount.pageFor(scope))
        assertEquals(ExploreStatusFilter.BEEN, page.statusFilter)
        assertEquals("Colosseum", page.searchQuery)
        assertTrue(page.searching)
        assertEquals(AlbumDisplayMode.LIST, page.displayMode)
        assertTrue(page.groupByCountry)
        val otherScope = firstAccount.pageFor(AlbumScope(AlbumScopeKind.COUNTRY, "POL"))
        assertNotSame(page, otherScope)
        assertEquals(ExploreStatusFilter.ALL, otherScope.statusFilter)
        val otherAccount = AlbumNavigationMemory()
        assertEquals("", otherAccount.countrySearch)
        assertEquals(AlbumScopeKind.SET, otherAccount.browseKind)
        assertEquals("", otherAccount.pageFor(scope).searchQuery)
    }
}
