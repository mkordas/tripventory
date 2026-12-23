package io.tripventory.compose

import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceReliability
import io.tripventory.shared.api.FactorPolarity
import io.tripventory.shared.api.FactorSeverity
import io.tripventory.shared.api.VisitTimeOfDay

/** Localization keys for Place Experience Intelligence (`experience.*` in every locale pack). */
object UiTextExperience {
    const val TITLE = "experience.title"
    const val EXPANDED = "experience.expanded"
    const val COLLAPSED = "experience.collapsed"
    const val CALENDAR_COUNTS = "experience.calendar_counts"
    const val CALENDAR_EMPTY = "experience.calendar_empty"
    const val SEASON_CHART = "experience.season_chart"
    const val SEASON_UNRATED = "experience.season_unrated"
    const val CURRENT_MONTH = "experience.current_month"
    const val DAYPART_CHART = "experience.daypart_chart"
    const val LOCAL_NOTES = "experience.local_notes"
    const val SEVERITY_PREFIX = "experience.severity_prefix"
    const val PERSONAL_FIT_EMPTY = "experience.personal_fit_empty"
    const val SCORE_INTRINSIC = "experience.score_intrinsic"
    const val SCORE_REALISTIC = "experience.score_realistic"
    const val SCORE_REALITY_SPLIT = "experience.score_reality_split"
    const val SCORE_FRICTION_NOTE = "experience.score_friction_note"

    const val BEST_MONTHS = "experience.best_months"
    const val AVOID_MONTHS = "experience.avoid_months"
    const val BEST_TIME = "experience.best_time"
    const val DURATION = "experience.duration"
    const val DURATION_MINUTES = "experience.duration_minutes"
    const val DURATION_HOURS = "experience.duration_hours"
    const val DURATION_HOURS_RANGE = "experience.duration_hours_range"
    const val DURATION_MINUTES_RANGE = "experience.duration_minutes_range"
    const val DURATION_MIXED_RANGE = "experience.duration_mixed_range"
    const val RELIABILITY_LABEL = "experience.reliability_label"
    const val BEST_VIEWPOINT = "experience.best_viewpoint"
    const val PRO_TIP = "experience.pro_tip"
    const val KEY_FACTORS = "experience.key_factors"
    const val SHOW_ALL_FACTORS = "experience.show_all_factors"
    const val SHOW_FEWER_FACTORS = "experience.show_fewer_factors"
    const val SOURCES_SHOW = "experience.sources_show"
    const val SOURCES_HIDE = "experience.sources_hide"
    const val VERIFIED_ON = "experience.verified_on"

    const val OPTIMIZER = "experience.optimizer"
    const val PERSONAL_FIT = "experience.personal_fit"
    const val WOW_CALENDAR = "experience.wow_calendar"
    const val UNVISITED_ONLY = "experience.unvisited_only"
    const val CALENDAR_RETRY = "experience.calendar_retry"
    const val CALENDAR_LOADING = "experience.calendar_loading"
    const val CALENDAR_MORE = "experience.calendar_more"
    const val CALENDAR_COVERAGE = "experience.calendar_coverage"
    const val PERSONAL_SCORE = "experience.personal_score"
    const val OLDEST_VERIFIED_ON = "experience.oldest_verified_on"
    const val VARIANTS = "experience.variants"
    const val VARIANT_OVERVIEW = "experience.variant.overview"
    const val FACT_YES = "experience.fact.yes"
    const val FACT_NO = "experience.fact.no"
    const val FACT_PARTIAL = "experience.fact.partial"
    const val FACT_UNKNOWN = "experience.fact.unknown"
    const val FACT_ABSENT = "experience.fact.absent"
    const val FACT_NOT_APPLICABLE = "experience.fact.not_applicable"

    const val AVAILABLE_TIME = "experience.available_time"
    const val ADMISSION_BUDGET = "experience.admission_budget"
    const val CURRENCY_CODE = "experience.currency_code"

    const val TIMING_ASSISTANT_TITLE = "experience.timing_assistant.title"
    const val TIMING_ASSISTANT_BEST_OVERLAP = "experience.timing_assistant.best_overlap"
    const val TIMING_ASSISTANT_AVOID = "experience.timing_assistant.avoid"
    const val TIMING_ASSISTANT_MIXED = "experience.timing_assistant.mixed"
    const val TIMING_ASSISTANT_PEAK = "experience.timing_assistant.peak"
    const val TIMING_ASSISTANT_UNKNOWN_COUNT = "experience.timing_assistant.unknown_count"
    const val TIMING_ASSISTANT_MONTH_ALL = "experience.timing_assistant.month_all"

    fun constraintKey(value: io.tripventory.shared.experience.ConstraintFit): String = "experience.constraint.${value.name.lowercase()}"
    fun timingKey(value: io.tripventory.shared.experience.SeasonTimingVerdict): String = "experience.timing.${value.name.lowercase()}"
    fun compactInterestKey(value: io.tripventory.shared.experience.TravelerInterestPreset): String = "experience.interest_short.${value.name.lowercase()}"
    fun interestKey(value: io.tripventory.shared.experience.TravelerInterestPreset): String = "experience.interest.${value.name.lowercase()}"
    fun variantKey(value: io.tripventory.shared.api.ExperienceVariantKind): String = "experience.variant.${value.name.lowercase()}"
    fun variantLabelKey(value: io.tripventory.shared.api.ExperienceVariantLabel): String = "experience.variant_label.${value.name.lowercase()}"
    fun measureKey(value: io.tripventory.shared.api.ExperienceMeasureUnit): String = "experience.measure.${value.name.lowercase()}"

    fun timeOfDayKey(value: VisitTimeOfDay): String = "experience.time.${value.name.lowercase()}"
    fun reliabilityKey(value: ExperienceReliability): String = "experience.reliability.${value.name.lowercase()}"
    fun detourKey(value: DetourWorthiness): String = "experience.detour.${value.name.lowercase()}"
    fun polarityKey(value: FactorPolarity): String = "experience.polarity.${value.name.lowercase()}"
    fun severityKey(value: FactorSeverity): String = "experience.severity.${value.name.lowercase()}"
    fun factorKey(code: ExperienceFactorCode): String = "experience.factor.${code.name.lowercase()}"
}
