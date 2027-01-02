package io.tripventory.shared.domain.timeline

enum class TimelineQuestionKind { TRANSIT, COUNTRY, PLACE }

/** One thing only the person knows. [ids] are the possible answers, more than one when several places are equally near. */
data class TimelineQuestion(val kind: TimelineQuestionKind, val ids: List<String>, val stay: TimelineStay, val reasons: Set<TimelineReason>) {
    val id: String get() = ids.first()
}

/** The few answers that change the most, never the whole list of doubts. */
object TimelineQuestions {
    const val MOST = 5

    fun next(facts: TimelineFacts, unsure: Set<String> = emptySet()): List<TimelineQuestion> {
        val answered = facts.edits.answers
        fun free(id: String) = id !in answered && id !in unsure
        val proven = facts.allCountries.filter { it.evidence == TimelineEvidence.STRONG }.mapTo(hashSetOf()) { it.key }
        // A change of planes matters only where nothing else shows the country.
        val transits = facts.history.stays.filter { s -> s.evidence == TimelineEvidence.SKIPPED && free(s.id) && s.country != null && s.country !in proven && (TimelineReason.AIRPORT_TRANSIT in s.reasons || TimelineReason.AIRPORT_ONLY in s.reasons) }
            .groupBy { it.country }.values.map { rows -> rows.maxWith(compareBy({ it.minutes }, { it.id })) }
            .map { TimelineQuestion(TimelineQuestionKind.TRANSIT, listOf(it.id), it, it.reasons) }
        val countries = facts.allCountries.filter { it.evidence == TimelineEvidence.REVIEW && free(TimelineFacts.COUNTRY + it.key) }
            .map { c -> c.stays.maxWith(compareBy({ it.minutes }, { it.id })).let { TimelineQuestion(TimelineQuestionKind.COUNTRY, listOf(TimelineFacts.COUNTRY + c.key), it, it.reasons) } }
        val open = facts.claims.filter { it.evidence == TimelineEvidence.REVIEW && free(it.id) }
        val asked = hashSetOf<String>()
        val places = open.sortedWith(compareBy({ if (it.kind == TimelinePlaceKind.UNESCO) 0 else 1 }, { -it.stays.sumOf { s -> s.minutes.coerceAtMost(600) } }, { it.meters }, { it.id })).mapNotNull { c ->
            if (!asked.add(c.id)) return@mapNotNull null
            val stay = c.stays.maxWith(compareBy({ it.minutes }, { it.id }))
            // Neighbours of the same kind are one question: one of them, or none.
            val rivals = open.filter { it.id != c.id && it.kind == c.kind && it.stays.any { s -> s.id == stay.id } && asked.add(it.id) }.sortedBy { it.meters }.take(3)
            TimelineQuestion(TimelineQuestionKind.PLACE, listOf(c.id) + rivals.map { it.id }, stay, c.reasons)
        }
        return (transits + countries + places).take(MOST)
    }

    /** The decisions after one answer. Null means none of them. */
    fun answer(edits: TimelineEdits, question: TimelineQuestion, yes: String?): TimelineEdits = edits.copy(answers = edits.answers + question.ids.associateWith { it == yes })
}
