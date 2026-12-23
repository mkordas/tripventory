package io.tripventory.shared.resources

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Provenance of a resolved catalogue string across the seven shipped locales (TV-1163).
 *
 * Only [GOOGLE] represents unaltered machine-translated output from Cloud Translation API.
 * Human, editorial, agent-authored, legacy and source copy must never be attributed to Google.
 */
@Serializable
enum class TranslationMethod {
    SOURCE,
    HUMAN,
    AGENT,
    LEGACY,
    GOOGLE
}

/**
 * A resolved catalogue string carrying its actual display locale and machine-translation state.
 *
 * Follows `docs/i18n/CATALOGUE_TRANSLATION.md` and Google Cloud Translation attribution/markup rules.
 */
@Serializable
data class AttributedCatalogueText(
    val text: String,
    val locale: String,
    val sourceLocale: String = GoogleTranslateAttribution.SOURCE_LOCALE,
    val method: TranslationMethod = TranslationMethod.SOURCE
) {
    /** True iff this text is an automatic Google translation requiring adjacent badge attribution. */
    val isGoogleTranslated: Boolean
        get() = method == TranslationMethod.GOOGLE

    /** True when the resolved locale differs from [requestedLocale] (authored-source fallback). */
    fun isFallbackFor(requestedLocale: String): Boolean =
        normalizeCatalogueLocale(locale) != normalizeCatalogueLocale(requestedLocale)

    /**
     * BCP-47 language tag for indexable HTML output.
     *
     * Unaltered Google translations use `<target>-x-mtfrom-<source>` (for example `de-x-mtfrom-en`),
     * falling back to `und` when either language code is unknown. Human and source copy use the plain locale tag.
     */
    fun htmlLangTag(): String {
        val target = normalizeCatalogueLocale(locale).ifBlank { "und" }
        if (!isGoogleTranslated) return target
        val source = normalizeCatalogueLocale(sourceLocale).ifBlank { "und" }
        return "$target-x-mtfrom-$source"
    }

    /**
     * Renders an indexable HTML element carrying the required `lang` attribute and HTML-escaped text.
     * Allowed [tag] values are `span`, `div`, and `p`.
     */
    fun toIndexableHtml(tag: String = "span"): String {
        require(tag in ALLOWED_HTML_TAGS) { "Unsupported HTML tag: $tag" }
        return """<$tag lang="${htmlLangTag()}">${escapeHtml(text)}</$tag>"""
    }

    /**
     * Enforces surface attribution capability.
     *
     * For unsupported surfaces (`supportsAttribution = false`), a [GOOGLE] translation must never
     * be rendered without attribution; it falls back to [authoredSourceText] as [TranslationMethod.SOURCE].
     */
    fun forSurface(supportsAttribution: Boolean, authoredSourceText: String?): AttributedCatalogueText {
        if (!isGoogleTranslated || supportsAttribution) return this
        val fallback = authoredSourceText?.takeIf { it.isNotBlank() } ?: ""
        return AttributedCatalogueText(
            text = fallback,
            locale = normalizeCatalogueLocale(sourceLocale).ifBlank { GoogleTranslateAttribution.SOURCE_LOCALE },
            sourceLocale = normalizeCatalogueLocale(sourceLocale).ifBlank { GoogleTranslateAttribution.SOURCE_LOCALE },
            method = TranslationMethod.SOURCE
        )
    }

    companion object {
        private val ALLOWED_HTML_TAGS = setOf("span", "div", "p")

        private fun escapeHtml(raw: String): String = buildString(raw.length) {
            for (ch in raw) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&#39;")
                    else -> append(ch)
                }
            }
        }
    }
}

/**
 * Per-unit policy matching `translation-policy.json` from TV-1079 / `CATALOGUE_TRANSLATION.md`.
 *
 * A policy flag records that every consumer of a unit has passed attribution review; it never renders
 * a badge by itself. When [attributionReady] is false, automatic [TranslationMethod.GOOGLE] rows are withheld.
 */
