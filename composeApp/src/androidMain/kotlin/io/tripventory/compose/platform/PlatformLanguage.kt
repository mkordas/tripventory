package io.tripventory.compose

actual fun platformLanguageTag(): String = java.util.Locale.getDefault().toLanguageTag()

actual fun setPlatformUiLanguageTag(languageTag: String) = Unit

actual fun platformTimeZoneId(): String = java.time.ZoneId.systemDefault().id

