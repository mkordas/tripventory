package io.tripventory.shared.earth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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
            decoded.toDescriptor(now).imageryKind,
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
    fun escapedAndNestedDuplicateManifestKeysAreRejected() {
        val encoded = EarthImageryManifestFormat.encode(manifest)
        val rootDuplicate = encoded.replace(
            "\"sourceId\": \"copernicus-s2\"",
            "\"sourceId\": \"copernicus-s2\", \"source\\u0049d\": \"different\"",
        )
        val nestedDuplicate = encoded.replace("\"south\": 45.0", "\"south\": 45.0, \"south\": 0.0")
        val objectDuplicate = encoded.replace("\"byteCount\": 128", "\"byteCount\": 128, \"byteCount\": 129")
        for (duplicate in listOf(rootDuplicate, nestedDuplicate, objectDuplicate)) {
            kotlin.test.assertNotEquals(encoded, duplicate)
            assertEquals(
                EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.MALFORMED_JSON),
                EarthImageryManifestFormat.decode(duplicate, now),
            )
        }
    }

    @Test
    fun validatesIntegerLexemesWithoutRoundingOrClampingByteCount() {
        val max = manifest.copy(objects = listOf(first.copy(byteCount = Long.MAX_VALUE), second))
        val encoded = EarthImageryManifestFormat.encode(max)
        val decoded = assertIs<EarthImageryManifestLoad.Loaded>(EarthImageryManifestFormat.decode(encoded, now))
        assertEquals(max.canonicalize(), decoded.manifest)
        for (invalidInteger in listOf("9223372036854775808", "09223372036854775807", "9223372036854775807.0", "9007199254740993e0", "1e1", "\"092\"", "\"1e2\"")) {
            val invalid = encoded.replace(Long.MAX_VALUE.toString(), invalidInteger)
            assertEquals(
                EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.MALFORMED_JSON),
                EarthImageryManifestFormat.decode(invalid, now),
            )
        }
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

    @Test
    fun unsupportedVersionIsClassifiedBeforeRequiringV1Fields() {
        assertEquals(
            EarthImageryManifestLoad.UnsupportedVersion(2),
            EarthImageryManifestFormat.decode("""{"newField":true,"manifestVersion":2}""", now),
        )
        for (invalid in listOf("""{"manifestVersion":"2"}""", """{"unrelated":{"manifestVersion":2}}""",
            """{"manifestVersion":2.5}""", """{"manifestVersion":2147483648}""")) {
            assertEquals(EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.MALFORMED_JSON),
                EarthImageryManifestFormat.decode(invalid, now))
        }
    }

    private fun raw(manifest: EarthImageryManifest): String = Json { encodeDefaults = true }.encodeToString(manifest)

    @Test
    fun rejectsPortablePathAliasesAndFileDirectoryConflicts() {
        val invalid = listOf("tiles/%2e%2e/1.bin", "tiles/%252e/1.bin", "tiles/1.bin?x",
            "tiles/1.bin#x", "tiles/CON.txt", "tiles/file.", "tiles/1\\bin",
            "TILES/0.BIN", "Tiles/new.bin", "tiles/0.bin/child", "tiles/" + "a".repeat(256))
        for (path in invalid) {
            val changed = manifest.copy(objects = listOf(first.copy(relativePath = path), second))
            assertEquals(EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.UNSAFE_PATH),
                EarthImageryManifestFormat.decode(raw(changed), now), path)
            assertFailsWith<IllegalArgumentException>(path) { EarthImageryManifestFormat.encode(changed) }
            assertFailsWith<IllegalArgumentException>(path) { changed.toDescriptor(now) }
        }
        val nested = manifest.copy(objects = listOf(first.copy(relativePath = "tiles/12/14/1-a_b.bin"), second))
        assertIs<EarthImageryManifestLoad.Loaded>(EarthImageryManifestFormat.decode(EarthImageryManifestFormat.encode(nested), now))
    }

    @Test
    fun validatesMetadataAndNetworkDestinationSeparately() {
        for (url in listOf("https://localhost/", "https://127.0.0.1/", "https://2130706433/",
            "https://0x7f000001/", "https://example.com:0/", "https://example.com:65536/",
            "https://me@example.com/", "https://example.com/a%00", "https://example.com/a%0d",
            "https://example.com/a%5c", "https://example.com/a%", "https://example.com/a\\b",
            "https://example.local/", "https://example.com/a\u202e")) {
            val changed = manifest.copy(authoritativeUrl = url)
            assertEquals(EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.UNEXPECTED_URL),
                EarthImageryManifestFormat.decode(raw(changed), now), url)
            assertFailsWith<IllegalArgumentException>(url) { changed.toDescriptor(now) }
        }
        for (destination in listOf("example.com:443", "example.com/path", "example.local", "127.0.0.1")) {
            val changed = manifest.copy(networkDestination = destination)
            assertEquals(EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.UNEXPECTED_URL),
                EarthImageryManifestFormat.decode(raw(changed), now), destination)
        }
        val valid = manifest.copy(authoritativeUrl = "https://example.test:443/metadata?request=GetCapabilities#layer",
            networkDestination = "tiles.example.test")
        assertIs<EarthImageryManifestLoad.Loaded>(EarthImageryManifestFormat.decode(EarthImageryManifestFormat.encode(valid), now))
    }

    @Test
    fun descriptorAndEncodeCannotBypassValidation() {
        val later = manifest.copy(accessedAt = "2026-12-24T13:00:00Z")
        assertEquals(EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.INVALID_FIELD),
            EarthImageryManifestFormat.decode(raw(later), now))
        assertFailsWith<IllegalArgumentException> { later.toDescriptor(now) }
        assertFailsWith<IllegalArgumentException> { manifest.toDescriptor(Instant.parse(manifest.editionExpiresAt)) }
        assertEquals(manifest.sourceId, manifest.copy(accessedAt = now.toString()).toDescriptor(now).sourceId)
        assertFailsWith<IllegalArgumentException> {
            manifest.copy(objects = listOf(first.copy(sha256 = "bad"))).toDescriptor(now)
        }
        val oversized = manifest.copy(credit = "é".repeat(EarthImageryManifestFormat.MAX_MANIFEST_BYTES / 2))
        assertFailsWith<IllegalArgumentException> { EarthImageryManifestFormat.encode(oversized) }
    }

    @Test
    fun rejectsQuotedNumbersCoercedBooleansAndNonStringTokens() {
        val encoded = EarthImageryManifestFormat.encode(manifest)
        val changes = listOf(
            "\"byteCount\": 128" to "\"byteCount\": \"128\"",
            "\"nativeMetersPerPixel\": 10.0" to "\"nativeMetersPerPixel\": \"10.0\"",
            "\"south\": 45.0" to "\"south\": \"45.0\"",
            "\"attributionRequired\": true" to "\"attributionRequired\": \"true\"",
            "\"sourceId\": \"copernicus-s2\"" to "\"sourceId\": true",
            "\"credit\": \"Copernicus Sentinel data 2026\"" to "\"credit\": 12",
            "\"display\": \"ALLOWED\"" to "\"display\": 1",
        )
        for ((before, after) in changes) {
            val changed = encoded.replace(before, after)
            kotlin.test.assertNotEquals(encoded, changed)
            assertEquals(EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.MALFORMED_JSON),
                EarthImageryManifestFormat.decode(changed, now))
        }
    }

    @Test
    fun encodedAndDirectDescriptorsRequireWellFormedUnicode() {
        val valid = manifest.copy(credit = "Public \uD83C\uDF0D catalogue")
        val encoded = EarthImageryManifestFormat.encode(valid)
        assertEquals(valid.canonicalize(),
            assertIs<EarthImageryManifestLoad.Loaded>(EarthImageryManifestFormat.decode(encoded, now)).manifest)
        for (invalid in listOf("x\uD800", "x\uDC00")) {
            val changed = manifest.copy(credit = invalid)
            assertFailsWith<IllegalArgumentException> { EarthImageryManifestFormat.encode(changed) }
            assertFailsWith<IllegalArgumentException> { changed.toDescriptor(now) }
        }
    }
}
