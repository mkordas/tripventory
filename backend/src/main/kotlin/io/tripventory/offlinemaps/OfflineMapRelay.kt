package io.tripventory.offlinemaps

import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Flow
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

internal data class PackRange(val start: Long, val end: Long, val total: Long) {
    val length: Int get() = (end - start + 1).toInt()
    val requestHeader: String get() = "bytes=$start-$end"
    val contentRange: String get() = "bytes $start-$end/$total"

    companion object {
        private val format = Regex("bytes=([0-9]{1,19})-([0-9]{1,19})")
        fun parse(values: List<String>, total: Long): PackRange? {
            val match = format.matchEntire(values.singleOrNull() ?: return null) ?: return null
            val start = match.groupValues[1].toLongOrNull() ?: return null
            val end = match.groupValues[2].toLongOrNull() ?: return null
            if (start < 0 || end < start || end >= total || end - start >= OFFLINE_MAP_MAX_RANGE) return null
            return PackRange(start, end, total)
        }
    }
}

internal data class RelayUpstreamResponse(val status: Int, val headers: Map<String, List<String>>, val body: ByteArray) {
    fun single(name: String): String? = headers.filterKeys { it.equals(name, true) }.values.flatten().singleOrNull()
    fun matches(range: PackRange): Boolean =
        status == 206 && single("Content-Range") == range.contentRange &&
            single("Content-Length") == range.length.toString() &&
            headers.filterKeys { it.equals("Content-Encoding", true) }.values.flatten().let {
                it.isEmpty() || it.singleOrNull()?.equals("identity", true) == true
            }
}

internal fun interface RelayUpstream {
    fun get(uri: URI, range: PackRange, timeout: Duration): RelayUpstreamResponse
}

/** Cancels before reading a rejected response body, and rejects oversized/short bodies before sending any bytes downstream. */
internal class BoundedRangeBody(private val expected: Int?) : HttpResponse.BodySubscriber<ByteArray> {
    private val result = CompletableFuture<ByteArray>()
    private var subscription: Flow.Subscription? = null
    private val bytes = ByteArrayOutputStream(expected ?: 0)
    override fun getBody() = result
    override fun onSubscribe(value: Flow.Subscription) {
        subscription = value
        if (expected == null) {
            value.cancel()
            result.complete(ByteArray(0))
        } else value.request(1)
    }
    override fun onNext(items: List<ByteBuffer>) {
        if (result.isDone) return
        val cap = checkNotNull(expected)
        if (items.sumOf { it.remaining().toLong() } > cap.toLong() - bytes.size()) {
            subscription?.cancel()
            result.completeExceptionally(IllegalStateException("Offline map range exceeds approved size"))
            return
        }
        items.forEach { item ->
            val buffer = ByteArray(item.remaining())
            item.get(buffer)
            bytes.write(buffer)
        }
        subscription?.request(1)
    }
    override fun onError(error: Throwable) { result.completeExceptionally(error) }
    override fun onComplete() {
        if (bytes.size() == expected) result.complete(bytes.toByteArray())
        else result.completeExceptionally(IllegalStateException("Offline map range was incomplete"))
    }
}

internal class GitHubRangeUpstream : RelayUpstream {
    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(4))
        .followRedirects(HttpClient.Redirect.NEVER)
        .proxy(object : java.net.ProxySelector() {
            override fun select(uri: URI) = listOf(java.net.Proxy.NO_PROXY)
            override fun connectFailed(uri: URI, sa: java.net.SocketAddress, ioe: java.io.IOException) = Unit
        })
        // No cookie handler, credentials, authenticator, or referrer; only fixed Range and encoding.
        .build()

    override fun get(uri: URI, range: PackRange, timeout: Duration): RelayUpstreamResponse {
        val request = HttpRequest.newBuilder(uri).timeout(timeout)
            .header("Range", range.requestHeader)
            .header("Accept-Encoding", "identity")
            .GET().build()
        val future = client.sendAsync(request) { info ->
            val metadata = RelayUpstreamResponse(info.statusCode(), info.headers().map(), ByteArray(0))
            BoundedRangeBody(range.length.takeIf { metadata.matches(range) })
        }
        try {
            val response = future.get(timeout.toMillis().coerceAtLeast(1), TimeUnit.MILLISECONDS)
            return RelayUpstreamResponse(response.statusCode(), response.headers().map(), response.body())
        } finally {
            if (!future.isDone) future.cancel(true)
        }
    }
}

internal class OfflineMapRelay(
    private val upstream: RelayUpstream,
    private val maximumConcurrent: Int = 3,
    private val timeBudget: Duration = Duration.ofSeconds(15),
) {
    private val slots = Semaphore(maximumConcurrent, true)

    data class Result(val status: Int, val body: ByteArray = ByteArray(0), val retryAfter: String? = null)

    fun read(pack: ApprovedCountryPack, range: PackRange): Result {
        if (range.total != pack.bytes || PackRange.parse(listOf(range.requestHeader), pack.bytes) != range) return Result(416)
        if (!slots.tryAcquire()) return Result(503, retryAfter = "5")
        try {
            val deadline = System.nanoTime() + timeBudget.toNanos()
            fun fetch(uri: URI): RelayUpstreamResponse {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) throw java.util.concurrent.TimeoutException()
                return upstream.get(uri, range, Duration.ofNanos(remaining))
            }
            val asset = URI.create("https://github.com/mkordas/tripventory/releases/download/map-tiles-${pack.edition}/${pack.key}.pack")
            var response = fetch(asset)
            if (response.status in setOf(301, 302, 303, 307, 308)) {
                val location = response.single("Location") ?: return Result(502)
                val redirected = safeRedirect(location) ?: return Result(502)
                response = fetch(redirected)
            }
            // Never forward an upstream redirect, error body, signed URL or sensitive response header.
            if (response.status == 429) return Result(429, retryAfter =
                response.single("Retry-After")?.toLongOrNull()?.takeIf { it > 0 }?.toString() ?: "60")
            if (response.status == 401 || response.status == 403) return Result(response.status)
            if (!response.matches(range) || response.body.size != range.length) return Result(502)
            return Result(206, response.body)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return Result(503)
        } catch (_: java.util.concurrent.TimeoutException) {
            return Result(504)
        } catch (failure: java.util.concurrent.ExecutionException) {
            return Result(if (failure.cause is java.net.http.HttpTimeoutException) 504 else 502)
        } catch (_: java.net.http.HttpTimeoutException) {
            return Result(504)
        } catch (_: Exception) {
            // Exception strings may contain signed release-asset query parameters: do not log or expose them.
            return Result(502)
        } finally {
            slots.release()
        }
    }

    private fun safeRedirect(location: String): URI? = runCatching {
        val uri = URI.create(location)
        require(uri.scheme == "https" && uri.host == "release-assets.githubusercontent.com" &&
            uri.rawAuthority == "release-assets.githubusercontent.com")
        require(uri.rawUserInfo == null && uri.port == -1 && uri.fragment == null)
        require(uri.rawPath.matches(Regex("/github-production-release-asset/[0-9]+/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")))
        require(uri.normalize() == uri && location.length <= 8192)
        uri
    }.getOrNull()
}
