package io.tripventory.shared.deals

import kotlinx.datetime.*
import kotlin.time.Instant
import kotlin.time.Duration.Companion.hours

// Wasm has no bundled IANA database. Other targets use kotlinx-datetime directly.
internal expect fun browserZoneOffset(epochMillis: Double, id: String): String?

class DealZone(val id: String) {
    private val native = runCatching { TimeZone.of(id) }.getOrNull()
    init {
        require(id!="SYSTEM" && id.length in 1..96)
        if (native==null) require(browserZoneOffset(0.0,id)!=null)
    }

    private fun at(instant: Instant): TimeZone = native ?: TimeZone.of(
        requireNotNull(browserZoneOffset(instant.toEpochMilliseconds().toDouble(),id))
    )

    fun local(instant: Instant): LocalDateTime = instant.toLocalDateTime(at(instant))

    // Probe offsets on either side of the civil time. A fold yields two exact round trips.
    // In a gap the old offset moves the requested time forward by the transition length.
    internal fun resolve(local: LocalDateTime, late: Boolean): Instant {
        val utc = local.toInstant(TimeZone.UTC)
        val before = at(utc - 24.hours).offsetAt(utc - 24.hours)
        val after = at(utc + 24.hours).offsetAt(utc + 24.hours)
        val first = local.toInstant(before)
        if (before == after) return first
        val second = local.toInstant(after)
        val candidates = listOf(first,second).filter { this.local(it)==local }
        return if (late) candidates.maxOrNull() ?: first else candidates.minOrNull() ?: first
    }
}
