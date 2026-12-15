package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.compose.resources.readBundledResourceBytesSyncOrNull
import io.tripventory.shared.resources.Utf8Properties

/** UI languages shipped with the app. Names are intentionally shown in their native language. */
data class UiLanguage(
    val code: String,
    val tag: String,
    val nativeName: String,
    val isRtl: Boolean = false
)

object UiLanguages {
    val supported: List<UiLanguage> = listOf(
        UiLanguage("en", "en", "English"),
        UiLanguage("pl", "pl", "Polski"),
        UiLanguage("de", "de", "Deutsch"),
        UiLanguage("es", "es", "Español"),
        UiLanguage("fr", "fr", "Français"),
        UiLanguage("it", "it", "Italiano"),
        UiLanguage("pt", "pt", "Português")
    )

    fun fromTag(tag: String): UiLanguage {
        val normalized = tag.trim().replace('_', '-').lowercase()
        val language = normalized.substringBefore('-')
        return supported.firstOrNull { it.code == language } ?: supported.first()
    }

    fun fromCode(code: String, systemTag: String): UiLanguage =
        if (code == SYSTEM) fromTag(systemTag) else supported.firstOrNull { it.code == code } ?: fromTag(systemTag)

    /** Keeps regional tags for supported languages and avoids mismatched OS languages on fallback. */
    fun supportedTagOrEnglish(tag: String): String {
        val normalized = tag.trim().replace('_', '-')
        val languageCode = normalized.substringBefore('-').lowercase()
        return if (supported.any { it.code == languageCode }) normalized else supported.first().tag
    }

    const val SYSTEM = "system"
}


/**
 * Complete, offline UI copy packs loaded from UTF-8 `.properties` files under
 * `composeResources/files/i18n/<lang>.properties`.
 *
 * The application deliberately does not rely on a remote translation service:
 * every shipped screen remains usable when offline, while Web/Wasm fetches only
 * the active locale (plus English fallback) instead of compiling all 7 languages
 * into Kotlin bytecode.
 */
class UiStrings(val language: UiLanguage) {
    fun text(key: String, vararg args: Any?): String {
        val template = packFor(language.code)[key] ?: packFor(DEFAULT_LANGUAGE_CODE)[key] ?: key
        return args.foldIndexed(template) { index, result, value ->
            result.replace("{$index}", value?.toString() ?: "")
        }
    }

    /** Raw locale entries, without the English fallback (used by localization contract tests). */
    internal fun ownTranslations(): Map<String, String> = packFor(language.code).toMap()

    fun shortMonthName(month: Int): String = when (month) {
        1 -> text(UiTextWorld.MONTH_SHORT_1)
        2 -> text(UiTextWorld.MONTH_SHORT_2)
        3 -> text(UiTextWorld.MONTH_SHORT_3)
        4 -> text(UiTextWorld.MONTH_SHORT_4)
        5 -> text(UiTextWorld.MONTH_SHORT_5)
        6 -> text(UiTextWorld.MONTH_SHORT_6)
        7 -> text(UiTextWorld.MONTH_SHORT_7)
        8 -> text(UiTextWorld.MONTH_SHORT_8)
        9 -> text(UiTextWorld.MONTH_SHORT_9)
        10 -> text(UiTextWorld.MONTH_SHORT_10)
        11 -> text(UiTextWorld.MONTH_SHORT_11)
        12 -> text(UiTextWorld.MONTH_SHORT_12)
        else -> month.toString()
    }

    /** The full month name, for places with room (a tile value); the chart keeps the short one. */
    fun monthName(month: Int): String = if (month in 1..12) text("month.long.$month") else month.toString()

    fun decimal(value: Double, decimals: Int = 1): String {
        val safeDecimals = decimals.coerceIn(0, 3)
        val scale = when (safeDecimals) { 0 -> 1L; 1 -> 10L; 2 -> 100L; else -> 1000L }
        val scaled = kotlin.math.round(value * scale.toDouble()).toLong()
        val sign = if (scaled < 0L) "-" else ""
        val absScaled = kotlin.math.abs(scaled)
        val whole = grouped(absScaled / scale)
        if (safeDecimals == 0) return sign + whole
        val fraction = (absScaled % scale).toString().padStart(safeDecimals, '0')
        return "$sign$whole${if (language.code == "en") '.' else ','}$fraction"
    }

