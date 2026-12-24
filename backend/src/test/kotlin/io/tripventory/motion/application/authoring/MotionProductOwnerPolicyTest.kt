package io.tripventory.motion.application.authoring

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

class MotionProductOwnerPolicyTest {
    private val ownerId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val otherId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val googleIssuer = "https://accounts.google.com"
    private val ownerSub = "google-sub-owner-synthetic-001"

    @Test
    fun `denies every caller by default when no owner identity is configured`() {
        val authorizer = MotionProductOwnerAuthorizer(MotionProductOwnerProperties())
        assertFalse(authorizer.isConfigured)
        assertFalse(authorizer.isProductOwner(MotionAuthoringActor(ownerId)))
        assertFalse(authorizer.isProductOwner(MotionAuthoringActor(ownerId, googleIssuer, ownerSub)))
    }

    @Test
    fun `matches configured stable userId only`() {
        val authorizer = MotionProductOwnerAuthorizer(
            MotionProductOwnerProperties(userIds = listOf(ownerId.toString())),
        )
        assertTrue(authorizer.isConfigured)
        assertTrue(authorizer.isProductOwner(MotionAuthoringActor(ownerId)))
        assertFalse(authorizer.isProductOwner(MotionAuthoringActor(otherId)))
    }

    @Test
    fun `matches configured OIDC issuer and subject with Google issuer canonicalization`() {
        val authorizer = MotionProductOwnerAuthorizer(
            MotionProductOwnerProperties(oidcIdentities = listOf("accounts.google.com|$ownerSub")),
        )
        assertTrue(authorizer.isProductOwner(MotionAuthoringActor(ownerId, "https://accounts.google.com", ownerSub)))
        assertTrue(authorizer.isProductOwner(MotionAuthoringActor(ownerId, "accounts.google.com", ownerSub)))
        assertFalse(authorizer.isProductOwner(MotionAuthoringActor(ownerId, "https://accounts.google.com", "other-sub")))
        assertFalse(authorizer.isProductOwner(MotionAuthoringActor(ownerId, "https://evil.example", ownerSub)))
        assertFalse(authorizer.isProductOwner(MotionAuthoringActor(ownerId, null, ownerSub)))
        assertFalse(authorizer.isProductOwner(MotionAuthoringActor(ownerId, googleIssuer, null)))
        assertFalse(authorizer.isProductOwner(MotionAuthoringActor(ownerId, googleIssuer, "$ownerSub\n")))
        for (invalidIssuer in listOf(" $googleIssuer", "$googleIssuer\n", "accounts.google.com\t")) {
            assertFalse(authorizer.isProductOwner(MotionAuthoringActor(ownerId, invalidIssuer, ownerSub)))
        }
        for (invalidSubject in listOf(" $ownerSub", "$ownerSub ", "$ownerSub\t", "$ownerSub\u0000")) {
            assertFalse(authorizer.isProductOwner(MotionAuthoringActor(ownerId, googleIssuer, invalidSubject)))
        }
    }

    @Test
    fun `requires both userId and OIDC identity when both are configured`() {
        val authorizer = MotionProductOwnerAuthorizer(
            MotionProductOwnerProperties(
                userIds = listOf(ownerId.toString()),
                oidcIdentities = listOf("$googleIssuer|$ownerSub"),
            ),
        )
        assertTrue(authorizer.isProductOwner(MotionAuthoringActor(ownerId, googleIssuer, ownerSub)))
        assertFalse(authorizer.isProductOwner(MotionAuthoringActor(ownerId)))
        assertFalse(authorizer.isProductOwner(MotionAuthoringActor(otherId, googleIssuer, ownerSub)))
        assertFalse(authorizer.isProductOwner(MotionAuthoringActor(ownerId, googleIssuer, "wrong-sub")))
    }

    @Test
    fun `fails loudly on malformed owner identity configuration`() {
        assertThrows<IllegalArgumentException> {
            MotionProductOwnerAuthorizer(MotionProductOwnerProperties(userIds = listOf("")))
        }
        assertThrows<IllegalArgumentException> {
            MotionProductOwnerAuthorizer(MotionProductOwnerProperties(userIds = listOf("not-a-uuid")))
        }
        assertThrows<IllegalArgumentException> {
            MotionProductOwnerAuthorizer(MotionProductOwnerProperties(oidcIdentities = listOf("no-separator")))
        }
        assertThrows<IllegalArgumentException> {
            MotionProductOwnerAuthorizer(MotionProductOwnerProperties(oidcIdentities = listOf("http://accounts.google.com|sub")))
        }
        assertThrows<IllegalArgumentException> {
            MotionProductOwnerAuthorizer(MotionProductOwnerProperties(oidcIdentities = listOf("https://user@accounts.google.com|sub")))
        }
        assertThrows<IllegalArgumentException> {
            MotionProductOwnerAuthorizer(MotionProductOwnerProperties(oidcIdentities = listOf("https://accounts.google.com|a|b")))
        }
    }
}
