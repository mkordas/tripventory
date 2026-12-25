package io.tripventory.compose.countryprofile

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import io.tripventory.compose.resources.*
import org.jetbrains.compose.resources.Font

private const val fallbackPunctuation = "!?·"

private fun Char.isNativeLetter(): Boolean = isLetter() &&
    code !in 0x0041..0x02FF && code !in 0x1E00..0x1EFF &&
    code !in 0x2C60..0x2C7F && code !in 0xA720..0xA7FF && code !in 0xAB30..0xAB6F

private fun Char.isCombiningMark(): Boolean = category in setOf(
    CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK,
)

/** Use an exact static-corpus subset only when every native character is covered.
 * Unknown future server text remains intact and uses the platform fallback.
 */
internal fun countryNativeFontGroup(mapKey: String, text: String): String? {
    if (text.none { it.isNativeLetter() }) return null
    if (text.indices.any { i -> text[i] in fallbackPunctuation && text.getOrNull(i + 1)?.isCombiningMark() == true }) return null
    val isCjk = text.any {
        it.code in 0x3040..0x30FF || it.code in 0x3400..0x9FFF ||
            it.code in 0xAC00..0xD7AF || it.code in 0x1100..0x11FF
    }
    fun covers(group: String): Boolean {
        val coverage = countryNativeFontCoverage[group] ?: return false
        return text.all { it in coverage || it in fallbackPunctuation }
    }
    if (isCjk) {
        // Han glyph forms differ by language; never substitute an unrelated
        // CJK font simply because it has the same Unicode codepoint.
        val preferred = when {
            mapKey == "JPN" || text.any { it.code in 0x3040..0x30FF } -> "cjk_jp"
            mapKey in setOf("KOR", "PRK") || text.any { it.code in 0xAC00..0xD7AF || it.code in 0x1100..0x11FF } -> "cjk_kr"
            mapKey == "TWN" -> "cjk_tc"
            mapKey in setOf("HKG", "MAC") -> "cjk_hk"
            mapKey in setOf("CHN", "SGP") -> "cjk_sc"
            else -> null
        }
        return preferred?.takeIf(::covers)
    }
    return countryNativeFontCoverage.keys.firstOrNull { !it.startsWith("cjk_") && covers(it) }
}

/** Half-open UTF-16 ranges for covered text. Only unsupported common punctuation
 * splits a run; combining marks remain with their native base.
 */
internal fun countryNativeFontRuns(group: String, text: String): List<IntRange> {
    val coverage = countryNativeFontCoverage[group] ?: return emptyList()
    val result = mutableListOf<IntRange>()
    var start = -1
    text.forEachIndexed { index, char ->
        if (char in coverage) {
            if (start < 0) start = index
        } else if (start >= 0) {
            result += start until index
            start = -1
        }
    }
    if (start >= 0) result += start until text.length
    return result
}

/** Resolves only the active script's small bundled resource in country UI.
 * Nothing is added to the global theme or loaded at application startup.
 */
@Composable
internal fun countryNativeText(mapKey: String, text: String): AnnotatedString {
    val group = countryNativeFontGroup(mapKey, text) ?: return AnnotatedString(text)
    val resource = when (group) {
        "arabic" -> Res.font.cp_native_arabic
        "armenian" -> Res.font.cp_native_armenian
        "bengali" -> Res.font.cp_native_bengali
        "cjk_hk" -> Res.font.cp_native_cjk_hk
        "cjk_jp" -> Res.font.cp_native_cjk_jp
        "cjk_kr" -> Res.font.cp_native_cjk_kr
        "cjk_sc" -> Res.font.cp_native_cjk_sc
        "cjk_tc" -> Res.font.cp_native_cjk_tc
        "devanagari" -> Res.font.cp_native_devanagari
        "ethiopic" -> Res.font.cp_native_ethiopic
        "georgian" -> Res.font.cp_native_georgian
        "greek_cyrillic" -> Res.font.cp_native_greek_cyrillic
        "hebrew" -> Res.font.cp_native_hebrew
        "khmer" -> Res.font.cp_native_khmer
        "lao" -> Res.font.cp_native_lao
        "myanmar" -> Res.font.cp_native_myanmar
        "sinhala" -> Res.font.cp_native_sinhala
        "thaana" -> Res.font.cp_native_thaana
        "thai" -> Res.font.cp_native_thai
        "tibetan" -> Res.font.cp_native_tibetan
        else -> return AnnotatedString(text)
    }
    val family = FontFamily(Font(resource))
    return buildAnnotatedString {
        append(text)
        countryNativeFontRuns(group, text).forEach { range ->
            addStyle(SpanStyle(fontFamily = family), range.first, range.last + 1)
        }
    }
}
