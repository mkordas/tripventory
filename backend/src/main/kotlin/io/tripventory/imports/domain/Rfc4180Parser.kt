package io.tripventory.imports.domain

data class CsvRecord(val rowNumber: Int, val original: String, val values: List<String>)

/** Small, deterministic RFC-4180 parser. It preserves the exact source slice for audit/review. */
object Rfc4180Parser {
    fun parse(input: String): List<CsvRecord> {
        val records = mutableListOf<CsvRecord>()
        val values = mutableListOf<String>()
        val field = StringBuilder()
        val raw = StringBuilder()
        var quoted = false
        var afterQuote = false
        var recordNumber = 1
        var index = 0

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

        while (index < input.length) {
            val char = input[index]
            raw.append(char)
            when {
                quoted && char == '"' && index + 1 < input.length && input[index + 1] == '"' -> {
                    raw.append(input[index + 1]); field.append('"'); index++
                }
                quoted && char == '"' -> { quoted = false; afterQuote = true }
                quoted -> field.append(char)
                afterQuote && char == ',' -> finishField()
                afterQuote && (char == '\r' || char == '\n') -> {
                    if (char == '\r' && index + 1 < input.length && input[index + 1] == '\n') { raw.append(input[index + 1]); index++ }
                    finishRecord()
                }
                afterQuote && char.isWhitespace() -> Unit
                afterQuote -> throw IllegalArgumentException("Unexpected character after a quoted CSV field at record $recordNumber")
                char == '"' && field.isEmpty() -> quoted = true
                char == ',' -> finishField()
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
