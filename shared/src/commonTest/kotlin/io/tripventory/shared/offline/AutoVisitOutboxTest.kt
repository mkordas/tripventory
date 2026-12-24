package io.tripventory.shared.offline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutoVisitOutboxTest {
    private fun item(id: String, type: String, payload: String) = PendingMutation(id, type, payload, createdAtEpochMillis = 1L)
    private val consent = item("11111111-1111-4111-8111-111111111111", AUTO_VISIT_CONSENT_MUTATION, """{"autoVisitConsent":{"epochId":"e"}}""")
    private val automatic = item("22222222-2222-4222-8222-222222222222", "VISIT_CREATE", """{"visit":{"geoEntityId":"p","source":"GPS_AUTOMATIC"}}""")
    private val manual = item("33333333-3333-4333-8333-333333333333", "VISIT_CREATE", """{"visit":{"geoEntityId":"p"}}""")

    @Test
    fun autoVisitItemsShareOneStreamApartFromTheTimeline() {
        assertEquals(MutationStream.AUTO_VISIT, streamOf(consent))
        assertEquals(MutationStream.AUTO_VISIT, streamOf(automatic))
        assertEquals(MutationStream.TIMELINE, streamOf(manual))
        assertTrue(isAutomaticVisitMutation(automatic))
        assertFalse(isAutomaticVisitMutation(manual))
        assertTrue(AUTO_VISIT_CONSENT_MUTATION in OFFLINE_MUTATION_TYPES)
    }
}
