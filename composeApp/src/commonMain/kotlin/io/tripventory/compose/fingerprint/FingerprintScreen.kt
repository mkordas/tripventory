package io.tripventory.compose.fingerprint

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.CountryFlag
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextFingerprint
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.countryprofile.LocalOpenCountryProfile
import io.tripventory.compose.wrapped.StudioIconAction
import io.tripventory.compose.wrapped.StudioNote
import io.tripventory.compose.wrapped.StudioTransport
import io.tripventory.compose.wrapped.WrappedChip
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.domain.AppRoute

private enum class Panel { TIME, LIST, SHARE }

private const val SCRUB = 1000

/** The piece alone with the person: turn it, open it, watch it grow, take it along. */
@Composable
internal fun TravelFingerprintScreen(modifier: Modifier = Modifier) {
    val host = LocalTravelFingerprint.current ?: return
    val authorized = host.observeAuthorization()
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    fun back() { focus.clearFocus(force = true); host.navigate(AppRoute.Overview) }
    DisposableEffect(host) { onDispose { host.view.focusOn(-1); host.view.seek(1f); host.view.reset() } }
    Box(modifier.fillMaxSize().testTag("travel-fingerprint-screen")
        .onKeyEvent { if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) { back(); true } else false }.safeDrawingPadding()) {
        val piece = host.piece.takeIf { authorized }
        if (piece != null && piece.size > 0) Piece(host, piece, ::back)
        else Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StudioIconAction(Icons.AutoMirrored.Filled.ArrowBack, strings.text(UiTextFingerprint.BACK), "travel-fingerprint-back", ::back)
            Text(strings.text(UiTextFingerprint.TITLE), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            when {
                authorized && host.source?.countries?.isEmpty() == true -> Text(strings.text(UiTextFingerprint.EMPTY), modifier = Modifier.testTag("travel-fingerprint-empty"))
                host.loading || authorized && host.source != null -> LoadingState(tag = "travel-fingerprint-loading")
                else -> FingerprintFailure(host)
            }
        }
    }
}

@Composable
private fun Piece(host: TravelFingerprintHost, piece: TravelFingerprint, onBack: () -> Unit) {
    val strings = LocalUiStrings.current
    val view = host.view
    val focus = LocalFocusManager.current
    val demoRestricted = io.tripventory.compose.LocalDemoPrivateActionsBlocked.current
    var panel by remember(demoRestricted) { mutableStateOf(Panel.TIME) }
    var clean by remember { mutableStateOf(false) }
    fun step(by: Int) {
        val from = if (view.focus >= 0) view.focus else if (by > 0) -1 else piece.size
        view.focusOn((from + by).mod(piece.size))
        if (panel == Panel.SHARE) panel = Panel.TIME
    }
    fun open(next: Panel) { focus.clearFocus(force = true); panel = if (panel == next) Panel.TIME else next; if (panel != Panel.TIME) view.focusOn(-1) }

    // News that nobody has seen yet begin at once here; until then the finished piece would give them away.
    val calm by rememberCalm()
    LaunchedEffect(host, piece, host.news, calm) { if (host.news != null && piece.source === host.source) host.reveal(calm) }

    @Composable
    fun Art(modifier: Modifier) = Box(modifier) {
        if (host.news == null) FingerprintCanvas(piece.layout, view, onTap = { view.focusOn(if (it == view.focus) -1 else it) }, onStep = ::step,
            modifier = Modifier.fillMaxSize().testTag("travel-fingerprint-canvas").semantics {
                contentDescription = view.focus.takeIf { it >= 0 }?.let { piece.countries[it].name } ?: strings.fingerprintSpoken(piece.size, piece.continents)
            })
        // The same corner takes the controls away and brings them back.
        Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
            if (clean) StudioIconAction(TripventoryIcons.Collapse, strings.text(UiTextFingerprint.CONTROLS), "travel-fingerprint-controls") { focus.clearFocus(force = true); clean = false }
            else StudioIconAction(TripventoryIcons.Expand, strings.text(UiTextFingerprint.CLEAN), "travel-fingerprint-clean") { focus.clearFocus(force = true); clean = true }
        }
    }

    @Composable
    fun Bar(wide: Boolean) = Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        StudioIconAction(Icons.AutoMirrored.Filled.ArrowBack, strings.text(UiTextFingerprint.BACK), "travel-fingerprint-back", onBack)
        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(strings.text(UiTextFingerprint.TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() })
            Text(strings.fingerprintSummary(piece.size, piece.continents), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!wide || panel == Panel.SHARE) StudioIconAction(Icons.AutoMirrored.Filled.List, strings.text(UiTextFingerprint.LIST), "travel-fingerprint-list-open") { open(Panel.LIST) }
        if (!demoRestricted) StudioIconAction(Icons.Filled.Share, strings.text(UiTextFingerprint.SHARE), "travel-fingerprint-share") { open(Panel.SHARE) }
    }

    @Composable
    fun Below(wide: Boolean) {
        val chosen = view.focus
        if (chosen >= 0) Info(piece, chosen, { view.focusOn(-1) }, ::step)
        if (panel == Panel.SHARE) FingerprintShare(piece, stillAuthorized = { host.canExport(piece) })
        else if (chosen < 0 || wide) {
            host.latest?.let { FingerprintNewsText(host, piece, it, Alignment.CenterHorizontally) }
            Timeline(host, piece)
        }
        FingerprintCopyNote(host)
    }

    if (clean) { Art(Modifier.fillMaxSize()); return }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val half = maxHeight * 0.52f
        if (maxWidth >= 840.dp || maxWidth > maxHeight && maxWidth >= 600.dp) Row(Modifier.fillMaxSize()) {
            Art(Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.width(if (this@BoxWithConstraints.maxWidth >= 840.dp) 400.dp else 300.dp).fillMaxHeight()) {
                Bar(wide = true)
                val sharing = panel == Panel.SHARE
                // A tall window has room for the order beside the piece; a phone on its side does not.
                val roomForOrder = this@BoxWithConstraints.maxHeight >= 640.dp && !sharing
                Column(Modifier.then(if (roomForOrder) Modifier.heightIn(max = this@BoxWithConstraints.maxHeight * 0.6f) else Modifier.weight(1f)).verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { Below(wide = true) }
                if (roomForOrder) Order(piece, view.focus, Modifier.weight(1f)) { view.focusOn(it) }
            }
        } else Column(Modifier.fillMaxSize()) {
            Bar(wide = false)
            // The picture that is being made takes the place of the piece.
            if (panel != Panel.SHARE) Art(Modifier.weight(1f).fillMaxWidth())
            if (panel == Panel.LIST) Order(piece, view.focus, Modifier.heightIn(max = half)) { panel = Panel.TIME; view.focusOn(it) }
            else Column(Modifier.fillMaxWidth().then(if (panel == Panel.SHARE) Modifier.weight(1f) else Modifier.heightIn(max = half)).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) { Below(wide = false) }
        }
    }
}

