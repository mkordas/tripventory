package io.tripventory.compose.explore

import io.tripventory.shared.api.MemoryHuntItemDto
import io.tripventory.shared.api.MemoryHuntPageDto

/** Why the hunt list shows nothing: genuinely nothing left, or only places the user skipped this session. */
internal enum class HuntEmpty { NOTHING_LEFT, ALL_SKIPPED }

/**
 * Pure state of one Memory Hunt list (TV-353). Every response carries the [request] number it was started with, so a
 * stale page (reopened, retried or superseded) can never overwrite newer state. Skipped and confirmed places are only
 * hidden here: nothing is written for a skip, and a confirmed place leaves the list without resetting the loaded pages.
 */
internal data class MemoryHuntState(
    val items: List<MemoryHuntItemDto> = emptyList(),
    val cursor: String? = null,
    val loadedOnce: Boolean = false,
    val loading: Boolean = false,
    /** Null: no failure; true: the first page failed; false: a later page failed (the loaded pages stay). */
    val failedFirst: Boolean? = null,
    val skipped: Set<String> = emptySet(),
    val confirmed: Set<String> = emptySet(),
    val request: Int = 0,
) {
    val visible: List<MemoryHuntItemDto> get() = items.filter { it.geoEntityId !in skipped && it.geoEntityId !in confirmed }

    val canLoadMore: Boolean get() = cursor != null && !loading && failedFirst == null

    val empty: HuntEmpty?
        get() = when {
            loading || failedFirst != null || !loadedOnce || cursor != null || visible.isNotEmpty() -> null
            items.any { it.geoEntityId in skipped && it.geoEntityId !in confirmed } -> HuntEmpty.ALL_SKIPPED
            else -> HuntEmpty.NOTHING_LEFT
        }

    /** Starts a request. A first page always supersedes; a next page is ignored while loading or without a cursor. */
    fun begin(first: Boolean): MemoryHuntState =
        if (!first && (loading || cursor == null)) this
        else copy(loading = true, failedFirst = null, request = request + 1)

    /** True when [begin] (called on this state) started a request. */
    fun started(next: MemoryHuntState): Boolean = next.request != request

    fun accept(forRequest: Int, first: Boolean, page: MemoryHuntPageDto): MemoryHuntState {
        if (forRequest != request) return this
        val merged = ((if (first) emptyList() else items) + page.items).distinctBy { it.geoEntityId }.filter { it.geoEntityId !in confirmed }
        return copy(items = merged, cursor = page.nextCursor, loadedOnce = true, loading = false, failedFirst = null)
    }

    fun fail(forRequest: Int, first: Boolean): MemoryHuntState =
        if (forRequest != request) this else copy(loading = false, failedFirst = first)

    fun skip(id: String): MemoryHuntState = copy(skipped = skipped + id)

    /** Skipped places are still in [items], so showing them again needs no new request. */
    fun showSkipped(): MemoryHuntState = copy(skipped = emptySet())

    /** A saved or already-recorded place leaves the list; the loaded pages and cursor stay. */
    fun confirm(id: String): MemoryHuntState = copy(confirmed = confirmed + id, items = items.filterNot { it.geoEntityId == id })

    /** Closing forgets everything but invalidates in-flight responses. */
    fun close(): MemoryHuntState = MemoryHuntState(request = request + 1)
}

/** The only hunt facts kept while the user opens a place and comes back: open and skipped, session-only (never membership). */
internal data class HuntNavigation(val skipped: Set<String> = emptySet())
