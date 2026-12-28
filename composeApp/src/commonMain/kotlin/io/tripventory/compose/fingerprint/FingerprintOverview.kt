package io.tripventory.compose.fingerprint

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OverviewSection
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextFingerprint
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.explore.LocalInkInMoment
import io.tripventory.compose.platformPrefersReducedMotion
import io.tripventory.compose.wrapped.StudioSegment
import io.tripventory.compose.wrapped.StudioSegments
import io.tripventory.shared.domain.AppRoute
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal fun LazyListScope.travelFingerprintItem() = item(key = "travel-fingerprint") { TravelFingerprintSection() }

/** All of a life's countries, never those of the year that is chosen elsewhere on the Overview. */
@Composable
private fun TravelFingerprintSection() {
    val host = LocalTravelFingerprint.current ?: return
    val known = host.source
    // An empty history has its own beginning on the Overview; a verified zero needs no second one.
    if (host.unsupported || known != null && known.countries.isEmpty()) return
    val strings = LocalUiStrings.current
    val piece = host.piece
    Column(Modifier.fillMaxWidth().testTag(OverviewSection.TRAVEL_FINGERPRINT.bandTestTag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (piece == null || piece.size == 0) {
            Heading()
            if (host.loading || known != null) LoadingState(tag = "travel-fingerprint-loading")
            else FingerprintFailure(host)
            return@Column
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 720.dp) Row(horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(host, piece, Modifier.weight(1.25f).widthIn(max = 560.dp).aspectRatio(1f))
                Column(Modifier.weight(1f).widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { Heading(large = true); Words(host, piece) }
            } else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Heading()
                Artwork(host, piece, Modifier.widthIn(max = 520.dp).fillMaxWidth().aspectRatio(1f))
                Words(host, piece, centred = true)
            }
        }
    }
}

@Composable
private fun Heading(large: Boolean = false) = Text(
    LocalUiStrings.current.text(UiTextFingerprint.TITLE), modifier = Modifier.fillMaxWidth().semantics { heading() }, fontWeight = FontWeight.SemiBold,
    style = if (large) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
)

@Composable
private fun Artwork(host: TravelFingerprintHost, piece: TravelFingerprint, modifier: Modifier) {
    val strings = LocalUiStrings.current
    var visible by remember { mutableStateOf(false) }
    val otherMoment = LocalInkInMoment.current?.visible == true
    // The reveal waits until most of the piece is on screen, nothing else is celebrating, and the page has settled.
    LaunchedEffect(host, piece, host.news, visible, otherMoment) {
        if (!visible || otherMoment || host.news == null || piece.source !== host.source) return@LaunchedEffect
        delay(600)
        host.reveal(coroutineContext[MotionDurationScale]?.scaleFactor == 0f || platformPrefersReducedMotion())
    }
    val waiting = remember(piece, host.news) { host.news?.let(piece::performance) }
    FingerprintPreview(piece.layout, host.view, waiting = waiting, modifier = modifier.testTag("travel-fingerprint-artwork")
        .onGloballyPositioned { place ->
            val shown = place.boundsInWindow()
            visible = shown.height >= place.size.height * 0.7f && place.size.height > 0
        }
        .semantics(mergeDescendants = true) { contentDescription = strings.fingerprintSpoken(piece.size, piece.continents) }
        .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button,
            onClickLabel = strings.text(UiTextFingerprint.OPEN)) { host.navigate(AppRoute.TravelFingerprint) })
}

@Composable
private fun Words(host: TravelFingerprintHost, piece: TravelFingerprint, centred: Boolean = false) {
    val strings = LocalUiStrings.current
    val aligned = if (centred) Alignment.CenterHorizontally else Alignment.Start
    Column(Modifier.fillMaxWidth(), horizontalAlignment = aligned, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val news = host.latest
        if (news != null) FingerprintNewsText(host, piece, news, aligned)
        Text(strings.fingerprintSummary(piece.size, piece.continents), style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.testTag("travel-fingerprint-summary"))
        FingerprintModes(host, Modifier.widthIn(max = 360.dp))
        FingerprintCopyNote(host)
        TextButton({ host.navigate(AppRoute.TravelFingerprint) }, Modifier.heightIn(min = 48.dp).testTag("travel-fingerprint-open")) {
            Text(strings.text(UiTextFingerprint.OPEN))
        }
    }
}