/** Facts of one country, only what the records support. */
@Composable
private fun Info(piece: TravelFingerprint, index: Int, onClose: () -> Unit, onStep: (Int) -> Unit) {
    val strings = LocalUiStrings.current
    val country = piece.countries[index]
    val facts = country.facts
    val openProfile = LocalOpenCountryProfile.current
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().testTag("travel-fingerprint-info").semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Flag(country)
            Text(country.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            StudioIconAction(Icons.Filled.Close, strings.text(UiTextFingerprint.RESET), "travel-fingerprint-info-close", onClose)
        }
        Text(strings.text(if (facts.orderCertain) UiTextFingerprint.NUMBER else UiTextFingerprint.NUMBER_UNCERTAIN, index + 1), style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("travel-fingerprint-number"))
        Text(strings.fingerprintFirstVisit(facts), style = MaterialTheme.typography.bodyMedium, color = quiet)
        if (facts.earlierPossible && facts.firstFrom != null) Text(strings.text(UiTextFingerprint.EARLIER), style = MaterialTheme.typography.bodySmall, color = quiet)
        Text(strings.text(if (facts.visitsAtLeast) UiTextFingerprint.VISITS_MIN else UiTextFingerprint.VISITS, strings.integer(facts.visits.toLong())),
            style = MaterialTheme.typography.bodyMedium, color = quiet)
        if (piece.layout.layers[index].outline.approximate) StudioNote(strings.text(UiTextFingerprint.NO_OUTLINE), "travel-fingerprint-no-outline")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            StudioIconAction(Icons.Filled.KeyboardArrowLeft, strings.text(UiTextFingerprint.PREVIOUS), "travel-fingerprint-previous") { onStep(-1) }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                val target = facts.mapKey ?: facts.isoAlpha3
                if (openProfile != null && target != null) TextButton({ openProfile(target) }, Modifier.heightIn(min = 48.dp).testTag("travel-fingerprint-open-country")) {
                    Text(strings.text(UiTextFingerprint.OPEN_COUNTRY))
                }
            }
            StudioIconAction(Icons.Filled.KeyboardArrowRight, strings.text(UiTextFingerprint.NEXT), "travel-fingerprint-next") { onStep(1) }
        }
    }
}

@Composable
private fun Flag(country: FingerprintCountry) = with(country.facts) {
    CountryFlag(CountryItemDto(geoEntityId = geoEntityId, name = country.name, isoAlpha2 = isoAlpha2, isoAlpha3 = isoAlpha3, mapKey = country.key,
        flagEmoji = flagEmoji, flagAssetKey = flagAssetKey), Modifier.size(width = 34.dp, height = 28.dp))
}

