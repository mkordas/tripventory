package io.tripventory.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class DeviceTimeZoneTest {
    @Test
    fun zeroOffsetSpellingsBecomeUtcAndRegionsAreKept() {
        listOf("Z", "UT", "UTC+00:00", "GMT+00:00").forEach { assertEquals("UTC", DeviceTimeZone.normalize(it), it) }
        listOf("Europe/Warsaw", "GMT", "UTC", "Etc/GMT+5").forEach { assertEquals(it, DeviceTimeZone.normalize(it), it) }
    }
}
