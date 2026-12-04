package io.tripventory.compose

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => (typeof navigator !== 'undefined' && navigator.language ? navigator.language : 'en')")
private external fun browserLanguageTag(): String

actual fun platformLanguageTag(): String = browserLanguageTag().replace('_', '-')

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("(tag) => { if (typeof document !== 'undefined') document.documentElement.lang = tag; }")
private external fun setBrowserDocumentLanguage(tag: String)

actual fun setPlatformUiLanguageTag(languageTag: String) = setBrowserDocumentLanguage(languageTag)
