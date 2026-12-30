package io.tripventory.compose.explore

import io.tripventory.shared.api.SetProgressDto
import io.tripventory.shared.api.SetMemberDto
import io.tripventory.shared.api.SetMemberPageDto

/** Members shown as tiles before the rest sit behind "show more" (TV-336). */
internal const val SET_TILE_PREVIEW = 12

/** Which members of a set the entity card lists. */
internal enum class SetMemberFilter { ALL, COLLECTED, MISSING }

/** How many members the chosen filter matches, from the single progress call; null when the set is unavailable. */
internal fun SetProgressDto.matching(filter: SetMemberFilter): Int? {
    val total = total ?: return null
    val collected = collected ?: return null
    return when (filter) {
        SetMemberFilter.ALL -> total
        SetMemberFilter.COLLECTED -> collected
        SetMemberFilter.MISSING -> (total - collected).coerceAtLeast(0)
    }
}

/** Members not yet on screen: the filter's total minus what is shown, never negative. */
internal fun remainingMembers(matching: Int?, shown: Int): Int = ((matching ?: shown) - shown).coerceAtLeast(0)


/** One request at a time; a new filter, reload or edition owns a fresh state in the caller. */
internal data class SetMemberState(
    val members: List<SetMemberDto> = emptyList(),
    val next: String? = null,
    val edition: Long? = null,
    val pending: Boolean = true,
    val failed: Boolean = false,
    val request: Int = 0,
    val recovered: Boolean = false,
) {
    val loaded: Boolean get() = edition != null

    fun requestMore(): SetMemberState =
        if (pending || (!failed && next == null)) this
        else copy(pending = true, failed = false, request = request + 1, recovered = if (failed) false else recovered)

    /** At most one automatic restart per generation; subsequent failures require explicit retry. */
    fun restart(): SetMemberState = if (recovered) failure() else SetMemberState(request = request + 1, recovered = true)

    fun failure(): SetMemberState = copy(pending = false, failed = true)

    fun accepts(page: SetMemberPageDto): Boolean = edition == null || edition == page.editionToken

    fun append(page: SetMemberPageDto): SetMemberState {
        require(accepts(page)) { "Cannot mix set editions" }
        return copy(
            members = (members + page.items).distinctBy { it.geoEntityId },
            next = page.nextCursor,
            edition = page.editionToken,
            pending = false,
            failed = false,
        )
    }
}


/** Only navigation preferences, never user facts or cached membership; scoped to the signed-in app session. */
internal data class SetBrowseSelection(
    val collectionId: String,
    val filter: SetMemberFilter = SetMemberFilter.ALL,
    val index: Int = 0,
    val offset: Int = 0,
    val loadedCount: Int = 0,
)

internal class SetBrowseMemory {
    private val selections = linkedMapOf<String, SetBrowseSelection>()
    private val hunts = linkedMapOf<String, HuntNavigation>()
    private val countrySections = mutableMapOf<String, String>()
    private var trail = emptyList<String>()

    /** The Country Profile tab left open, so Back from a place inside returns to it. */
    fun countrySection(entityId: String): String? = countrySections[entityId]

    fun putCountrySection(entityId: String, section: String?) {
        if (section == null) countrySections.remove(entityId) else countrySections[entityId] = section
    }

    /** An open Memory Hunt (TV-353) and its session-only skips; the list itself is always fetched again. */
    fun hunt(entityId: String): HuntNavigation? = hunts[entityId]

    fun putHunt(entityId: String, navigation: HuntNavigation?) {
        hunts.remove(entityId)
        if (navigation != null) hunts[entityId] = navigation
        while (hunts.size > 24) hunts.remove(hunts.keys.first())
    }

    fun get(entityId: String): SetBrowseSelection? = selections[entityId]

    fun openMember(from: String, to: String) {
        if (from == to) return
        val fromIndex = trail.indexOf(from)
        val parents = if (fromIndex >= 0) trail.take(fromIndex) else trail
        val path = parents + from
        trail = if (to in path) path.takeWhile { it != to } else path.takeLast(24)
    }

    fun backFrom(entityId: String): String? {
        val parents = trail.takeWhile { it != entityId }
        val parent = parents.lastOrNull()
        trail = parents.dropLast(1)
        return parent
    }

    fun leaveEntityCards() {
        trail = emptyList()
        hunts.clear()
        countrySections.clear()
    }

    fun put(entityId: String, selection: SetBrowseSelection?) {
        selections.remove(entityId)
        if (selection != null) selections[entityId] = selection
        while (selections.size > 24) selections.remove(selections.keys.first())
    }
}

/** Returning to a large list restores a bounded prefix, never an unbounded fetch. */
internal fun restoreSetLimit(selection: SetBrowseSelection?): Int =
    (selection?.loadedCount ?: SET_TILE_PREVIEW).coerceIn(SET_TILE_PREVIEW, 100)

/** The evidence endpoint accepts at most 50 IDs, even when restoring several pages. */
internal fun evidenceBatches(members: List<SetMemberDto>, loaded: Set<String>): List<List<String>> =
    members.filter { it.visited && it.geoEntityId !in loaded }.map { it.geoEntityId }.distinct().chunked(50)
