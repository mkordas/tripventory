package io.tripventory.compose.map

/**
 * Normalized visit date payload derived from optional Year / Month / Day inputs.
 *
 * - All blank -> `UNKNOWN` (`startsOn = null`, `endsOn = null`)
 * - Year only -> `YEAR` (`YYYY-01-01`..`YYYY-12-31`)
 * - Year + Month -> `MONTH` (`YYYY-MM-01`..`YYYY-MM-<lastDay>`)
 * - Year + Month + Day -> `EXACT_DAY` (`YYYY-MM-DD`..`YYYY-MM-DD`)
 */
internal data class ParsedOptionalVisitDate(
    val precision: String,
    val startsOn: String?,
    val endsOn: String?
)

internal object OptionalVisitDateParser {
    private const val MIN_YEAR = 1900
    private const val MAX_YEAR = 2100

    fun parse(yearText: String, monthText: String, dayText: String): ParsedOptionalVisitDate? {
        val yStr = yearText.trim()
        val mStr = monthText.trim()
        val dStr = dayText.trim()

        if (yStr.isEmpty()) {
            return if (mStr.isEmpty() && dStr.isEmpty()) {
                ParsedOptionalVisitDate(precision = "UNKNOWN", startsOn = null, endsOn = null)
            } else {
                null
            }
        }

        if (yStr.length != 4) return null
        val year = yStr.toIntOrNull() ?: return null
        if (year !in MIN_YEAR..MAX_YEAR) return null

        if (mStr.isEmpty()) {
            return if (dStr.isEmpty()) {
                ParsedOptionalVisitDate(
                    precision = "YEAR",
                    startsOn = "${pad4(year)}-01-01",
                    endsOn = "${pad4(year)}-12-31"
                )
            } else {
                null
            }
        }

        val month = mStr.toIntOrNull() ?: return null
        if (month !in 1..12) return null
        val maxDay = daysInMonth(year, month)

        if (dStr.isEmpty()) {
            return ParsedOptionalVisitDate(
                precision = "MONTH",
                startsOn = "${pad4(year)}-${pad2(month)}-01",
                endsOn = "${pad4(year)}-${pad2(month)}-${pad2(maxDay)}"
            )
        }

        val day = dStr.toIntOrNull() ?: return null
        if (day !in 1..maxDay) return null
        val exact = "${pad4(year)}-${pad2(month)}-${pad2(day)}"
        return ParsedOptionalVisitDate(precision = "EXACT_DAY", startsOn = exact, endsOn = exact)
    }

    internal fun daysInMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if ((year % 4 == 0 && year % 100 != 0) || year % 400 == 0) 29 else 28
        else -> 0
    }

    private fun pad2(v: Int): String = v.toString().padStart(2, '0')
    private fun pad4(v: Int): String = v.toString().padStart(4, '0')
}