    /** A whole number with thousands separators for the display language (12,345 / 12.345 / 12 345). */
    fun integer(value: Long): String = (if (value < 0) "-" else "") + grouped(kotlin.math.abs(value))

    private fun grouped(value: Long): String {
        val digits = value.toString()
        if (digits.length <= 3) return digits
        val separator = when (language.code) { "en" -> ','; "de", "es", "it" -> '.'; else -> '\u00A0' }
        return digits.reversed().chunked(3).joinToString(separator.toString()).reversed()
    }

    /** Formats a stored ISO date for display. Inputs and API payloads remain ISO-8601. */
    fun date(isoDate: String): String {
        val parts = dateParts(isoDate) ?: return isoDate
        val (year, month, day) = parts
        val dd = day.toString().padStart(2, '0')
        val mm = month.toString().padStart(2, '0')
        return when (language.code) {
            "en" -> "${ENGLISH_MONTHS[month - 1]} $day, $year"
            "de", "pl" -> "$dd.$mm.$year"
            else -> "$dd/$mm/$year"
        }
    }

    /** Keeps the event's local clock time and zone, changing only the human-readable date order. */
    fun dateTime(isoLocalDateTime: String): String {
        if ('T' !in isoLocalDateTime) return date(isoLocalDateTime)
        val datePart = isoLocalDateTime.substringBefore('T')
        val timePart = isoLocalDateTime.substringAfter('T').take(5)
        return if (timePart.length == 5) "${date(datePart)} · $timePart" else isoLocalDateTime
    }

    private fun dateParts(value: String): List<Int>? {
        val parts = value.substringBefore('T').take(10).split('-').mapNotNull { it.toIntOrNull() }
        if (parts.size != 3) return null
        val (year, month, day) = parts
        if (year !in 1..9999 || month !in 1..12 || day !in 1..31) return null
        return parts
    }

    companion object {
        private const val DEFAULT_LANGUAGE_CODE = "en"
        private val ENGLISH_MONTHS = listOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
        )

        private val loadedPacks: MutableMap<String, Map<String, String>> = linkedMapOf()

        fun isLoaded(language: UiLanguage): Boolean = isLoaded(language.code)

        fun isLoaded(code: String): Boolean = code in loadedPacks

        suspend fun ensureLoaded(language: UiLanguage) {
            ensureLoaded(language.code)
        }

        suspend fun ensureLoaded(code: String) {
            if (code !in loadedPacks) {
                loadedPacks[code] = parsePack(readBundledResourceBytes(resourcePath(code)))
            }
            if (code != DEFAULT_LANGUAGE_CODE && DEFAULT_LANGUAGE_CODE !in loadedPacks) {
                loadedPacks[DEFAULT_LANGUAGE_CODE] = parsePack(readBundledResourceBytes(resourcePath(DEFAULT_LANGUAGE_CODE)))
            }
        }

        private fun packFor(code: String): Map<String, String> {
            loadedPacks[code]?.let { return it }
            val bytes = readBundledResourceBytesSyncOrNull(resourcePath(code)) ?: return emptyMap()
            return parsePack(bytes).also { loadedPacks[code] = it }
        }

        private fun resourcePath(code: String): String = "files/i18n/$code.properties"

        private fun parsePack(bytes: ByteArray): Map<String, String> =
            Utf8Properties.parseStrict(bytes.decodeToString())

        val requiredKeys: Set<String>
            get() = packFor(DEFAULT_LANGUAGE_CODE).keys

