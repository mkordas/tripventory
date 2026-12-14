package io.tripventory.timeline.application

import java.time.LocalDate
import java.util.Base64
import java.util.UUID

/** An earlier independent event on the same month/day at the same canonical place or airport. Labelled by whole years, never elapsed days. */
data class OnThisDayEcho(val activityId: UUID, val kind: LogbookKind, val occurredOn: LocalDate, val yearsAgo: Int, val title: String, val sharedAirports: String? = null)

data class OnThisDayEntry(
    val activityId: UUID,
    val kind: LogbookKind,
    val occurredOn: LocalDate,
    val yearsAgo: Int,
    val title: String,
    val subtitle: String?,
    val geoEntityId: UUID?,
    val echoes: List<OnThisDayEcho>,
    val targetId: UUID? = null,
    /** Total matching older records; echoes contains at most twelve examples. */
    val echoCount: Int = echoes.size,
    val artKey: String? = null,
    val categoryCode: String? = null,
    val countryFlags: List<String> = emptyList()
)

/** [highlights] are the first (up to three) entries of the newest-first list; [entries] is the keyset-paged list by (year, id). */
data class OnThisDayPage(val date: LocalDate, val highlights: List<OnThisDayEntry>, val entries: List<OnThisDayEntry>, val nextCursor: String?)

/** Opaque keyset position: (year, activity id), newest year first then id descending. */
data class OnThisDayCursor(val year: Int, val id: UUID) {
    fun encode(): String = Base64.getUrlEncoder().withoutPadding().encodeToString("$year|$id".toByteArray(Charsets.UTF_8))

    companion object {
        fun decode(raw: String): OnThisDayCursor = try {
            val (year, id) = String(Base64.getUrlDecoder().decode(raw), Charsets.UTF_8).split('|', limit = 2)
            OnThisDayCursor(year.toInt(), UUID.fromString(id))
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid on-this-day cursor")
        }
    }
}
