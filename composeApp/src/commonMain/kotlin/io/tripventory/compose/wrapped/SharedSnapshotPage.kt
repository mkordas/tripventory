package io.tripventory.compose.wrapped

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalLayoutDirection
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextShared
import io.tripventory.compose.motion.CollectorPreviewContent
import io.tripventory.compose.motion.collectorFontFamily
import io.tripventory.shared.api.PublicRedactedSnapshotDto
import io.tripventory.shared.domain.wrapped.WrappedFormat
import io.tripventory.shared.domain.wrapped.toSharedSlide

/** Loads a public snapshot; null for every failure (unknown, revoked, expired, offline) so the page shows one unavailable state. */
internal fun interface SharedSnapshotSource {
    suspend fun load(token: String): PublicRedactedSnapshotDto?
}

internal sealed interface SharedSnapshotState {
    data object Loading : SharedSnapshotState
    data object Unavailable : SharedSnapshotState
    data class Ready(val model: WrappedRenderModel) : SharedSnapshotState
}

private val WEB_ORIGIN = Regex("""^(https?)://([A-Za-z0-9.-]+|\[[0-9A-Fa-f:]+])(?::([0-9]{1,5}))?/?$""")

internal fun sharedSnapshotOrigin(webBaseUrl: String?): String? {
    val value = webBaseUrl?.trim() ?: return null
    val match = WEB_ORIGIN.matchEntire(value) ?: return null
    val (_, scheme, host, port) = match.groupValues
    if (port.isNotEmpty() && port.toInt() !in 1..65535) return null
    if (scheme == "http" && host !in setOf("localhost", "127.0.0.1", "[::1]")) return null
    return value.trimEnd('/')
}

internal fun sharedSnapshotLink(webBaseUrl: String?, shareToken: String): String? =
    sharedSnapshotOrigin(webBaseUrl)?.let { "$it/#/s/$shareToken" }

/**
 * TV-376: a shared link opened as the read-only collector card the owner exported. Needs no sign-in, loads no account data and
 * sends no analytics: the only request is the public snapshot, with no credentials.
 */
@Composable
internal fun SharedSnapshotPage(token: String, source: SharedSnapshotSource, onCollect: () -> Unit) {
    val strings = LocalUiStrings.current
    var state by remember(token) { mutableStateOf<SharedSnapshotState>(SharedSnapshotState.Loading) }
    LaunchedEffect(token) {
        val slide = try { source.load(token)?.toSharedSlide() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        state = slide?.let { SharedSnapshotState.Ready(it.toRenderModel(strings)) } ?: SharedSnapshotState.Unavailable
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("shared-snapshot-page"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        when (val s = state) {
            SharedSnapshotState.Loading -> {
                CircularProgressIndicator()
                Text(strings.text(UiTextShared.LOADING), modifier = Modifier.padding(top = 12.dp))
            }
            SharedSnapshotState.Unavailable -> {
                Text(strings.text(UiTextShared.UNAVAILABLE_TITLE), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("shared-snapshot-unavailable"))
                Text(strings.text(UiTextShared.UNAVAILABLE_BODY), modifier = Modifier.padding(top = 8.dp))
            }
            is SharedSnapshotState.Ready -> SharedCard(s.model, Modifier.widthIn(max = 420.dp).fillMaxWidth().testTag("shared-snapshot-card"))
        }
        Spacer(Modifier.height(20.dp))
        Button(onClick = onCollect, modifier = Modifier.testTag("shared-snapshot-collect")) { Text(strings.text(UiTextShared.COLLECT)) }
    }
}

@Composable
private fun SharedCard(model: WrappedRenderModel, modifier: Modifier) {
    val format = WrappedFormat.PORTRAIT_4_5
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val direction: LayoutDirection = LocalLayoutDirection.current
    val fonts = collectorFontFamily()
    BoxWithConstraints(modifier.aspectRatio(format.widthPx.toFloat() / format.heightPx)) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val layout = remember(model, w, h, fonts, density, direction) { layoutWrappedSlide(model, measurer, w, h, density, direction, fonts) }
        CollectorPreviewContent(model.palette, layout)
    }
}
