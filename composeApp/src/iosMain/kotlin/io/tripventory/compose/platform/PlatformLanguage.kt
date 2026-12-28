package io.tripventory.compose

import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import platform.Foundation.NSTimeZone
import platform.Foundation.NSLocale
import platform.Foundation.preferredLanguages
import platform.Foundation.localTimeZone

actual fun platformLanguageTag(): String =
    (NSLocale.preferredLanguages.firstOrNull() as? String)
        ?.replace('_', '-')
        ?.ifBlank { "en" }
        ?: "en"

actual fun setPlatformUiLanguageTag(languageTag: String) = Unit

actual fun platformTimeZoneId(): String = NSTimeZone.localTimeZone.name.ifBlank { "UTC" }

internal actual fun platformDateInZone(epochMillis: Long, zoneId: String): String? =
    runCatching { Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(TimeZone.of(zoneId)).date.toString() }.getOrNull()
