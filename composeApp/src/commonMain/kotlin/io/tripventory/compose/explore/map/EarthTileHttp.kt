package io.tripventory.compose.explore.map

import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.fromHttpToGmtDate
import io.ktor.utils.io.readRemaining
import io.tripventory.compose.telemetry.applyFunnelPrivacy
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray

internal class EarthResponse(val status: Int = 0, val jpeg: ByteArray? = null, val retryAfter: String? = null)

internal fun retryDeadline(value: String?, now: Long): Long {
    val raw = value?.trim().orEmpty()
    if (raw.isNotEmpty() && raw.all { it in '0'..'9' }) {
        val seconds = raw.toLongOrNull() ?: return Long.MAX_VALUE
        if (seconds > (Long.MAX_VALUE - now.coerceAtLeast(0)) / 1000) return Long.MAX_VALUE
        return now + seconds * 1000
    }
    return runCatching { raw.fromHttpToGmtDate().timestamp }.getOrNull() ?: (now + 15_000)
}

/** Registry builds the entire URL. Fail closed even on same-origin redirects. */
internal suspend fun HttpClient.fetchEarth(url: String, host: String): EarthResponse {
    if (!url.startsWith("https://$host/")) return EarthResponse()
    return try {
        prepareGet(url) { applyFunnelPrivacy() }.execute { response ->
            val status = response.status.value
            val headers = response.headers
            when {
                status != 200 -> EarthResponse(status, retryAfter = headers[HttpHeaders.RetryAfter])
                headers[HttpHeaders.ContentType]?.substringBefore(';')?.trim()?.lowercase() != "image/jpeg" ->
                    EarthResponse(status)
                (headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: 0) > MAX_TILE_BYTES -> EarthResponse(status)
                else -> {
                    val bytes = response.bodyAsChannel().readRemaining(MAX_TILE_BYTES + 1L).readByteArray()
                    EarthResponse(status, bytes.takeIf(::isEarthJpeg))
                }
            }
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        EarthResponse()
    }
}

/** Walk length-delimited JPEG headers, skipping embedded thumbnails. No zero-height/DNL frames. */
internal fun isEarthJpeg(data: ByteArray): Boolean {
    fun byte(i: Int) = data[i].toInt() and 255
    fun word(i: Int) = byte(i) * 256 + byte(i + 1)
    if (data.size !in 16..MAX_TILE_BYTES || word(0) != 0xffd8 || word(data.size - 2) != 0xffd9) return false
    var i = 2
    var frame = false
    while (i + 3 < data.size) {
        if (byte(i++) != 255) return false
        while (i < data.size && byte(i) == 255) i++
        if (i + 2 >= data.size) return false
        val marker = byte(i++)
        val length = word(i)
        if (length < 2 || i + length > data.size - 2) return false
        when (marker) {
            0xc0, 0xc1, 0xc2 -> {
                if (frame || length < 11 || byte(i + 2) != 8 || word(i + 3) != 256 || word(i + 5) != 256) return false
                val channels = byte(i + 7)
                if (channels !in 1..3 || length != 8 + channels * 3) return false
                frame = true
            }
            0xda -> return frame && length >= 8 && i + length < data.size - 2
            0xc4, 0xdb, 0xdd, 0xfe, in 0xe0..0xef -> Unit
            else -> return false
        }
        i += length
    }
    return false
}
