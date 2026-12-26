package io.tripventory.explore.application

import io.tripventory.shared.resources.AttributedCatalogueText
import io.tripventory.shared.resources.CatalogueTranslationPack
import io.tripventory.shared.resources.CatalogueTranslationPolicy
import io.tripventory.shared.resources.CatalogueTranslationState
import io.tripventory.shared.resources.GoogleTranslateAttribution
import io.tripventory.shared.resources.TranslationMethod
import io.tripventory.shared.resources.Utf8Properties
import org.springframework.core.io.ClassPathResource
import java.security.MessageDigest

/** Only explicitly published fields enter the offline payload. Neither scores nor notes are translation inputs. */
internal object PublicScoreExplanations {
    private const val ROOT = "catalogue/public-rationale-i18n/scores/"
    private fun read(file: String) = ClassPathResource(ROOT + file).takeIf { it.exists() }
        ?.inputStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }

    private fun properties(name: String) = read("$name.properties")?.let(Utf8Properties::parseStrict).orEmpty()

    private val byKey by lazy {
        val locales = GoogleTranslateAttribution.SUPPORTED_LOCALES
        val parts = listOfNotNull(read("translation-state.tsv")) +
            generateSequence(2) { it + 1 }.map { read("translation-state.${it.toString().padStart(2, '0')}.tsv") }
                .takeWhile { it != null }.filterNotNull().toList()
        val pack = CatalogueTranslationPack(
            locales.associateWith(::properties),
            CatalogueTranslationState.parseTsv(*parts.toTypedArray()),
            read("translation-policy.json")?.let { CatalogueTranslationPolicy.parse(it) },
        )
        val polish = properties("editorial-pl")
        properties("editorial-en").mapValues { (key, source) ->
            resolve(key, source, polish[key], pack)
        }
    }

    fun forSubject(subjectId: String) = byKey["explanation.${subjectId.replace(':', '.')}"].orEmpty()

    internal fun resolve(
        key: String,
        source: String,
        polish: String?,
        pack: CatalogueTranslationPack,
    ): Map<String, AttributedCatalogueText> = buildMap {
        if (source.isBlank()) return@buildMap
        put("en", AttributedCatalogueText(source, "en"))
        for (locale in GoogleTranslateAttribution.SUPPORTED_LOCALES) {
            if (locale == "en") continue
            val state = pack.state[key to locale]
            if (locale == "pl" && !polish.isNullOrBlank() && state?.method != TranslationMethod.HUMAN) {
                put(locale, AttributedCatalogueText(polish, locale, method = TranslationMethod.AGENT))
                continue
            }
            val row = state ?: continue
            val text = pack.lookup(key, locale) ?: continue
            if (text.isFallbackFor(locale)) continue
            if (text.isGoogleTranslated) {
                val context = pack.policy?.context ?: continue
                if (row.sourceSha256 != digest(source) || row.targetSha256 != digest(text.text) ||
                    pack.locales["en"]?.get(key) != source) continue
                // Match catalogue_i18n.cache_id including the publisher's JSON separators.
                val identity = """["google-v3-general-nmt-en-plain-v1", "$context", "$locale", "${row.sourceSha256}"]"""
                if (row.cacheId != digest(identity)) continue
            }
            put(locale, text)
        }
    }

    private fun digest(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
