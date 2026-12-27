package io.tripventory.compose.explore.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import io.ktor.client.plugins.HttpTimeout
import io.tripventory.compose.telemetry.createFunnelHttpClient
import io.tripventory.shared.earth.EarthImageryDecision
import io.tripventory.shared.earth.EarthImageryDescriptor
import io.tripventory.shared.earth.EarthImageryPermissionStatus
import io.tripventory.shared.earth.EarthImageryRequest
import io.tripventory.shared.earth.EarthImagerySelection
import io.tripventory.shared.earth.EarthImageryUse
import io.tripventory.shared.earth.EarthRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.time.Clock

internal const val EARTH_TILE_BYTES = 256L * 256 * 4
private const val REENTRY_MS = 15_000L

internal sealed interface EarthTexture<out T> {
    data object Unavailable : EarthTexture<Nothing>
    // The decision carries the exact footprint, native scale, vintage, credit and expiry.
    class Ready<T>(val image: T, val decision: EarthImageryDecision.Allowed) : EarthTexture<T>
}

internal class EarthSession {
    private val disabled = mutableSetOf<String>()
    private val blockedUntil = mutableMapOf<String, Long>()
    private val failed = mutableMapOf<EarthImageryRequest, Long>()
    // Session denials affect every surface, including those with already-decoded pixels.
    private val denialObservers = mutableSetOf<(String) -> Unit>()

    fun observeDenial(observer: (String) -> Unit): () -> Unit {
        denialObservers += observer
        return { denialObservers -= observer }
    }

    fun denied(source: String) = source in disabled
    fun blocked(source: String, now: Long) = denied(source) || now < (blockedUntil[source] ?: Long.MIN_VALUE)
    fun cooling(key: EarthImageryRequest, now: Long) = failed[key]?.let { now - it < REENTRY_MS } == true

    fun failure(key: EarthImageryRequest, response: EarthResponse, now: Long) {
        failed.entries.removeAll { now - it.value >= REENTRY_MS }
        failed[key] = now
        val source = key.sourceId
        when (response.status) {
            401, 403 -> if (disabled.add(source)) denialObservers.toList().forEach { it(source) }
            429 -> blockedUntil[source] = maxOf(
                blockedUntil[source] ?: Long.MIN_VALUE, retryDeadline(response.retryAfter, now),
            )
        }
    }
}

private val earthSession = EarthSession()

/** One visible batch per map. Synthetic jobs have no access to the production HTTP client. */
internal class EarthJob(
    val decision: EarthImageryDecision.Allowed,
    val valid: () -> Boolean,
    val fetch: suspend () -> EarthResponse,
)

