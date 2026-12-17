package io.tripventory.shared.domain.motion.story

import io.tripventory.shared.domain.motion.MotionError
import io.tripventory.shared.domain.motion.MotionFactProvenance
import io.tripventory.shared.domain.motion.MotionFactScope
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionScript
import io.tripventory.shared.domain.motion.StoryContext

/** Target length of a planned story; frames are exact totals at the fixed 30 fps. */
enum class StoryDuration(val totalFrames: Int, val maxBeats: Int, val hookFrames: Int, val endFrames: Int) {
    SHORT_15S(450, 3, 45, 60),
    STANDARD_30S(900, 6, 60, 90),
}

/**
 * Input of the deterministic story planner (TV-510).
 *
 * @property explorerRankEnabled Explorer Rank beats are skipped unless the owner flag is on (OD-14).
 * @property importDeltaFactIds ids of facts the TV-255 before/after import attribution vouches for. In an
 * `IMPORT_RESULT` story only these and current-state facts qualify; empty means current state only.
 * @property recentlyShownMetrics metric names (the segment after `motion.fact.`) shown in earlier stories; they are
 * demoted, never removed, so a small history still yields a story.
 */
data class StoryPlanRequest(
    val snapshot: MotionFactSnapshot,
    val context: StoryContext,
    val seed: Long,
    val duration: StoryDuration = StoryDuration.SHORT_15S,
    val format: MotionFormat = MotionFormat.STORY_9_16,
    val explorerRankEnabled: Boolean = false,
    val importDeltaFactIds: Set<String> = emptySet(),
    val recentlyShownMetrics: Set<String> = emptySet(),
    /** Explicit preview choices take precedence, but never bypass eligibility or privacy. */
    val preferredMetrics: Set<String> = emptySet(),
)

/** Stable, explainable codes; the preview may show them under "why this beat". */
enum class StoryReason {
    BASE_SALIENCE, MAGNITUDE, MILESTONE_ROUND, SET_COMPLETE, SET_HALFWAY, SCOPE_MATCH, APPROXIMATE, RECENTLY_SHOWN, USER_PREFERENCE,
}

enum class StorySkipReason {
    UNKNOWN_VALUE,
    ZERO_VALUE,
    SCOPE_MISMATCH,
    UNPROVEN_AWARD_DATE,
    EXPLORER_RANK_DISABLED,
    IMPORT_WITHOUT_DELTA,
    UNSUPPORTED_KEY,
    DIVERSITY_CAP,
    OVER_BUDGET,
}

data class StorySkip(val factId: String, val reason: StorySkipReason)

data class StoryBeat(
    val sceneId: String,
    val metric: String,
    val scope: MotionFactScope,
    val factIds: List<String>,
    val score: Int,
    val reasons: List<StoryReason>,
    val frames: Int,
    val provenance: List<MotionFactProvenance>,
)

data class StoryPlan(
    val script: MotionScript,
    val beats: List<StoryBeat>,
    val skipped: List<StorySkip>,
    /** True when no beat qualified: the script is a truthful "nothing to show yet" story. */
    val fallback: Boolean,
)

sealed class StoryPlanResult {
    data class Planned(val plan: StoryPlan) : StoryPlanResult()
    data class Rejected(val errors: List<MotionError>) : StoryPlanResult()
}
