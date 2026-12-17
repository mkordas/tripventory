package io.tripventory.sights.infrastructure.jdbc

import io.tripventory.sights.domain.AttractionAchievementKey
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class AchievementCriterionCopyReviewsTest {
    @Test
    fun `copy reviews are bound to exact versions language and stable achievement key`() {
        val key = AttractionAchievementKey(UUID.randomUUID(), "summit")
        val first = "Clmb to the summit."
        val second = "Climb to the summit."
        val third = "Climb to the summit!"
        fun review(before: String, after: String) = listOf(key.parentGeoEntityId.toString(), key.slug, "en",
            AchievementCriterionCopyReviews.digest(before), AchievementCriterionCopyReviews.digest(after),
            "Reviewed typo correction only").joinToString("\t")
        val reviews = AchievementCriterionCopyReviews.parse(listOf(
            "parent_uuid\tachievement_slug\tlanguage\tbefore_sha256\tafter_sha256\treason",
            review(first, second), review(second, third)
        ))
        assertTrue(reviews.permits(key, "en", first, third))
        assertTrue(reviews.permits(key, "pl", first, first))
        assertFalse(reviews.permits(key, "en", third, first))
        assertFalse(reviews.permits(key, "en", first, "Look at the mountain."))
        assertFalse(reviews.permits(key, "pl", first, third))
        assertFalse(reviews.permits(key.copy(slug = "base-camp"), "en", first, third))
    }
}
