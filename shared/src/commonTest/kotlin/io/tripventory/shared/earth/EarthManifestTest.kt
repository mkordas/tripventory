package io.tripventory.shared.earth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

class EarthManifestTest {
    private val now = Instant.parse("2026-12-24T12:00:00Z")
    private val digest = "0".repeat(64)
    private val first = EarthImageryManifestObject(
        relativePath = "tiles/1.bin",
        byteCount = 128,
        sha256 = digest,
    )
    private val second = EarthImageryManifestObject(
        relativePath = "tiles/0.bin",
        byteCount = 256,
        sha256 = digest,
    )
    private val manifest = EarthImageryManifest(
        manifestVersion = 1,
        sourceId = "copernicus-s2",
        edition = "2026_Q3",
        authoritativeUrl = "https://dataspace.copernicus.eu/",
        accessedAt = "2026-12-20T00:00:00Z",
        layer = "S2 L3 quarterly mosaic",
        crs = "EPSG:4326",
        matrixOrder = "GoogleMapsCompatible",
        coverage = EarthImageryManifestCoverage(
            south = 45.0,
            west = 5.0,
            north = 55.0,
            east = 25.0,
        ),
        nativeMetersPerPixel = 10.0,
        acquisitionInterval = "2026-07/2026-09",
        credit = "Copernicus Sentinel data 2026",
        networkDestination = "dataspace.copernicus.eu",
        attributionRequired = true,
        rateLimit = "One anonymous metadata request",
        imageryKind = EarthImageryKind.SATELLITE,
        useGrants = EarthImageryUseGrants(
            display = EarthImageryPermissionStatus.ALLOWED,
            memory = EarthImageryPermissionStatus.ALLOWED,
        ),
        editionExpiresAt = "2026-12-25T00:00:00Z",
        objects = listOf(first, second),
    )

    @Test
    fun syntheticManifestRoundTripsInCanonicalOrder() {
        val encoded = EarthImageryManifestFormat.encode(manifest)
        val decoded = assertIs<EarthImageryManifestLoad.Loaded>(
            EarthImageryManifestFormat.decode(encoded, now),
        ).manifest

        assertEquals(manifest.canonicalize(), decoded)
        assertEquals(encoded, EarthImageryManifestFormat.encode(decoded))
        assertEquals(
            EarthImageryKind.SATELLITE,
            decoded.toDescriptor().imageryKind,
        )
    }

    @Test
    fun malformedDigestIsRejected() {
        val encoded = EarthImageryManifestFormat.encode(manifest)
            .replace(digest, digest.drop(1) + "G")

        assertEquals(
            EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.BAD_DIGEST),
            EarthImageryManifestFormat.decode(encoded, now),
        )
    }

    @Test
    fun unsupportedVersionIsRejected() {
        val encoded = EarthImageryManifestFormat.encode(manifest)
            .replace("\"manifestVersion\": 1", "\"manifestVersion\": 2")

        assertEquals(
            EarthImageryManifestLoad.UnsupportedVersion(2),
            EarthImageryManifestFormat.decode(encoded, now),
        )
    }

    @Test
    fun expiredLicenceIsRejected() {
        val encoded = EarthImageryManifestFormat.encode(manifest)

        assertEquals(
            EarthImageryManifestLoad.Expired(manifest.canonicalize()),
            EarthImageryManifestFormat.decode(encoded, Instant.parse("2026-12-25T00:00:00Z")),
        )
    }

    @Test
    fun oversizedManifestIsRejected() {
        val encoded = EarthImageryManifestFormat.encode(manifest) +
            " ".repeat(EarthImageryManifestFormat.MAX_MANIFEST_BYTES)

        assertEquals(
            EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.OVERSIZED_INPUT),
            EarthImageryManifestFormat.decode(encoded, now),
        )
    }

    @Test
    fun duplicateKeysAreRejected() {
        val encoded = EarthImageryManifestFormat.encode(manifest)
            .replace(
                "\"sourceId\": \"copernicus-s2\"",
                "\"sourceId\": \"copernicus-s2\",\n    \"sourceId\": \"copernicus-s2\"",
            )

        assertEquals(
            EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.MALFORMED_JSON),
            EarthImageryManifestFormat.decode(encoded, now),
        )
    }

    @Test
    fun traversalAndUnexpectedUrlsAreRejected() {
        val traversal = EarthImageryManifestFormat.encode(manifest)
            .replace("\"tiles/1.bin\"", "\"../tile.bin\"")
        assertEquals(
            EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.UNSAFE_PATH),
            EarthImageryManifestFormat.decode(traversal, now),
        )

        val objectUrl = EarthImageryManifestFormat.encode(manifest)
            .replace("\"tiles/1.bin\"", "\"https://example.invalid/tile.bin\"")
        assertEquals(
            EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.UNSAFE_PATH),
            EarthImageryManifestFormat.decode(objectUrl, now),
        )

        val httpUrl = EarthImageryManifestFormat.encode(manifest)
            .replace("https://dataspace.copernicus.eu/", "http://example.invalid/")
        assertEquals(
            EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.UNEXPECTED_URL),
            EarthImageryManifestFormat.decode(httpUrl, now),
        )
    }
}
