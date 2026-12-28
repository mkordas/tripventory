package io.tripventory.shared.domain.fingerprint

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FingerprintLoopFileTest {
    private val file = FingerprintLoopFile(locale = "en", countries = listOf("POL", "DEU"), continents = 1, material = "champagne")

    @Test
    fun aFileComesBackAsItWasSaved() = assertEquals(file, FingerprintLoopFile.decode(FingerprintLoopFile.encode(file)))

    @Test
    fun anythingElseIsRefused() {
        val text = FingerprintLoopFile.encode(file)
        assertNull(FingerprintLoopFile.decode("{}"))
        assertNull(FingerprintLoopFile.decode("not json"))
        assertNull(FingerprintLoopFile.decode(text.replaceFirst("{", "{\"dates\":[],")))
        for (bad in listOf(file.copy(schema = "x"), file.copy(countries = emptyList()), file.copy(countries = listOf("POL", "POL")),
            file.copy(countries = listOf("../etc")), file.copy(fps = 25), file.copy(locale = "xx"))) {
            assertNull(FingerprintLoopFile.decode(FingerprintLoopFile.encode(bad)), "$bad")
        }
    }
}
