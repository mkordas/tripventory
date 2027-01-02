package io.tripventory.shared.domain.timeline

import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/**
 * A moment as the file tells it: the instant, and the local offset only when the file proves one. `Z` or a zero offset is a
 * way of writing an instant, not a place, so the local day stays unknown unless the record names its zone separately.
 */
@Serializable
data class TimelineMoment(val epoch: Long, val offset: Int? = null) : Comparable<TimelineMoment> {
    /** Local calendar day as days since 1970. */
    val day: Int? get() = offset?.let { floor(epoch + it, DAY).toInt() }
    val date: LocalDate? get() = day?.let { LocalDate.fromEpochDays(it) }
    /** Local month as year * 12 + month0. Known without an offset when no zone on Earth would change it. */
    val month: Int? get() = if (offset != null) monthAt(epoch + offset) else monthAt(epoch - 12 * HOUR).takeIf { it == monthAt(epoch + 14 * HOUR) }
    /** Local hour, when known. */
    val hour: Int? get() = offset?.let { ((epoch + it).mod(DAY) / HOUR).toInt() }
    override fun compareTo(other: TimelineMoment) = compareValuesBy(this, other, { it.epoch }, { it.offset ?: Int.MIN_VALUE })

    companion object {
        const val HOUR = 3600L
        const val DAY = 86_400L
        private fun floor(a: Long, b: Long) = a.floorDiv(b)
        fun monthAt(seconds: Long): Int = LocalDate.fromEpochDays(floor(seconds, DAY).toInt()).let { it.year * 12 + it.month.ordinal }

        private fun digits(s: String, from: Int, to: Int): Int? {
            if (to > s.length) return null
            var n = 0
            for (i in from until to) { val d = s[i] - '0'; if (d !in 0..9) return null; n = n * 10 + d }
            return n
        }

        /** `2026-05-01T10:00:00.000+02:00`, with optional seconds and fraction. Null for anything else. */
        fun parse(text: String, zone: Int? = null): TimelineMoment? {
            val s = text.trim()
            if (s.length < 16 || s[4] != '-' || s[7] != '-' || (s[10] != 'T' && s[10] != ' ') || s[13] != ':') return null
            val year = digits(s, 0, 4) ?: return null
            val date = try { LocalDate(year, digits(s, 5, 7) ?: return null, digits(s, 8, 10) ?: return null) } catch (_: IllegalArgumentException) { return null }
            val hour = digits(s, 11, 13)?.takeIf { it < 24 } ?: return null
            val minute = digits(s, 14, 16)?.takeIf { it < 60 } ?: return null
            var at = 16
            var second = 0
            if (at < s.length && s[at] == ':') {
                second = digits(s, 17, 19)?.takeIf { it <= 60 } ?: return null
                at = 19
                if (at < s.length && (s[at] == '.' || s[at] == ',')) { at++; while (at < s.length && s[at].isDigit()) at++ }
            }
            val local = date.toEpochDays().toLong() * DAY + hour * HOUR + minute * 60L + second
            val written: Int? = when {
                at == s.length -> null
                s[at] == 'Z' || s[at] == 'z' -> if (at + 1 == s.length) 0 else return null
                s[at] == '+' || s[at] == '-' -> {
                    val h = digits(s, at + 1, at + 3) ?: return null
                    val m = if (s.length == at + 3) 0 else digits(s, s.length - 2, s.length) ?: return null
                    if (h > 18 || m > 59) return null
                    (h * 3600 + m * 60) * (if (s[at] == '-') -1 else 1)
                }
                else -> return null
            }
            return TimelineMoment(local - (written ?: 0), zone ?: written?.takeIf { it != 0 })
        }
    }
}
