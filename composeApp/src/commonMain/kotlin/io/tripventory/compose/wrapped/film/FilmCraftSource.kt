package io.tripventory.compose.wrapped.film

import androidx.compose.runtime.staticCompositionLocalOf
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.platformApiBaseUrl
import io.tripventory.compose.telemetry.applyFunnelPrivacy
import io.tripventory.compose.telemetry.createFunnelHttpClient

/** Null draws silhouettes and asks the network for nothing; only the running app provides a source. */
internal val LocalFilmCraftSource = staticCompositionLocalOf<FilmCraftSource?> { null }

/**
 * Pictures of vehicles from our own server. They are the same for everybody: the request has no account and says nothing about a
 * journey. Nothing is created or requested before the first film opens. Files read once stay in memory until the app closes.
 */
internal class FilmCraftSource(
    private val baseUrl: String = platformApiBaseUrl(),
    private val client: () -> HttpClient = { createFunnelHttpClient {} },
) {
    private val http by lazy(LazyThreadSafetyMode.NONE) { client() }
    private val files = HashMap<String, ByteArray>()

    suspend fun read(name: String): ByteArray? = files[name] ?: cancellableRunCatching {
        val response = http.get("$baseUrl/craft/$name") { applyFunnelPrivacy() }
        // A server without the pictures may answer with the page of the app.
        val html = response.contentType()?.match(ContentType.Text.Html) == true
        if (response.status != HttpStatusCode.OK || html) null else response.bodyAsBytes().also { files[name] = it }
    }.getOrNull()
}
