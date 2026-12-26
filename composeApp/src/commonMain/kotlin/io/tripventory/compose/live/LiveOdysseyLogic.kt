package io.tripventory.compose.live

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.PublicLiveMomentDto
import io.tripventory.shared.api.PublicLivePageDto
import io.tripventory.shared.livemoments.LiveMomentText
import io.tripventory.shared.livemoments.LiveMomentTextValues
import kotlinx.serialization.json.Json
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** Header that carries the link token; the token is never in a URL a server sees (`docs/architecture/LIVE_MOMENTS.md`). */
internal const val LIVE_LINK_HEADER = "Tripventory-Live-Link"
internal const val LIVE_PUBLIC_PATH = "/api/v1/public/live"

internal sealed interface LiveOdysseyResult {
    data class Page(val page: PublicLivePageDto) : LiveOdysseyResult
    /** Unknown, expired or revoked: the server answers all three identically, so the page does too. */
    data object Gone : LiveOdysseyResult
    data object Failed : LiveOdysseyResult
}

internal fun interface LiveOdysseySource {
    suspend fun load(token: String): LiveOdysseyResult
}

/** Reads `GET /api/v1/public/live` with the token in [LIVE_LINK_HEADER] only: no credentials, cookies or analytics. */
internal class KtorLiveOdysseySource(
    private val baseUrl: String,
    private val http: HttpClient = defaultClient(),
) : LiveOdysseySource {
    override suspend fun load(token: String): LiveOdysseyResult = try {
        val response = http.get("$baseUrl$LIVE_PUBLIC_PATH") { header(LIVE_LINK_HEADER, token) }
        when {
            response.status.isSuccess() -> LiveOdysseyResult.Page(response.body())
            response.status == HttpStatusCode.NotFound -> LiveOdysseyResult.Gone
            else -> LiveOdysseyResult.Failed
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        LiveOdysseyResult.Failed
    }

    companion object {
        fun defaultClient() = HttpClient {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
    }
}

internal sealed interface LiveOdysseyState {
    data object Loading : LiveOdysseyState
    data object Expired : LiveOdysseyState
    data object Error : LiveOdysseyState
    data class Ready(val page: PublicLivePageDto, val fetchedAtEpochSeconds: Long) : LiveOdysseyState
}

/** The newest moment first, then the earlier ones, newest first. The server returns at most 50. */
internal fun PublicLivePageDto.latestAndTrail(): Pair<PublicLiveMomentDto?, List<PublicLiveMomentDto>> {
    // The server orders by (visible_at, id) descending for a first page; be defensive and keep that order.
    val list = moments
    return list.firstOrNull() to list.drop(1)
}

/** Localized one-line text for a moment from the seven bundled template packs; falls back to the place name. */
internal fun liveMomentLine(moment: PublicLiveMomentDto, strings: UiStrings): String {
    val code = strings.language.code
    val packs = mapOf(code to strings.ownTranslations())
    val values = LiveMomentTextValues(
        placeName = moment.placeName,
        localTime = moment.localTime,
        ordinal = moment.ordinal,
        denominator = moment.denominator,
        count = moment.count,
    )
    return LiveMomentText.renderMoment(moment.kind, values, packs, code)
        ?: moment.placeName?.takeIf(String::isNotBlank)
        ?: ""
}

private fun two(value: Int) = value.toString().padStart(2, '0')

/** `HH:mm` of [epochSeconds] in the viewer's own time zone. */
internal fun liveClockTime(epochSeconds: Long, zone: TimeZone = TimeZone.currentSystemDefault()): String {
    val local = Instant.fromEpochSeconds(epochSeconds).toLocalDateTime(zone)
    return "${two(local.hour)}:${two(local.minute)}"
}

/** `d MMM` of an ISO instant in the viewer's own zone, or null when it does not parse. */
internal fun liveExpiryDay(expiresAt: String, strings: UiStrings, zone: TimeZone = TimeZone.currentSystemDefault()): String? {
    val instant = runCatching { Instant.parse(expiresAt) }.getOrNull() ?: return null
    val local = instant.toLocalDateTime(zone)
    return "${local.day} ${strings.shortMonthName(local.month.ordinal + 1)}"
}
