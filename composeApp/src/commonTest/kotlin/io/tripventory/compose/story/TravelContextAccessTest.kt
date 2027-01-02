package io.tripventory.compose.story

import io.tripventory.compose.ApiCallException
import io.tripventory.shared.api.TravelContextDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TravelContextAccessTest {
    @Test
    fun `authoritative denial clears personal context and rejects old writes until a fresh read`() {
        for (status in listOf(401, 403)) {
            val access = TravelContextAccess { true }
            val read = requireNotNull(access.beginRead())
            assertNull(access.beginMutation())
            assertTrue(access.complete(read, TravelContextDto(birthYear = 1970)))
            val change = requireNotNull(access.beginMutation())
            assertNull(access.beginMutation())
            access.fail(change, ApiCallException(status, "denied"), "fallback")
            assertNull(access.visible)
            assertFalse(access.canMutate)
            assertFalse(access.complete(change, TravelContextDto(birthYear = 1970)))
            assertNull(access.beginMutation())
            val retry = requireNotNull(access.beginRead())
            assertTrue(access.complete(retry, TravelContextDto(birthYear = 1980)))
            assertEquals(1980, access.visible?.birthYear)
            assertTrue(access.canMutate)
        }
    }

    @Test
    fun `same subject login retirement hides context and rejects in flight responses`() {
        var current = true
        val old = TravelContextAccess { current }
        assertTrue(old.complete(requireNotNull(old.beginRead()), TravelContextDto(birthYear = 1970)))
        val pending = requireNotNull(old.beginMutation())
        current = false
        assertNull(old.visible)
        assertFalse(old.canMutate)
        assertFalse(old.complete(pending, TravelContextDto(birthYear = 1971)))
        old.fail(pending, ApiCallException(403, "old"), "fallback")
        assertNull(old.errorMessage)
        val replacement = TravelContextAccess { true }
        assertNull(replacement.visible)
        assertNull(replacement.beginMutation())
    }

    @Test
    fun `transport status zero never leaks the wrapped technical message`() {
        val access = TravelContextAccess { true }
        access.fail(requireNotNull(access.beginRead()), ApiCallException(0, "Fetch rejected"), "Unable to load")
        assertEquals("Unable to load", access.errorMessage)
        assertNull(access.visible)
        assertFalse(access.canMutate)
    }
}
