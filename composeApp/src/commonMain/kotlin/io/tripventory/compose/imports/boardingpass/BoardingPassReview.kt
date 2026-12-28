package io.tripventory.compose.imports.boardingpass

import io.tripventory.compose.imports.RouteLegDraft
import io.tripventory.compose.imports.canonicalImportAirport
import io.tripventory.compose.imports.canonicalImportFlightNumber
import io.tripventory.compose.imports.ocr.ScanResult
import io.tripventory.compose.imports.routeLegsToCsv
import io.tripventory.shared.domain.FlightNumberInput
import io.tripventory.shared.domain.bcbp.PassFields
import io.tripventory.shared.domain.bcbp.PassengerHint
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

/** Which region of the pass a value came from. The region itself is gone before review. */
internal enum class PassSource { BARCODE, PRINTED, BOTH, USER }

internal data class PassReading<T : Any>(val value: T, val source: PassSource)

/** Readings of one field. When they disagree nothing is chosen until the user decides. */
internal data class PassField<T : Any>(
    val readings: List<PassReading<T>>,
    val chosen: PassReading<T>? = readings.singleOrNull(),
    val conflict: Boolean = readings.size > 1,
) {
    val value: T? get() = chosen?.value

    /** Choosing a value that was read keeps its original source. Null clears the field. */
    fun set(value: T?) = copy(
        chosen = value?.let { new -> readings.firstOrNull { it.value == new } ?: PassReading(new, PassSource.USER) },
        conflict = false,
    )

    companion object {
        fun <T : Any> of(barcode: T?, printed: T?): PassField<T> = PassField(
            if (barcode != null && barcode == printed) listOf(PassReading(barcode, PassSource.BOTH))
            else listOfNotNull(
                barcode?.let { PassReading(it, PassSource.BARCODE) },
                printed?.let { PassReading(it, PassSource.PRINTED) },
            )
        )
    }
}

internal enum class PassProblem { READINGS_DIFFER, ROUTE_MISSING, SAME_AIRPORT, NUMBER_INVALID, DATE_MISSING, DAY_NOT_IN_YEAR, DATE_IN_FUTURE }

/** One flight of the pass. [flown] is only ever the user's own answer about the values shown at that moment. */
internal data class PassLeg(
    val origin: PassField<String>,
    val destination: PassField<String>,
    val flight: PassField<String>,
    val ordinal: PassField<Int>,
    val year: Int? = null,
    val pickedDate: LocalDate? = null,
    val flown: Boolean = false,
) {
    /** A pass gives a day of the year without a year, so there is no date until the user supplies one. */
    val date: LocalDate? get() = pickedDate ?: year?.let(::dateIn)

    fun dateIn(year: Int, day: Int? = ordinal.value): LocalDate? = day?.let { PassFields(ordinal = it).resolve(year) }

    fun problems(today: LocalDate): List<PassProblem> = buildList {
        val dateConflict = ordinal.conflict && pickedDate == null
        if (origin.conflict || destination.conflict || flight.conflict || dateConflict) add(PassProblem.READINGS_DIFFER)
        val from = origin.value
        val to = destination.value
        if ((!origin.conflict && from?.let(::canonicalImportAirport) != true) ||
            (!destination.conflict && to?.let(::canonicalImportAirport) != true)) add(PassProblem.ROUTE_MISSING)
        if (from != null && from == to) add(PassProblem.SAME_AIRPORT)
        if (flight.value?.let(::canonicalImportFlightNumber) == false) add(PassProblem.NUMBER_INVALID)
        val day = date
        when {
            day != null -> if (day > today) add(PassProblem.DATE_IN_FUTURE)
            year != null && ordinal.value != null -> add(PassProblem.DAY_NOT_IN_YEAR)
            !dateConflict -> add(PassProblem.DATE_MISSING)
        }
    }

    fun sameFlight(other: PassLeg): Boolean = date != null && date == other.date && origin.value != null &&
        origin.value == other.origin.value && destination.value == other.destination.value && flight.value == other.flight.value
}

