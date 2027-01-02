package io.tripventory.compose.explore

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ApprovedPlacePhotoTest {
    private val header = "entity_id\tsha256\tcreator\tlicense\tlicense_url\tsource_url\tchanges\treview_reference"
    private val id = "00112233-4455-6677-8899-aabbccddeeff"
    private val row = listOf(id, "a".repeat(64), "Example author", "CC BY 4.0",
        "https://creativecommons.org/licenses/by/4.0/", "https://commons.wikimedia.org/wiki/File:Example.jpg",
        "Resized", "test-review").joinToString("\t")

    @Test
    fun onlyApprovedCanonicalMetadataIsAccepted() {
        assertEquals(emptyMap(), parseApprovedPlacePhotos(header))
        assertEquals(id, parseApprovedPlacePhotos("$header\n$row").getValue(id).entityId)
        assertFailsWith<IllegalArgumentException> { parseApprovedPlacePhotos("$header\n$row\n$row") }
        assertFailsWith<IllegalArgumentException> {
            parseApprovedPlacePhotos("$header\n" + row.replace("CC BY 4.0", "Unverified"))
        }
        assertFailsWith<IllegalArgumentException> {
            parseApprovedPlacePhotos("$header\n" + row.replace("commons.wikimedia.org", "example.com"))
        }
    }

    @Test
    fun aFounderPhotoNamesOnlyTheFounder() {
        val profile = "https://www.instagram.com/michal_k_photos/"
        val own = listOf(id, "b".repeat(64), "Michał Kordas", "© Michał Kordas", profile, profile, "Resized, metadata removed", "test-release").joinToString("\t")
        assertEquals("Michał Kordas", parseApprovedPlacePhotos("$header\n$own").getValue(id).creator)
        assertFailsWith<IllegalArgumentException> { parseApprovedPlacePhotos("$header\n" + own.replaceFirst("Michał Kordas", "Example author")) }
        assertFailsWith<IllegalArgumentException> { parseApprovedPlacePhotos("$header\n" + own.replace(profile, "https://example.com/")) }
    }
}