@Serializable
data class CatalogueTranslationPolicy(
    val context: String,
    val editorial: List<String> = listOf(GoogleTranslateAttribution.SOURCE_LOCALE),
    @SerialName("public_prefixes")
    val publicPrefixes: List<String> = emptyList(),
    @SerialName("attribution_ready")
    val attributionReady: Boolean = false
) {
    /** True iff [key] in [locale] is eligible to serve a [TranslationMethod.GOOGLE] translation. */
    fun allowsGoogle(key: String, locale: String): Boolean {
        if (!attributionReady) return false
        val normalized = normalizeCatalogueLocale(locale)
        if (normalized == GoogleTranslateAttribution.SOURCE_LOCALE) return false
        if (normalized !in GoogleTranslateAttribution.SUPPORTED_LOCALES) return false
        if (normalized in editorial.map(::normalizeCatalogueLocale)) return false
        return publicPrefixes.any { key.startsWith(it) }
    }

    /** True iff [key] in [locale] falls under a machine-eligible prefix (even if [attributionReady] is false). */
    fun isMachineScope(key: String, locale: String): Boolean {
        val normalized = normalizeCatalogueLocale(locale)
        if (normalized == GoogleTranslateAttribution.SOURCE_LOCALE) return false
        if (normalized !in GoogleTranslateAttribution.SUPPORTED_LOCALES) return false
        if (normalized in editorial.map(::normalizeCatalogueLocale)) return false
        return publicPrefixes.any { key.startsWith(it) }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = false }

        /** Parses `translation-policy.json`; fails closed (`null`) on malformed or invalid policy data. */
        fun parse(raw: String): CatalogueTranslationPolicy? = runCatching {
            val policy = json.decodeFromString(serializer(), raw)
            if (policy.context.isBlank() || GoogleTranslateAttribution.SOURCE_LOCALE !in policy.editorial || policy.publicPrefixes.isEmpty()) {
                null
            } else {
                policy
            }
        }.getOrNull()
    }
}

/** One provenance row parsed from `translation-state.tsv` (or its split parts). */
data class TranslationStateRow(
    val key: String,
    val locale: String,
    val sourceSha256: String,
    val method: TranslationMethod,
    val checkedOn: String,
    val targetSha256: String = "",
    val cacheId: String = ""
)

/** Parser for TV-1079 `translation-state.tsv` files (pure KMP, offline). */
object CatalogueTranslationState {
    fun parseTsv(vararg parts: String): Map<Pair<String, String>, TranslationStateRow> {
        val rows = LinkedHashMap<Pair<String, String>, TranslationStateRow>()
        for (raw in parts) {
            val lines = raw.removePrefix("\uFEFF").lineSequence()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .toList()
            if (lines.isEmpty()) continue
            val header = lines.first().split('\t').map { it.trim() }
            val keyIdx = header.indexOf("key")
            val localeIdx = header.indexOf("locale")
            val sourceShaIdx = header.indexOf("source_sha256")
            val methodIdx = header.indexOf("method")
            val checkedOnIdx = header.indexOf("checked_on")
            val targetShaIdx = header.indexOf("target_sha256")
            val cacheIdIdx = header.indexOf("cache_id")
            if (keyIdx < 0 || localeIdx < 0 || methodIdx < 0) continue

            for (line in lines.drop(1)) {
                val cols = line.split('\t')
                val key = cols.getOrNull(keyIdx)?.trim().orEmpty()
                val locale = normalizeCatalogueLocale(cols.getOrNull(localeIdx).orEmpty())
                val methodRaw = cols.getOrNull(methodIdx)?.trim()?.uppercase().orEmpty()
                if (key.isEmpty() || locale.isEmpty()) continue
                val method = TranslationMethod.entries.firstOrNull { it.name == methodRaw } ?: continue
                rows[key to locale] = TranslationStateRow(
                    key = key,
                    locale = locale,
                    sourceSha256 = cols.getOrNull(sourceShaIdx)?.trim().orEmpty(),
                    method = method,
                    checkedOn = cols.getOrNull(checkedOnIdx)?.trim().orEmpty(),
                    targetSha256 = cols.getOrNull(targetShaIdx)?.trim().orEmpty(),
                    cacheId = cols.getOrNull(cacheIdIdx)?.trim().orEmpty()
                )
            }
        }
        return rows
    }
}

/**
 * Offline seven-locale catalogue pack with per-key provenance and fail-closed attribution enforcement.
 *
 * Never makes network or provider requests. Missing translations, missing provenance on machine-scoped
 * keys, `attribution_ready = false`, or unsupported surfaces all fall back to the authored source copy.
 */
