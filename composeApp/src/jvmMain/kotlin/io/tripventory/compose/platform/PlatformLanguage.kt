package io.tripventory.compose

actual fun platformLanguageTag(): String = java.util.Locale.getDefault().toLanguageTag()

actual fun setPlatformUiLanguageTag(languageTag: String) = Unit

actual fun platformTimeZoneId(): String = java.time.ZoneId.systemDefault().id

internal actual fun platformDateInZone(epochMillis: Long, zoneId: String): String? =
    runCatching { java.time.Instant.ofEpochMilli(epochMillis).atZone(java.time.ZoneId.of(zoneId)).toLocalDate().toString() }.getOrNull()
