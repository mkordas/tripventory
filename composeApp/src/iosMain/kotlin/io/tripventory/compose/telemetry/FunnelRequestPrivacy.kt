package io.tripventory.compose.telemetry

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.engine.darwin.KtorNSURLSessionDelegate
import io.ktor.client.request.HttpRequestBuilder
import platform.Foundation.NSHTTPCookieAcceptPolicy
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration

/** Uses an ephemeral NSURLSession with cookie storage, cookie sending/acceptance, and URL cache disabled. */
internal actual fun createFunnelHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient =
    HttpClient(Darwin) {
        engine {
            val sessionConfig = NSURLSessionConfiguration.ephemeralSessionConfiguration().apply {
                HTTPShouldSetCookies = false
                HTTPCookieStorage = null
                URLCache = null
                HTTPCookieAcceptPolicy = NSHTTPCookieAcceptPolicy.NSHTTPCookieAcceptPolicyNever
            }
            val delegate = KtorNSURLSessionDelegate()
            val session = NSURLSession.sessionWithConfiguration(
                configuration = sessionConfig,
                delegate = delegate,
                delegateQueue = null,
            )
            usePreconfiguredSession(session, delegate)
        }
        configure()
    }

// Dedicated native client does not install cookie/auth/referrer or retry plugins.
internal actual fun HttpRequestBuilder.applyFunnelPrivacy() = Unit
