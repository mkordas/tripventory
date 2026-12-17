package io.tripventory.compose.art

import androidx.compose.ui.unit.dp
import io.tripventory.shared.art.PlaceArtPack
import io.tripventory.shared.art.PlaceArtPackIndex
import io.tripventory.shared.art.PlaceArtSvgSubset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaceArtStoreTest {
    private fun drawing(key: String) = PlaceArtSvgSubset.parse(
        key,
        """<svg viewBox="0 0 96 96"><g id="subject"><rect x="12" y="12" width="72" height="72" class="t-ink"/></g></svg>"""
    )

    @Test
    fun loadsChunksLazilyEvictsLruAndSupportsLowMemoryEviction() = runTest {
        val drawings = (1..12).map { i -> drawing("sight-item-${i.toString().padStart(2, '0')}") }
        val pack = PlaceArtPack.write(drawings, maxChunkBytes = 240)
        assertTrue(pack.chunks.size >= 3, "Expected >= 3 chunks, got ${pack.chunks.size}")

        val store = PlaceArtStore(
            source = InMemoryPlaceArtByteSource(pack),
            maxCachedDrawings = 3,
            maxCachedChunks = 2
        )

        // Accessing item 1 only loads chunk 0, not all chunks.
        assertNotNull(store.get("sight-item-01"))
        assertEquals(1, store.chunkLoadCount)
        assertEquals(1, store.cachedDrawingCount)

        // Fill LRU cache to capacity (3), touch item-01 so item-02 becomes oldest, then insert item-04.
        assertNotNull(store.get("sight-item-02"))
        assertNotNull(store.get("sight-item-03"))
        assertNotNull(store.cachedOrNull("sight-item-01"))
        assertNotNull(store.get("sight-item-04"))

        assertEquals(3, store.cachedDrawingCount)
        assertNotNull(store.cachedOrNull("sight-item-01"), "Recently touched item should stay in cache")
        assertNull(store.cachedOrNull("sight-item-02"), "Least recently used item should be evicted")

        // Low-memory eviction drops chunk cache and trims drawings cleanly; subsequent reads reload.
        store.onLowMemory(keepDrawings = 1)
        assertEquals(0, store.cachedChunkCount)
        assertEquals(1, store.cachedDrawingCount)

        assertNotNull(store.get("sight-item-12"))
        assertTrue(store.cachedChunkCount <= 2)
    }

    @Test
    fun paddedAndUnpaddedUnescoKeysResolveTheSamePublishedDrawing() = runTest {
        val store = PlaceArtStore(InMemoryPlaceArtByteSource(PlaceArtPack.write(listOf(
            drawing("unesco-3"), drawing("unesco-0252"), drawing("unesco-4"), drawing("unesco-0004")
        ))))
        assertEquals("unesco-3", store.get("unesco-0003")?.artKey)
        assertEquals("unesco-3", store.cachedOrNull("unesco-3")?.artKey)
        assertEquals("unesco-0252", store.getSyncOrNull("unesco-252")?.artKey)
        assertEquals("unesco-0004", store.get("unesco-0004")?.artKey)
        assertEquals("unesco-4", store.get("unesco-4")?.artKey)
        assertNull(store.get("unesco-0003-suffix"))
        assertEquals(4, store.cachedDrawingCount)
    }

    @Test
    fun legacyTajMahalResolvesWithoutDuplicatingItsDrawing() = runTest {
        val legacy = PlaceArtStore(InMemoryPlaceArtByteSource(PlaceArtPack.write(listOf(drawing("unesco-0252")))))
        assertEquals("unesco-0252", legacy.get("sight-taj-mahal")?.artKey)
        assertEquals("unesco-0252", legacy.getSyncOrNull("unesco-252")?.artKey)
        assertEquals(1, legacy.cachedDrawingCount)
        val current = PlaceArtStore(InMemoryPlaceArtByteSource(PlaceArtPack.write(listOf(drawing("sight-taj-mahal")))))
        assertEquals("sight-taj-mahal", current.get("unesco-0252")?.artKey)
        assertEquals("sight-taj-mahal", current.getSyncOrNull("sight-taj-mahal")?.artKey)
        assertEquals(1, current.cachedDrawingCount)
    }

    @Test
    fun concurrentLookupsShareIndexAndChunkAndCancellationDoesNotPoisonIndex() = runTest {
        val pack = PlaceArtPack.write(listOf(drawing("unesco-0252"), drawing("sight-matterhorn")))
        val delegate = InMemoryPlaceArtByteSource(pack)
        var indexReads = 0
        var chunkReads = 0
        val source = object : PlaceArtByteSource {
            override suspend fun readBytes(fileName: String): ByteArray? {
                if (fileName == PlaceArtPackIndex.INDEX_FILE_NAME) indexReads++ else chunkReads++
                delay(10)
                return delegate.readBytes(fileName)
            }
        }
        val store = PlaceArtStore(source)
        val cancelled = async { store.get("sight-taj-mahal") }
        yield()
        cancelled.cancelAndJoin()
        val first = async { store.get("sight-taj-mahal") }
        val second = async { store.get("sight-matterhorn") }
        assertEquals("unesco-0252", first.await()?.artKey)
        assertEquals("sight-matterhorn", second.await()?.artKey)
        assertEquals(2, indexReads)
        assertEquals(1, chunkReads)
    }

    @Test
    fun synchronousReadAndEvictionDuringAsyncLoadDoNotRestoreEvictedCache() = runTest {
        val delegate = InMemoryPlaceArtByteSource(PlaceArtPack.write(listOf(drawing("sight-matterhorn"))))
        val chunkStarted = CompletableDeferred<Unit>()
        val resumeChunk = CompletableDeferred<Unit>()
        val source = object : PlaceArtByteSource {
            override suspend fun readBytes(fileName: String): ByteArray? {
                if (fileName != PlaceArtPackIndex.INDEX_FILE_NAME) {
                    chunkStarted.complete(Unit)
                    resumeChunk.await()
                }
                return delegate.readBytes(fileName)
            }
            override fun readBytesSyncOrNull(fileName: String): ByteArray? = delegate.readBytesSyncOrNull(fileName)
        }
        val store = PlaceArtStore(source)
        val pending = async { store.get("sight-matterhorn") }
        chunkStarted.await()
        assertNotNull(store.getSyncOrNull("sight-matterhorn"))
        assertEquals(1, store.cachedDrawingCount)
        store.onLowMemory()
        resumeChunk.complete(Unit)
        assertNotNull(pending.await())
        assertEquals(0, store.cachedDrawingCount)
        assertEquals(0, store.cachedChunkCount)
        assertNotNull(store.getSyncOrNull("sight-matterhorn"))
        assertEquals(1, store.cachedDrawingCount)
    }

    @Test
    fun transientMissingIndexCanBeRetried() = runTest {
        val delegate = InMemoryPlaceArtByteSource(PlaceArtPack.write(listOf(drawing("sight-matterhorn"))))
        var fail = true
        val source = object : PlaceArtByteSource {
            override suspend fun readBytes(fileName: String): ByteArray? =
                if (fail) null else delegate.readBytes(fileName)
        }
        val store = PlaceArtStore(source)
        assertNull(store.get("sight-matterhorn"))
        fail = false
        assertEquals("sight-matterhorn", store.get("sight-matterhorn")?.artKey)
    }

    @Test
    fun malformedIndexCanRecoverOnNextLookupAcrossReadModes() = runTest {
        val delegate = InMemoryPlaceArtByteSource(PlaceArtPack.write(listOf(drawing("sight-matterhorn"))))
        var indexReads = 0
        val source = object : PlaceArtByteSource {
            override suspend fun readBytes(fileName: String): ByteArray? = readBytesSyncOrNull(fileName)
            override fun readBytesSyncOrNull(fileName: String): ByteArray? {
                if (fileName == PlaceArtPackIndex.INDEX_FILE_NAME && ++indexReads == 1) return byteArrayOf(0)
                return delegate.readBytesSyncOrNull(fileName)
            }
        }
        val store = PlaceArtStore(source)
        assertNull(store.getSyncOrNull("sight-matterhorn"))
        assertEquals("sight-matterhorn", store.get("sight-matterhorn")?.artKey)
        assertEquals(2, indexReads)
    }

    @Test
    fun persistentlyMalformedIndexHasBoundedRetriesAndClearAllowsRecovery() = runTest {
        val delegate = InMemoryPlaceArtByteSource(PlaceArtPack.write(listOf(drawing("sight-matterhorn"))))
        var indexReads = 0
        var corrupt = true
        val source = object : PlaceArtByteSource {
            override suspend fun readBytes(fileName: String): ByteArray? = readBytesSyncOrNull(fileName)
            override fun readBytesSyncOrNull(fileName: String): ByteArray? {
                if (fileName == PlaceArtPackIndex.INDEX_FILE_NAME) {
                    indexReads++
                    if (corrupt) return byteArrayOf(0)
                }
                return delegate.readBytesSyncOrNull(fileName)
            }
        }
        val store = PlaceArtStore(source)
        repeat(5) { assertNull(store.get("sight-matterhorn")) }
        assertNull(store.getSyncOrNull("sight-matterhorn"))
        assertEquals(2, indexReads)
        corrupt = false
        store.clear()
        assertEquals("sight-matterhorn", store.get("sight-matterhorn")?.artKey)
        assertEquals(3, indexReads)
    }

    @Test
    fun malformedReadStartedBeforeClearDoesNotConsumeNewRetryBudget() = runTest {
        val delegate = InMemoryPlaceArtByteSource(PlaceArtPack.write(listOf(drawing("sight-matterhorn"))))
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        var syncReads = 0
        val source = object : PlaceArtByteSource {
            override suspend fun readBytes(fileName: String): ByteArray? {
                if (fileName == PlaceArtPackIndex.INDEX_FILE_NAME) {
                    started.complete(Unit)
                    resume.await()
                    return byteArrayOf(0)
                }
                return delegate.readBytes(fileName)
            }
            override fun readBytesSyncOrNull(fileName: String): ByteArray? {
                if (fileName == PlaceArtPackIndex.INDEX_FILE_NAME && ++syncReads == 1) return byteArrayOf(0)
                return delegate.readBytesSyncOrNull(fileName)
            }
        }
        val store = PlaceArtStore(source)
        val pending = async { store.get("sight-matterhorn") }
        started.await()
        store.clear()
        resume.complete(Unit)
        assertNull(pending.await())
        assertNull(store.getSyncOrNull("sight-matterhorn"))
        assertEquals("sight-matterhorn", store.getSyncOrNull("sight-matterhorn")?.artKey)
        assertEquals(2, syncReads)
    }

    @Test
    fun delayedAsyncBytesCannotBypassExhaustedSyncDecodeBudget() = runTest {
        val delegate = InMemoryPlaceArtByteSource(PlaceArtPack.write(listOf(drawing("sight-matterhorn"))))
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        var syncReads = 0
        val source = object : PlaceArtByteSource {
            override suspend fun readBytes(fileName: String): ByteArray? {
                if (fileName == PlaceArtPackIndex.INDEX_FILE_NAME) {
                    started.complete(Unit)
                    resume.await()
                }
                return delegate.readBytes(fileName)
            }
            override fun readBytesSyncOrNull(fileName: String): ByteArray? {
                if (fileName == PlaceArtPackIndex.INDEX_FILE_NAME && ++syncReads <= 2) return byteArrayOf(0)
                return delegate.readBytesSyncOrNull(fileName)
            }
        }
        val store = PlaceArtStore(source)
        val pending = async { store.get("sight-matterhorn") }
        started.await()
        repeat(2) { assertNull(store.getSyncOrNull("sight-matterhorn")) }
        resume.complete(Unit)
        assertNull(pending.await())
        assertNull(store.getSyncOrNull("sight-matterhorn"))
        assertEquals(2, syncReads)
        store.clear()
        assertEquals("sight-matterhorn", store.getSyncOrNull("sight-matterhorn")?.artKey)
        assertEquals(3, syncReads)
    }

    @Test
    fun returnsNullCleanlyForMissingOrCorruptedPack() = runTest {
        val emptyStore = PlaceArtStore(InMemoryPlaceArtByteSource(emptyMap()))
        assertNull(emptyStore.get("sight-eiffel-tower"))
        assertNull(emptyStore.getSyncOrNull("sight-eiffel-tower"))
        assertNull(emptyStore.get(null))
        assertNull(emptyStore.get("   "))
    }

    @Test
    fun artLodBreakpointsMatchPinnedContract() {
        assertEquals(ArtLod.GLYPH, ArtLod.forSize(24.dp))
        assertEquals(ArtLod.GLYPH, ArtLod.forSize(28.dp))
        assertEquals(ArtLod.ICON, ArtLod.forSize(29.dp))
        assertEquals(ArtLod.ICON, ArtLod.forSize(48.dp))
        assertEquals(ArtLod.ICON, ArtLod.forSize(72.dp))
        assertEquals(ArtLod.PLATE, ArtLod.forSize(73.dp))
        assertEquals(ArtLod.PLATE, ArtLod.forSize(128.dp))

        assertEquals(ArtLod.GLYPH, ArtLod.forSizePx(24))
        assertEquals(ArtLod.ICON, ArtLod.forSizePx(48))
        assertEquals(ArtLod.PLATE, ArtLod.forSizePx(128))
    }
}
