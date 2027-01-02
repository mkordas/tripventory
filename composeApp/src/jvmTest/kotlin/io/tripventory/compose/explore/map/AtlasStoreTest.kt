package io.tripventory.compose.explore.map

import io.tripventory.compose.OfflineMode
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AtlasStoreTest {
    private val folder = File("src/commonMain/composeResources/files/atlas")
    private val tile = AtlasKey(AtlasKind.LINES_NEAR, 8, 5)

    @Test
    fun aTileThatCouldNotBeFetchedIsAskedForAgain() = runTest {
        var online = false
        val asked = mutableListOf<String>()
        val store = AtlasStore(this, { path ->
            asked += path
            if (!online && path != "index.txt") throw IOException("offline")
            folder.resolve(path).readBytes()
        })
        store.request(listOf(tile))
        store.loadLabels()
        testScheduler.advanceUntilIdle()
        assertNull(store.lines(tile))
        assertTrue(store.labels.isEmpty())
        online = true
        repeat(3) { store.request(listOf(tile)) }
        testScheduler.advanceUntilIdle()
        assertEquals(1, asked.count { it == tile.path }, "a tile that did not come is left alone until a retry")
        store.retry()
        store.request(listOf(tile))
        store.loadLabels()
        waitFor { store.lines(tile) != null }
        assertTrue(assertNotNull(store.lines(tile)).isNotEmpty() && store.labels.isNotEmpty())
        assertEquals(2, asked.count { it == tile.path })
        store.close()
    }

    @Test
    fun disconnectedBrowserDoesNotFetchAnyResourceAndReconnectRetries() = runTest {
        var online = false
        val reads = mutableListOf<String>()
        val store = AtlasStore(this, { path -> reads += path; folder.resolve(path).readBytes() }, needsNetwork = true, online = { online })
        repeat(5) {
            store.request(listOf(tile))
            store.loadLabels()
            store.loadWaters()
        }
        testScheduler.advanceUntilIdle()
        assertTrue(reads.isEmpty(), "Offline must not even request atlas index or optional vectors")
        online = true
        store.request(listOf(tile))
        store.loadLabels()
        store.loadWaters()
        waitFor { store.lines(tile) != null }
        assertTrue(reads.containsAll(listOf("index.txt", tile.path, "vector/labels.bin", "vector/waters.bin")))
        online = false
        val previous = reads.toList()
        store.request(listOf(AtlasKey(AtlasKind.LINES_NEAR, 9, 5)))
        store.loadLabels()
        store.loadWaters()
        testScheduler.advanceUntilIdle()
        assertEquals(previous, reads)
        assertNotNull(store.lines(tile), "Previously decoded tile stays available offline")
        store.close()
    }

    @Test
    fun disconnectCancelsQueuedBrowserReadsBeforeTheyReachTheNetwork() = runTest {
        var online = true
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val reads = mutableListOf<String>()
        val keys = (8..11).map { AtlasKey(AtlasKind.LINES_NEAR, it, 5) }
        val store = AtlasStore(this, { path ->
            reads += path
            if (path != "index.txt") gate.await()
            folder.resolve(path).readBytes()
        }, needsNetwork = true, online = { online })
        try {
            store.request(keys)
            testScheduler.runCurrent()
            assertEquals(2, reads.count { it != "index.txt" }, "Only the two admitted reads may start")
            val before = reads.toList()
            online = false
            store.request(keys)
            gate.complete(Unit)
            testScheduler.advanceUntilIdle()
            assertEquals(before, reads, "Queued reads must not start after disconnect")
            assertTrue(keys.none(store::loading))
            online = true
            store.request(keys)
            waitFor { store.lines(tile) != null }
            assertNotNull(store.lines(tile))
        } finally {
            store.close()
        }
    }

    @Test
    fun aBrokenTileIsReadOnce() = runTest {
        val asked = mutableListOf<String>()
        val store = AtlasStore(this, { path ->
            asked += path
            if (path == "index.txt") tile.path.encodeToByteArray() else "no tile".encodeToByteArray()
        })
        repeat(3) {
            store.request(listOf(tile))
            store.settle()
        }
        assertNull(store.lines(tile))
        assertEquals(1, asked.count { it == tile.path })
        store.close()
    }

    /** A large tablet shows more pictures than fit in memory. The whole world is what everything else falls back to. */
    @Test
    fun morePicturesThanMemoryNeverPushOutTheWholeWorld() = runTest {
        val budget = ImageBudget(48L * 1024 * 1024)
        val store = AtlasStore(this, { path -> folder.resolve(path).readBytes() }, budget)
        val many = (0 until 4).flatMap { row -> (4 until 8).map { AtlasKey(AtlasKind.WORLD_8, it, row) } }
        store.request(many)
        waitFor { many.none(store::loading) && store.painted }
        assertTrue(store.painted)
        assertTrue(budget.used <= budget.limit)
        assertTrue(store.room * 4L * 1024 * 1024 < budget.limit)
        store.close()
        assertEquals(0, budget.used)
    }

    @Test
    fun aBrowserWithoutConnectionAsksForNothingAndStillPaintsWhatItHasSeen() = runTest {
        val asked = mutableListOf<String>()
        val other = AtlasKey(AtlasKind.LINES_NEAR, 9, 5)
        fun store(scope: kotlinx.coroutines.CoroutineScope) = AtlasStore(scope, { path -> asked += path; folder.resolve(path).readBytes() }, ImageBudget(48L * 1024 * 1024), needsNetwork = true)
        val store = store(this)
        try {
            store.request(listOf(tile))
            waitFor { store.lines(tile) != null && store.painted }
            OfflineMode.browserOnline(false)
            asked.clear()
            store.request((0 until 30).map { AtlasKey(AtlasKind.LINES_NEAR, it % 16, it / 16) } + other)
            waitFor { !store.loading(other) }
            store.request(listOf(tile))
            waitFor { store.lines(tile) != null }
            assertEquals(emptyList(), asked)
            assertNull(store.lines(other))
            OfflineMode.browserOnline(true)
            store.request(listOf(other))
            waitFor { store.lines(other) != null }
        } finally {
            OfflineMode.browserOnline(true)
            store.close()
        }
    }

    /** Decoding runs outside the virtual clock of the test. */
    private suspend fun waitFor(done: () -> Boolean) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        withTimeout(10_000) { while (!done()) kotlinx.coroutines.delay(10) }
    }

    private suspend fun AtlasStore.settle() {
        yield()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(200) }
        yield()
    }
}
