package io.tripventory.compose.art

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.registerSkikoComposeImplementation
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
    private val sourceDirectories = listOf(
        "composeApp/src/commonMain/kotlin/io/tripventory/compose/art",
        "shared/src/commonMain/kotlin/io/tripventory/shared/art"
    )

    // Fingerprint actual working-tree bytes, including uncommitted changes.
    // Git blob framing makes the source identity reproducible without invoking Git.
    internal fun gitBlobSha(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update("blob ${bytes.size}\u0000".toByteArray(Charsets.UTF_8))
        return digest.digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun currentVersion(): String {
        val root = generateSequence(File(".").canonicalFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile && File(it, sourceDirectories.first()).isDirectory }
            ?: error("Cannot locate renderer sources; refusing to validate unbound artwork")
        return sourceVersion(root)
    }

    internal fun sourceVersion(root: File): String {
        val sources = sourceDirectories.flatMap { dir ->
            val sourceDir = File(root, dir)
            require(sourceDir.isDirectory) { "Missing renderer source directory: $dir" }
            sourceDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        } + File(root, "gradle/libs.versions.toml")
        val manifest = sources.sortedBy { it.relativeTo(root).invariantSeparatorsPath }.joinToString("\n") { file ->
            "${file.relativeTo(root).invariantSeparatorsPath}:${gitBlobSha(file.readBytes())}"
        }
        return "tv-place-art-v2-" + gitBlobSha(manifest.toByteArray(Charsets.UTF_8))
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
