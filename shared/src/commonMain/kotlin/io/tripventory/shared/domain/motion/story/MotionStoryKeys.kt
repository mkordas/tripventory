package io.tripventory.shared.domain.motion.story

import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.StoryContextKind

/** The text keys a personal story can use. The planner writes them and saved projects accept nothing else (TV-513). */
internal object MotionStoryKeys {
    const val HOOK_NO_DATA = "motion.story.hook.noData"
    const val HOOK_YEAR = "motion.story.hook.year"
    const val HOOK_LIFETIME = "motion.story.hook.lifetime"
    const val HOOK_SELECTION = "motion.story.hook.selection"
    const val END = "motion.story.end"
    const val END_EMPTY = "motion.story.endEmpty"

    private const val FACT_PREFIX = "motion.fact."
    private val metricPattern = Regex("[a-z][A-Za-z0-9_]*")

    /** Opening and closing keys that are true for a saved story of this kind. */
    fun framing(context: StoryContextKind, hasFacts: Boolean): Set<String> = when {
        !hasFacts -> setOf(HOOK_NO_DATA, END_EMPTY)
        context == StoryContextKind.YEAR -> setOf(HOOK_YEAR, END)
        context == StoryContextKind.LIFETIME -> setOf(HOOK_LIFETIME, END)
        else -> setOf(HOOK_SELECTION, END)
    }

    fun metricOf(fact: MotionFact): String? =
        fact.labelKey?.takeIf { it.startsWith(FACT_PREFIX) }?.removePrefix(FACT_PREFIX)?.takeIf { metricPattern.matches(it) }

    fun headline(scope: MotionFactScopeKind, metric: String): String {
        val word = when (scope) {
            MotionFactScopeKind.YEAR -> "year"
            MotionFactScopeKind.LIFETIME -> "lifetime"
            MotionFactScopeKind.CURRENT -> "current"
        }
        return "motion.story.$word.$metric"
    }

    /** Every heading that describes [fact]. */
    fun describing(fact: MotionFact): List<String> =
        listOfNotNull(fact.labelKey, metricOf(fact)?.let { headline(fact.scope.kind, it) })
}
