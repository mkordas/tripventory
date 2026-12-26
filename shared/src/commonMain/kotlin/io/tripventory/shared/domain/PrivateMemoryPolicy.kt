package io.tripventory.shared.domain

import io.tripventory.shared.api.PrivateMemoryContentDto
import io.tripventory.shared.api.PrivateMemoryDto
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/** Partial dates stay partial on the wire and in storage. */
object PrivateMemoryPolicy {
    fun validDay(value: String?): Boolean =
        value != null && value.length == 10 && !value.startsWith("0000") &&
            runCatching { LocalDate.parse(value).toString() == value }.getOrDefault(false)

    fun validContent(content: PrivateMemoryContentDto): Boolean = with(content) {
        if (!text.validText(16_384) || listName?.validText(120) == false) return false
        when (precision) {
            "UNKNOWN" -> startsOn == null && endsOn == null
            "YEAR" -> startsOn?.length == 4 && validDay("$startsOn-01-01") && endsOn == null
            "MONTH" -> startsOn?.length == 7 && validDay("$startsOn-01") && endsOn == null
            "EXACT_DAY" -> validDay(startsOn) && endsOn == null
            "DATE_RANGE" -> startsOn != null && endsOn != null && validDay(startsOn) &&
                validDay(endsOn) && startsOn <= endsOn
            else -> false
        }
    }

    private fun String.validText(limit: Int): Boolean =
        length <= limit && isNotBlank() && '\u0000' !in this &&
            runCatching { encodeToByteArray(throwOnInvalidSequence = true) }.isSuccess

    fun validEntry(entry: PrivateMemoryDto, asOf: Instant): Boolean = with(entry) {
        if (id.isBlank() || version <= 0 || locked != (content == null)) return false
        if (content != null && !validContent(content)) return false
        val timestamp = unlockAt ?: return !locked && unlockZone == null && unlockOn == null
        val release = runCatching { Instant.parse(timestamp) }.getOrNull() ?: return false
        validDay(unlockOn) && !unlockZone.isNullOrBlank() && locked == (asOf < release)
    }
}
