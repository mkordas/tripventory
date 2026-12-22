package io.tripventory.common

import io.tripventory.shared.resources.Utf8Properties

/** Stable, client-visible error categories; [key] is the `code` field of the problem envelope. */
enum class ApiErrorCode(val key: String) {
    BAD_REQUEST("bad_request"),
    VALIDATION("validation"),
    MALFORMED("malformed"),
    UNAUTHORIZED("unauthorized"),
    NOT_FOUND("not_found"),
    METHOD_NOT_ALLOWED("method_not_allowed"),
    FORBIDDEN("forbidden"),
    PAYLOAD_TOO_LARGE("payload_too_large"),
    UNSUPPORTED_MEDIA_TYPE("unsupported_media_type"),
    TOO_MANY_REQUESTS("too_many_requests"),
    AI_PARSE_GLOBAL_LIMIT("ai_parse_global_limit"),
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

    /** First supported base language in `Accept-Language` preference order (`uk,pl;q=0.8` -> `pl`), else English. */
    fun languageOf(acceptLanguage: String?): String =
        acceptLanguage.orEmpty().split(',')
            .mapIndexedNotNull { index, range ->
                val base = range.substringBefore(';').trim().replace('_', '-').substringBefore('-').lowercase()
                val q = Regex(";\\s*q=([^;]+)", RegexOption.IGNORE_CASE).find(range)?.groupValues?.get(1)?.trim()
                val quality = if (q == null) 1.0 else q.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 && it <= 1.0 }
                if (quality == null || base !in SUPPORTED_LOCALES) null else Triple(base, quality, index)
            }
            .sortedWith(compareByDescending<Triple<String, Double, Int>> { it.second }.thenBy { it.third })
            .firstOrNull()?.first
            ?: "en"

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
