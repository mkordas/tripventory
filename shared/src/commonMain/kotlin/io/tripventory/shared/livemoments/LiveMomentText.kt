package io.tripventory.shared.livemoments

/**
 * Renders deterministic Live Moments text from the seven locale packs.
 *
 * The caller supplies parsed properties so this formatter stays pure Kotlin Multiplatform.
 */
object LiveMomentText {
    val LOCALES = listOf("en", "pl", "de", "es", "fr", "it", "pt")

    private val PLACEHOLDER = Regex("\\{[A-Za-z]+}")

    fun renderMoment(
        kind: LiveMomentKind,
        values: LiveMomentTextValues,
        templatesByLocale: Map<String, Map<String, String>>,
        locale: String,
    ): String? {
        // A confirmed new-country moment cannot have an impossible ordinal.
        if (kind == LiveMomentKind.NEW_COUNTRY) {
            val ordinal = values.ordinal ?: return null
            val denominator = values.denominator ?: return null
            if (ordinal <= 0 || ordinal > denominator) return null
        }
        val resolvedLocale = resolveLocale(locale)
        val templates = templatesByLocale[resolvedLocale] ?: return null
        val key = if (kind == LiveMomentKind.COLLECTION_MILESTONE && values.count == null) {
            "live.completed"
        } else "live.${kind.name}"
        val text = substitute(templates[key], values, resolvedLocale) ?: return null
        return values.displayName?.takeIf(String::isNotBlank)?.let { displayName -> "$displayName · $text" } ?: text
    }

    fun renderDigest(
        count: Int,
        displayName: String,
        templatesByLocale: Map<String, Map<String, String>>,
        locale: String,
    ): String? {
        if (count < 0) return null
        val resolvedLocale = resolveLocale(locale)
        val templates = templatesByLocale[resolvedLocale] ?: return null
        val category = when {
            count == 1 || (resolvedLocale == "fr" && count == 0) -> "one"
            resolvedLocale == "pl" && count % 10 in 2..4 && count % 100 !in 12..14 -> "few"
            resolvedLocale == "pl" -> "many"
            else -> "other"
        }
        return substitute(
            digestForm(templates["live.digest"], category),
            LiveMomentTextValues(displayName = displayName, count = count),
            resolvedLocale,
        )
    }

    fun renderGeneric(
        templatesByLocale: Map<String, Map<String, String>>,
        locale: String,
    ): String? {
        val resolvedLocale = resolveLocale(locale)
        val templates = templatesByLocale[resolvedLocale] ?: return null
        return templates["live.generic"]
    }

    private fun substitute(
        template: String?,
        values: LiveMomentTextValues,
        locale: String,
    ): String? {
        if (template == null) return null
        val replacements = mutableMapOf<String, String>()
        values.displayName?.takeIf(String::isNotBlank)?.let { replacements["name"] = it }
        values.placeName?.takeIf(String::isNotBlank)?.let { replacements["place"] = it }
        values.localTime?.takeIf(String::isNotBlank)?.let { replacements["time"] = it }
        values.ordinal?.let { replacements["ordinal"] = number(it, locale) }
        values.denominator?.let { replacements["denominator"] = number(it, locale) }
        values.count?.takeIf { it >= 0 }?.let { replacements["count"] = number(it, locale) }
        var missing = false
        val text = PLACEHOLDER.replace(template) { match ->
            replacements[match.value.drop(1).dropLast(1)] ?: run {
                missing = true
                ""
            }
        }
        return text.takeUnless { missing }
    }

    private fun digestForm(rawTemplate: String?, category: String): String? {
        if (rawTemplate == null) return null
        val forms = rawTemplate.split('|').mapNotNull { form ->
            val formCategory = form.substringBefore('=')
            val template = form.substringAfter('=')
            if (formCategory.isEmpty() || template.isEmpty()) null else formCategory to template
        }.toMap()
        return forms[category] ?: forms["other"]
    }

    private fun resolveLocale(locale: String): String {
        val language = locale.trim().lowercase().substringBefore('-')
        return LOCALES.firstOrNull { it == language } ?: "en"
    }

    private fun number(value: Int, locale: String): String {
        val group = when (locale) {
            "en" -> ","
            "pl" -> 160.toChar().toString()
            "fr" -> 8239.toChar().toString()
            else -> "."
        }
        val whole = kotlin.math.abs(value.toLong()).toString()
        val grouped = if (whole.length <= 4 && (locale == "es" || locale == "pl")) {
            whole
        } else {
            whole.reversed().chunked(3).joinToString(group).reversed()
        }
        return (if (value < 0) "-" else "") + grouped
    }
}

data class LiveMomentTextValues(
    val displayName: String? = null,
    val placeName: String? = null,
    val localTime: String? = null,
    val ordinal: Int? = null,
    val denominator: Int? = null,
    val count: Int? = null,
)
