package io.tripventory.geography.unesco

import io.tripventory.shared.explore.UnescoKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

class UnescoEditionIntegrityTest {
    private val expected = mapOf("1" to UnescoKind.NATURAL, "2" to UnescoKind.CULTURAL)
    private val a = UnescoEditionMember(UUID.randomUUID(), "1", "1", true, false)
    private val b = UnescoEditionMember(UUID.randomUUID(), "2", "2", true, false)

    @Test
    fun `same counts cannot hide bad references or split canonical identities`() {
        assertEquals(mapOf(a.id to UnescoKind.NATURAL, b.id to UnescoKind.CULTURAL), validateUnescoEdition(listOf(a, b), expected))
        assertNull(validateUnescoEdition(listOf(a, b.copy(ref = "3", externalRef = "3")), expected))
        assertNull(validateUnescoEdition(listOf(a, b.copy(ref = "1", externalRef = "1")), expected))
        assertNull(validateUnescoEdition(listOf(a, b.copy(id = a.id)), expected))
        assertNull(validateUnescoEdition(listOf(a, b.copy(externalRef = "1")), expected))
        assertNull(validateUnescoEdition(listOf(a, b.copy(activeAttraction = false)), expected))
        assertNull(validateUnescoEdition(listOf(a, b.copy(aliasConflict = true)), expected))
        assertNull(validateUnescoEdition(listOf(a), expected))
    }
}
