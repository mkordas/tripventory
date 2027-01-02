package io.tripventory.e2e

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.microsoft.playwright.Browser
import com.microsoft.playwright.BrowserContext
import com.microsoft.playwright.Page
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.time.Duration
import java.util.ArrayDeque
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.LockSupport

/**
 * Native input to one synthetic Chromium test page, through a bounded, asynchronous CDP transport.
 * Playwright keeps its private automation pipe; its synchronous mouse RPC remains the default
 * for every other test. No external URL, reused profile, user session, or origin override.
 */
internal class NativeChromiumMouse private constructor(
    private val transport: NativeCdpTransport,
    private val sessionId: String,
) : AutoCloseable {
    private val commandTimeoutSeconds = 10L

    private fun mouse(type: String, x: Double, y: Double, button: String, buttons: Int): CompletableFuture<JsonObject> =
        transport.submit("Input.dispatchMouseEvent", JsonObject().apply {
            addProperty("type", type)
            addProperty("x", x)
            addProperty("y", y)
            addProperty("button", button)
            addProperty("buttons", buttons)
            addProperty("pointerType", "mouse")
            if (type != "mouseMoved") addProperty("clickCount", 1)
        }, sessionId)

    /**
     * Submit paced moves without waiting for their rendering acknowledgements one at a time.
     * Bounded backpressure never becomes a burst: the next deadline is based on actual dispatch.
     * Press is acknowledged before the first move and every move before the normal release.
     */
    fun drag(x: Double, y: Double, steps: Int, frequencyHz: Int, deltaX: Double, deltaY: Double): List<Double> {
        require(steps in 1..512 && frequencyHz in 1..240)
        require(listOf(x, y, deltaX, deltaY).all { it.isFinite() })
        val interval = 1_000_000_000L / frequencyHz
        val inFlight = ArrayDeque<CompletableFuture<JsonObject>>()
        val driverTimes = ArrayList<Double>(steps)
        var lastX = x
        var lastY = y
        var pressed = false
        try {
            // Set the cleanup obligation before dispatch in case its acknowledgement is lost.
            pressed = true
            mouse("mousePressed", x, y, "left", 1).get(commandTimeoutSeconds, TimeUnit.SECONDS)
            var deadline = System.nanoTime() + interval
            repeat(steps) { index ->
                if (inFlight.size == 8) inFlight.removeFirst().get(commandTimeoutSeconds, TimeUnit.SECONDS)
                while (true) {
                    check(!Thread.currentThread().isInterrupted) { "Native input interrupted" }
                    val remaining = deadline - System.nanoTime()
                    if (remaining <= 0L) break
                    LockSupport.parkNanos(remaining)
                }
                val sent = System.nanoTime()
                lastX = x + (index + 1) * deltaX / steps
                lastY = y + (index + 1) * deltaY / steps
                driverTimes += sent / 1_000_000.0
                inFlight.addLast(mouse("mouseMoved", lastX, lastY, "none", 1))
                // Pace from the completed socket write, so a delayed send cannot
                // produce a catch-up burst on the next iteration.
                deadline = System.nanoTime() + interval
            }
            while (inFlight.isNotEmpty()) inFlight.removeFirst().get(commandTimeoutSeconds, TimeUnit.SECONDS)
            mouse("mouseReleased", lastX, lastY, "left", 0).get(commandTimeoutSeconds, TimeUnit.SECONDS)
            pressed = false
        } catch (failure: Throwable) {
            if (pressed) {
                try {
                    // Clear as many outstanding acknowledgements as possible before release.
                    while (inFlight.isNotEmpty()) {
                        inFlight.removeFirst().get(commandTimeoutSeconds, TimeUnit.SECONDS)
                    }
                } catch (drainFailure: Throwable) {
                    failure.addSuppressed(drainFailure)
                }
                try {
                    mouse("mouseReleased", lastX, lastY, "left", 0).get(commandTimeoutSeconds, TimeUnit.SECONDS)
                } catch (releaseFailure: Throwable) {
                    failure.addSuppressed(releaseFailure)
                }
            }
            throw failure
        }
        return driverTimes
    }

    override fun close() {
        try {
            transport.submit("Target.detachFromTarget", JsonObject().apply { addProperty("sessionId", sessionId) })
                .get(commandTimeoutSeconds, TimeUnit.SECONDS)
        } finally {
            transport.close()
        }
    }

    companion object {
        fun open(browser: Browser, context: BrowserContext, page: Page): NativeChromiumMouse {
            check(browser.browserType().name() == "chromium" && page.context() === context)
            // Obtain the exact automation profile and the exact tab identity from the
            // existing trusted Playwright connection, never enumerate another browser.
            val browserCdp = browser.newBrowserCDPSession()
            val arguments = try {
                browserCdp.send("Browser.getBrowserCommandLine").getAsJsonArray("arguments").map { it.asString }
            } finally {
                browserCdp.detach()
            }
            check("--enable-automation" in arguments && "--remote-debugging-pipe" in arguments &&
                "--remote-debugging-port=0" in arguments && "--remote-debugging-address=127.0.0.1" in arguments) {
                "Native input requires the isolated loopback fixture launch"
            }
            val profileArgument = arguments.single { it.startsWith("--user-data-dir=") }.substringAfter('=')
            val profile = Path.of(profileArgument).toRealPath()
            val temporary = Path.of(System.getProperty("java.io.tmpdir")).toRealPath()
            check(profile.startsWith(temporary) && profile.fileName.toString().startsWith("playwright_chromiumdev_profile-")) {
                "Native input requires a Playwright temporary profile"
            }
            val activePort = profile.resolve("DevToolsActivePort")
            check(Files.isRegularFile(activePort, LinkOption.NOFOLLOW_LINKS) && activePort.toRealPath().parent == profile && Files.size(activePort) <= 256L) {
                "Missing isolated fixture DevTools endpoint"
            }
            val endpoint = localDevToolsUri(Files.readAllLines(activePort))
            val pageCdp = context.newCDPSession(page)
            val target = try {
                pageCdp.send("Target.getTargetInfo").getAsJsonObject("targetInfo")
            } finally {
                pageCdp.detach()
            }
            val targetId = target["targetId"].asString
            val contextId = target["browserContextId"].asString
            check(targetId.isNotBlank() && contextId.isNotBlank() && target["type"].asString == "page")
            val currentPageUrl = page.url()
            val transport = NativeCdpTransport(endpoint)
            try {
                val remoteTarget = transport.submit("Target.getTargetInfo", JsonObject().apply {
                    addProperty("targetId", targetId)
                }).get(10, TimeUnit.SECONDS).getAsJsonObject("targetInfo")
                check(remoteTarget["targetId"].asString == targetId &&
                    remoteTarget["browserContextId"].asString == contextId &&
                    remoteTarget["type"].asString == "page" &&
                    remoteTarget["url"].asString == currentPageUrl
                ) { "Native input target does not match the current fixture page" }
                val attached = transport.submit("Target.attachToTarget", JsonObject().apply {
                    addProperty("targetId", targetId)
                    addProperty("flatten", true)
                }).get(10, TimeUnit.SECONDS)["sessionId"].asString
                check(attached.isNotBlank())
                return NativeChromiumMouse(transport, attached)
            } catch (failure: Throwable) {
                try {
                    transport.close()
                } catch (cleanup: Throwable) {
                    failure.addSuppressed(cleanup)
                }
                throw failure
            }
        }
    }
}

