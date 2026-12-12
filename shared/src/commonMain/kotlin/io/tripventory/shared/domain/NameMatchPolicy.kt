package io.tripventory.shared.domain

/** TV-394: outcome of comparing a profile first name with booking passenger names. */
enum class NameMatchVerdict { MATCH, OTHER_NAME, NO_NAME }

/**
 * TV-394: deterministic, case- and accent-insensitive whole-word comparison of a profile first name with
 * passenger names. Pure: no storage, logging, API or identity decisions; TV-354 integrates it after profile.
 */
object NameMatchPolicy {
    private val foldGroups: List<Pair<String, String>> = listOf(
        "àáâãäåāăą" to "a", "çćĉċč" to "c", "ďđ" to "d", "èéêëēĕėęě" to "e", "ĝğġģ" to "g", "ĥħ" to "h",
        "ìíîïĩīĭįı" to "i", "ĵ" to "j", "ķ" to "k", "ĺļľŀł" to "l", "ñńņň" to "n", "òóôõöøōŏő" to "o",
        "ŕŗř" to "r", "śŝşš" to "s", "ţťŧ" to "t", "ùúûüũūŭůűų" to "u", "ŵ" to "w", "ýŷÿ" to "y", "źżž" to "z",
        "æ" to "ae", "œ" to "oe", "ß" to "ss", "ð" to "d", "þ" to "th", "ə" to "e",
    )
    private val folded: Map<Char, String> = buildMap {
        for ((chars, replacement) in foldGroups) for (c in chars) put(c, replacement)
    }

    /**
     * Lowercased, accent-folded words. Any non-letter separates words (so "Jean-Luc" is two words).
     * Combining marks and invisible format characters (soft hyphen, zero-width, BOM) are dropped
     * rather than splitting the word.
     */
    private fun isDroppedMark(c: Char): Boolean =
        c in '̀'..'ͯ' || c in '᪰'..'᫿' || c in '᷀'..'᷿' ||
            c in '⃐'..'⃿' || c in '︠'..'︯' ||
            c == '­' || c in '​'..'‍' || c == '﻿'

    private fun words(text: String): List<String> {
        val out = ArrayList<String>()
        val current = StringBuilder()
        for (c in text.lowercase()) {
            when {
                isDroppedMark(c) -> Unit
                c.isLetter() -> current.append(folded[c] ?: c.toString())
                current.isNotEmpty() -> {
                    out.add(current.toString())
                    current.clear()
                }
            }
        }
        if (current.isNotEmpty()) out.add(current.toString())
        return out
    }

    private fun containsSequence(words: List<String>, wanted: List<String>): Boolean {
        if (wanted.size > words.size) return false
        return (0..words.size - wanted.size).any { start ->
            wanted.indices.all { words[start + it] == wanted[it] }
        }
    }

    /**
     * [MATCH] when any passenger name contains the first name as whole words; [OTHER_NAME] when passenger names
     * are present but none matches; [NO_NAME] when either side has no usable name.
     */
    fun verdict(firstName: String?, passengerNames: Collection<String?>): NameMatchVerdict {
        val wanted = firstName?.let { words(it) }.orEmpty()
        if (wanted.isEmpty()) return NameMatchVerdict.NO_NAME
        val passengers = passengerNames.mapNotNull { name -> name?.let { words(it) }?.takeIf { it.isNotEmpty() } }
        if (passengers.isEmpty()) return NameMatchVerdict.NO_NAME
        return if (passengers.any { containsSequence(it, wanted) }) NameMatchVerdict.MATCH else NameMatchVerdict.OTHER_NAME
    }
}
