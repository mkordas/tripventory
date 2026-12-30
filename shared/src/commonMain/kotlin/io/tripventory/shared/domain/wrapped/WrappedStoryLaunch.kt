package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.StoryContext
import io.tripventory.shared.domain.motion.StoryContextKind

/** Typed contextual Wrapped/Motion launch. The client never sends figures; the server re-resolves [ref]. */
data class WrappedStoryLaunch(
    val kind: StoryContextKind,
    val ref: String? = null,
    val year: Int? = null,
    val from: String? = null,
    val to: String? = null,
    val origin: String? = null,
) {
    fun toContext(): StoryContext = StoryContext(kind, year = year, ref = ref)

    companion object {
        private val kindByQuery = StoryContextKind.entries.associateBy { it.name.lowercase() }
        private val originPattern = Regex("#[A-Za-z0-9_./?=&%-]{1,160}")
        private val dayPattern = Regex("\\d{4}-\\d{2}-\\d{2}")

        fun parseQuery(query: String): WrappedStoryLaunch? {
            val pairs = query.split('&').mapNotNull { part ->
                val key = part.substringBefore('=', "")
                val value = part.substringAfter('=', "")
                if (key.isEmpty()) null else key to value
            }
            // Duplicate or conflicting context fields must not silently switch a selected
            // story to a broader period. The server requires this same typed shape.
            val relevant = pairs.filter { it.first in setOf("story", "ref", "year", "from", "to", "origin") }
            if (relevant.map { it.first }.distinct().size != relevant.size) return null
            val params = relevant.toMap()
            val kind = params["story"]?.lowercase()?.let(kindByQuery::get) ?: return null
            if (kind == StoryContextKind.EDITORIAL_TOPIC) return null
            val ref = params["ref"]?.takeIf { MotionLimits.refPattern.matches(it) }
            val year = params["year"]?.toIntOrNull()?.takeIf { it in 1900..2200 }
            val from = params["from"]?.takeIf { dayPattern.matches(it) }
            val to = params["to"]?.takeIf { dayPattern.matches(it) }
            val origin = params["origin"]?.let { decode(it) }?.takeIf { originPattern.matches(it) }
            if (kind.needsYear != params.containsKey("year") || kind.needsYear != (year != null)) return null
            if (kind.needsRef != params.containsKey("ref") || kind.needsRef != (ref != null)) return null
            if (params.containsKey("from") || params.containsKey("to")) {
                if (kind != StoryContextKind.SELECTED_ACTIVITIES || from == null || to == null ||
                    WrappedRange.parse(from, to) == null || ref != periodRef(from, to)) return null
            }
            if (params.containsKey("origin") && origin == null) return null
            return WrappedStoryLaunch(kind, ref, year, from, to, origin)
        }

        fun toQuery(launch: WrappedStoryLaunch): String = buildString {
            append("story=").append(launch.kind.name.lowercase())
            launch.ref?.let { append("&ref=").append(it) }
            launch.year?.let { append("&year=").append(it) }
            launch.from?.let { append("&from=").append(it) }
            launch.to?.let { append("&to=").append(it) }
            launch.origin?.let { append("&origin=").append(encode(it)) }
        }

        fun periodRef(from: String, to: String): String = "${from}_$to"

        private fun encode(value: String): String = buildString(value.length) {
            value.forEach { c ->
                if (c.isLetterOrDigit() || c in "-._~") append(c)
                else append('%').append(c.code.toString(16).uppercase().padStart(2, '0'))
            }
        }

        private fun decode(value: String): String? = runCatching {
            val out = StringBuilder()
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == '%' && i + 2 < value.length) {
                    out.append(value.substring(i + 1, i + 3).toInt(16).toChar())
                    i += 3
                } else {
                    out.append(c)
                    i++
                }
            }
            out.toString()
        }.getOrNull()
    }
}
