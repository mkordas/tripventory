package io.tripventory.shared.offline

import com.russhwolf.settings.Settings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class AutoVisitOutboxInMemorySettings : Settings {
    private val data = mutableMapOf<String, Any>()
    override val keys: Set<String> get() = data.keys.toSet()
    override val size: Int get() = data.size
    override fun clear() = data.clear()
    override fun remove(key: String) { data.remove(key) }
    override fun hasKey(key: String): Boolean = key in data
    override fun putInt(key: String, value: Int) { data[key] = value }
    override fun getInt(key: String, defaultValue: Int): Int = data[key] as? Int ?: defaultValue
    override fun getIntOrNull(key: String): Int? = data[key] as? Int
    override fun putLong(key: String, value: Long) { data[key] = value }
    override fun getLong(key: String, defaultValue: Long): Long = data[key] as? Long ?: defaultValue
    override fun getLongOrNull(key: String): Long? = data[key] as? Long
    override fun putString(key: String, value: String) { data[key] = value }
    override fun getString(key: String, defaultValue: String): String = data[key] as? String ?: defaultValue
    override fun getStringOrNull(key: String): String? = data[key] as? String
    override fun putFloat(key: String, value: Float) { data[key] = value }
    override fun getFloat(key: String, defaultValue: Float): Float = data[key] as? Float ?: defaultValue
    override fun getFloatOrNull(key: String): Float? = data[key] as? Float
    override fun putDouble(key: String, value: Double) { data[key] = value }
    override fun getDouble(key: String, defaultValue: Double): Double = data[key] as? Double ?: defaultValue
    override fun getDoubleOrNull(key: String): Double? = data[key] as? Double
    override fun putBoolean(key: String, value: Boolean) { data[key] = value }
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = data[key] as? Boolean ?: defaultValue
    override fun getBooleanOrNull(key: String): Boolean? = data[key] as? Boolean
}

class AutoVisitOutboxTest {
    private fun item(id: String, type: String, payload: String) = PendingMutation(id, type, payload, createdAtEpochMillis = 1L)
    private val consent = item("11111111-1111-4111-8111-111111111111", AUTO_VISIT_CONSENT_MUTATION, """{"autoVisitConsent":{"epochId":"e"}}""")
    private val automatic = item("22222222-2222-4222-8222-222222222222", "VISIT_CREATE", """{"visit":{"geoEntityId":"p","source":"GPS_AUTOMATIC"}}""")
    private val manual = item("33333333-3333-4333-8333-333333333333", "VISIT_CREATE", """{"visit":{"geoEntityId":"p"}}""")

    private fun uuid(index: Int): String = "00000000-0000-4000-8000-${index.toString(16).padStart(12, '0')}"

    @Test
    fun autoVisitItemsShareOneStreamApartFromTheTimeline() {
        assertEquals(MutationStream.AUTO_VISIT, streamOf(consent))
        assertEquals(MutationStream.AUTO_VISIT, streamOf(automatic))
        assertEquals(MutationStream.TIMELINE, streamOf(manual))
        assertTrue(isAutomaticVisitMutation(automatic))
        assertFalse(isAutomaticVisitMutation(manual))
        assertTrue(AUTO_VISIT_CONSENT_MUTATION in OFFLINE_MUTATION_TYPES)
    }

    @Test
    fun repeatedConsentSafetyUpdatesDoNotOverflowFullManualQueue() = runTest {
        val outbox = OfflineOutbox(AutoVisitOutboxInMemorySettings(), "acct-safety")
        val manualItems = (1..MAX_PENDING_MUTATIONS).map { index ->
            PendingMutation(
                clientMutationId = uuid(index),
                mutationType = "VISIT_CREATE",
                payloadJson = """{"visit":{"geoEntityId":"p-$index"}}""",
                createdAtEpochMillis = index.toLong(),
            )
        }
        outbox.enqueueBatch(manualItems)

        val stop1 = item(uuid(20_001), AUTO_VISIT_CONSENT_MUTATION, """{"autoVisitConsent":{"epochId":"e","epochRevision":1}}""")
        val stop2 = item(uuid(20_002), AUTO_VISIT_CONSENT_MUTATION, """{"autoVisitConsent":{"epochId":"e","epochRevision":2}}""")
        val stop3 = item(uuid(20_003), AUTO_VISIT_CONSENT_MUTATION, """{"autoVisitConsent":{"epochId":"e","epochRevision":3}}""")
        val revoke = item(uuid(20_004), AUTO_VISIT_CONSENT_MUTATION, """{"autoVisitConsent":{"epochId":"e","epochRevision":4,"revokedAt":"2026-12-24T00:00:00Z"}}""")

        val supersedeSameEpochNonRevoke: (PendingMutation) -> Boolean = { existing ->
            existing.mutationType == AUTO_VISIT_CONSENT_MUTATION &&
                "\"epochId\":\"e\"" in existing.payloadJson &&
                "\"revokedAt\"" !in existing.payloadJson
        }
        outbox.enqueueAutomaticConsentSafety(stop1, supersedeSameEpochNonRevoke)
        outbox.enqueueAutomaticConsentSafety(stop2, supersedeSameEpochNonRevoke)
        outbox.enqueueAutomaticConsentSafety(stop3, supersedeSameEpochNonRevoke)
        outbox.enqueueAutomaticConsentSafety(revoke, supersedeSameEpochNonRevoke)

        val pending = outbox.pending()
        assertEquals(MAX_PENDING_MUTATIONS + 1, pending.size)
        assertEquals(revoke.clientMutationId, pending.last().clientMutationId)
        assertTrue(pending.none { it.clientMutationId in setOf(stop1.clientMutationId, stop2.clientMutationId, stop3.clientMutationId) })
    }
}
