package io.tripventory.compose

import platform.Foundation.NSLocale

actual fun platformLanguageTag(): String =
    NSLocale.currentLocale.localeIdentifier.replace('_', '-') .ifBlank { "en" }

actual fun setPlatformUiLanguageTag(languageTag: String) = Unit
