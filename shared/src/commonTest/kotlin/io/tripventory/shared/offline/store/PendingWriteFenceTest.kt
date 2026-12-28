package io.tripventory.shared.offline.store

import io.tripventory.shared.offline.OfflineCacheStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PendingWriteFenceTest {
    @Test
    fun exactGenerationDoesNotWaitForLaterUnrelatedWrites() = runTest {
        val fence = PendingWriteFence()
        val chunk = fence.enqueue("history.g1.c0")
        val manifest = fence.enqueue("history.manifest")
        val confirmation = async { fence.await(setOf("history.g1.c0", "history.manifest")) }
        runCurrent()
        val unrelated = fence.enqueue("catalogue.manifest")
        fence.complete("history.g1.c0", chunk)
        runCurrent()
        assertFalse(confirmation.isCompleted)
        fence.complete("history.manifest", manifest)
        runCurrent()
        assertTrue(confirmation.await())
        // The unrelated transaction remains outstanding when the exact receipt is returned.
        val pending = async { fence.await(setOf("catalogue.manifest")) }
        runCurrent()
        assertFalse(pending.isCompleted)
        fence.complete("catalogue.manifest", unrelated)
        assertTrue(pending.await())
    }

    @Test
    fun chunkReceiptRequiresExactManifestAndReadbackAfterWait() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var release = CompletableDeferred<Unit>()
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                assertTrue(keys.size == 2 && keys.any { it.endsWith(".manifest") } &&
                    keys.any { it.endsWith(".c0") })
                release.await()
                return true
            }
        }
        val store = ChunkedLocalStore(storage, "history")
        assertTrue(store.write("first") == LocalWriteResult.Stored)
        val superseded = async { store.confirmsGeneration("first") }
        runCurrent()
        // Even identical content has a different immutable manifest generation.
        assertTrue(store.write("first") == LocalWriteResult.Stored)
        storage.release.complete(Unit)
        assertFalse(superseded.await())

        storage.release = CompletableDeferred()
        val failed = async { store.confirmsGeneration("first") }
        runCurrent()
        storage.values.keys.single { it.endsWith(".c0") }.let(storage::remove)
        storage.release.complete(Unit)
        assertFalse(failed.await())

        assertTrue(store.write("fresh") == LocalWriteResult.Stored)
        assertTrue(store.confirmsGeneration("fresh"))
    }

    @Test
    fun newerSameKeyCannotBeMistakenForCompletedGeneration() = runTest {
        val fence = PendingWriteFence()
        val first = fence.enqueue("history.manifest")
        val previous = async { fence.await(setOf("history.manifest")) }
        runCurrent()
        val newer = fence.enqueue("history.manifest")
        fence.complete("history.manifest", first)
        runCurrent()
        assertFalse(previous.await())
        val current = async { fence.await(setOf("history.manifest")) }
        runCurrent()
        assertFalse(current.isCompleted)
        fence.complete("history.manifest", newer)
        assertTrue(current.await())
    }
}
