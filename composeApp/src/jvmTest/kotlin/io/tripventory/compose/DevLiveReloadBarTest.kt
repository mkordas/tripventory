package io.tripventory.compose

import io.tripventory.shared.api.DevReloadState
import io.tripventory.shared.api.DevStatusDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DevLiveReloadBarTest {

    @Test
    fun onlyPrivateCodespacesOriginUsesStaticPreviewBehavior() {
        assertTrue(isCodespacesPreviewUrl("https://tv-managed-8081.app.github.dev"))
        assertTrue(isCodespacesPreviewUrl("https://tv-managed-8081.app.github.dev/"))
        assertFalse(isCodespacesPreviewUrl("http://127.0.0.1:8081"))
        assertFalse(isCodespacesPreviewUrl("https://tv-managed-8080.app.github.dev"))
        assertFalse(isCodespacesPreviewUrl("https://tv-managed-8081.app.github.dev.example.org"))
        assertFalse(isCodespacesPreviewUrl("http://tv-managed-8081.app.github.dev"))
    }

    @Test
    fun scopedPreviewNamespacesNeverShareLocalOrOtherGenerationData() {
        val origin = "https://tv-managed-8081.app.github.dev"
        val first = "$origin/preview/p235-" + "a".repeat(40) + "-" + "b".repeat(32)
        val second = "$origin/preview/p235-" + "a".repeat(40) + "-" + "c".repeat(32)
        assertTrue(isCodespacesPreviewUrl(first))
        assertNotNull(previewAccountNamespace(first))
        assertFalse(previewAccountNamespace(first) == previewAccountNamespace(second))
        assertNull(previewAccountNamespace(origin))
        assertNull(previewAccountNamespace("http://127.0.0.1:8081"))
    }

    @Test
    fun formatsCleanAndDirtyBranchRevisionLabels() {
        val clean = DevStatusDto(branch = "main", revision = "a1b2c3d", dirty = false)
        assertEquals("main @ a1b2c3d", formatDevBuildLabel(clean))

        val dirty = DevStatusDto(branch = "feat/live-reload", revision = "9f8e7d6", dirty = true)
        assertEquals("feat/live-reload @ 9f8e7d6*", formatDevBuildLabel(dirty))
    }

    @Test
    fun truncatesLongBranchNamesGracefully() {
        val longBranch = DevStatusDto(
            branch = "feature/very-long-branch-name-that-exceeds-limit",
            revision = "1234567",
            dirty = false
        )
        val formatted = formatDevBuildLabel(longBranch, maxBranchLength = 20)
        assertTrue(formatted.startsWith("feature/very-long-b… @ 1234567"))
    }

    @Test
    fun triggersReloadOnlyWhenReadyAndBuildIdChanged() {
        val sameBuild = DevStatusDto(branch = "main", revision = "abc1234", status = DevReloadState.READY, buildId = "b1")
        assertFalse(shouldTriggerDevReload("b1", sameBuild))
        assertFalse(shouldTriggerDevReload(null, sameBuild))

        val rebuilding = DevStatusDto(branch = "main", revision = "def5678", status = DevReloadState.REBUILDING, buildId = "b2")
        assertFalse(shouldTriggerDevReload("b1", rebuilding))

        val error = DevStatusDto(branch = "main", revision = "def5678", status = DevReloadState.ERROR, buildId = "b2")
        assertFalse(shouldTriggerDevReload("b1", error))

        val readyNew = DevStatusDto(branch = "main", revision = "def5678", status = DevReloadState.READY, buildId = "b2")
        assertTrue(shouldTriggerDevReload("b1", readyNew))
    }

    @Test
    fun decodesSsePayloadAndIgnoresMalformedJson() {
        val decoded = decodeDevStatusOrNull(
            """{"branch":"main","revision":"abc1234","dirty":true,"status":"REBUILDING","buildId":"b1","liveReloadEnabled":true,"message":"Rebuilding web UI..."}"""
        )
        assertNotNull(decoded)
        assertEquals("main", decoded.branch)
        assertEquals("abc1234", decoded.revision)
        assertTrue(decoded.dirty)
        assertEquals(DevReloadState.REBUILDING, decoded.status)
        assertEquals("Rebuilding web UI...", decoded.message)

        assertNull(decodeDevStatusOrNull("not-json"))
    }
}
