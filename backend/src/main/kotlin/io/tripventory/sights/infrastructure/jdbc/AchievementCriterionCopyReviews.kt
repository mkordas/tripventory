package io.tripventory.sights.infrastructure.jdbc

import io.tripventory.sights.domain.AttractionAchievementKey
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

/**
 * Explicit editorial-only approvals, pinned to both exact UTF-8 text versions.
 * A review never permits a new rarity, point, or semantic criterion under an old key.
 * Retain approvals for installations upgrading across multiple catalogue versions.
 */
internal class AchievementCriterionCopyReviews private constructor(private val reviews: Set<Review>) {
    internal data class Review(
        val key: AttractionAchievementKey,
        val language: String,
        val before: String,
        val after: String,
    )

    fun permits(key: AttractionAchievementKey, language: String, before: String, after: String): Boolean {
        if (before == after) return true
        val goal = digest(after)
        val pending = ArrayDeque<String>().apply { add(digest(before)) }
        val visited = hashSetOf<String>()
        val edges = reviews.filter { it.key == key && it.language == language }.groupBy { it.before }
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            if (!visited.add(current)) continue
            if (current == goal) return true
            edges[current].orEmpty().forEach { pending.add(it.after) }
        }
        return false
    }

    companion object {
        private const val HEADER = "parent_uuid\tachievement_slug\tlanguage\tbefore_sha256\tafter_sha256\treason"
        private val hex = Regex("[0-9a-f]{64}")
        private val slug = Regex("[a-z0-9]+(-[a-z0-9]+)*")
        private val languages = setOf("en", "pl", "de", "es", "fr", "it", "pt")

        internal fun digest(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }

        fun load(): AchievementCriterionCopyReviews {
            val path = "catalogue/attraction-achievement-copy-reviews.tsv"
            val lines = requireNotNull(javaClass.classLoader.getResourceAsStream(path))
                .bufferedReader(StandardCharsets.UTF_8).use { it.readLines() }
            return parse(lines)
        }

        internal fun parse(lines: List<String>): AchievementCriterionCopyReviews {
            require(lines.firstOrNull() == HEADER)
            val reviews = hashSetOf<Review>()
            lines.drop(1).filter(String::isNotBlank).forEach { line ->
                val row = line.split('\t')
                require(row.size == 6 && row[1].matches(slug) && row[2] in languages &&
                    row[3].matches(hex) && row[4].matches(hex) && row[3] != row[4] && row[5].isNotBlank()) {
                    "Invalid achievement criterion copy review"
                }
                require(reviews.add(Review(AttractionAchievementKey(UUID.fromString(row[0]), row[1]),
                    row[2], row[3], row[4]))) { "Duplicate achievement criterion copy review" }
            }
            return AchievementCriterionCopyReviews(reviews)
        }
    }
}
