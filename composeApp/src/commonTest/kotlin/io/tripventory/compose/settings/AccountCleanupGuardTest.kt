package io.tripventory.compose.settings

import io.tripventory.compose.autovisit.MapSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AccountCleanupGuardTest {
    @Test
    fun failureKeepsPersistedBlockerAndStillTerminatesSession() = runTest {
        val settings = MapSettings()
        val guard = AccountCleanupGuard(settings)
        val operations = mutableListOf<String>()
        assertFailsWith<IllegalStateException> {
            runPostErasureCleanup(
                { guard.setBlocked(it) },
                {
                    assertTrue(AccountCleanupGuard(settings).blocked())
                    operations += "auto"
                    error("synthetic erase failure")
                },
                { assertTrue(guard.blocked()); operations += "cache" },
                { assertTrue(guard.blocked()); operations += "signout" },
            )
        }
        assertEquals(listOf("auto", "cache", "signout"), operations)
        assertTrue(AccountCleanupGuard(settings).blocked())
    }

    @Test
    fun successfulCleanupClearsBlockerOnlyAfterFinalStep() = runTest {
        val guard = AccountCleanupGuard(MapSettings())
        assertFalse(guard.blocked())
        runPostErasureCleanup(
            { guard.setBlocked(it) },
            { assertTrue(guard.blocked()) },
            { assertTrue(guard.blocked()) },
        )
        assertFalse(guard.blocked())
    }
}
