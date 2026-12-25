package io.tripventory.shared.earth

import kotlin.test.Test
import kotlin.test.assertFailsWith

class EarthManifestJsonValidatorTest {
    @Test
    fun acceptsOrdinaryJsonAndIndependentObjectKeys() {
        for (text in listOf(
            "{}", "[]", "[{}, []]", "\t\r\n{\"a\":1}\n",
            """{"a":{"a":true},"b":{"a":false},"c":null}""",
            """{"text":"{\"a\":1} [ ] \\ \/ \b \f \n \r \t"}""",
            """{"\u0061":"\uD83C\uDF0D","b":"🌍"}""",
            "[-0, 0, -17, 0.1, 23.00, 1e1, 1E+1, 1e-1, 9223372036854775807]",
            "[".repeat(16) + "0" + "]".repeat(16),
        )) EarthManifestJsonValidator.requireValid(text)
    }

    @Test
    fun rejectsDuplicatesByDecodedKeyAndInEveryObjectScope() {
        for (text in listOf(
            """{"a":1,"a":2}""", """{"a":1,"\u0061":2}""", """{"":1,"":2}""",
            """{"x":{"a":1,"a":2}}""", """[{"a":1,"\u0061":2}]""",
            """{"🌍":1,"\uD83C\uDF0D":2}""",
            """{"\uD83C\uDF0D":1,"\ud83c\udf0d":2}""",
        )) assertFailsWith<IllegalArgumentException>(text) { EarthManifestJsonValidator.requireValid(text) }
    }

    @Test
    fun rejectsInvalidGrammarWithoutReinterpretingInput() {
        for (text in listOf(
            "", "{", "[", "{} {}", "[]x", "[1,]", "{\"a\":1,}", "{a:1}", "{\"a\" 1}",
            "{\"a\":1 \"b\":2}", "[1 2]", "[01]", "[-01]", "[-]", "[+1]", "[1.]", "[.1]",
            "[1e]", "[1e+]", "[1e--1]", "[NaN]", "[Infinity]", "[truex]", "[NULL]", "[1\u00a0]",
            "\"raw\u0001char\"", "\"raw\nchar\"", "\"unterminated", "\"\\", "\"\\q\"",
            """"\uD800"""", """"\uDC00"""", """"\uD800x"""", """"\u123"""", """"\u00１0"""",
            "\"\uD800\"", "\"\uDC00\"", "[".repeat(17) + "0" + "]".repeat(17),
            "{\"a\":".repeat(17) + "0" + "}".repeat(17),
        )) assertFailsWith<IllegalArgumentException>(text) { EarthManifestJsonValidator.requireValid(text) }
    }
}
