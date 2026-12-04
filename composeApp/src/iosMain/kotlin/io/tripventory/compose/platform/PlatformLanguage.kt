package io.tripventory.compose

import platform.Foundation.NSUserDefaults

actual fun platformLanguageTag(): String =
    (NSUserDefaults.standardUserDefaults.stringArrayForKey("AppleLanguages")?.firstOrNull() as? String)
        ?.replace('_', '-')
        ?.ifBlank { "en" }
        ?: "en"

actual fun setPlatformUiLanguageTag(languageTag: String) = Unit
