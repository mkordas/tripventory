package io.tripventory.compose.motion.scenes

import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactIds
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactProvenance
import io.tripventory.shared.domain.motion.MotionFactScope
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFactSource
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionScene
import io.tripventory.shared.domain.motion.MotionScript
import io.tripventory.shared.domain.motion.StoryContext
import io.tripventory.shared.domain.motion.StoryContextKind

/** Synthetic facts and scripts for previews and tests; never real user data. */
internal object MotionSceneFixtures {
    fun fact(key: String, value: MotionFactValue, labelKey: String? = "motion.fixture.label", precision: MotionFactPrecision? = null) = MotionFact(
        MotionFactIds.derive("fixture", key), MotionFactKind.COUNT, MotionFactScope(MotionFactScopeKind.LIFETIME),
        precision ?: if (value is MotionFactValue.Unknown) MotionFactPrecision.UNKNOWN else MotionFactPrecision.EXACT,
        value, "motion.method.fixture", MotionFactProvenance(MotionFactSource.SYNTHETIC, "synthetic-1"), labelKey,
    )

    fun snapshot(vararg facts: MotionFact, locale: String = "en") = MotionFactSnapshot(
        purpose = MotionPurpose.EDITORIAL_PUBLIC, locale = locale, privacy = MotionPrivacyPolicy(), facts = facts.toList(),
    )

    fun script(scenes: List<MotionScene>, format: MotionFormat = MotionFormat.STORY_9_16, locale: String = "en") = MotionScript(
        1, MotionPurpose.EDITORIAL_PUBLIC, format, locale, seed = 7,
        context = StoryContext(StoryContextKind.EDITORIAL_TOPIC, ref = "fixture"), privacy = MotionPrivacyPolicy(), scenes = scenes,
    )

    /** Fixed English strings for the fixture keys; unknown keys resolve to null. */
    val text = MotionSceneText { key, _ ->
        mapOf(
            "motion.fixture.hook" to "Your year in places",
            "motion.fixture.long" to "An extraordinarily long headline that keeps going well past any sensible length so it must shrink and then ellipsize " +
                "instead of leaving the safe area ".repeat(3),
            "motion.fixture.stat" to "You collected",
            "motion.fixture.label" to "countries",
            "motion.fixture.end" to "Start your own inventory",
        )[key]
    }
}
