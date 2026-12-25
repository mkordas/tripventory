package io.tripventory.motion

import io.tripventory.motion.application.motionApprovalHash
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class MotionApprovalHashTest {
    @Test
    fun `approval pins catalogue even when the canonical facts hash is identical`() {
        val owner = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val factsHash = "a".repeat(64)
        fun hash(catalogue: String = "catalogue-2026.12", rules: String = "wrapped-export-v2", policy: String = "SCHEDULED_DEPARTURE_LOCAL", id: UUID = owner) =
            motionApprovalHash(id, policy, rules, catalogue, factsHash)
        assertEquals(hash(), hash())
        assertEquals(64, hash().length)
        assertNotEquals(hash(), hash(catalogue = "catalogue-2027.01"))
        assertNotEquals(hash(), hash(rules = "wrapped-export-v3"))
        assertNotEquals(hash(), hash(policy = "OTHER_POLICY"))
        assertNotEquals(hash(), hash(id = UUID.fromString("22222222-2222-4222-8222-222222222222")))
    }
}
