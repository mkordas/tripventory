package io.tripventory.compose.explore.map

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
        store.request(listOf(tile))
        store.loadLabels()
        waitFor { store.lines(tile) != null }
        assertTrue(assertNotNull(store.lines(tile)).isNotEmpty() && store.labels.isNotEmpty())
        assertEquals(2, asked.count { it == tile.path })
        store.close()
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
