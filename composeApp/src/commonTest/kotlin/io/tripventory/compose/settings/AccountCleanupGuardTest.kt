package io.tripventory.compose.settings

import com.russhwolf.settings.Settings
import io.tripventory.compose.autovisit.AutoVisitRuntime
import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountCleanupGuardTest {
    private val settings = MapSettings()
    private val guard = AccountCleanupGuard(settings)
    private val reported = mutableListOf<AccountCleanup>()

    private fun report(state: AccountCleanup) {
        reported += state
        guard.setBlocked(state != AccountCleanup.NONE, "account-a")
    }

    @Test
    fun failureKeepsPersistedBlockerAndStillTerminatesSession() = runTest {
        val operations = mutableListOf<String>()
        assertFailsWith<IllegalStateException> {
            runPostErasureCleanup(
                ::report,
                {
                    assertTrue(AccountCleanupGuard(settings).blocked())
                    assertEquals(listOf(AccountCleanup.RUNNING), reported, "no failure is shown before one happened")
                    operations += "auto"
                    error("synthetic erase failure")
                },
                { assertTrue(guard.blocked()); operations += "cache" },
                { assertTrue(guard.blocked()); operations += "signout" },
            )
        }
        assertEquals(listOf("auto", "cache", "signout"), operations)
        assertEquals(listOf(AccountCleanup.RUNNING, AccountCleanup.FAILED), reported)
        assertTrue(AccountCleanupGuard(settings).blocked())
        assertEquals("account-a", AccountCleanupGuard(settings).erasedAccount())
    }

    @Test
    fun successfulCleanupClearsBlockerOnlyAfterFinalStep() = runTest {
        assertFalse(guard.blocked())
        runPostErasureCleanup(::report, { assertTrue(guard.blocked()) }, { assertTrue(guard.blocked()) })
        assertFalse(guard.blocked())
        assertEquals(listOf(AccountCleanup.RUNNING, AccountCleanup.NONE), reported)
        assertNull(guard.erasedAccount(), "the erased account is not remembered")
    }

    @Test
    fun aBlockerThatCannotBeLiftedKeepsTheAccountForTheNextStart() {
        guard.setBlocked(true, "account-a")
        val readOnlyFlag = object : Settings by settings {
            override fun putBoolean(key: String, value: Boolean) = error("synthetic write failure")
        }
        assertTrue(AccountCleanupGuard(readOnlyFlag).setBlocked(false, "account-a"))

        val nextStart = AccountCleanupGuard(settings)
        assertTrue(nextStart.blocked())
        assertEquals("account-a", nextStart.erasedAccount(), "otherwise no later start could finish the cleanup")
        assertFalse(nextStart.setBlocked(false))
        assertNull(nextStart.erasedAccount())
    }

    @Test
    fun theNextStartFinishesAnInterruptedCleanupOfThatAccountOnly() = runTest {
        val erased = OfflineOutbox(settings, "account-a").also { it.enqueue("WANT_MUTATE", "{}", createdAtEpochMillis = 1L) }
        val other = OfflineOutbox(settings, "account-b").also { it.enqueue("WANT_MUTATE", "{}", createdAtEpochMillis = 1L) }
        settings.putString("tripventory.offline.outbox.v1.account-a", "{damaged") // An unreadable queue must not block it forever.
        guard.setBlocked(true, "account-a") // The process ended here.

        AutoVisitRuntime.settingsOverride = settings
        try {
            val account = AccountCleanupGuard(settings).erasedAccount()!!
            cleanUpErasedAccount(account, ::report, OfflineReadCache(settings, account), OfflineOutbox(settings, account)) {}
        } finally {
            AutoVisitRuntime.settingsOverride = null
        }
        assertTrue(erased.pending().isEmpty())
        assertEquals(1, other.pending().size)
        assertFalse(AccountCleanupGuard(settings).blocked())
    }
    @Test
    fun failedMotionPurgeKeepsBlockerButStillSignsOutAndCanRetry() = runTest {
        val account = "account-a"
        val readCache = OfflineReadCache(settings, account)
        val outbox = OfflineOutbox(settings, account)
        var signedOut = 0
        AutoVisitRuntime.settingsOverride = settings
        try {
            assertFailsWith<IllegalStateException> {
                cleanUpErasedAccount(
                    account, ::report, readCache, outbox,
                    eraseMotion = { error("synthetic artifact purge failure") },
                ) { signedOut++ }
            }
            assertEquals(1, signedOut)
            assertTrue(AccountCleanupGuard(settings).blocked())
            assertEquals(account, AccountCleanupGuard(settings).erasedAccount())
            cleanUpErasedAccount(account, ::report, readCache, outbox, eraseMotion = {}) { signedOut++ }
            assertEquals(2, signedOut)
            assertFalse(AccountCleanupGuard(settings).blocked())
        } finally {
            AutoVisitRuntime.settingsOverride = null
        }
    }

}
