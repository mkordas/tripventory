package io.tripventory.compose.art

import io.tripventory.shared.art.PlaceArtPack
import io.tripventory.shared.art.PlaceArtPackIndex
import io.tripventory.shared.art.PlaceArtSvgSubset
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaceArtStoreConcurrencyTest {
    private enum class Outcome { SUCCESS, FAILURE, CLEAR, CANCEL }

    @Test
    fun asyncWaitsForReservedDecodesToPublishValidIndex() = verifyPendingDecodes(Outcome.SUCCESS)

    @Test
    fun asyncWaitsForReservedDecodesToFailBeforeReturningFallback() = verifyPendingDecodes(Outcome.FAILURE)

    @Test
    fun clearReleasesWaitingLookupAndIgnoresOldDecodes() = verifyPendingDecodes(Outcome.CLEAR)

    @Test
    fun cancellingWaiterDoesNotPoisonPendingDecodes() = verifyPendingDecodes(Outcome.CANCEL)

    private fun verifyPendingDecodes(outcome: Outcome) = runBlocking {
        val key = "sight-matterhorn"
        val drawing = PlaceArtSvgSubset.parse(
            key,
            """<svg viewBox="0 0 96 96"><g id="subject"><rect x="12" y="12" width="72" height="72" class="t-ink"/></g></svg>"""
        )
        val source = InMemoryPlaceArtByteSource(PlaceArtPack.write(listOf(drawing)))
        val entered = CountDownLatch(2)
        val release = CountDownLatch(1)
        val decodes = AtomicInteger()
        val executor = Executors.newFixedThreadPool(2)
        val store = PlaceArtStore(source, 128, 4) { bytes ->
            val attempt = decodes.incrementAndGet()
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS)) { "Decoder was not released" }
            if (outcome == Outcome.FAILURE && attempt <= 2) error("Malformed index")
            PlaceArtPackIndex.decode(bytes)
        }

        try {
            val workers = List(2) { executor.submit<String?> { store.getSyncOrNull(key)?.artKey } }
            assertTrue(entered.await(5, TimeUnit.SECONDS), "Both decode slots must be reserved")
            // Synchronous lookup remains nonblocking when the budget is occupied.
            assertNull(store.getSyncOrNull(key))
            val pending = async(start = CoroutineStart.UNDISPATCHED) { store.get(key)?.artKey }
            assertFalse(pending.isCompleted, "Async lookup must wait for pending decodes")
            assertEquals(2, decodes.get())

            when (outcome) {
                Outcome.CLEAR -> {
                    store.clear()
                    assertNull(withTimeout(5_000) { pending.await() })
                }
                Outcome.CANCEL -> pending.cancelAndJoin()
                else -> Unit
            }
            release.countDown()

            if (outcome == Outcome.SUCCESS || outcome == Outcome.FAILURE) {
                assertEquals(if (outcome == Outcome.SUCCESS) key else null,
                    withTimeout(5_000) { pending.await() })
            }
            val expectedWorker = if (outcome == Outcome.SUCCESS || outcome == Outcome.CANCEL) key else null
            workers.forEach { assertEquals(expectedWorker, it.get(5, TimeUnit.SECONDS)) }
            assertEquals(2, decodes.get())
            when (outcome) {
                Outcome.SUCCESS, Outcome.CANCEL -> assertEquals(key, store.get(key)?.artKey)
                Outcome.FAILURE -> {
                    assertNull(store.get(key))
                    assertEquals(2, decodes.get())
                    store.clear()
                    assertEquals(key, store.get(key)?.artKey)
                    assertEquals(3, decodes.get())
                }
                Outcome.CLEAR -> {
                    assertEquals(0, store.cachedDrawingCount)
                    assertEquals(key, store.get(key)?.artKey)
                    assertEquals(3, decodes.get())
                }
            }
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
        Unit
    }
}
