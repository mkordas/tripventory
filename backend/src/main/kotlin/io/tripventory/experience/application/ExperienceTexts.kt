package io.tripventory.experience.application

import io.tripventory.shared.resources.Utf8Properties

/**
 * Description, tip and viewpoint of a sight, keyed `experience.<field>.<place-key>`.
 *
 * English and Polish are editorial (`experience-editorial`); the other locales only ever come from the
 * translation queue (`experience-i18n`) and fall back to English until it has published them.
 */
class ExperienceTexts(private val editorial: Map<String, Map<String, String>>, private val translated: Map<String, Map<String, String>>) {
    fun of(placeKey: String, field: String, languageTag: String): String? {
        val key = key(placeKey, field)
        val locale = languageTag.substringBefore('-').substringBefore('_').lowercase()
        return editorial[locale]?.get(key) ?: translated[locale]?.get(key) ?: editorial["en"]?.get(key)
    }

    val editorialKeys: Set<String> get() = editorial["en"].orEmpty().keys

    companion object {
        /** Numbered directories, so no file can outgrow the shard size limit. */
        private const val MAX_SHARDS = 99

        fun key(placeKey: String, field: String): String =
            "experience.$field.${placeKey.removePrefix("curated:").replace(':', '-')}"

        fun load(read: (String) -> String?): ExperienceTexts {
            val editorial = LinkedHashMap<String, MutableMap<String, String>>()
            val translated = LinkedHashMap<String, MutableMap<String, String>>()
            fun merge(into: LinkedHashMap<String, MutableMap<String, String>>, locale: String, text: String) {
                require(text.toByteArray(Charsets.UTF_8).size <= ExperienceCatalogue.MAX_SHARD_BYTES) {
                    "Experience text shard exceeds 512 KB"
                }
                into.getOrPut(locale) { HashMap() }.putAll(Utf8Properties.parseStrict(text))
            }
            for (number in 1..MAX_SHARDS) {
                val shard = "text-${number.toString().padStart(2, '0')}"
                val english = read("catalogue/experience-editorial/$shard/en.properties") ?: break
                merge(editorial, "en", english)
                read("catalogue/experience-editorial/$shard/pl.properties")?.let { merge(editorial, "pl", it) }
                for (locale in listOf("de", "es", "fr", "it", "pt")) {
                    read("catalogue/experience-i18n/$shard/$locale.properties")?.let { merge(translated, locale, it) }
                }
            }
            require(editorial["pl"]?.keys.orEmpty() == editorial["en"]?.keys.orEmpty()) {
                "Every editorial text needs both English and Polish"
            }
            require(editorial.values.all { locale -> locale.values.all { it.isNotBlank() && it.codePointCount(0, it.length) <= ExperienceCatalogue.MAX_TEXT_CODE_POINTS } }) {
                "Editorial texts must be non-blank and at most ${ExperienceCatalogue.MAX_TEXT_CODE_POINTS} characters"
            }
            return ExperienceTexts(editorial, translated)
        }
    }
}
