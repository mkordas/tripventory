package io.tripventory.identity

import io.tripventory.common.UnauthorizedException
import java.util.UUID

/**
 * Synthetic fixture accounts only. Origin is a routing key, not authentication.
 * Used exclusively by the opt-in local E2E profile on a loopback-bound backend.
 */
internal object LocalE2eFixtureAccounts {
    private val byOrigin = mapOf(
        "http://127.0.0.1:8080" to UUID.nameUUIDFromBytes("LOCAL_E2E:worker-1".toByteArray()),
        "http://localhost:8080" to UUID.nameUUIDFromBytes("LOCAL_E2E:worker-2".toByteArray())
    )

    val userIds: Collection<UUID> get() = byOrigin.values

    fun requireUser(remoteAddress: String, origins: List<String>): UUID {
        if (remoteAddress !in setOf("127.0.0.1", "::1", "0:0:0:0:0:0:0:1")) {
            throw UnauthorizedException("Local E2E fixture accepts loopback requests only")
        }
        val origin = origins.singleOrNull()
            ?: throw UnauthorizedException("Missing or ambiguous local E2E fixture origin")
        return byOrigin[origin] ?: throw UnauthorizedException("Invalid local E2E fixture origin")
    }
}