/** What changed, for as long as the person stays: words for everyone, a before and after for people who avoid motion. */
@Composable
private fun FingerprintNewsText(host: TravelFingerprintHost, piece: TravelFingerprint, news: FingerprintNews, aligned: Alignment.Horizontal) {
    val strings = LocalUiStrings.current
    val names = remember(news, piece) { news.countryIds.map(piece::indexOf).filter { it >= 0 }.sorted().map { piece.countries[it].name } }
    val performance = remember(news, piece) { piece.performance(news) }
    // While many arrive, the line names the one that has just landed, and the first one while it is drawn.
    val landed by remember(host) { derivedStateOf { host.view.pose.arrival?.landed?.coerceAtLeast(1)?.takeIf { host.view.performance != null } ?: 0 } }
    if (names.isEmpty()) return
    Column(Modifier.fillMaxWidth().testTag("travel-fingerprint-news").semantics { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = aligned) {
        Text(strings.text(if (news.discovery) UiTextFingerprint.NEWS_TITLE else UiTextFingerprint.NEWS_HISTORY),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        val summary = if (names.size > 3) strings.text(UiTextFingerprint.NEWS_SEVERAL, names.size) else names.joinToString(", ")
        val running = if (names.size > 3 && landed in 1 until names.size) "${strings.text(UiTextFingerprint.NEWS_SEVERAL, landed)} · ${names[landed - 1]}" else summary
        Text(running, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (names.size > 3) 1 else 3,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("travel-fingerprint-news-countries").clearAndSetSemantics { text = AnnotatedString(summary) })
        val calm by rememberCalm()
        if (calm) { if (performance != null && performance.earlier > 0) BeforeAndAfter(piece, performance) }
        else if (host.view.performance != null) TextButton({ host.view.endPerformance() }, Modifier.heightIn(min = 48.dp).testTag("travel-fingerprint-skip")) {
            Text(strings.text(UiTextFingerprint.NEWS_SKIP))
        } else TextButton({ host.replay() }, Modifier.heightIn(min = 48.dp).testTag("travel-fingerprint-replay-news")) {
            Text(strings.text(UiTextFingerprint.NEWS_REPLAY))
        }
    }
}

@Composable
private fun BeforeAndAfter(piece: TravelFingerprint, performance: FingerprintPerformance) = Row(
    Modifier.padding(vertical = 8.dp).testTag("travel-fingerprint-before-after"), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    val strings = LocalUiStrings.current
    val density = LocalDensity.current.density
    val side = 120.dp
    val today = FingerprintPose.of(FingerprintMode.FINGERPRINT, piece.size)
    for ((count, pose) in listOf(performance.earlier to performance.before(today), piece.size to today)) {
        val image by produceState<ImageBitmap?>(null, piece, count, density) {
            val px = (side.value * density).toInt()
            value = withContext(Dispatchers.Default) { fingerprintStill(piece.layout, pose, IntSize(px, px), density) }
        }
        Column(Modifier.widthIn(max = side), horizontalAlignment = Alignment.CenterHorizontally) {
            image?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxWidth().aspectRatio(1f)) }
            Text(strings.fingerprintCountries(count), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** True while the system or the app asks for less motion. */
@Composable
internal fun rememberCalm() = produceState(platformPrefersReducedMotion()) {
    val scale = coroutineContext[MotionDurationScale] ?: return@produceState
    androidx.compose.runtime.snapshotFlow { scale.scaleFactor }.collect { value = it == 0f || platformPrefersReducedMotion() }
}

@Composable
internal fun FingerprintModes(host: TravelFingerprintHost, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val segments = FingerprintMode.entries.map { mode ->
        StudioSegment(strings.text(mode.labelKey), null, host.view.mode == mode, "travel-fingerprint-mode-${mode.storageKey}") { host.choose(mode) }
    }
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
    BoxWithConstraints(modifier) {
        // 24 dp are the paddings and gaps of three segments in a row; each has 16 dp of its own.
        val room = with(LocalDensity.current) { ((maxWidth - 24.dp) / segments.size - 16.dp).toPx() }
        val fits = segments.all { measurer.measure(it.label, style, maxLines = 1, softWrap = false).size.width <= room }
        // Large text: one below the other instead of words broken in the middle.
        if (fits) StudioSegments(segments) else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { segments.forEach { StudioSegments(listOf(it)) } }
    }
}

private val FingerprintMode.labelKey: String get() = when (this) {
    FingerprintMode.FINGERPRINT -> UiTextFingerprint.MODE_FINGERPRINT
    FingerprintMode.SCULPTURE -> UiTextFingerprint.MODE_SCULPTURE
    FingerprintMode.OUTLINES -> UiTextFingerprint.MODE_OUTLINES
}

/** How current the picture is, only when it may not be. */
@Composable
internal fun FingerprintCopyNote(host: TravelFingerprintHost) {
    val strings = LocalUiStrings.current
    val copy = host.savedCopyFrom?.takeIf { !host.loading }?.let { strings.text(UiTextFingerprint.SAVED_COPY, strings.date(it.take(10))) }
    val pending = if (host.pendingEdits) strings.text(UiTextFingerprint.PENDING) else null
    val note = listOfNotNull(copy, pending).joinToString(" ")
    if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("travel-fingerprint-copy-note"))
}

@Composable
internal fun FingerprintFailure(host: TravelFingerprintHost) {
    val strings = LocalUiStrings.current
    Text(strings.text(UiTextFingerprint.FAILED), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("travel-fingerprint-failed"))
    TextButton(host::retry, Modifier.heightIn(min = 48.dp).testTag("travel-fingerprint-retry")) { Text(strings.text(UiText.STATE_RETRY)) }
}
