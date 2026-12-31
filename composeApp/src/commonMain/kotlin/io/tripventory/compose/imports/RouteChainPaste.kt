package io.tripventory.compose.imports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.layout.heightIn
import io.tripventory.compose.TripventoryIcons
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StepDateField
import io.tripventory.compose.UiTextImportCleanup
import io.tripventory.shared.domain.FlightNumberInput

/** Largest pasted route text read at all (5 MB of characters), checked before any tokenising. */
internal const val ROUTE_PASTE_MAX_CHARS = 5_000_000

/** Largest number of legs one paste may produce; the CSV preview enforces the same 5,000-row ceiling. */
internal const val ROUTE_PASTE_MAX_LEGS = 5_000

private const val ROUTE_CSV_HEADER = "Date,From,To,Flight_Number"
private const val ROUTE_SEPARATORS = "-–→>"

internal data class RouteLeg(val origin: String, val destination: String)

/** One leg being dated by the user. [date] is an ISO `yyyy-MM-dd` day, blank until picked. [flightNumber] is blank when unknown. */
internal data class RouteLegDraft(val origin: String, val destination: String, val date: String = "", val flightNumber: String = "")

internal sealed interface RouteChainParse {
    data class Legs(val legs: List<RouteLeg>) : RouteChainParse
    data object Invalid : RouteChainParse
    data object TooLong : RouteChainParse
    data object TooManyLegs : RouteChainParse
}

/**
 * Reads a pasted chain such as `KRK → WAW → TPE` into legs. The whole trimmed text must be three-letter codes joined by
 * `-`, `–`, `→` or `>`, with spaces or tabs allowed around separators. Single pass, no backtracking: nothing is inferred.
 */
internal fun parseRouteChain(text: String): RouteChainParse {
    if (text.length > ROUTE_PASTE_MAX_CHARS) return RouteChainParse.TooLong
    val s = text.trim()
    val codes = ArrayList<String>()
    var i = 0
    while (true) {
        if (!isIataCodeAt(s, i)) return RouteChainParse.Invalid
        codes += s.substring(i, i + 3).uppercase()
        if (codes.size - 1 > ROUTE_PASTE_MAX_LEGS) return RouteChainParse.TooManyLegs
        i += 3
        i = skipBlanks(s, i)
        if (i == s.length) break
        if (s[i] !in ROUTE_SEPARATORS) return RouteChainParse.Invalid
        i = skipBlanks(s, i + 1)
    }
    if (codes.size < 2) return RouteChainParse.Invalid
    return RouteChainParse.Legs(codes.zipWithNext { origin, destination -> RouteLeg(origin, destination) })
}

/**
 * The reviewed legs as the existing OpenFlights-style CSV (`Date,From,To,Flight_Number`, one `yyyy-MM-dd,AAA,BBB,` row each).
 * Returns null while any leg is undated, so nothing is sent until every leg has its own day. Unknown flight numbers stay empty and no times are added.
 */
internal fun routeLegsToCsv(legs: List<RouteLegDraft>): String? {
    if (legs.isEmpty() || legs.any { !isIsoDay(it.date) || !canonicalImportAirport(it.origin) ||
            !canonicalImportAirport(it.destination) ||
            (it.flightNumber.isNotEmpty() && !canonicalImportFlightNumber(it.flightNumber)) }) return null
    return buildString {
        append(ROUTE_CSV_HEADER).append('\n')
        legs.forEach { leg -> append(leg.date).append(',').append(leg.origin).append(',').append(leg.destination).append(',').append(leg.flightNumber).append('\n') }
    }
}

/** Never send a built CSV after the visible route changed, even before UI recomposition. */
internal fun routeDraftReviewCsv(pasted: String, builtText: String?, legs: List<RouteLegDraft>): String? =
    if (builtText == pasted) routeLegsToCsv(legs) else null

internal fun canonicalImportAirport(code: String): Boolean =
    code.length == 3 && code.all { it in 'A'..'Z' }

internal fun canonicalImportFlightNumber(number: String): Boolean =
    number.all { it in 'A'..'Z' || it in '0'..'9' } && FlightNumberInput.isFlightNumber(number)

private fun isIataCodeAt(s: String, start: Int): Boolean {
    if (start + 3 > s.length) return false
    for (k in start until start + 3) {
        val c = s[k]
        if (c !in 'A'..'Z' && c !in 'a'..'z') return false
    }
    return true
}

private fun skipBlanks(s: String, from: Int): Int {
    var i = from
    while (i < s.length && (s[i] == ' ' || s[i] == '\t')) i++
    return i
}

private fun isIsoDay(value: String): Boolean =
    value.length == 10 && value[4] == '-' && value[7] == '-' &&
        value.indices.all { it == 4 || it == 7 || value[it] in '0'..'9' }

/**
 * Paste-a-route entry on the CSV import card. Parsed legs get one tap date picker each; Review feeds the CSV into the
 * existing preview via [onReview], so duplicate, overlap and code resolution stay on the server.
 */
