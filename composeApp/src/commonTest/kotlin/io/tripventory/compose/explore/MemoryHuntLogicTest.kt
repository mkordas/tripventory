package io.tripventory.compose.explore

import io.tripventory.shared.api.MemoryHuntItemDto
import io.tripventory.shared.api.MemoryHuntPageDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MemoryHuntLogicTest {
    private fun item(id: String) = MemoryHuntItemDto(id, "Place $id")
    private fun page(vararg ids: String, next: String? = null) = MemoryHuntPageDto(ids.map(::item), next)

    private fun loaded(vararg ids: String, next: String? = null): MemoryHuntState {
        val started = MemoryHuntState().begin(first = true)
        return started.accept(started.request, first = true, page(*ids, next = next))
    }

    @Test fun `a first page replaces the list and a next page appends without duplicates`() {
        val first = loaded("a", "b", next = "c1")
        assertEquals(listOf("a", "b"), first.visible.map { it.geoEntityId })
        assertTrue(first.canLoadMore)
        val more = first.begin(first = false)
        val appended = more.accept(more.request, first = false, page("b", "c"))
        assertEquals(listOf("a", "b", "c"), appended.visible.map { it.geoEntityId })
        assertFalse(appended.canLoadMore)
    }

    @Test fun `a stale response never overwrites newer state`() {
        val old = MemoryHuntState().begin(first = true)
        val reopened = old.begin(first = true) // retry or reopen supersedes the first request
        val afterStale = reopened.accept(old.request, first = true, page("stale"))
        assertSame(reopened, afterStale)
        assertTrue(afterStale.loading)
        assertSame(reopened, reopened.fail(old.request, first = true))
        val fresh = reopened.accept(reopened.request, first = true, page("fresh"))
        assertEquals(listOf("fresh"), fresh.visible.map { it.geoEntityId })
    }

    @Test fun `a duplicate click on show more starts no second request`() {
        val state = loaded("a", next = "c1")
        val one = state.begin(first = false)
        assertTrue(state.started(one))
        val two = one.begin(first = false)
        assertFalse(one.started(two))
        assertSame(one, two)
        // No cursor means nothing more to ask for.
        val last = loaded("a")
        assertFalse(last.started(last.begin(first = false)))
    }

    @Test fun `saving a place keeps the loaded pages and the cursor`() {
        val state = loaded("a", "b", "c", next = "c1")
        val after = state.confirm("b")
        assertEquals(listOf("a", "c"), after.visible.map { it.geoEntityId })
        assertEquals("c1", after.cursor)
        assertTrue(after.canLoadMore)
        assertEquals(state.request, after.request) // no refetch, no reset to page one
    }

    @Test fun `a page that arrives after a confirmation does not bring the place back`() {
        val state = loaded("a", next = "c1")
        val more = state.begin(first = false)
        val confirmed = more.confirm("b")
        val arrived = confirmed.accept(more.request, first = false, page("b", "c"))
        assertEquals(listOf("a", "c"), arrived.visible.map { it.geoEntityId })
    }

    @Test fun `skipping hides a place without a request and skipped differs from empty`() {
        val state = loaded("a", "b")
        val skippedOne = state.skip("a")
        assertEquals(listOf("b"), skippedOne.visible.map { it.geoEntityId })
        assertNull(skippedOne.empty)
        val allSkipped = skippedOne.skip("b")
        assertEquals(HuntEmpty.ALL_SKIPPED, allSkipped.empty)
        val shown = allSkipped.showSkipped()
        assertEquals(listOf("a", "b"), shown.visible.map { it.geoEntityId })
        assertEquals(state.request, shown.request)
        assertEquals(HuntEmpty.NOTHING_LEFT, loaded().empty)
    }

    @Test fun `confirming every place is nothing left, not skipped`() {
        assertEquals(HuntEmpty.NOTHING_LEFT, loaded("a").confirm("a").empty)
    }

    @Test fun `a failed first page and a failed next page are told apart and keep what is loaded`() {
        val first = MemoryHuntState().begin(first = true)
        val failedFirst = first.fail(first.request, first = true)
        assertEquals(true, failedFirst.failedFirst)
        assertFalse(failedFirst.loading)
        assertNull(failedFirst.empty)

        val state = loaded("a", next = "c1")
        val more = state.begin(first = false)
        val failedMore = more.fail(more.request, first = false)
        assertEquals(false, failedMore.failedFirst)
        assertEquals(listOf("a"), failedMore.visible.map { it.geoEntityId })
        assertFalse(failedMore.canLoadMore) // an explicit retry, not a hidden loop
        val retried = failedMore.begin(first = false)
        assertTrue(failedMore.started(retried))
        assertEquals("c1", retried.cursor)
    }

    @Test fun `closing forgets the list but invalidates in-flight responses`() {
        val inFlight = loaded("a", next = "c1").begin(first = false)
        val closed = inFlight.close()
        assertTrue(closed.items.isEmpty())
        assertTrue(closed.skipped.isEmpty())
        assertSame(closed, closed.accept(inFlight.request, first = false, page("z")))
    }

    @Test fun `browse memory keeps only skips for an open hunt and forgets them on leaving cards`() {
        val memory = SetBrowseMemory()
        assertNull(memory.hunt("e1"))
        memory.putHunt("e1", HuntNavigation(setOf("a")))
        assertEquals(setOf("a"), memory.hunt("e1")?.skipped)
        memory.putHunt("e1", null)
        assertNull(memory.hunt("e1"))
        memory.putHunt("e2", HuntNavigation())
        memory.leaveEntityCards()
        assertNull(memory.hunt("e2"))
    }
}
