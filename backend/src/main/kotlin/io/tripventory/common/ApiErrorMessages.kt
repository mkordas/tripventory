package io.tripventory.common

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.resources.Utf8Properties

/** Stable, client-visible error categories; [key] is the `code` field of the problem envelope. */
enum class ApiErrorCode(val key: String) {
    BAD_REQUEST("bad_request"),
    VALIDATION("validation"),
    MALFORMED("malformed"),
    UNAUTHORIZED("unauthorized"),
    NOT_FOUND("not_found"),
    METHOD_NOT_ALLOWED("method_not_allowed"),
    CONFLICT("conflict"),
    UNAVAILABLE("unavailable"),
    UNEXPECTED("unexpected")
}

/**
 * Localized user-facing text for [ApiErrorCode]s, read from `catalogue/errors-i18n/<lang>.properties`
 * (7 locales). The language comes from the request's `Accept-Language`; anything unsupported falls back to English.
 */
object ApiErrorMessages {
    val SUPPORTED_LOCALES = listOf("en", "pl", "de", "es", "fr", "it", "pt")

    private val byLanguage: Map<String, Map<String, String>> by lazy {
        SUPPORTED_LOCALES.associateWith { lang ->
            val path = "catalogue/errors-i18n/$lang.properties"
            val text = ApiErrorMessages::class.java.classLoader.getResourceAsStream(path)
                ?.use { String(it.readBytes(), Charsets.UTF_8) }
                ?: error("Missing error message catalogue $path")
            Utf8Properties.parseStrict(text)
        }
    }

    fun languageOf(acceptLanguage: String?): String =
        LanguagePreferences.fromAcceptLanguage(acceptLanguage).baseTag.takeIf { it in SUPPORTED_LOCALES } ?: "en"

    fun message(code: ApiErrorCode, acceptLanguage: String?): String {
        val key = "error.${code.key}"
        return byLanguage[languageOf(acceptLanguage)]?.get(key)
            ?: byLanguage.getValue("en")[key]
            ?: error("Missing English error message $key")
    }

    /** Keys missing or extra per locale compared to English; empty when the catalogue is complete. */
    fun catalogueErrors(): List<String> {
        val expected = ApiErrorCode.entries.map { "error.${it.key}" }.toSet()
        return SUPPORTED_LOCALES.flatMap { lang ->
            val keys = byLanguage.getValue(lang).keys
            (expected - keys).map { "$lang: missing $it" } + (keys - expected).map { "$lang: unknown $it" }
        }
    }
}