data class CatalogueTranslationPack(
    val locales: Map<String, Map<String, String>>,
    val state: Map<Pair<String, String>, TranslationStateRow> = emptyMap(),
    val policy: CatalogueTranslationPolicy? = null,
    val sourceLocale: String = GoogleTranslateAttribution.SOURCE_LOCALE
) {
    fun lookup(
        key: String,
        requestedLocale: String,
        supportsAttribution: Boolean = true
    ): AttributedCatalogueText? {
        val baseSourceLocale = normalizeCatalogueLocale(sourceLocale).ifBlank { GoogleTranslateAttribution.SOURCE_LOCALE }
        val sourceText = locales[baseSourceLocale]?.get(key)?.takeIf { it.isNotBlank() }
        val normalized = normalizeCatalogueLocale(requestedLocale).ifBlank { baseSourceLocale }

        if (normalized == baseSourceLocale) {
            return sourceText?.let {
                AttributedCatalogueText(
                    text = it,
                    locale = baseSourceLocale,
                    sourceLocale = baseSourceLocale,
                    method = TranslationMethod.SOURCE
                )
            }
        }

        val targetText = locales[normalized]?.get(key)?.takeIf { it.isNotBlank() }
        if (targetText == null) {
            return sourceText?.let {
                AttributedCatalogueText(
                    text = it,
                    locale = baseSourceLocale,
                    sourceLocale = baseSourceLocale,
                    method = TranslationMethod.SOURCE
                )
            }
        }

        val stateRow = state[key to normalized]
        return when (stateRow?.method) {
            TranslationMethod.GOOGLE -> {
                if (supportsAttribution && policy?.allowsGoogle(key, normalized) == true) {
                    AttributedCatalogueText(
                        text = targetText,
                        locale = normalized,
                        sourceLocale = baseSourceLocale,
                        method = TranslationMethod.GOOGLE
                    )
                } else {
                    sourceText?.let {
                        AttributedCatalogueText(
                            text = it,
                            locale = baseSourceLocale,
                            sourceLocale = baseSourceLocale,
                            method = TranslationMethod.SOURCE
                        )
                    }
                }
            }
            TranslationMethod.HUMAN, TranslationMethod.AGENT, TranslationMethod.LEGACY, TranslationMethod.SOURCE -> {
                AttributedCatalogueText(
                    text = targetText,
                    locale = normalized,
                    sourceLocale = baseSourceLocale,
                    method = stateRow.method
                )
            }
            null -> {
                // Fail closed when provenance is missing for a key in a machine-translation scope.
                if (policy?.isMachineScope(key, normalized) == true) {
                    sourceText?.let {
                        AttributedCatalogueText(
                            text = it,
                            locale = baseSourceLocale,
                            sourceLocale = baseSourceLocale,
                            method = TranslationMethod.SOURCE
                        )
                    }
                } else {
                    AttributedCatalogueText(
                        text = targetText,
                        locale = normalized,
                        sourceLocale = baseSourceLocale,
                        method = TranslationMethod.LEGACY
                    )
                }
            }
        }
    }

    /**
     * Deterministic canonical fingerprint covering text, locale, provenance method, and policy readiness.
     * Any change in translated copy or `GOOGLE` attribution state changes this fingerprint so snapshot ETags invalidate.
     */
    fun canonicalFingerprint(): String {
        val canonical = buildString {
            append("ready=").append(policy?.attributionReady ?: false).append('\n')
            append("ctx=").append(policy?.context.orEmpty()).append('\n')
            for (loc in locales.keys.sorted()) {
                val map = locales[loc].orEmpty()
                for (key in map.keys.sorted()) {
                    val value = map.getValue(key)
                    val method = state[key to loc]?.method?.name ?: "UNTRACKED"
                    append(loc).append('\u001f')
                        .append(key).append('\u001f')
                        .append(method).append('\u001f')
                        .append(value.length).append(':').append(value).append('\n')
                }
            }
        }
        return fnv1a64Hex(canonical)
    }

    companion object {
        private fun fnv1a64Hex(input: String): String {
            var hash = 0xcbf29ce484222325UL.toLong()
            val prime = 0x100000001b3L
            for (b in input.encodeToByteArray()) {
                hash = hash xor (b.toLong() and 0xffL)
                hash *= prime
            }
            return hash.toULong().toString(16).padStart(16, '0')
        }
    }
}

/** Canonical links and constants required by Google Cloud Translation attribution guidelines. */
object GoogleTranslateAttribution {
    const val SOURCE_LOCALE = "en"
    const val GOOGLE_TRANSLATE_URL = "https://translate.google.com"
    const val CLOUD_TRANSLATION_URL = "https://cloud.google.com/translate"
    const val OFFICIAL_DISCLAIMER_EN =
        "THIS SERVICE MAY CONTAIN TRANSLATIONS POWERED BY GOOGLE. GOOGLE DISCLAIMS ALL WARRANTIES RELATED TO THE TRANSLATIONS, EXPRESS OR IMPLIED, INCLUDING ANY WARRANTIES OF ACCURACY, RELIABILITY, AND ANY IMPLIED WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT."

    val SUPPORTED_LOCALES = listOf("en", "pl", "de", "es", "fr", "it", "pt")
}

internal fun normalizeCatalogueLocale(tag: String): String =
    tag.trim().replace('_', '-').lowercase().substringBefore('-')
