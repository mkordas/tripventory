package io.tripventory.shared.marginalia

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.floor

/**
 * Renders a [MarginFact] into a sentence in the user's locale and distance unit (`TV-383`). Templates and the weekday/month
 * names come from the seven `composeResources/files/catalogue/marginalia-i18n/<locale>.properties` files (`marginalia.<id>[.<variant>]`, `marginalia.weekday.N`,
 * `marginalia.month.N`). Distances render with their unit, so templates use `{km}` and never hard-code "km".
 */
object MarginaliaFormatter {
    const val KM_PER_MILE = 1.609344
    val LOCALES = listOf("en", "pl", "de", "es", "fr", "it", "pt")

    /** The sentence, or null when the template is missing or a placeholder has no value (never a half-filled sentence). */
    fun render(fact: MarginFact, templates: Map<String, String>, locale: String, unit: DistanceUnit = DistanceUnit.KILOMETERS): String? {
        val template = templates[fact.templateKey] ?: return null
        var missing = false
        // One pass over the template: a value that itself contains "{x}" is never re-scanned.
        val text = PLACEHOLDER.replace(template) { match ->
            val value = fact.values[match.value.drop(1).dropLast(1)]
            (value?.let { format(it, templates, locale, unit) }) ?: run { missing = true; "" }
        }
        return text.takeUnless { missing }
    }

    /** The one-line caveat shown with the evidence (`marginalia.note.<key>` with `{used}` and `{total}`). */
    fun renderNote(note: MarginNote, templates: Map<String, String>): String? =
        templates["marginalia.note.${note.key}"]?.replace("{used}", note.used.toString())?.replace("{total}", note.total.toString())

    private val PLACEHOLDER = Regex("\\{[A-Za-z]+}")

    private fun format(value: MarginValue, templates: Map<String, String>, locale: String, unit: DistanceUnit): String? = when (value) {
        is MarginValue.Number -> number(value.value, value.decimals, locale)
        is MarginValue.Distance -> when (unit) {
            DistanceUnit.KILOMETERS -> number(floor(value.km * 10 + 0.5) / 10, if (value.km < 100) 1 else 0, locale) + " km"
            DistanceUnit.MILES -> (value.km / KM_PER_MILE).let { number(floor(it * 10 + 0.5) / 10, if (it < 100) 1 else 0, locale) + " mi" }
        }
        is MarginValue.Meters -> number(value.value.toDouble(), 0, locale) + " m"
        is MarginValue.Text -> value.value
        is MarginValue.Weekday -> templates["marginalia.weekday.${value.isoDay}"]
        is MarginValue.Date -> templates["marginalia.month.${value.value.monthNumber}"]?.let { "${value.value.dayOfMonth} $it ${value.value.year}" }
    }

    /** Locale digit grouping and decimal mark (years are passed as text and never grouped). */
    internal fun number(x: Double, decimals: Int, locale: String): String {
        val (group, mark) = when (locale) {
            "en" -> "," to "."
            "pl" -> " " to ","
            "fr" -> " " to ","
            "de", "es", "it", "pt" -> "." to ","
            else -> "," to "."
        }
        val scaled = floor(abs(x) * 10.0.pow(decimals) + 0.5).toLong()
        val divisor = 10.0.pow(decimals).toLong()
        val whole = (scaled / divisor).toString()
        // Spanish and Polish group only from five digits.
        val grouped = if (whole.length <= 4 && (locale == "es" || locale == "pl")) whole
        else whole.reversed().chunked(3).joinToString(group).reversed()
        val fraction = if (decimals == 0) "" else mark + (scaled % divisor).toString().padStart(decimals, '0')
        return (if (x < 0) "-" else "") + grouped + fraction
    }
}
