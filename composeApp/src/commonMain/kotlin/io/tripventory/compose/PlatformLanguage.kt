package io.tripventory.compose

/** Returns the device/browser language as a BCP-47 tag, for localized catalogue names and API response labels. */
expect fun platformLanguageTag(): String

/** Updates the host document language where the platform exposes one (currently Web/Wasm). */
expect fun setPlatformUiLanguageTag(languageTag: String)

/** Returns the device/browser IANA time zone identifier (for example, `Europe/Warsaw` or `UTC`). */
expect fun platformTimeZoneId(): String

/** The ISO civil date at an instant in an explicit IANA zone; null if the platform cannot resolve it. */
internal expect fun platformDateInZone(epochMillis: Long, zoneId: String): String?
