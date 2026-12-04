package io.tripventory.geography.api

/** Normalized BCP-47 preference used for geo-name lookup; the source language is matched first. */
data class LanguagePreferences(val exactTag: String, val baseTag: String) {
    companion object {
        fun fromAcceptLanguage(header: String?): LanguagePreferences {
            val preferred = header.orEmpty().split(',')
                .mapNotNull { item ->
                    val tag = item.substringBefore(';').trim().replace('_', '-')
                    val qualityText = Regex(";\\s*q=([^;]+)", RegexOption.IGNORE_CASE)
                        .find(item)?.groupValues?.getOrNull(1)
                    val quality = qualityText?.toDoubleOrNull() ?: if (qualityText == null) 1.0 else return@mapNotNull null
                    if (!quality.isFinite() || quality <= 0.0 || quality > 1.0) return@mapNotNull null
                    tag.takeIf { it.matches(Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*")) }
                        ?.let { it.lowercase() to quality }
                }
                .maxByOrNull { it.second }
                ?.first
                ?: "en"
            return LanguagePreferences(preferred, preferred.substringBefore('-'))
        }
    }
}
