package io.tripventory.compose

import platform.Foundation.NSLocale

actual fun platformLanguageTag(): String =
    (NSLocale.preferredLanguages.firstOrNull() as? String)?.replace('_', '-') ?: "en"

actual fun setPlatformUiLanguageTag(languageTag: String) = Unit
