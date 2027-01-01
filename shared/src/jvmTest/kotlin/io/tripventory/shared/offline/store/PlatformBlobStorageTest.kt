package io.tripventory.shared.offline.store

import io.tripventory.shared.offline.airports.MapStorage
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlatformBlobStorageTest {
    private fun opened(dir: File): PlatformBlobStorage {
        System.setProperty("tripventory.offline.dir", dir.absolutePath)
        return PlatformBlobStorage("blobs")
    }

    @Test
    fun `values survive a reopen and removal deletes them`() = runTest {
        val dir = createTempDirectory("blob").toFile()
        val first = opened(dir)
        assertTrue(first.open())
        first.putString("a/b:c", "héllo\nworld")
        first.putString("a/b:c", "second")

        val second = opened(dir)
        assertTrue(second.open())
        assertEquals("second", second.getStringOrNull("a/b:c"))
        second.remove("a/b:c")
        assertNull(second.getStringOrNull("a/b:c"))
        assertNull(second.getStringOrNull("never"))
        dir.deleteRecursively()
    }

    @Test
    fun `bytes are stored as they are, without text encoding`() = runTest {
        val dir = createTempDirectory("blob").toFile()
        val bytes = ByteArray(1_000) { it.toByte() }
        opened(dir).also { assertTrue(it.open()) }.putBytes("tile", bytes)

        val second = opened(dir).also { assertTrue(it.open()) }
        assertContentEquals(bytes, second.getBytesOrNull("tile"))
        assertEquals(1_000L, dir.walk().filter { it.isFile }.sumOf { it.length() })
        second.putString("tile", "text")
        assertEquals("text", second.getStringOrNull("tile"))
        second.remove("tile")
        assertNull(second.getBytesOrNull("tile"))
        dir.deleteRecursively()
    }

    @Test
    fun `dedicated map deletion proof checks encoded basenames without reading values`() = runTest {
        val dir = createTempDirectory("blob-map").toFile()
        val previous = System.getProperty("tripventory.offline.dir")
        System.setProperty("tripventory.offline.dir", dir.absolutePath)
        try {
            val storage = PlatformBlobStorage(MAP_REGION_STORE)
            assertTrue(storage.open())
            val keys = (0 until 2000).map { "tripventory.regions.1.$it" }.toSet() + "a/b:c"
            storage.putString("a/b:c", "private fixture")
            storage.putString("unrelated", "retain")
            assertFalse(storage.confirmAbsent(keys))
            storage.remove("a/b:c")
            assertTrue(storage.confirmAbsent(keys))
            assertEquals("retain", storage.getStringStrict("unrelated"))
            // An inaccessible/missing directory cannot prove deletion, even for an empty set.
            assertTrue(File(dir, MAP_REGION_STORE).deleteRecursively())
            assertFailsWith<IllegalStateException> { storage.confirmAbsent(keys) }
            assertFailsWith<IllegalStateException> { storage.confirmAbsent(emptySet()) }
        } finally {
            if (previous == null) System.clearProperty("tripventory.offline.dir")
            else System.setProperty("tripventory.offline.dir", previous)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a payload far above the five megabyte Settings ceiling is chunked and read back exactly`() = runTest {
        val dir = createTempDirectory("blob").toFile()
        val storage = opened(dir).also { assertTrue(it.open()) }
        val store = ChunkedLocalStore(storage, "tripventory.test.large")
        val big = (1..200_000).joinToString("\n") { "row $it with padding to make the line long enough......" }
        assertTrue(big.length > 10_000_000)

        assertEquals(LocalWriteResult.Stored, store.write(big, "v1"))

        assertEquals(big, ChunkedLocalStore(storage, "tripventory.test.large").read())
        store.clear()
        assertEquals(0, dir.walk().filter { it.isFile }.count())
        dir.deleteRecursively()
    }

    @Test
    fun `an interrupted write leftover is cleaned on open and never read`() = runTest {
        val dir = createTempDirectory("blob").toFile()
        val storage = opened(dir).also { assertTrue(it.open()) }
        storage.putString("k", "v")
        File(dir, "blobs").listFiles()!!.first().let { File(it.parentFile, "x.blob.tmp").writeText("partial") }

        assertTrue(opened(dir).open())

        assertEquals(1, File(dir, "blobs").listFiles()!!.size)
        dir.deleteRecursively()
    }

    @Test
    fun `migrating storage reads legacy copies, writes only to the platform store and removes from both`() {
        val primary = MapStorage()
        val legacy = MapStorage().also { it.putString("old", "legacy value") }
        val storage = MigratingStorage(primary, legacy)

        assertEquals("legacy value", storage.getStringOrNull("old"))
        storage.putString("new", "fresh")
        assertEquals("fresh", primary.getStringOrNull("new"))
        assertNull(legacy.getStringOrNull("new"))

        storage.remove("old")
        assertNull(legacy.getStringOrNull("old"))
        assertNull(storage.getStringOrNull("old"))
    }

    @Test
    fun `a legacy chunked copy stays readable and replacing it frees the legacy space`() {
        val legacy = MapStorage()
        val key = "tripventory.test.migrate"
        ChunkedLocalStore(legacy, key, maxChunkChars = 1_000).write("old text", "v1")
        val primary = MapStorage()
        val store = ChunkedLocalStore(MigratingStorage(primary, legacy), key, maxChunkChars = 1_000)

        assertEquals("old text", store.read())
        assertEquals(LocalWriteResult.Stored, store.write("new text", "v2"))

        assertEquals("new text", store.read())
        // Only the tiny stale manifest may remain in the legacy store; its chunks are gone.
        assertTrue(legacy.data.keys.none { ".g" in it })
    }

    @Test
    fun `a deferred storage failure is reported against its own cache key`() {
        val reported = mutableListOf<Pair<String, LocalWriteResult>>()
        io.tripventory.shared.offline.OfflineReadCache(
            storage = MapStorage(), namespace = "acct", onSave = { key, result -> reported += key to result }
        )

        OfflineStorageProvider.reportDeferredFailure("tripventory.store.cache.acct.overview_stats_all.g123.c0", LocalWriteResult.QuotaExceeded)
        OfflineStorageProvider.reportDeferredFailure("tripventory.store.cache.acct.flights.manifest", LocalWriteResult.QuotaExceeded)
        OfflineStorageProvider.reportDeferredFailure("tripventory.store.cache.other.flights.manifest", LocalWriteResult.QuotaExceeded)

        assertEquals(
            listOf<Pair<String, LocalWriteResult>>("overview_stats_all" to LocalWriteResult.QuotaExceeded, "flights" to LocalWriteResult.QuotaExceeded),
            reported
        )
    }
}
