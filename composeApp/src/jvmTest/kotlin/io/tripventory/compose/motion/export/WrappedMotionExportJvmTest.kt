package io.tripventory.compose.motion.export

import io.tripventory.compose.motion.artifacts.JvmMotionArtifactStore
import io.tripventory.compose.motion.artifacts.MotionArtifactLifecycle
import io.tripventory.compose.platformMotionExportBridge
import io.tripventory.compose.wrapped.WrappedMotionAssembler
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.story.StoryDuration
import io.tripventory.shared.domain.wrapped.WrappedFlight
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedMotionCoverage
import io.tripventory.shared.domain.wrapped.WrappedReadCoverage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WrappedMotionExportJvmTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun defaultJvmBridgeReportsDesktopPendingClearanceWithoutCloudFallback() {
        val bridge = platformMotionExportBridge()
        assertEquals(MotionExportPlatformTarget.DESKTOP, bridge.platform)
        assertFalse(bridge.encoder.capability.canEncode)
        assertFalse(bridge.encoder.capability.clearanceGranted)
        assertFalse(bridge.encoder.capability.audioSupported)
        assertEquals(MotionExportUnavailableReason.CLEARANCE_PENDING, bridge.encoder.capability.unsupportedReason)
    }

    @Test
    fun desktopExportPersistsAtomicallyInJvmArtifactStoreAndHandlesEvictionAndDeletion() = runTest {
        val storeRoot = tempDir.resolve("motion-store")
        var now = 2_000_000L
        val store = JvmMotionArtifactStore.open(storeRoot)
        try {
            val encoder = FakeLocalMotionEncoder(steps = 2)
            val authority = object : MotionExportAuthority {
                private var current: MotionRevisionAuthorizationResult = MotionRevisionAuthorizationResult.Offline
                override suspend fun checkOwnerDesktopAccess() = MotionOwnerAccessResult.Authorized
                override suspend fun authorizeRevision(year: Int?, locale: String, script: io.tripventory.shared.domain.motion.MotionScript) =
                    verifyAuthorizedRevision(WrappedMotionExportControllerTest.validRevisionDto(script)).also { current = it }
                override suspend fun revalidateRevision(projectId: String, revision: Int) = current
            }
            val controller = WrappedMotionExportController(
                scope = this,
                environment = WrappedMotionExportEnvironment(
                    bridge = PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, encoder, { store }, "jvm-test-device"),
                    authority = authority,
                    nowMs = { now },
                ),
            )
            controller.syncAccount("desktop-owner")
            val input = WrappedInput(
                flights = listOf(WrappedFlight(2025, 6, "KRK", "FRA", distanceKm = 800.0)),
                motionCoverage = WrappedMotionCoverage(timedFlights = WrappedReadCoverage.CACHED),
                videoFlightCountsByYear = mapOf(2025 to 1L),
                videoFlightDistancesByYear = mapOf(2025 to 800.0),
            )
            val story = WrappedMotionAssembler.story(input, 2025, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16, currentYear = 2026)
            controller.updateSelection(story, MotionFormat.STORY_9_16)
            controller.setLegacyResampleAccepted(true)
            controller.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
            advanceUntilIdle()

            val ready = assertIs<WrappedMotionExportJobPhase.Ready>(controller.state.value.phase)
            assertEquals(now + MotionArtifactLifecycle.RETENTION_MS, ready.expiresAtMs)
            val publishedDir = storeRoot.resolve("published").resolve(ready.artifactId)
            assertTrue(Files.isRegularFile(publishedDir.resolve("video.mp4")))
            assertTrue(Files.isRegularFile(publishedDir.resolve("poster.png")))

            // Simulate external eviction of video.mp4 on disk.
            Files.delete(publishedDir.resolve("video.mp4"))
            val delivered = controller.deliverArtifact(share = false) { _, _, _, _ -> true }
            assertFalse(delivered)
            assertIs<WrappedMotionExportJobPhase.Evicted>(controller.state.value.phase)

            // Re-render and verify explicit account deletion wipes the store directory.
            controller.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
            advanceUntilIdle()
            val readyAgain = assertIs<WrappedMotionExportJobPhase.Ready>(controller.state.value.phase)
            assertTrue(Files.isRegularFile(storeRoot.resolve("published").resolve(readyAgain.artifactId).resolve("video.mp4")))

            // App lifetime closure releases the real exclusive lock, preserving valid output.
            controller.close().join()
            assertTrue(Files.isRegularFile(storeRoot.resolve("published").resolve(readyAgain.artifactId).resolve("video.mp4")))
            val reopened = JvmMotionArtifactStore.open(storeRoot)
            try {
                assertTrue(reopened.list().any { it.id == readyAgain.artifactId })
                val nextHost = WrappedMotionExportController(
                    scope = this,
                    environment = WrappedMotionExportEnvironment(
                        bridge = PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, encoder, { reopened }, "jvm-test-device"),
                        authority = authority,
                        nowMs = { now },
                    ),
                )
                nextHost.syncAccount("desktop-owner")
                // Root erasure works without mounting a Wrapped panel.
                nextHost.onAccountDeletedOrLoggedOut()
                assertFalse(Files.exists(storeRoot.resolve("published").resolve(readyAgain.artifactId)))
                nextHost.close().join()
            } finally {
                reopened.close()
            }
        } finally {
            store.close()
        }
    }
}