/** Only an ephemeral loopback Chromium DevToolsActivePort format is allowed. */
internal fun localDevToolsUri(lines: List<String>): URI {
    require(lines.size == 2) { "Invalid isolated fixture endpoint format" }
    val port = lines[0].toIntOrNull()
    require(port != null && port in 1024..65535)
    val path = lines[1]
    require(path.matches(Regex("/devtools/browser/[0-9a-fA-F-]{36}")))
    return URI.create("ws://127.0.0.1:$port$path")
}

private class NativeCdpTransport(endpoint: URI) : AutoCloseable, WebSocket.Listener {
    private val nextId = AtomicLong()
    private val pending = ConcurrentHashMap<Long, CompletableFuture<JsonObject>>()
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
        .proxy(ProxySelector.of(null)).build()
    private val socket: WebSocket
    private val text = StringBuilder()

    init {
        // Java validates all WebSocket framing; fail closed if this exact loopback
        // endpoint is unavailable. No Origin override or new process is introduced.
        try {
            socket = client.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5))
                .buildAsync(endpoint, this).get(5, TimeUnit.SECONDS)
        } catch (failure: Throwable) {
            client.close()
            throw failure
        }
    }

    fun submit(method: String, params: JsonObject, sessionId: String? = null): CompletableFuture<JsonObject> {
        check(pending.size < 12) { "Native CDP backpressure limit exceeded" }
        val id = nextId.incrementAndGet()
        val response = CompletableFuture<JsonObject>()
        pending[id] = response
        val message = JsonObject().apply {
            addProperty("id", id)
            addProperty("method", method)
            add("params", params)
            if (sessionId != null) addProperty("sessionId", sessionId)
        }
        try {
            // Wait for socket write only, NOT the browser response; writes remain ordered.
            socket.sendText(message.toString(), true).get(2, TimeUnit.SECONDS)
        } catch (failure: Throwable) {
            pending.remove(id)
            response.completeExceptionally(failure)
            throw failure
        }
        return response
    }

    override fun onOpen(webSocket: WebSocket) {
        webSocket.request(1)
    }

    override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
        try {
            check(text.length + data.length <= 64 * 1024) { "Oversized native CDP response" }
            text.append(data)
            if (last) {
                val message = JsonParser.parseString(text.toString()).asJsonObject
                text.setLength(0)
                val id = message["id"]?.asLong
                if (id != null) {
                    pending.remove(id)?.let { response ->
                        if (message.has("error")) {
                            // No arbitrary protocol payloads or browser details in CI logs.
                            response.completeExceptionally(IllegalStateException("Native CDP command $id failed"))
                        } else {
                            response.complete(message["result"]?.asJsonObject ?: JsonObject())
                        }
                    }
                }
            }
        } catch (failure: Throwable) {
            failPending(IllegalStateException("Invalid native CDP response"))
            webSocket.abort()
        } finally {
            webSocket.request(1)
        }
        return null
    }

    override fun onError(webSocket: WebSocket, error: Throwable) {
        failPending(error)
    }

    override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
        failPending(IllegalStateException("Native CDP socket closed"))
        return null
    }

    private fun failPending(error: Throwable) {
        pending.values.forEach { it.completeExceptionally(error) }
        pending.clear()
    }

    override fun close() {
        try {
            socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(2, TimeUnit.SECONDS)
        } finally {
            socket.abort()
            failPending(IllegalStateException("Native CDP transport closed"))
            client.close()
        }
    }
}
