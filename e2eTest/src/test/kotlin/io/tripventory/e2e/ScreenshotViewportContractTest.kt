package io.tripventory.e2e

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@Tag("smoke")
class ScreenshotViewportContractTest {
    @Test
    fun `parse all trusted modes and reject mismatched CSS or pixel ratios`() {
        val contract = parseScreenshotViewportContract(
            "phone:390x844@1,compact:360x800@1,wide:1440x1000@1,hidpi:390x844@3",
        )
        assertEquals(4, contract.size)
        contract.getValue("phone").requireMatches("phone", 390, 844, 1.0)
        contract.getValue("compact").requireMatches("compact", 360, 800, 1.0)
        contract.getValue("wide").requireMatches("wide", 1440, 1000, 1.0)
        contract.getValue("hidpi").requireMatches("hidpi", 390, 844, 3.0)
        assertFailsWith<IllegalStateException> {
            contract.getValue("phone").requireMatches("phone", 390, 3500, 1.0)
        }
        for ((width, height, scale) in listOf(
            Triple(390, 3500, 1.0),
            Triple(1170, 2532, 1.0),
            Triple(390, 844, 1.0),
            Triple(null, null, 3.0),
            Triple(390, 844, null),
        )) {
            assertFailsWith<IllegalStateException> {
                contract.getValue("hidpi").requireMatches("hidpi", width, height, scale)
            }
        }
    }

    @Test
    fun `large gallery verifies the final viewport without a count restriction`() {
        val raw = (0 until 500).joinToString(",") { "wide-$it:1440x1000@1" }
        val contract = parseScreenshotViewportContract(raw)
        assertEquals(500, contract.size)
        contract.getValue("wide-499").requireMatches("wide-499", 1440, 1000, 1.0)
        assertFailsWith<IllegalStateException> {
            contract.getValue("wide-499").requireMatches("wide-499", 390, 844, 1.0)
        }
    }

    @Test
    fun `malformed duplicate unsupported and missing viewport values fail closed`() {
        assertTrue(parseScreenshotViewportContract("").isEmpty())
        assertFailsWith<NoSuchElementException> { parseScreenshotViewportContract("").getValue("missing") }
        for (raw in listOf(
            "wide:1440x1000@1,wide:1440x1000@1",
            "wide:1440x1000@2",
            "wide:390x3500@1",
            "wide:1440x1000@1,",
            "bad:name:1440x1000@1",
        )) {
            assertFailsWith<IllegalArgumentException>(raw.take(50)) {
                parseScreenshotViewportContract(raw)
            }
        }
    }
}
