package io.tripventory.shared.resources

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class Utf8PropertiesTest {
    @Test
    fun `parses UTF-8 key value pairs comments and escapes`() {
        val raw = """
            # Polish localization sample
            ! Alternate comment style
            
            app.tagline = Collect the world.
            country.cyprus=Cypr Północny
            multiline=Line 1\nLine 2\tTabbed\\Slash
            with.equals=A = B \= C
            colon.sep : Value with : colon
        """.trimIndent()

        val parsed = Utf8Properties.parseStrict(raw)
        assertEquals("Collect the world.", parsed["app.tagline"])
        assertEquals("Cypr Północny", parsed["country.cyprus"])
        assertEquals("Line 1\nLine 2\tTabbed\\Slash", parsed["multiline"])
        assertEquals("A = B = C", parsed["with.equals"])
        assertEquals("Value with : colon", parsed["colon.sep"])
        assertEquals(5, parsed.size)
    }

    @Test
    fun `strict mode rejects duplicate keys and malformed lines`() {
        assertFailsWith<IllegalArgumentException> {
            Utf8Properties.parseStrict("a=1\na=2")
        }
        assertFailsWith<IllegalArgumentException> {
            Utf8Properties.parseStrict("missing_separator")
        }
    }

    @Test
    fun `strips UTF-8 BOM if present`() {
        val parsed = Utf8Properties.parseStrict("\uFEFFkey=value")
        assertEquals("value", parsed["key"])
    }
}
