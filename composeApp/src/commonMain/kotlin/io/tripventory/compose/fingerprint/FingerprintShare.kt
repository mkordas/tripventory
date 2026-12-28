package io.tripventory.compose.fingerprint

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextFingerprint
import io.tripventory.compose.encodePng
import io.tripventory.compose.motion.collectorFontFamily
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import io.tripventory.compose.rememberSaveBinaryFile
import io.tripventory.compose.wrapped.StudioNote
import io.tripventory.compose.wrapped.WrappedChip
import io.tripventory.compose.wrapped.WrappedFilterGroup
import io.tripventory.shared.domain.fingerprint.FingerprintLoopFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val FINGERPRINT_MATERIALS = listOf(
    FingerprintMaterial.CHAMPAGNE to UiTextFingerprint.MATERIAL_CHAMPAGNE, FingerprintMaterial.SILVER to UiTextFingerprint.MATERIAL_SILVER,
    FingerprintMaterial.WHITE_INK to UiTextFingerprint.MATERIAL_WHITE, FingerprintMaterial.BLACK_INK to UiTextFingerprint.MATERIAL_BLACK,
)

/** Everything here is drawn on this device by the renderer of the screen; the preview is the file at a smaller size. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FingerprintShare(piece: TravelFingerprint) {
    val strings = LocalUiStrings.current
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val exportMeasurer = rememberTextMeasurer(cacheSize = 8)
    val family = collectorFontFamily()
    val poster = remember(piece, strings, measurer, family) { FingerprintPoster(piece.layout, FingerprintWords(strings, piece.size, piece.continents), measurer, family) }
    val save = rememberSaveBinaryFile()
    val scope = rememberCoroutineScope()
    var spec by remember(piece) { mutableStateOf(FingerprintPosterSpec(year = piece.years.lastOrNull()?.first)) }
    var loop by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    fun choose(next: FingerprintPosterSpec) { spec = next; loop = false; status = null }

    fun deliver(name: String, type: String, share: Boolean, done: String, make: suspend () -> ByteArray?) {
        if (working) return
        working = true; status = UiTextFingerprint.SHARE_PREPARING
        scope.launch {
            status = try {
                val bytes = make()
                if (bytes != null && save(name, type, bytes, share)) done else UiTextFingerprint.SHARE_FAILED
            } catch (e: CancellationException) { throw e } catch (_: Exception) { UiTextFingerprint.SHARE_FAILED } finally { working = false }
        }
    }
    fun picture(share: Boolean) {
        val wanted = spec
        val maker = FingerprintPoster(piece.layout, FingerprintWords(strings, piece.size, piece.continents), exportMeasurer, family)
        deliver("${wanted.fileName}.png", "image/png", share, UiTextFingerprint.SHARE_DONE) {
            withFrameNanos { }
            withContext(Dispatchers.Default) { encodePng(maker.picture(wanted, piece)) }
        }
    }

    Column(Modifier.fillMaxWidth().testTag("travel-fingerprint-share-panel"), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val format = if (loop) FingerprintFormat.STORY else spec.format
        val second = loopSecond(loop, poster)
        val label = strings.fingerprintSpoken(piece.size, piece.continents)
        Canvas(Modifier.width(if (format.height > format.width) 190.dp else 240.dp).aspectRatio(format.width / format.height.toFloat()).clip(MaterialTheme.shapes.medium)
            .background(if (spec.transparent && !loop) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
            .testTag("travel-fingerprint-share-preview").semantics { contentDescription = label }) {
            with(poster) { if (loop) loop(second(), spec.material, 0.7f) else still(spec, piece) }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (loop) Button({
                val file = FingerprintLoopFile(locale = strings.language.code, countries = piece.countries.map { it.key }, continents = piece.continents, material = spec.material.id)
                deliver("tripventory-fingerprint-loop.json", "application/json", false, UiTextFingerprint.SHARE_LOOP_SAVED) { FingerprintLoopFile.encode(file).encodeToByteArray() }
            }, Modifier.heightIn(min = 48.dp).testTag("travel-fingerprint-save-loop"), enabled = !working) { Text(strings.text(UiTextFingerprint.SHARE_LOOP_FILE)) }
            else {
                Button({ picture(share = true) }, Modifier.heightIn(min = 48.dp).testTag("travel-fingerprint-send"), enabled = !working) { Text(strings.text(UiTextFingerprint.SHARE_SEND)) }
                OutlinedButton({ picture(share = false) }, Modifier.heightIn(min = 48.dp).testTag("travel-fingerprint-save-png"), enabled = !working) { Text(strings.text(UiTextFingerprint.SHARE_PNG)) }
                if (spec.design in setOf(FingerprintDesign.FINGERPRINT, FingerprintDesign.OUTLINES, FingerprintDesign.EMBLEM)) OutlinedButton({
                    val material = spec.material
                    val outlines = spec.design == FingerprintDesign.OUTLINES
                    deliver("tripventory-fingerprint${if (outlines) "-outlines" else ""}-${material.id}.svg", "image/svg+xml", false, UiTextFingerprint.SHARE_DONE) {
                        withContext(Dispatchers.Default) {
                            val title = strings.text(UiTextFingerprint.TITLE)
                            (if (outlines) FingerprintVector.outlines(piece.layout, title, material) else FingerprintVector.svg(piece.layout, title, material)).encodeToByteArray()
                        }
                    }
                }, Modifier.heightIn(min = 48.dp).testTag("travel-fingerprint-save-svg"), enabled = !working) { Text(strings.text(UiTextFingerprint.SHARE_SVG)) }
            }
        }
        status?.let { Text(strings.text(it), modifier = Modifier.testTag("travel-fingerprint-share-status").semantics { liveRegion = LiveRegionMode.Polite }) }
        WrappedFilterGroup(strings.text(UiTextFingerprint.SHARE_DESIGN)) {
            for (design in fingerprintDesigns(piece)) WrappedChip(strings.text(design.labelKey), null, !loop && spec.design == design, "travel-fingerprint-design-${design.id}") { choose(spec.copy(design = design)) }
            WrappedChip(strings.text(UiTextFingerprint.SHARE_LOOP), null, loop, "travel-fingerprint-design-loop") { loop = true; status = null }
        }
        if (!loop && spec.design == FingerprintDesign.YEAR) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((year, _) in piece.years.asReversed()) WrappedChip("$year", null, spec.year == year, "travel-fingerprint-share-year-$year") { choose(spec.copy(year = year)) }
        }
        WrappedFilterGroup(strings.text(UiTextFingerprint.SHARE_MATERIAL)) {
            for ((material, key) in FINGERPRINT_MATERIALS) WrappedChip(strings.text(key), null, spec.material === material, "travel-fingerprint-material-${material.id}") { spec = spec.copy(material = material); status = null }
        }
        if (!loop) WrappedFilterGroup(strings.text(UiTextFingerprint.SHARE_FORMAT)) {
            for (each in FingerprintFormat.entries) WrappedChip(each.label.ifEmpty { strings.text(UiTextFingerprint.SHARE_WALLPAPER) }, null, spec.format == each, "travel-fingerprint-format-${each.id}") { choose(spec.copy(format = each)) }
            WrappedChip(strings.text(UiTextFingerprint.SHARE_NO_TEXT), null, !spec.text, "travel-fingerprint-no-text") { choose(spec.copy(text = !spec.text)) }
            WrappedChip(strings.text(UiTextFingerprint.SHARE_TRANSPARENT), null, spec.transparent, "travel-fingerprint-transparent") { choose(spec.copy(transparent = !spec.transparent)) }
        }
        if (loop) StudioNote(strings.text(UiTextFingerprint.SHARE_LOOP_HELP, poster.seconds.toInt()), "travel-fingerprint-loop-help")
        else StudioNote(strings.text(UiTextFingerprint.SHARE_PRIVACY), "travel-fingerprint-share-privacy")
    }
}

/** Runs the loop while it is chosen and the app is in front; a still poster for people who avoid motion. */
@Composable
private fun loopSecond(running: Boolean, poster: FingerprintPoster): () -> Float {
    val at = remember(poster) { mutableFloatStateOf(0f) }
    val calm by rememberCalm()
    val foreground = rememberMotionAppLifecycle()
    LaunchedEffect(running, calm, poster, foreground.current) {
        if (calm) { at.floatValue = poster.posterSecond; return@LaunchedEffect }
        if (!running || !foreground.current.inForeground) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now -> at.floatValue = (at.floatValue + (now - last) / 1e9f).mod(poster.seconds); last = now }
    }
    return { at.floatValue }
}
