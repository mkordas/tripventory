package io.tripventory.compose.live

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.art.InkState
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.rememberReducedMotion
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.story.StoryPlaceArt
import io.tripventory.shared.api.PublicLiveMomentDto
import io.tripventory.shared.livemoments.LiveMomentKind
import kotlinx.coroutines.delay
import kotlin.time.Clock

private const val REFRESH_MILLIS = 60_000L

/**
 * Public Live Odyssey page (`#/live/<token>`, TV-1053): one column, no sign-in, no account data.
 *
 * Order is fixed by the contract: latest moment with place art, the empty map slot TV-1065 fills, a compact
 * trail, then the last-updated time and expiry notice. Nothing here loads a third-party origin.
 */
@Composable
internal fun LiveOdysseyPage(token: String, source: LiveOdysseySource) {
    val strings = LocalUiStrings.current
    var state by remember(token) { mutableStateOf<LiveOdysseyState>(LiveOdysseyState.Loading) }
    var attempt by remember(token) { mutableStateOf(0) }
    LaunchedEffect(token, attempt) {
        while (true) {
            val result = cancellableRunCatching { source.load(token) }.getOrElse { LiveOdysseyResult.Failed }
            val now = Clock.System.now().epochSeconds
            when (result) {
                is LiveOdysseyResult.Page -> state = LiveOdysseyState.Ready(result.page, now)
                LiveOdysseyResult.Gone -> {
                    state = LiveOdysseyState.Expired
                    return@LaunchedEffect
                }
                LiveOdysseyResult.Failed -> if (state !is LiveOdysseyState.Ready) {
                    state = LiveOdysseyState.Error
                    return@LaunchedEffect
                }
            }
            delay(REFRESH_MILLIS)
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 24.dp).testTag("live-odyssey-page"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                strings.text(LiveOdysseyText.TITLE),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { heading() }.testTag("live-odyssey-title"),
            )
            when (val s = state) {
                LiveOdysseyState.Loading -> LoadingBlock()
                LiveOdysseyState.Expired -> MessageBlock(
                    LiveOdysseyText.EXPIRED_TITLE, LiveOdysseyText.EXPIRED_BODY, "live-odyssey-expired", retry = null,
                )
                LiveOdysseyState.Error -> MessageBlock(
                    LiveOdysseyText.ERROR, null, "live-odyssey-error", retry = { state = LiveOdysseyState.Loading; attempt++ },
                )
                is LiveOdysseyState.Ready -> ReadyBlock(s)
            }
        }
    }
}

@Composable
private fun LoadingBlock() {
    val strings = LocalUiStrings.current
    val reduced = rememberReducedMotion()
    Column(Modifier.fillMaxWidth().padding(top = 48.dp).testTag("live-odyssey-loading"), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!reduced) CircularProgressIndicator()
        Text(strings.text(LiveOdysseyText.LOADING), modifier = Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun MessageBlock(title: String, body: String?, tag: String, retry: (() -> Unit)?) {
    val strings = LocalUiStrings.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().testTag(tag),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            if (body != null) Text(strings.text(body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (retry != null) {
                Spacer(Modifier.height(4.dp))
                OutlinedButton(onClick = retry, modifier = Modifier.testTag("live-odyssey-retry")) { Text(strings.text(LiveOdysseyText.RETRY)) }
            }
        }
    }
}

@Composable
private fun ReadyBlock(state: LiveOdysseyState.Ready) {
    val strings = LocalUiStrings.current
    val (latest, trail) = state.page.latestAndTrail()
    if (latest == null) {
        MessageBlock(LiveOdysseyText.EMPTY_TITLE, LiveOdysseyText.EMPTY_BODY, "live-odyssey-empty", retry = null)
    } else {
        LatestCard(latest)
        // Reserved for the private trail map (TV-1065); it has no content and no height until that ticket fills it.
        Box(Modifier.fillMaxWidth().testTag("live-odyssey-map-slot"))
        if (trail.isNotEmpty()) TrailList(trail)
    }
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            strings.text(LiveOdysseyText.UPDATED, liveClockTime(state.fetchedAtEpochSeconds)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("live-odyssey-updated"),
        )
        liveExpiryDay(state.page.expiresAt, strings)?.let { day ->
            Text(
                strings.text(LiveOdysseyText.EXPIRES, day),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("live-odyssey-expires"),
            )
        }
    }
}

private fun LiveMomentKind.fallbackCategory(): CollectibleCategory? = when (this) {
    LiveMomentKind.AT_ATTRACTION -> CollectibleCategory.LANDMARK
    LiveMomentKind.ARRIVED_CITY -> CollectibleCategory.CAPITAL
    LiveMomentKind.LANDED -> CollectibleCategory.TRANSPORT_HUB
    else -> null
}

@Composable
private fun LatestCard(moment: PublicLiveMomentDto) {
    val strings = LocalUiStrings.current
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().testTag("live-odyssey-latest"),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                strings.text(LiveOdysseyText.LATEST),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val art: @Composable () -> Unit = {
                StoryPlaceArt(
                    artKey = moment.artKey,
                    category = moment.kind.fallbackCategory(),
                    state = InkState.INKED,
                    size = 88.dp,
                    plateBackground = false,
                )
            }
            val line: @Composable (Modifier) -> Unit = { modifier ->
                Text(
                    liveMomentLine(moment, strings),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = modifier.testTag("live-odyssey-latest-text"),
                )
            }
            // With large text the art stacks above the sentence so no word is ever split across lines.
            if (LocalDensity.current.fontScale > 1.3f) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { art(); line(Modifier.fillMaxWidth()) }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    art(); line(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun TrailList(moments: List<PublicLiveMomentDto>) {
    val strings = LocalUiStrings.current
    Column(Modifier.fillMaxWidth().testTag("live-odyssey-trail"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            strings.text(LiveOdysseyText.TRAIL),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() }.padding(bottom = 4.dp),
        )
        moments.forEachIndexed { index, moment ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("live-odyssey-trail-item"),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StoryPlaceArt(
                    artKey = moment.artKey,
                    category = moment.kind.fallbackCategory(),
                    state = InkState.INKED,
                    size = 40.dp,
                    plateBackground = false,
                )
                Text(liveMomentLine(moment, strings), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** Localization keys for the Live Odyssey page (TV-1053). */
internal object LiveOdysseyText {
    const val TITLE = "live.odyssey.title"
    const val LATEST = "live.odyssey.latest"
    const val TRAIL = "live.odyssey.trail"
    const val UPDATED = "live.odyssey.updated"
    const val EXPIRES = "live.odyssey.expires"
    const val EMPTY_TITLE = "live.odyssey.empty_title"
    const val EMPTY_BODY = "live.odyssey.empty_body"
    const val EXPIRED_TITLE = "live.odyssey.expired_title"
    const val EXPIRED_BODY = "live.odyssey.expired_body"
    const val LOADING = "live.odyssey.loading"
    const val ERROR = "live.odyssey.error"
    const val RETRY = "live.odyssey.retry"
}
