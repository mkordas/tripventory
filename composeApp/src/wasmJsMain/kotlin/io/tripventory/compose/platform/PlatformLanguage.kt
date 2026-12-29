package io.tripventory.compose

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => (typeof navigator !== 'undefined' && navigator.language ? navigator.language : 'en')")
private external fun browserLanguageTag(): String

actual fun platformLanguageTag(): String = browserLanguageTag().replace('_', '-')

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("(tag) => { if (typeof document !== 'undefined') document.documentElement.lang = tag; }")
private external fun setBrowserDocumentLanguage(tag: String)

actual fun setPlatformUiLanguageTag(languageTag: String) = setBrowserDocumentLanguage(languageTag)

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => { try { return Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC'; } catch (e) { return 'UTC'; } }")
private external fun browserTimeZoneId(): String

actual fun platformTimeZoneId(): String = browserTimeZoneId().ifBlank { "UTC" }

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(millis, zone) => {
    try {
        const parts = new Intl.DateTimeFormat('en-CA', {
            timeZone: zone, calendar: 'iso8601', numberingSystem: 'latn',
            year: 'numeric', month: '2-digit', day: '2-digit'
        }).formatToParts(new Date(millis));
        const get = type => parts.find(part => part.type === type).value;
        return get('year').padStart(4, '0') + '-' + get('month') + '-' + get('day');
    } catch (e) { return ''; }
}""")
private external fun browserDateInZone(epochMillis: Double, zoneId: String): String

internal actual fun platformDateInZone(epochMillis: Long, zoneId: String): String? =
    browserDateInZone(epochMillis.toDouble(), zoneId).takeIf { it.isNotBlank() }