@Composable
internal fun RouteChainPasteSection(
    accountNamespace: String,
    enabled: Boolean,
    onAddFlight: (() -> Unit)? = null,
    onReview: (csv: String) -> Unit,
    onDraftChanged: () -> Unit = {},
    retryContent: (@Composable () -> Unit)? = null,
) {
    val strings = LocalUiStrings.current
    var pasted by remember(accountNamespace) { mutableStateOf(TextFieldValue("")) }
    var builtText by remember(accountNamespace) { mutableStateOf<String?>(null) }
    var legs by remember(accountNamespace) { mutableStateOf<List<RouteLegDraft>>(emptyList()) }
    var parseError by remember(accountNamespace) { mutableStateOf<String?>(null) }

    fun build() {
        onDraftChanged()
        builtText = pasted.text
        when (val parsed = parseRouteChain(pasted.text)) {
            is RouteChainParse.Legs -> {
                parseError = null
                // Keep dates already picked for the same leg at the same position, so re-building after an edit does not wipe them.
                legs = parsed.legs.mapIndexed { index, leg ->
                    val previous = legs.getOrNull(index)
                    val keep = previous?.takeIf { it.origin == leg.origin && it.destination == leg.destination }
                    RouteLegDraft(leg.origin, leg.destination, keep?.date.orEmpty())
                }
            }
            RouteChainParse.Invalid -> { legs = emptyList(); parseError = strings.text(UiTextImportCleanup.ROUTE_PASTE_INVALID) }
            RouteChainParse.TooLong -> { legs = emptyList(); parseError = strings.text(UiTextImportCleanup.ROUTE_PASTE_TOO_LONG) }
            RouteChainParse.TooManyLegs -> { legs = emptyList(); parseError = strings.text(UiTextImportCleanup.ROUTE_PASTE_TOO_MANY) }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ImportHeading(TripventoryIcons.Route, strings.text(UiTextImportCleanup.ROUTE_PASTE_TITLE))
        Text(
            strings.text(UiTextImportCleanup.ROUTE_PASTE_HINT),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = pasted,
            onValueChange = { input ->
                // Retain selection and IME composition so a real select-all paste
                // replaces the previous route, rather than resetting the editor.
                val changed = pasted.text != input.text
                pasted = input
                if (changed) {
                    builtText = null
                    parseError = null
                    onDraftChanged()
                }
            },
            modifier = Modifier.fillMaxWidth().testTag("flight-route-input"),
            label = { Text(strings.text(UiTextImportCleanup.ROUTE_PASTE_INPUT)) },
            placeholder = { Text("KRK → WAW → TPE") },
            shape = MaterialTheme.shapes.small,
            singleLine = true
        )
        Button(
            onClick = { build() },
            enabled = enabled && pasted.text.isNotBlank(),
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.heightIn(min = 48.dp).testTag("flight-route-build")
        ) { Text(strings.text(UiTextImportCleanup.ROUTE_PASTE_BUILD)) }
        parseError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

        val currentLegs = legs.takeIf { builtText == pasted.text }.orEmpty()
        currentLegs.forEachIndexed { index, leg ->
            key(index, leg.origin, leg.destination) {
                StepDateField(
                    value = leg.date,
                    onValueChange = { picked ->
                        if (builtText == pasted.text && legs.getOrNull(index)?.date != picked) {
                            legs = legs.mapIndexed { i, current -> if (i == index) current.copy(date = picked) else current }
                            onDraftChanged()
                        }
                    },
                    label = strings.text(UiTextImportCleanup.ROUTE_PASTE_LEG, index + 1, leg.origin, leg.destination),
                    tag = "flight-route-leg-$index-date",
                    modifier = Modifier.fillMaxWidth(),
                    optional = false
                )
            }
        }

        if (currentLegs.isNotEmpty()) {
            val csv = routeLegsToCsv(currentLegs)
            Row(Modifier.fillMaxWidth()) {
                Button(
                    onClick = { routeDraftReviewCsv(pasted.text, builtText, legs)?.let(onReview) },
                    enabled = enabled && csv != null,
                    modifier = Modifier.fillMaxWidth().testTag("flight-route-review")
                ) { Text(strings.text(UiTextImportCleanup.ROUTE_PASTE_REVIEW, currentLegs.size)) }
            }
        }
        retryContent?.invoke()
        if (onAddFlight != null) {
            val focus = androidx.compose.ui.platform.LocalFocusManager.current
            androidx.compose.material3.TextButton(
                onClick = {
                    focus.clearFocus(force = true)
                    onAddFlight()
                },
                enabled = enabled,
                modifier = Modifier.heightIn(min = 48.dp).testTag("flight-route-manual")
            ) { Text(strings.text(UiTextImportCleanup.ROUTE_PASTE_PROSE_NOTE)) }
        }
    }
}
