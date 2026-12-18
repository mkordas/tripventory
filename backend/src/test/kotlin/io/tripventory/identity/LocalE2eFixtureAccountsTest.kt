package io.tripventory.identity

import io.tripventory.common.UnauthorizedException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.util.UUID

class LocalE2eFixtureAccountsTest {
    @Test
    fun distinctLoopbackOriginsResolveOnlySeededFixtureAccounts() {
        val first = LocalE2eFixtureAccounts.requireUser("127.0.0.1", listOf("http://127.0.0.1:8080"))
        val second = LocalE2eFixtureAccounts.requireUser("::1", listOf("http://localhost:8080"))
        assertNotEquals(first, second)
        assertEquals(setOf(first, second), LocalE2eFixtureAccounts.userIds.toSet())
    }

    @Test
    fun unknownMissingDuplicateAndRemoteOriginsAreRejected() {
        val valid = "http://127.0.0.1:8080"
        for (origins in listOf(emptyList(), listOf("http://localhost:9000"), listOf(valid, valid))) {
            assertThrows(UnauthorizedException::class.java) {
                LocalE2eFixtureAccounts.requireUser("127.0.0.1", origins)
            }
        }
        assertThrows(UnauthorizedException::class.java) {
            LocalE2eFixtureAccounts.requireUser("192.0.2.1", listOf(valid))
        }
    }

    @Test
    fun parallelModeRequiresLoopbackBinding() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalCurrentUserProvider(UUID.randomUUID(), true, "0.0.0.0")
        }
    }

    @Test
    fun ordinaryLocalProfileRetainsItsConfiguredUser() {
        val id = UUID.randomUUID()
        assertEquals(id, LocalCurrentUserProvider(id).requireUserId())
    }
}