/** The same order as the stack, readable without seeing it. */
@Composable
private fun Order(piece: TravelFingerprint, chosen: Int, modifier: Modifier, onChoose: (Int) -> Unit) {
    val strings = LocalUiStrings.current
    val list = rememberLazyListState()
    LaunchedEffect(chosen) { if (chosen >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == chosen + 1 }) list.scrollToItem(chosen + 1) }
    LazyColumn(modifier.fillMaxWidth().testTag("travel-fingerprint-list"), state = list) {
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(strings.text(UiTextFingerprint.LIST), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                if (piece.undated > 0) Text(strings.text(UiTextFingerprint.UNDATED_NOTE, piece.undated), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        itemsIndexed(piece.countries, key = { _, country -> country.facts.geoEntityId }) { index, country ->
            Row(Modifier.fillMaxWidth().clickable { onChoose(index) }.testTag("travel-fingerprint-row-${index + 1}").heightIn(min = 52.dp)
                .padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${index + 1}", Modifier.widthIn(min = 32.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Flag(country)
                Column(Modifier.weight(1f)) {
                    Text(country.name, fontWeight = if (index == chosen) FontWeight.Bold else FontWeight.Medium)
                    Text(strings.fingerprintFirstVisit(country.facts), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Growth from the first country to today, by country or by the calendar, forwards and backwards. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Timeline(host: TravelFingerprintHost, piece: TravelFingerprint) {
    if (piece.size < 2) return
    val strings = LocalUiStrings.current
    val view = host.view
    var calendar by remember(piece) { mutableStateOf(false) }
    val clock = if (calendar) piece.calendarClock ?: piece.evenClock else piece.evenClock
    // During a reveal the news name the countries; the timeline stays on today.
    val shown by remember(view, piece) { derivedStateOf { if (view.performance != null) piece.size else view.count.toInt().coerceIn(1, piece.size) } }
    val newest = piece.countries[shown - 1]
    val year = newest.day?.year?.toString() ?: strings.text(UiTextFingerprint.UNDATED_YEARS)
    Column(Modifier.fillMaxWidth().widthIn(max = 560.dp).testTag("travel-fingerprint-timeline")) {
        // Milestones are the steps of the Achievement ladder and the first country of a continent, nothing invented here.
        val milestone = piece.continentStarts[shown - 1]?.let { strings.text(UiTextFingerprint.MILESTONE_CONTINENT, strings.text("explore.continent_${it.lowercase()}")) }
            ?: newest.facts.milestone?.let { "★ $it" }
        Text(listOfNotNull(newest.name, milestone).joinToString(" · "), Modifier.fillMaxWidth().testTag("travel-fingerprint-moment"), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val marks = remember(piece, clock) {
            piece.countries.indices.filter { it in piece.continentStarts || piece.countries[it].facts.milestone != null }.map { clock.progress(it + 1) }
        }
        StudioTransport("travel-fingerprint", view.playing, { (view.progress * SCRUB).toInt() }, SCRUB, "$shown · $year",
            "${strings.fingerprintCountries(shown)}, $year", onToggle = view::togglePlay, onSeek = { view.seek(it / SCRUB.toFloat()) },
            onReplay = { view.seek(0f); view.togglePlay() }, chapters = marks) {
            StudioIconAction(TripventoryIcons.CenterFocusStrong, strings.text(UiTextFingerprint.RESET), "travel-fingerprint-reset") { view.seek(1f); view.reset() }
        }
        // A large text setting must never leave part of a choice cut off at the edge.
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (piece.calendarClock != null) {
                for (real in listOf(false, true)) WrappedChip(strings.text(if (real) UiTextFingerprint.PACE_CALENDAR else UiTextFingerprint.PACE_ORDER), null,
                    calendar == real, if (real) "travel-fingerprint-calendar" else "travel-fingerprint-order") {
                    calendar = real
                    view.setClock((if (real) piece.calendarClock else piece.evenClock), piece.size)
                }
            }
            val calm by rememberCalm()
            if (!calm) WrappedChip(strings.text(UiTextFingerprint.TURN), null, view.turning, "travel-fingerprint-turn") { view.toggleTurning() }
            if (piece.years.isNotEmpty()) {
                var open by remember(piece) { mutableStateOf(false) }
                val caption = strings.text(UiText.YEAR)
                Box(Modifier.semantics { contentDescription = "$caption · $year" }) {
                    WrappedChip(newest.day?.year?.toString() ?: caption, Icons.Filled.KeyboardArrowDown,
                        false, "travel-fingerprint-year-picker") { open = true }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        for ((label, count) in piece.years.asReversed()) {
                            val current = shown == count
                            DropdownMenuItem(
                                text = { Text("$label") },
                                trailingIcon = { if (current) Icon(Icons.Filled.Check, null) },
                                modifier = Modifier.testTag("travel-fingerprint-year-$label").semantics { selected = current },
                                onClick = { open = false; view.seekCount(count) },
                            )
                        }
                    }
                }
            }
        }
    }
}
