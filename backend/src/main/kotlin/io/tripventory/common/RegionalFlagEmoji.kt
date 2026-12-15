package io.tripventory.common

/** Regional-indicator pair for a catalogue ISO alpha-2 code; never infer a country from its name. */
internal fun regionalFlagEmoji(alpha2: String?): String? {
    val code = alpha2?.trim()?.uppercase() ?: return null
    if (code.length != 2 || code.any { it !in 'A'..'Z' }) return null
    return buildString {
        code.forEach { appendCodePoint(0x1F1E6 + (it - 'A')) }
    }
}