        fun csvIssue(strings: UiStrings, issue: io.tripventory.shared.api.CsvImportIssueDto): String = when (issue.code) {
            "DUPLICATE_IN_FILE" -> {
                val ref = issue.relatedRowNumbers.firstOrNull()?.toString()
                    ?: issue.message.substringAfterLast(' ').trimEnd('.')
                strings.text(UiTextAviation.CSV_DUPLICATE, ref)
            }
            "TIMELINE_OVERLAP" -> when {
                issue.relatedRowNumbers.isNotEmpty() && issue.relatedActivityId != null ->
                    strings.text(UiTextAviation.CSV_OVERLAP_ROWS_AND_TIMELINE, issue.relatedRowNumbers.joinToString(", "))
                issue.relatedRowNumbers.isNotEmpty() ->
                    strings.text(UiTextAviation.CSV_OVERLAP_ROWS, issue.relatedRowNumbers.joinToString(", "))
                else -> strings.text(UiTextAviation.CSV_OVERLAP)
            }
            else -> csvIssue(strings, issue.code, issue.message)
        }

        fun csvIssue(strings: UiStrings, code: String, fallbackMessage: String): String = when (code) {
            "MISSING_FLIGHT_NUMBER" -> strings.text(UiTextAviation.CSV_MISSING_FLIGHT)
            "INVALID_ORIGIN" -> strings.text(UiTextAviation.CSV_INVALID_ORIGIN)
            "INVALID_DESTINATION" -> strings.text(UiTextAviation.CSV_INVALID_DESTINATION)
            "UNKNOWN_ORIGIN" -> strings.text(UiTextAviation.CSV_UNKNOWN_ORIGIN)
            "UNKNOWN_DESTINATION" -> strings.text(UiTextAviation.CSV_UNKNOWN_DESTINATION)
            "INVALID_ROUTE_TIME" -> strings.text(UiTextAviation.CSV_INVALID_ROUTE_TIME)
            "INVALID_DEPARTURE_TIME" -> strings.text(UiTextAviation.CSV_INVALID_DEPARTURE)
            "INVALID_ARRIVAL_TIME" -> strings.text(UiTextAviation.CSV_INVALID_ARRIVAL)
            "DUPLICATE_IN_FILE" -> strings.text(UiTextAviation.CSV_DUPLICATE, fallbackMessage.substringAfterLast(' ').trimEnd('.'))
            "ALREADY_IMPORTED" -> strings.text(UiTextAviation.CSV_ALREADY_IMPORTED)
            "AMBIGUOUS_EXISTING_FLIGHT" -> strings.text(UiTextAviation.CSV_AMBIGUOUS)
            "TIMELINE_OVERLAP" -> strings.text(UiTextAviation.CSV_OVERLAP)
            "IMPLAUSIBLE_DURATION" -> strings.text(UiTextImportCleanup.IMPLAUSIBLE_DURATION)
            "CANCELED_FLIGHT" -> strings.text(UiTextImportCleanup.CANCELED_FLIGHT)
            "INVALID_DATE" -> strings.text(UiTextImportCleanup.INVALID_DATE)
            "INVALID_FLIGHT_NUMBER" -> strings.text(UiTextImportCleanup.INVALID_FLIGHT_NUMBER)
            "FUTURE_FLIGHT_WITHOUT_TIME" -> strings.text(UiTextImportCleanup.FUTURE_DATE_ONLY)
            "TIMES_NOT_USED_DATE_ONLY" -> strings.text(UiTextImportCleanup.TIMES_NOT_USED_DATE_ONLY)
            "ORIGIN_AIRPORT_NOT_VALID_ON_DATE" -> strings.text(UiTextCsvLayouts.ORIGIN_NOT_VALID_ON_DATE)
            "DESTINATION_AIRPORT_NOT_VALID_ON_DATE" -> strings.text(UiTextCsvLayouts.DESTINATION_NOT_VALID_ON_DATE)
            else -> fallbackMessage.ifBlank { strings.text(UiText.GENERIC_ERROR) }
        }
    }
}

val LocalUiStrings = staticCompositionLocalOf { UiStrings(UiLanguages.supported.first()) }

@Composable
fun uiText(key: String, vararg args: Any?): String = LocalUiStrings.current.text(key, *args)
