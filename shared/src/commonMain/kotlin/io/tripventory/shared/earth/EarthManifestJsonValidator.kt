package io.tripventory.shared.earth

/**
 * Validation-only pass over the already size-bounded manifest. The typed decoder receives the
 * original text: no parsed number is rounded/clamped and no duplicate key is silently overwritten.
 */
internal object EarthManifestJsonValidator {
    private const val MAX_NESTING = 16

    fun requireValid(text: String) { Scanner(text).validate() }

    fun manifestVersion(text: String): Int? = Scanner(text).validate()

    fun requireWellFormedUnicode(text: CharSequence) {
        var i = 0
        while (i < text.length) {
            val c = text[i++]
            if (c in '\uD800'..'\uDBFF') {
                require(i < text.length && text[i++] in '\uDC00'..'\uDFFF')
            } else {
                require(c !in '\uDC00'..'\uDFFF')
            }
        }
    }

    private class Scanner(private val text: String) {
        private var position = 0
        private var rootVersion: Int? = null

        fun validate(): Int? {
            value(0)
            whitespace()
            require(position == text.length)
            return rootVersion
        }

        private fun value(depth: Int) {
            whitespace()
            when (peek()) {
                '{' -> {
                    require(depth < MAX_NESTING)
                    objectValue(depth + 1)
                }
                '[' -> {
                    require(depth < MAX_NESTING)
                    arrayValue(depth + 1)
                }
                '"' -> string()
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                '-', in '0'..'9' -> number()
                else -> throw IllegalArgumentException("Invalid manifest JSON")
            }
        }

        private fun objectValue(depth: Int) {
            expect('{')
            whitespace()
            if (consume('}')) return
            val keys = mutableSetOf<String>()
            do {
                whitespace()
                val key = string()
                require(keys.add(key))
                whitespace()
                expect(':')
                whitespace()
                val start = position
                value(depth)
                if (depth == 1 && key == "manifestVersion") {
                    rootVersion = text.substring(start, position).toIntOrNull()
                }
                whitespace()
            } while (consume(','))
            expect('}')
        }

        private fun arrayValue(depth: Int) {
            expect('[')
            whitespace()
            if (consume(']')) return
            do {
                value(depth)
                whitespace()
            } while (consume(','))
            expect(']')
        }

        private fun string(): String {
            expect('"')
            val decoded = StringBuilder()
            while (true) {
                val c = next()
                when (c) {
                    '"' -> break
                    '\\' -> decoded.append(escape())
                    else -> {
                        require(c >= ' ')
                        decoded.append(c)
                    }
                }
            }
            // Compare decoded UTF-16 keys, not raw escape spellings, and reject lone surrogates.
            requireWellFormedUnicode(decoded)
            return decoded.toString()
        }

        private fun escape(): Char = when (val c = next()) {
            '"', '\\', '/' -> c
            'b' -> '\b'
            'f' -> '\u000c'
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            'u' -> {
                var code = 0
                repeat(4) {
                    val digit = when (val hex = next()) {
                        in '0'..'9' -> hex - '0'
                        in 'a'..'f' -> hex - 'a' + 10
                        in 'A'..'F' -> hex - 'A' + 10
                        else -> throw IllegalArgumentException("Invalid manifest JSON escape")
                    }
                    code = code * 16 + digit
                }
                code.toChar()
            }
            else -> throw IllegalArgumentException("Invalid manifest JSON escape")
        }

        private fun number() {
            consume('-')
            if (!consume('0')) {
                require(peek() in '1'..'9')
                digits()
            }
            if (consume('.')) digits()
            if (consume('e') || consume('E')) {
                if (!consume('+')) consume('-')
                digits()
            }
        }

        private fun digits() {
            require(peek() in '0'..'9')
            do { position++ } while (peek() in '0'..'9')
        }

        private fun literal(expected: String) {
            require(text.startsWith(expected, position))
            position += expected.length
        }

        private fun whitespace() {
            while (peek() == ' ' || peek() == '\t' || peek() == '\r' || peek() == '\n') position++
        }

        private fun peek(): Char = text.getOrNull(position) ?: '\u0000'

        private fun next(): Char {
            require(position < text.length)
            return text[position++]
        }

        private fun consume(expected: Char): Boolean {
            if (position >= text.length || text[position] != expected) return false
            position++
            return true
        }

        private fun expect(expected: Char) {
            require(consume(expected))
        }
    }
}
