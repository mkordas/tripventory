package io.tripventory.compose

import io.tripventory.shared.api.DiscoveryPromptDto
import io.tripventory.shared.domain.intelligence.DiscoveryPromptKind

/** Presentation rules for Discovery Inbox prompts (TV-256, Tier C: questions, never facts). */
object DiscoveryPromptLogic {
    fun kindOf(prompt: DiscoveryPromptDto): DiscoveryPromptKind? = DiscoveryPromptKind.entries.firstOrNull { it.name == prompt.kind }

    /** Only connection prompts can be answered in place, through the existing stay override. */
    fun canAnswerStay(prompt: DiscoveryPromptDto): Boolean =
        kindOf(prompt) == DiscoveryPromptKind.BORDERLINE_LAYOVER || kindOf(prompt) == DiscoveryPromptKind.DATE_ONLY_LAYOVER

    /** "7 h 20 min" / "2 d 3 h" style, language neutral. */
    fun duration(minutes: Int): String {
        if (minutes >= 1_440) {
            val days = minutes / 1_440
            val hoursLeft = minutes % 1_440 / 60
            return if (hoursLeft == 0) "$days d" else "$days d $hoursLeft h"
        }
        val hours = minutes / 60
        val rest = minutes % 60
        return if (rest == 0) "$hours h" else "$hours h $rest min"
    }

    fun message(strings: UiStrings, prompt: DiscoveryPromptDto): String {
        val args = prompt.args
        fun arg(i: Int) = args.getOrElse(i) { "?" }
        return when (kindOf(prompt)) {
            DiscoveryPromptKind.BORDERLINE_LAYOVER ->
                strings.text(UiTextDiscovery.BORDERLINE_LAYOVER, arg(0), duration(arg(1).toIntOrNull() ?: 0))
            DiscoveryPromptKind.DATE_ONLY_LAYOVER -> strings.text(UiTextDiscovery.DATE_ONLY_LAYOVER, arg(0), arg(1))
            DiscoveryPromptKind.OPEN_JAW_GAP -> strings.text(UiTextDiscovery.OPEN_JAW_GAP, arg(0), arg(1), arg(2))
            DiscoveryPromptKind.NEARBY_WONDER -> strings.text(UiTextDiscovery.NEARBY_WONDER, arg(0), arg(1), arg(2), duration(arg(3).toIntOrNull() ?: 0))
            null -> ""
        }
    }

    /** Only a sight prompt (which carries the sight's id) can register a visit. */
    fun canRegisterVisit(prompt: DiscoveryPromptDto): Boolean =
        kindOf(prompt) == DiscoveryPromptKind.NEARBY_WONDER && prompt.sightId != null

    /** "You could have arrived around 11:33 on ...": the earliest realistic arrival, shown as a hint next to the editable date. */
    fun visitHint(strings: UiStrings, prompt: DiscoveryPromptDto): String? {
        val date = prompt.suggestedDate ?: return null
        val drive = duration(prompt.driveMinutes ?: return null)
        val time = prompt.suggestedTime
        return if (time != null) strings.text(UiTextDiscovery.VISIT_HINT, time, strings.date(date), drive)
        else strings.text(UiTextDiscovery.VISIT_HINT_DATE, strings.date(date), drive)
    }
}
