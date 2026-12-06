package io.tripventory.shared

import kotlinx.datetime.TimeZone

/** IANA id of the device's current time zone, for local times the user types in (for example road trip hours). */
object DeviceTimeZone {
    fun id(): String = TimeZone.currentSystemDefault().id
}
