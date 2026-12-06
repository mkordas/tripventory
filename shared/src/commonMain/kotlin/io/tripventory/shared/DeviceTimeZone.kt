package io.tripventory.shared

import kotlinx.datetime.TimeZone

/** IANA id of the device's current time zone, for local times the user types in (for example road trip hours). */
object DeviceTimeZone {
    fun id(): String = normalize(TimeZone.currentSystemDefault().id)

    /** Some platforms report UTC as "Z", "UT" or a zero offset; the server only knows tz database ids, so those become "UTC". */
    internal fun normalize(id: String): String = when (id) {
        "Z", "UT", "UTC+00:00", "GMT+00:00", "+00:00", "UTC0", "GMT0" -> "UTC"
        else -> id
    }
}
