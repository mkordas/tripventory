package io.tripventory.compose

import platform.Foundation.NSTimeZone
import platform.Foundation.NSUserDefaults
import platform.Foundation.localTimeZone

actual fun platformLanguageTag(): String =
    (NSUserDefaults.standardUserDefaults.stringArrayForKey("AppleLanguages")?.firstOrNull() as? String)
        ?.replace('_', '-')
        ?.ifBlank { "en" }
        ?: "en"

actual fun setPlatformUiLanguageTag(languageTag: String) = Unit

actual fun platformTimeZoneId(): String = NSTimeZone.localTimeZone.name.ifBlank { "UTC" }

