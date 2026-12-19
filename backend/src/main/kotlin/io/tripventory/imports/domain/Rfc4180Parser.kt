package io.tripventory.imports.domain

data class CsvRecord(val rowNumber: Int, val original: String, val values: List<String>)

/** Small, deterministic RFC-4180 parser. It preserves the exact source slice for audit/review. */
object Rfc4180Parser {
    fun parse(input: String): List<CsvRecord> = parse(input, ',', skipBom = false)

    /** Probe only the first nonblank record. A matching comma layout retains precedence. */
    internal fun parseFlightLog(input: String): List<CsvRecord> {
        fun recognised(separator: Char): Boolean {
            val header = try {
                parse(input, separator, headerOnly = true).firstOrNull() ?: return false
            } catch (_: IllegalArgumentException) {
                // A closing quote followed by the other separator fails this probe.
                return false
            }
            return CsvSchemaDetector.detect(header.values) != null
        }
        val separator = if (';' in input && !recognised(',') && recognised(';')) ';' else ','
        return parse(input, separator)
    }

    private fun parse(input: String, separator: Char, headerOnly: Boolean = false, skipBom: Boolean = true): List<CsvRecord> {
        val records = mutableListOf<CsvRecord>()
        val values = mutableListOf<String>()
        val field = StringBuilder()
        val raw = StringBuilder()
        var quoted = false
        var afterQuote = false
        var recordNumber = 1
        var index = 0
        if (skipBom && input.startsWith('\uFEFF')) {
            raw.append(input[index++])
        }

        fun finishField() {
            values += field.toString()
            field.setLength(0)
            afterQuote = false
        }
        fun finishRecord() {
            finishField()
            if (values.any { it.isNotBlank() }) records += CsvRecord(recordNumber, raw.toString(), values.toList())
            values.clear()
            raw.setLength(0)
            recordNumber++
        }

        while (index < input.length && (!headerOnly || records.isEmpty())) {
            val char = input[index]
            raw.append(char)
            when {
                quoted && char == '"' && index + 1 < input.length && input[index + 1] == '"' -> {
                    raw.append(input[index + 1]); field.append('"'); index++
                }
                quoted && char == '"' -> { quoted = false; afterQuote = true }
                quoted -> field.append(char)
                afterQuote && char == separator -> finishField()
                afterQuote && (char == '\r' || char == '\n') -> {
                    if (char == '\r' && index + 1 < input.length && input[index + 1] == '\n') { raw.append(input[index + 1]); index++ }
                    finishRecord()
                }
                afterQuote && char.isWhitespace() -> Unit
                afterQuote -> throw IllegalArgumentException("Unexpected character after a quoted CSV field at record $recordNumber")
                char == '"' && field.isEmpty() -> quoted = true
                char == separator -> finishField()
                char == '\r' || char == '\n' -> {
                    if (char == '\r' && index + 1 < input.length && input[index + 1] == '\n') { raw.append(input[index + 1]); index++ }
                    finishRecord()
                }
                else -> field.append(char)
            }
            index++
        }
        if (quoted) throw IllegalArgumentException("CSV ended inside a quoted field at record $recordNumber")
        if (raw.isNotEmpty() || field.isNotEmpty() || values.isNotEmpty()) finishRecord()
        return records
    }
}