/**
 * Editable Tier C copy of one scanned pass: normalized fields, their sources and the user's answers. It never holds
 * the image, raw text, regions or a passenger name, and it is not a flight. Legs keep the order printed on the pass.
 */
internal data class PassReview(
    val legs: List<PassLeg>,
    val passenger: PassengerHint,
    val passengerConfirmed: Boolean = false,
) {
    /** Any change to the facts withdraws that flight's confirmation, so it always covers what is on screen. */
    fun edit(index: Int, change: (PassLeg) -> PassLeg): PassReview = replace(index) { leg ->
        val changed = change(leg)
        if (changed == leg) leg else changed.copy(flown = false)
    }

    fun setFlown(index: Int, flown: Boolean, today: LocalDate): PassReview =
        replace(index) { it.copy(flown = flown && it.problems(today).isEmpty()) }

    fun canContinue(today: LocalDate): Boolean {
        val selected = legs.filter { it.flown }
        return passengerConfirmed && selected.isNotEmpty() && selected.all { it.problems(today).isEmpty() }
    }

    /** Date-only rows for the existing import preview. That preview finds duplicates and conflicts before anything is saved. */
    fun toCsv(today: LocalDate): String? = if (!canContinue(today)) null else routeLegsToCsv(
        legs.filter { it.flown }.map {
            RouteLegDraft(
                requireNotNull(it.origin.value), requireNotNull(it.destination.value), it.date.toString(),
                it.flight.value?.let(FlightNumberInput::normalize).orEmpty(),
            )
        }
    )

    /** Position of an earlier leg with the same route, number and date. */
    fun duplicateOf(index: Int): Int? = (0 until index).firstOrNull { legs[it].sameFlight(legs[index]) }

    fun datedBeforePrevious(index: Int): Boolean {
        val previous = legs.getOrNull(index - 1)?.date ?: return false
        return legs[index].date?.let { it < previous } == true
    }

    /**
     * A date to offer, never to apply: the pass day closest after the previous flight. One day earlier is possible
     * when a connection crosses the date line. Later flights on one pass can be months away, so those stay open.
     */
    fun suggestedDate(index: Int, today: LocalDate): LocalDate? {
        val leg = legs[index]
        if (leg.date != null || leg.ordinal.value == null) return null
        val previous = legs.getOrNull(index - 1)?.date ?: return null
        return (previous.year - 1..previous.year + 1).mapNotNull { leg.dateIn(it) }
            .firstOrNull { previous.daysUntil(it) in -1..SUGGESTION_DAYS && it <= today }
    }

    private fun replace(index: Int, change: (PassLeg) -> PassLeg): PassReview =
        copy(legs = legs.mapIndexed { i, leg -> if (i == index) change(leg) else leg })

    companion object {
        private const val SUGGESTION_DAYS = 30

        /** Null when printed text cannot belong to one certain leg. It must never be spread across several. */
        fun from(scan: ScanResult.Review): PassReview? {
            val coded = scan.barcode?.legs.orEmpty()
            val printed = scan.ocr
            if (coded.size > 1 && printed != null) return null
            val pairs = if (coded.isEmpty()) listOfNotNull(printed?.let { null to it }) else coded.map { it to printed }
            if (pairs.isEmpty()) return null
            return PassReview(
                legs = pairs.map { (code: PassFields?, text: PassFields?) ->
                    PassLeg(
                        origin = PassField.of(code?.origin, text?.origin),
                        destination = PassField.of(code?.destination, text?.destination),
                        flight = PassField.of(code?.flight, text?.flight),
                        ordinal = PassField.of(code?.ordinal, text?.ordinal),
                    )
                },
                passenger = scan.barcode?.passenger ?: PassengerHint.UNKNOWN,
            )
        }
    }
}
