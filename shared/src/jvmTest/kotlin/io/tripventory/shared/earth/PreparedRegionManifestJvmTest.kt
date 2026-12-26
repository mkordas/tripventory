package io.tripventory.shared.earth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

/** A real synthetic manifest emitted by scripts/earth/prepare_region.py.
 * The Python suite verifies the same fixture's schema against freshly generated output.
 */
class PreparedRegionManifestJvmTest {
    @Test
    fun pythonProducerManifestIsAcceptedByAppDecoder() {
        val text = requireNotNull(javaClass.getResourceAsStream("/earth/prepared-region-manifest.json"))
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        val now = Instant.parse("2026-12-26T00:00:00Z")
        val loaded = assertIs<EarthImageryManifestLoad.Loaded>(EarthImageryManifestFormat.decode(text, now)).manifest
        val descriptor = loaded.toDescriptor(now)
        assertEquals("EPSG:3857", descriptor.crs)
        assertEquals("GoogleMapsCompatible", descriptor.matrixOrder)
        assertEquals(EarthImageryPermissionStatus.ALLOWED, descriptor.permissions.region)
        assertEquals(EarthImageryPermissionStatus.ALLOWED, descriptor.permissions.disk)
        assertEquals(EarthImageryPermissionStatus.UNKNOWN, descriptor.permissions.display)
        assertEquals(listOf("0/0/0.png", "1/0/0.png", "1/0/1.png", "1/1/0.png", "1/1/1.png"),
            loaded.objects.map { it.relativePath })
    }
}
