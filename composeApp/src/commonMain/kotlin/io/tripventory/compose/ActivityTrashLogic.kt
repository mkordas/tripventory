package io.tripventory.compose

import kotlin.time.Instant

/** Pure helpers for the Trash page (TV-217), kept apart from Compose so they are testable on the JVM. */
internal object ActivityTrashLogic {
    private const val DAY_SECONDS = 86_400L

    /** Whole days until [purgeAfterIso]; a partly used day still counts, so the last day shows 1. `null` when the instant is unreadable. */
    fun daysLeft(purgeAfterIso: String, now: Instant): Int? {
        val purge = runCatching { Instant.parse(purgeAfterIso) }.getOrNull() ?: return null
        val seconds = (purge - now).inWholeSeconds
        return if (seconds <= 0) 0 else ((seconds + DAY_SECONDS - 1) / DAY_SECONDS).toInt()
    }

    /** The UTC calendar day of an ISO instant (`yyyy-MM-dd`), or `null` when it is not one. */
    fun deletedDay(deletedAtIso: String): String? = deletedAtIso.take(10).takeIf { it.length == 10 && it[4] == '-' && it[7] == '-' }

    fun typeKey(activityType: String): String = when (activityType) {
        "VISIT" -> UiTextTrash.TYPE_VISIT
        "FLIGHT" -> UiTextTrash.TYPE_FLIGHT
        "CAR_TRIP", "TRAIN_RIDE", "BUS_RIDE", "FERRY_RIDE", "HELICOPTER_RIDE", "OTHER_TRANSPORT", "TREKKING" -> UiTextTrash.TYPE_TRIP
        else -> UiTextTrash.TYPE_OTHER
    }

    /** 404 means the 30 days passed meanwhile; 409 carries the server's own overlap / stay-group explanation. */
    fun isExpired(error: Throwable): Boolean = (error as? ApiCallException)?.statusCode == 404
    fun conflictMessage(error: Throwable): String? = (error as? ApiCallException)?.takeIf { it.statusCode == 409 }?.message?.takeIf(String::isNotBlank)
}
