package io.tripventory.compose.explore

import io.tripventory.compose.icons.CountrySealTileState
import io.tripventory.compose.icons.parseCountrySealsTsv
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.api.CollectionMemberDto
import io.tripventory.shared.api.CollectionMembersPageDto
import io.tripventory.shared.api.CollectionDto
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class CountrySealsSectionTest {
    @Test
    fun adaptiveColumnsRespectPhoneLargeTextAndDesktopWidths() {
        assertEquals(4, countrySealColumns(maxWidthDp = 360f, fontScale = 1.0f))
        assertEquals(3, countrySealColumns(maxWidthDp = 300f, fontScale = 1.0f))
        assertEquals(3, countrySealColumns(maxWidthDp = 360f, fontScale = 2.0f))
        assertEquals(4, countrySealColumns(maxWidthDp = 700f, fontScale = 2.0f))
        assertEquals(5, countrySealColumns(maxWidthDp = 640f, fontScale = 1.0f))
        assertEquals(6, countrySealColumns(maxWidthDp = 820f, fontScale = 1.0f))
        assertEquals(8, countrySealColumns(maxWidthDp = 1024f, fontScale = 1.0f))
    }

    @Test
    fun filtersDistinguishCompletedWithinReachAndUnavailable() {
        val completed = CountrySealTileItem("1", "COUNTRY_SEAL_BALTICS", "baltics", "Baltic Trio", 3, 3, "Europe", "geographic", null)
        val oneAway = CountrySealTileItem("2", "COUNTRY_SEAL_NORDICS", "nordics", "Nordic Five", 4, 5, "Europe", "sovereign subset", null)
        val partial = CountrySealTileItem("3", "COUNTRY_SEAL_ALPINE", "alpine", "Alpine Eight", 2, 8, "Europe", "organization", null)
        val empty = CountrySealTileItem("4", "COUNTRY_SEAL_DACH", "dach", "DACH Trio", 0, 3, "Europe", "editorial", null)
        val unavailable = CountrySealTileItem("5", "COUNTRY_SEAL_NONE", "none", "None", 0, 0, "World", "editorial", null)
        val all = listOf(completed, oneAway, partial, empty, unavailable)

        assertEquals(CountrySealTileState.COMPLETED, completed.state)
        assertEquals(RarityTier.COMMON, completed.tier)
        assertEquals(RarityTier.COMMON.trophyBonusTp, completed.tpBonus)
        assertEquals(CountrySealTileState.IN_PROGRESS, oneAway.state)
        assertEquals(RarityTier.UNCOMMON, oneAway.tier)
        assertEquals(CountrySealTileState.NOT_STARTED, empty.state)
        assertEquals(CountrySealTileState.UNAVAILABLE, unavailable.state)

        assertEquals(all, filterCountrySeals(all, CountrySealFilter.ALL))
        assertEquals(listOf(completed), filterCountrySeals(all, CountrySealFilter.COMPLETED))
        assertEquals(listOf(oneAway), filterCountrySeals(all, CountrySealFilter.WITHIN_REACH))
    }

    @Test
    fun failedMemberReadRetriesOnceAndNeverPublishesPartialOrDuplicateMembership() = runTest {
        val state = CountrySealMemberRead(CountrySealReadKey("nordics", 8, 5, 4))
        var calls = 0
        val rows = List(5) { index ->
            CollectionMemberDto("country-$index", "COUNTRY", "Country $index", index < 4, "2020-01-01")
        }
        fun page(items: List<CollectionMemberDto> = rows, token: Long = 8, cursor: String? = null) =
            CollectionMembersPageDto(items, cursor, token)
        state.load { calls++; error("503") }
        assertTrue(state.failed)
        assertNull(state.members)
        assertTrue(state.beginRetry())
        assertFalse(state.failed)
        assertNull(state.members)
        assertFalse(state.beginRetry())
        val release = CompletableDeferred<Unit>()
        val read = launch(start = CoroutineStart.UNDISPATCHED) {
            state.load { calls++; release.await(); page() }
        }
        assertFalse(state.beginRetry())
        assertNull(state.members)
        state.load { calls++; error("Duplicate in-flight request") }
        assertEquals(2, calls)
        assertFalse(state.failed)
        release.complete(Unit)
        read.join()
        assertEquals(2, calls)
        assertEquals(rows, state.members)
        assertFalse(state.failed)
        assertFalse(state.beginRetry())
        state.load { page(rows.dropLast(1)) }
        assertTrue(state.failed)
        assertNull(state.members)
        assertTrue(state.beginRetry())
        state.load { page(rows.dropLast(1) + rows.first()) }
        assertTrue(state.failed)
        assertNull(state.members)
        assertTrue(state.beginRetry())
        state.load { page(token = 9) }
        assertTrue(state.failed)
        assertNull(state.members)
        assertTrue(state.beginRetry())
        state.load { page(cursor = "unexpected") }
        assertTrue(state.failed)
        assertNull(state.members)
        assertTrue(state.beginRetry())
        state.load { page(rows.map { it.copy(visited = false) }) }
        assertTrue(state.failed)
        assertNull(state.members)
        val legacy = CountrySealMemberRead(CountrySealReadKey("nordics", null, 5, 4))
        legacy.load { page() }
        assertEquals(rows, legacy.members)
    }

    @Test
    fun largerSealsUseBoundedUniquePagesAndRejectMixedEditionsOrCursors() = runTest {
        val key = CountrySealReadKey("large", 12, 201, 140)
        val rows = List(201) { index ->
            CollectionMemberDto("country-$index", "COUNTRY", "Country $index", index < 140, "2020-01-01")
        }
        fun page(cursor: String?) = when (cursor) {
            null -> CollectionMembersPageDto(rows.take(100), "next-1", 12)
            "next-1" -> CollectionMembersPageDto(rows.subList(100, 200), "next-2", 12)
            "next-2" -> CollectionMembersPageDto(rows.drop(200), null, 12)
            else -> error("Unexpected cursor $cursor")
        }
        val state = CountrySealMemberRead(key)
        val requested = mutableListOf<String?>()
        state.load { cursor -> requested += cursor; page(cursor) }
        assertEquals(listOf(null, "next-1", "next-2"), requested)
        assertEquals(rows, state.members)
        assertFalse(state.failed)
        for (invalid in listOf<(CollectionMembersPageDto) -> CollectionMembersPageDto>(
            { it.copy(editionToken = 13) },
            { it.copy(nextCursor = "next-1") },
            { it.copy(items = it.items.dropLast(1) + rows.first()) },
        )) {
            val invalidState = CountrySealMemberRead(key)
            invalidState.load { cursor -> if (cursor == "next-1") invalid(page(cursor)) else page(cursor) }
            assertTrue(invalidState.failed)
            assertNull(invalidState.members)
        }
    }

    @Test
    fun closingMemberReadCancelsWithoutFabricatingAFailureOrMembers() = runTest {
        val state = CountrySealMemberRead(CountrySealReadKey("nordics", 8, 5, 4))
        val started = CompletableDeferred<Unit>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            state.load {
                started.complete(Unit)
                CompletableDeferred<CollectionMembersPageDto>().await()
            }
        }
        started.await()
        job.cancelAndJoin()
        assertFalse(state.failed)
        assertNull(state.members)
        assertFalse(state.beginRetry())
    }

    @Test
    fun cancelledTransportThatReturnsLateCannotPublishMemberRows() = runTest {
        val state = CountrySealMemberRead(CountrySealReadKey("nordics", 8, 5, 4))
        val rows = List(5) { index ->
            CollectionMemberDto("country-$index", "COUNTRY", "Country $index", index < 4, "2020-01-01")
        }
        var pending: Continuation<CollectionMembersPageDto>? = null
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            state.load { suspendCoroutine { pending = it } }
        }
        job.cancel()
        requireNotNull(pending).resume(CollectionMembersPageDto(rows, null, 8))
        job.join()
        assertNull(state.members)
        assertFalse(state.failed)
    }

    @Test
    fun selectionAlwaysResolvesCurrentEditionAndCountsWithoutRevivingWithdrawnOrOtherApiItems() {
        val api = Any()
        val original = CountrySealTileItem("nordics", "COUNTRY_SEAL_NORDICS", "nordics", "Nordic Five",
            4, 5, "Europe", "sovereign subset", null, editionToken = 8)
        val selection = CountrySealSelection(original.collectionId, api)
        assertEquals(original, selection.resolve(api, listOf(original)))
        val amended = original.copy(editionToken = 9)
        val expanded = amended.copy(total = 6)
        val changedProgress = expanded.copy(collected = 5)
        assertEquals(amended, selection.resolve(api, listOf(amended)))
        assertTrue(original.readKey != amended.readKey)
        assertEquals(expanded, selection.resolve(api, listOf(expanded)))
        assertTrue(amended.readKey != expanded.readKey)
        assertEquals(changedProgress, selection.resolve(api, listOf(changedProgress)))
        assertTrue(expanded.readKey != changedProgress.readKey)
        assertNull(selection.resolve(api, emptyList()))
        assertNull(selection.resolve(api, listOf(original, amended)))
        assertNull(selection.resolve(Any(), listOf(original)))
    }

    @Test
    fun collectionSummaryAllowsOlderCacheWithoutEditionToken() {
        val legacy = """{"id":"nordics","name":"Nordic Five","memberCount":5,"visitedCount":4,"createdAt":"2026-12-11"}"""
        assertNull(Json.decodeFromString<CollectionDto>(legacy).editionToken)
        val current = legacy.dropLast(1) + ",\"editionToken\":9}"
        assertEquals(9L, Json.decodeFromString<CollectionDto>(current).editionToken)
    }

    @Test
    fun parsesCountrySealVectorsCleanly() {
        val parsed = parseCountrySealsTsv(
            "# comment\nbaltics\tEurope\tgeographic\t99DEF0:M0 0h80v64h-80Z|FFCC63:M10 10h20v20h-20Z\n"
        )
        assertEquals(setOf("baltics"), parsed.keys)
        val item = parsed.getValue("baltics")
        assertEquals("Europe", item.region)
        assertEquals("geographic", item.scope)
        assertEquals(80f, item.vector.viewportWidth)
        assertEquals(64f, item.vector.viewportHeight)
        assertTrue(item.vector.root.size == 2)
    }
}
