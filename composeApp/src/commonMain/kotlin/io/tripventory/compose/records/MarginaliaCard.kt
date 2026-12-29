package io.tripventory.compose.records

import androidx.compose.ui.graphics.Color
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.motion.CollectorPalette
import io.tripventory.compose.wrapped.WrappedRenderModel
import io.tripventory.shared.marginalia.DistanceUnit
import io.tripventory.shared.marginalia.EvidenceKind
import io.tripventory.shared.marginalia.MarginEvidence
import io.tripventory.shared.marginalia.MarginFact
import io.tripventory.shared.marginalia.MarginValue
import io.tripventory.shared.marginalia.MarginaliaFormatter
import io.tripventory.shared.domain.AppRoute

internal object UiTextMarginalia {
    const val TITLE = "marginalia_ui.title"
    const val INTRO = "marginalia_ui.intro"
    const val EMPTY = "marginalia_ui.empty"
    const val UNAVAILABLE = "marginalia_ui.unavailable"
    const val FAILED = "marginalia_ui.failed"
    const val RETRY = "marginalia_ui.retry"
    const val SHARE = "marginalia_ui.share"
    const val EVIDENCE_FLIGHT = "marginalia_ui.evidence.flight"
    const val EVIDENCE_AIRPORT = "marginalia_ui.evidence.airport"
    const val EVIDENCE_COUNTRY = "marginalia_ui.evidence.country"
    const val SHARE_TITLE = "marginalia_ui.share.title"
    const val BLOCKED_DATES = "marginalia_ui.share.blocked_dates"
    const val BLOCKED_NAMES = "marginalia_ui.share.blocked_names"
    const val HERO_DAYS_HOURS = "marginalia_ui.hero.days_hours"
    const val CLOSE = "marginalia_ui.close"
    const val SHOW_ALL = "marginalia_ui.show_all"
    const val SHOW_FEWER = "marginalia_ui.show_fewer"
}

/** One margin note ready to show: the value or phrase first, then the sentence, its caveats and one evidence link. */
internal data class MarginNoteUi(
    val fact: MarginFact,
    val hero: String?,
    val sentence: String,
    val caveats: List<String>,
) {
    val id: String get() = fact.id
    val evidence: MarginEvidence? get() = fact.evidence.firstOrNull()
}

/** A fact whose template or a value is missing is hidden, never shown half filled (TV-383). */
internal fun marginNotes(
    facts: List<MarginFact>,
    templates: Map<String, String>,
    strings: UiStrings,
    unit: DistanceUnit = DistanceUnit.KILOMETERS,
): List<MarginNoteUi> = facts.mapNotNull { fact ->
    val locale = strings.language.code
    val sentence = MarginaliaFormatter.render(fact, templates, locale, unit) ?: return@mapNotNull null
    MarginNoteUi(
        fact, marginHero(fact, templates, strings, unit), sentence,
        fact.notes.mapNotNull { MarginaliaFormatter.renderNote(it, templates) },
    )
}

/** Which typed value leads the note, in order of preference. Numbers are never extracted from the sentence. */
private val HERO_KEYS = listOf(
    "laps", "pct", "n", "km", "degrees", "range", "produced", "pax", "days", "h", "s",
    "pair", "route", "airport", "word", "oldName", "weekday", "type",
)

internal fun marginHero(fact: MarginFact, templates: Map<String, String>, strings: UiStrings, unit: DistanceUnit): String? {
    fun value(key: String): String? = fact.values[key]?.let {
        // The formatter owns locale and unit: render the single placeholder through it.
        MarginaliaFormatter.render(fact, mapOf(fact.templateKey to "{$key}"), strings.language.code, unit)
    }
    if (fact.id == "TIME_ALOFT") {
        val days = value("days") ?: return null
        return strings.text(UiTextMarginalia.HERO_DAYS_HOURS, days, value("hours") ?: return null)
    }
    val key = HERO_KEYS.firstOrNull { it in fact.values } ?: return null
    val text = value(key) ?: return null
    return when (key) {
        "laps" -> "$text×"
        "pct" -> "$text%"
        "degrees" -> "$text°"
        "h" -> "$text h"
        "s" -> "$text s"
        else -> if (fact.id == "ALPHABET_PROGRESS") "$text/26" else text
    }
}

/** Facts whose sentence itself states a date, or lets a public date be read back from it. */
private val DATE_REVEALING_IDS = setOf("LEAP_DAY", "LAST_TICKET")

internal enum class ShareBlock { DATES, NAMES }

/**
 * Privacy redaction on typed inputs, before anything is drawn. A sentence cannot lose one word and stay true, so a fact
 * that would need it is not shared at all. Flight numbers and record ids never reach a fact's values.
 */
internal fun shareBlock(fact: MarginFact, hideDates: Boolean, numbersOnly: Boolean): ShareBlock? = when {
    (hideDates || numbersOnly) &&
        (fact.id in DATE_REVEALING_IDS || "year" in fact.values || fact.values.values.any { it is MarginValue.Date }) -> ShareBlock.DATES
    numbersOnly && fact.values.values.any { it is MarginValue.Text || it is MarginValue.Weekday } -> ShareBlock.NAMES
    else -> null
}

private val MARGINALIA_PALETTE = CollectorPalette(Color(0xFF0A1A33), Color(0xFF16305C), Color(0xFFF5C95C))

internal fun MarginNoteUi.toRenderModel(strings: UiStrings) = WrappedRenderModel(
    kicker = strings.text(UiTextMarginalia.TITLE), title = null, titleDetail = null,
    heroValue = hero, heroLabel = null, tiles = emptyList(), palette = MARGINALIA_PALETTE, badge = null,
    brand = strings.text(UiTextWrapped.BRAND), sentence = sentence,
    footnote = caveats.joinToString("\n").ifEmpty { null },
)

/** Where a note's evidence link leads. */
internal fun marginRoute(evidence: MarginEvidence): AppRoute = when (evidence.kind) {
    EvidenceKind.FLIGHT -> AppRoute.FlightDetail(evidence.id)
    EvidenceKind.AIRPORT, EvidenceKind.COUNTRY -> AppRoute.EntityCard(evidence.id)
}

internal fun evidenceLabel(kind: EvidenceKind): String = when (kind) {
    EvidenceKind.FLIGHT -> UiTextMarginalia.EVIDENCE_FLIGHT
    EvidenceKind.AIRPORT -> UiTextMarginalia.EVIDENCE_AIRPORT
    EvidenceKind.COUNTRY -> UiTextMarginalia.EVIDENCE_COUNTRY
}
