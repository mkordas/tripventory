package io.tripventory.backend

import io.tripventory.shared.api.DevReloadState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tools.jackson.databind.ObjectMapper

class LocalDevStatusControllerTest {

    private val objectMapper = ObjectMapper()

    @Test
    fun `exposes configured branch revision and build id`() {
        val controller = LocalDevStatusController(
            objectMapper = objectMapper,
            initialBranch = "feat/smart-reload",
            initialRevision = "abc1234",
            initialDirty = true,
            initialBuildId = "build-1",
            initialLiveReloadEnabled = true
        )

        val response = controller.status()
        val body = response.body
        assertNotNull(body)
        assertEquals("feat/smart-reload", body!!.branch)
        assertEquals("abc1234", body.revision)
        assertTrue(body.dirty)
        assertEquals(DevReloadState.READY, body.status)
        assertEquals("build-1", body.buildId)
        assertTrue(body.liveReloadEnabled)
    }

    @Test
    fun `updates status and notifies restarting cleanly`() {
        val controller = LocalDevStatusController(
            objectMapper = objectMapper,
            initialBranch = "main",
            initialRevision = "111aaaa",
            initialDirty = false,
            initialBuildId = "build-1",
            initialLiveReloadEnabled = true
        )

        val emitter = controller.events()
        assertNotNull(emitter)

        val rebuilding = controller.updateStatus(
            DevStatusUpdateRequest(status = DevReloadState.REBUILDING, message = "Rebuilding web UI...")
        ).body!!
        assertEquals(DevReloadState.REBUILDING, rebuilding.status)
        assertEquals("Rebuilding web UI...", rebuilding.message)
        assertEquals("build-1", rebuilding.buildId)

        val ready = controller.updateStatus(
            DevStatusUpdateRequest(
                branch = "feature/new",
                revision = "222bbbb",
                dirty = true,
                status = DevReloadState.READY,
                buildId = "build-2",
                message = null
            )
        ).body!!
        assertEquals("feature/new", ready.branch)
        assertEquals("222bbbb", ready.revision)
        assertTrue(ready.dirty)
        assertEquals(DevReloadState.READY, ready.status)
        assertEquals("build-2", ready.buildId)

        val restarting = controller.notifyRestarting(
            DevStatusUpdateRequest(message = "Restarting backend...")
        ).body!!
        assertEquals(DevReloadState.REBUILDING, restarting.status)
        assertEquals("Restarting backend...", restarting.message)

        controller.stop()
        assertFalse(controller.isRunning)
    }

    @Test
    fun `falls back to git metadata when explicit properties are blank`() {
        val controller = LocalDevStatusController(objectMapper = objectMapper)
        val body = controller.status().body!!
        assertTrue(body.branch.isNotBlank())
        assertTrue(body.revision.isNotBlank())
        assertTrue(body.buildId.isNotBlank())
    }
}