internal class EarthTileLoader<T : Any>(
    scope: CoroutineScope,
    private val budget: ImageBudget,
    private val session: EarthSession,
    private val now: () -> Long,
    private val decode: (ByteArray) -> T?,
    private val shutdown: () -> Unit = {},
) {
    private val loads = VisibleLoads<EarthImageryRequest>(scope)
    private var visible = emptyMap<EarthImageryRequest, EarthJob>()
    private val failedHere = mutableSetOf<EarthImageryRequest>()
    private var closed = false
    var version by mutableIntStateOf(0)
        private set
    private val cache = ImageLru<EarthImageryRequest, T>(budget, Long.MAX_VALUE, now, { it in visible }) {
        version++
    }

    private val stopObservingDenial = session.observeDenial { source ->
        cache.removeWhere { it.sourceId == source }
        // Keep the reporting job alive through its final state update; pending fetches
        // observe the session denial before admission and after returning.
        version++
    }

    /** A missing decoded image can be pending or terminally unavailable; never report it as drawn. */
    fun pending(key: EarthImageryRequest): Boolean = loads.contains(key)

    fun peek(key: EarthImageryRequest): EarthTexture<T> {
        val job = visible[key] ?: return EarthTexture.Unavailable
        if (!job.valid() || session.denied(key.sourceId)) {
            cache.remove(key)
            return EarthTexture.Unavailable
        }
        val image = cache[key] ?: return EarthTexture.Unavailable
        return EarthTexture.Ready(image, job.decision)
    }

    /** Recomposition and a stationary viewport never reopen a failed request. */
    fun request(jobs: Collection<EarthJob>, online: Boolean, retry: Boolean = false) {
        if (closed) return
        cache.pruneInvalid()
        if (!online) cache.removeWhere { true }
        visible = if (!online) emptyMap() else jobs.asSequence()
            .filter { it.valid() }
            .distinctBy { it.decision.request }
            .take(MAX_VISIBLE_TILES)
            .associateBy { it.decision.request }
        loads.retain(visible.keys)
        failedHere.retainAll(visible.keys)
        for ((key, job) in visible) {
            if (cache[key] != null) continue
            val time = now()
            if (session.blocked(key.sourceId, time) || (!retry && (key in failedHere || session.cooling(key, time)))) {
                failedHere.add(key)
                continue
            }
            loads.start(key) {
                budget.fetching {
                    if (!job.valid()) return@fetching
                    // A different request can exhaust the source while this one waits for a permit.
                    if (session.blocked(key.sourceId, now())) {
                        failedHere.add(key)
                        version++
                        return@fetching
                    }
                    val response = job.fetch()
                    currentCoroutineContext().ensureActive()
                    // A source denial or rate limit applies to this session even if
                    // the particular imagery lease expired while its response arrived.
                    when (response.status) {
                        401, 403, 429 -> {
                            if (!session.denied(key.sourceId)) {
                                failedHere.add(key)
                                session.failure(key, response, now())
                                version++
                            }
                            return@fetching
                        }
                    }
                    if (!job.valid() || session.denied(key.sourceId)) return@fetching
                    val bytes = response.jpeg
                    val admission = if (bytes == null) ImageAdmission.INVALID else cache.admit(key, EARTH_TILE_BYTES,
                        valid = { job.valid() && !session.denied(key.sourceId) }) { decode(bytes) }
                    if (admission == ImageAdmission.STORED) {
                        failedHere.remove(key)
                    } else {
                        // Expiry during decode is not a provider failure; a new
                        // valid lease must be able to request this key normally.
                        if (!job.valid() || session.denied(key.sourceId)) return@fetching
                        failedHere.add(key)
                        // A local globe reservation may temporarily exhaust the
                        // image budget; don't apply a provider cooldown to other surfaces.
                        if (admission != ImageAdmission.NO_BUDGET) session.failure(key, response, now())
                        version++
                    }
                }
            }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        stopObservingDenial()
        visible = emptyMap()
        loads.retain(emptySet())
        cache.clear()
        shutdown()
    }
}

/** Only an opaque registry authorization can reach this dedicated anonymous client. */
internal class EarthImageryLoader(scope: CoroutineScope) {
    private val client = lazy {
        createFunnelHttpClient {
            followRedirects = false
            install(HttpTimeout) { requestTimeoutMillis = 15_000 }
            expectSuccess = false
        }
    }
    private val loader = EarthTileLoader<ImageBitmap>(
        scope, mapImages, earthSession, { Clock.System.now().toEpochMilliseconds() },
        decode = { data ->
            runCatching { data.decodeToImageBitmap() }.getOrNull()?.takeIf { it.width == 256 && it.height == 256 }
        },
        shutdown = { if (client.isInitialized()) client.value.close() },
    )
    val version get() = loader.version
    fun peek(key: EarthImageryRequest) = loader.peek(key)
    fun pending(key: EarthImageryRequest) = loader.pending(key)
    fun close() = loader.close()

    /** This path accepts only the local generated fixture and never initializes the HTTP client. */
    fun requestSynthetic(
        fixture: SyntheticEarthFixture,
        decisions: Collection<EarthImageryDecision.Allowed>,
        canRequest: (EarthImageryDescriptor) -> Boolean,
    ) {
        val active = fixture.eligible() && canRequest(fixture.descriptor)
        val jobs = if (!active) emptyList() else decisions.filter { it.descriptor == fixture.descriptor }
            .map { decision -> fixture.job(decision) { canRequest(decision.descriptor) } }
        loader.request(jobs, active)
    }

    fun request(
        selections: Collection<EarthImagerySelection>,
        networkEnabled: Boolean = false,
        retry: Boolean = false,
        canRequest: (EarthImageryDescriptor) -> Boolean = { true },
    ) {
        val jobs = if (!networkEnabled) emptyList() else selections.filterIsInstance<EarthImagerySelection.Online>()
            .mapNotNull { selection ->
                val decision = selection.decision
                if (decision.use != EarthImageryUse.DISPLAY && decision.use != EarthImageryUse.SAMPLING_3D ||
                    decision.descriptor.permissions.memory != EarthImageryPermissionStatus.ALLOWED
                ) return@mapNotNull null
                fun url() = if (canRequest(decision.descriptor)) EarthRegistry.tileUrl(selection, Clock.System.now()) else null
                EarthJob(decision, { url() != null }) {
                    val destination = url() ?: return@EarthJob EarthResponse()
                    client.value.fetchEarth(destination, decision.descriptor.networkDestination)
                }
            }
        loader.request(jobs, networkEnabled, retry)
    }
}
