package io.tripventory.compose.motion.artifacts

import io.tripventory.compose.motion.artifacts.MotionArtifactFailure.*
import io.tripventory.compose.motion.artifacts.MotionArtifactPart.POSTER
import io.tripventory.compose.motion.artifacts.MotionArtifactPart.VIDEO
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MotionArtifactLifecycleTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `validated bundle appears atomically and expires seven days after publication`() = runTest {
        val store = FakeStore()
        var now = 100L
        val lifecycle = lifecycle(store) { now }
        val session = lifecycle.activate("alice")
        val render = lifecycle.begin(session, "job", "script", 50)
        lifecycle.append(session, render, VIDEO, byteArrayOf(1, 2))
        assertTrue(lifecycle.available(session).isEmpty())
        now += 20
        lifecycle.append(session, render, POSTER, byteArrayOf(3))
        val artifact = lifecycle.publish(session, render, render.revision)
        assertEquals(120 + MotionArtifactLifecycle.RETENTION_MS, artifact.expiresAtMs)
        assertEquals(listOf(artifact), lifecycle.available(session))
        assertContentEquals(byteArrayOf(2), lifecycle.read(session, artifact.id, VIDEO, 1, 4))
        now = artifact.expiresAtMs - 1
        assertContentEquals(byteArrayOf(3), lifecycle.read(session, artifact.id, POSTER, 0, 4))
        now++
        expect(EXPIRED) { lifecycle.read(session, artifact.id, VIDEO, 0, 4) }
        assertTrue(store.published.isEmpty())
    }

    @Test
    fun `expiry and cancellation reject publication and free the one job slot`() = runTest {
        val store = FakeStore()
        var now = 10L
        val lifecycle = lifecycle(store) { now }
        val session = lifecycle.activate("alice")
        val expiring = lifecycle.begin(session, "first", "script", 5)
        assertEquals(expiring, lifecycle.begin(session, "first", "script", 5))
        expect(ACTIVE_JOB) { lifecycle.begin(session, "second", "script", 5) }
        expect(ACTIVE_JOB) { lifecycle.begin(session, "first", "different", 5) }
        now = 15
        expect(JOB_EXPIRED) { lifecycle.publish(session, expiring, expiring.revision) }

        val canceled = lifecycle.begin(session, "second", "script", 10)
        lifecycle.append(session, canceled, VIDEO, byteArrayOf(1))
        assertTrue(lifecycle.cancel(session, canceled))
        expect(STALE_RENDER) { lifecycle.publish(session, canceled, canceled.revision) }
        assertTrue(store.staged.isEmpty())
        assertTrue(store.published.isEmpty())
    }

    @Test
    fun `cancellation and publication have exactly one winner`() = runTest {
        val store = FakeStore()
        val lifecycle = lifecycle(store) { 0 }
        val session = lifecycle.activate("alice")
        val render = filled(lifecycle, session)
        val start = CompletableDeferred<Unit>()
        val cancel = async(Dispatchers.Default) {
            start.await()
            lifecycle.cancel(session, render)
        }
        val publish = async(Dispatchers.Default) {
            start.await()
            try {
                lifecycle.publish(session, render, render.revision).id
            } catch (e: MotionArtifactException) {
                assertEquals(STALE_RENDER, e.failure)
                null
            }
        }
        start.complete(Unit)
        val winningArtifact = publish.await()
        assertEquals(winningArtifact == null, cancel.await())
        assertEquals(listOfNotNull(winningArtifact), lifecycle.available(session).map { it.id })
        assertTrue(store.staged.isEmpty())
    }

    @Test
    fun `invalid output and both quota limits leave no partial files`() = runTest {
        val store = FakeStore()
        val lifecycle = MotionArtifactLifecycle("device", store, maxBytes = 5, maxArtifacts = 2) { 0 }
        val session = lifecycle.activate("alice")
        val invalid = filled(lifecycle, session, "invalid")
        expect(INVALID_OUTPUT) { lifecycle.publish(session, invalid, invalid.revision.copy(scriptHash = "different")) }
        val first = filled(lifecycle, session, "first")
        val artifact = lifecycle.publish(session, first, first.revision)
        val oversized = lifecycle.begin(session, "oversized", "script", 10)
        expect(QUOTA_EXCEEDED) { lifecycle.append(session, oversized, VIDEO, byteArrayOf(1, 2, 3, 4)) }
        val second = filled(lifecycle, session, "second")
        lifecycle.publish(session, second, second.revision)
        expect(QUOTA_EXCEEDED) { lifecycle.begin(session, "full", "script", 10) }
        assertTrue(store.staged.isEmpty())
        lifecycle.delete(session, artifact.id)
        expect(MISSING) { lifecycle.read(session, artifact.id, VIDEO, 0, 4) }
        lifecycle.begin(session, "freed", "script", 10)
    }

    @Test
    fun `switch logout and authenticated revocation invalidate old readers and writers`() = runTest {
        val store = FakeStore()
        val lifecycle = lifecycle(store) { 0 }
        val alice = lifecycle.activate("alice")
        val aliceRender = filled(lifecycle, alice)
        val aliceArtifact = lifecycle.publish(alice, aliceRender, aliceRender.revision)
        val pending = filled(lifecycle, alice, "pending")
        lifecycle.onContact(alice, MotionArtifactContact.OFFLINE)
        assertEquals(listOf(aliceArtifact), lifecycle.available(alice))
        val bob = lifecycle.activate("bob")
        expect(ACCESS_DENIED) { lifecycle.publish(alice, pending, pending.revision) }
        expect(ACCESS_DENIED) { lifecycle.read(alice, aliceArtifact.id, VIDEO, 0, 4) }
        expect(MISSING) { lifecycle.read(bob, aliceArtifact.id, VIDEO, 0, 4) }
        val bobRender = filled(lifecycle, bob)
        val bobArtifact = lifecycle.publish(bob, bobRender, bobRender.revision)
        lifecycle.onContact(bob, MotionArtifactContact.REVOKED)
        expect(ACCESS_DENIED) { lifecycle.read(bob, bobArtifact.id, VIDEO, 0, 4) }
        val signedBackIn = lifecycle.activate("bob")
        expect(MISSING) { lifecycle.read(signedBackIn, bobArtifact.id, VIDEO, 0, 4) }
        assertTrue(store.published.isEmpty())
        assertTrue(store.staged.isEmpty())
    }

    @Test
    fun `storage errors leave publication unavailable and logout cleanup can retry`() = runTest {
        val store = FakeStore()
        val lifecycle = lifecycle(store) { 0 }
        val session = lifecycle.activate("alice")
        val failed = filled(lifecycle, session, "failed")
        store.failPublication = true
        expect(STORAGE_UNAVAILABLE) { lifecycle.publish(session, failed, failed.revision) }
        assertTrue(store.staged.isEmpty())
        assertTrue(lifecycle.available(session).isEmpty())

        store.failPublication = false
        val render = filled(lifecycle, session)
        lifecycle.publish(session, render, render.revision)
        store.failDeletion = true
        expect(STORAGE_UNAVAILABLE) { lifecycle.logout(session) }
        expect(ACCESS_DENIED) { lifecycle.available(session) }
        expect(STORAGE_UNAVAILABLE) { lifecycle.activate("alice") }
        store.failDeletion = false
        lifecycle.logout(session)
        assertTrue(lifecycle.available(lifecycle.activate("alice")).isEmpty())
    }

    @Test
    fun `file store recovers interrupted work and reports eviction honestly`() = runTest {
        var artifactId = ""
        JvmMotionArtifactStore.open(root).use { store ->
            expect(STORAGE_UNAVAILABLE) { JvmMotionArtifactStore.open(root) }
            val lifecycle = lifecycle(store) { 0 }
            val session = lifecycle.activate("alice")
            val render = filled(lifecycle, session)
            assertFalse(Files.exists(root.resolve("published").resolve(render.artifactId)))
            artifactId = lifecycle.publish(session, render, render.revision).id
            filled(lifecycle, session, "interrupted")
        }
        JvmMotionArtifactStore.open(root).use { store ->
            val lifecycle = lifecycle(store) { 0 }
            val session = lifecycle.activate("alice")
            assertEquals(0L, Files.list(root.resolve("staging")).use { it.count() })
            assertContentEquals(byteArrayOf(1), lifecycle.read(session, artifactId, VIDEO, 0, 4))
            Files.delete(root.resolve("published").resolve(artifactId).resolve("video.mp4"))
            expect(MISSING) { lifecycle.read(session, artifactId, POSTER, 0, 4) }
            assertTrue(lifecycle.available(session).isEmpty())
            expect(MISSING) { lifecycle.read(session, "../staging", VIDEO, 0, 4) }
            assertEquals(2, lifecycle.begin(session, "after-restart", "script", 10).revision.number)
        }
    }

    @Test
    fun `unsupported storage is explicit`() = runTest {
        val lifecycle = lifecycle(UnsupportedMotionArtifactStore) { 0 }
        expect(UNSUPPORTED) { lifecycle.activate("alice") }
    }

    private fun lifecycle(store: MotionArtifactStore, clock: () -> Long) =
        MotionArtifactLifecycle("device", store, maxBytes = 100, maxArtifacts = 5, nowMs = clock)

    private suspend fun filled(
        lifecycle: MotionArtifactLifecycle,
        session: MotionArtifactLifecycle.Session,
        jobId: String = "job",
    ): MotionArtifactLifecycle.Render {
        val render = lifecycle.begin(session, jobId, "script", 10)
        lifecycle.append(session, render, VIDEO, byteArrayOf(1))
        lifecycle.append(session, render, POSTER, byteArrayOf(2))
        return render
    }

    private inline fun expect(failure: MotionArtifactFailure, action: () -> Unit) {
        assertEquals(failure, assertFailsWith<MotionArtifactException>(block = action).failure)
    }

    private class FakeStore : MotionArtifactStore {
        val staged = mutableMapOf<String, MutableMap<MotionArtifactPart, ByteArray>>()
        val published = mutableMapOf<String, Pair<MotionArtifact, Map<MotionArtifactPart, ByteArray>>>()
        var failPublication = false
        var failDeletion = false
        private var nextId = 0

        override fun recover() = staged.clear()
        override fun list() = published.values.map { it.first }
        override fun find(id: String) = published[id]?.first
        override fun stage() = (++nextId).toString().also { staged[it] = mutableMapOf() }
        override fun append(id: String, part: MotionArtifactPart, chunk: ByteArray) {
            val parts = staged.getValue(id)
            parts[part] = (parts[part] ?: ByteArray(0)) + chunk
        }

        override fun publish(artifact: MotionArtifact) {
            if (failPublication) artifactFailure(STORAGE_UNAVAILABLE)
            published[artifact.id] = artifact to checkNotNull(staged.remove(artifact.id))
        }

        override fun discard(id: String) {
            staged.remove(id)
        }

        override fun delete(id: String) {
            if (failDeletion) artifactFailure(STORAGE_UNAVAILABLE)
            published.remove(id)
        }

        override fun read(id: String, part: MotionArtifactPart, offset: Long, length: Int): ByteArray =
            published.getValue(id).second.getValue(part).copyOfRange(offset.toInt(), offset.toInt() + length)
    }
}
