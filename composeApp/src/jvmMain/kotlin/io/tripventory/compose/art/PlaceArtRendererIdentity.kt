package io.tripventory.compose.art

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import io.tripventory.shared.art.PlaceArtAccentHue
import io.tripventory.shared.art.PlaceArtLayerId
import io.tripventory.shared.art.PlaceArtPack
import io.tripventory.shared.art.PlaceArtStrokeWidth
import io.tripventory.shared.art.PlaceArtSvgSubset
import io.tripventory.shared.art.PlaceArtToken
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

internal object PlaceArtSkikoBootstrap {
    private val initialized = AtomicBoolean(false)

    @OptIn(InternalComposeUiApi::class)
    fun ensureInitialized() {
        if (initialized.compareAndSet(false, true)) {
            registerSkikoComposeImplementation()
        }
    }
}

internal object PlaceArtRendererIdentity {
    private const val SEMANTIC_VERSION = "place-art-renderer-v1"
    private const val PACK_FORMAT_VERSION = 1

    fun currentVersion(): String {
        val spec = buildString {
            append("sem=").append(SEMANTIC_VERSION).append('\n')
            append("viewBox=").append(PlaceArtSvgSubset.VIEWBOX_SIZE).append('\n')
            append("packFormat=").append(PACK_FORMAT_VERSION).append(':')
            append(PlaceArtPack.MAX_ALLOWED_CHUNK_BYTES).append('\n')

            append("lods=")
            for (px in listOf(24, 28, 29, 48, 72, 73, 128)) {
                append(px).append(':').append(ArtLod.forSizePx(px).name).append(',')
            }
            append('\n')

            append("layers=")
            for (layer in PlaceArtLayerId.entries) {
                append(layer.id).append(':').append(layer.wireId).append(',')
            }
            append('\n')

            append("tokens=")
            for (tok in PlaceArtToken.entries) {
                append(tok.className).append(':').append(tok.wireId).append(',')
            }
            append('\n')

            append("strokes=")
            for (sw in PlaceArtStrokeWidth.entries) {
                append(sw.units).append(':').append(sw.wireId).append(',')
            }
            append('\n')

            append("accents=")
            for (hue in PlaceArtAccentHue.entries) {
                append(hue.key).append(':').append(hue.wireId)
                    .append(':').append(hue.lightArgb)
                    .append(':').append(hue.darkArgb).append(',')
            }
            append('\n')

            for (dark in listOf(false, true)) {
                val p = PlaceArtPalette.forTheme(dark, PlaceArtAccentHue.TERRACOTTA, PlaceArtAccentHue.COBALT)
                append("palette[").append(dark).append("]=")
                val argbs = listOf(
                    p.ink.toArgb(),
                    p.shade.toArgb(),
                    p.mid.toArgb(),
                    p.light.toArgb(),
                    p.paper.toArgb(),
                    p.pencil.toArgb(),
                    p.ribbon.toArgb(),
                    p.ribbonBorder.toArgb(),
                    p.postmark.toArgb(),
                    p.placeholderFrame.toArgb()
                )
                append(argbs.joinToString(",")).append('\n')
            }
        }
        return "tv-place-art-v1-" + sha256Hex(spec.toByteArray(Charsets.UTF_8)).take(16)
    }
}

internal fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val sb = StringBuilder(digest.size * 2)
    for (b in digest) {
        val v = b.toInt() and 0xFF
        sb.append("0123456789abcdef"[v ushr 4])
        sb.append("0123456789abcdef"[v and 0x0F])
    }
    return sb.toString()
}

internal fun sha256Hex(file: File): String = sha256Hex(file.readBytes())

/**
 * Emits deterministic canonical JSON matching Python's
 * `json.dumps(value, sort_keys=True, ensure_ascii=False, separators=(",", ":"))` byte-for-byte.
 */
internal object CanonicalJson {
    fun encode(value: Any?): String {
        val sb = StringBuilder()
        appendValue(sb, value)
        return sb.toString()
    }

    fun sha256(value: Any?): String = sha256Hex(encode(value).toByteArray(Charsets.UTF_8))

    private fun appendValue(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Int -> sb.append(value)
            is Long -> sb.append(value)
            is Float -> {
                require(value.isFinite()) { "Non-finite Float in canonical JSON: $value" }
                sb.append(value)
            }
            is Double -> {
                require(value.isFinite()) { "Non-finite Double in canonical JSON: $value" }
                sb.append(value)
            }
            is String -> appendString(sb, value)
            is Map<*, *> -> {
                val sorted = value.entries
                    .map { (k, v) -> k.toString() to v }
                    .sortedBy { it.first }
                sb.append('{')
                for ((idx, entry) in sorted.withIndex()) {
                    if (idx > 0) sb.append(',')
                    appendString(sb, entry.first)
                    sb.append(':')
                    appendValue(sb, entry.second)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in value) {
                    if (!first) sb.append(',')
                    first = false
                    appendValue(sb, item)
                }
                sb.append(']')
            }
            is Array<*> -> {
                sb.append('[')
                for (idx in value.indices) {
                    if (idx > 0) sb.append(',')
                    appendValue(sb, value[idx])
                }
                sb.append(']')
            }
            else -> throw IllegalArgumentException("Unsupported type in CanonicalJson: ${value::class}")
        }
    }

    private fun appendString(sb: StringBuilder, text: String) {
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u00")
                        sb.append("0123456789abcdef"[(ch.code ushr 4) and 0x0F])
                        sb.append("0123456789abcdef"[ch.code and 0x0F])
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }
}
