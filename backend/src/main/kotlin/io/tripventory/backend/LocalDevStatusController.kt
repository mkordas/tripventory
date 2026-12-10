package io.tripventory.backend

import io.tripventory.shared.api.DevReloadState
import io.tripventory.shared.api.DevStatusDto
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.SmartLifecycle
import org.springframework.context.annotation.Profile
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import tools.jackson.databind.ObjectMapper
import java.io.File
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class DevStatusUpdateRequest(
    val branch: String? = null,
    val revision: String? = null,
    val dirty: Boolean? = null,
    val status: DevReloadState? = null,
    val buildId: String? = null,
    val liveReloadEnabled: Boolean? = null,
    val message: String? = null
)

/**
 * Local-only endpoint exposing the active git branch/revision and live-reload SSE notifications.
 * Never registered outside the `local` Spring profile.
 */
@RestController
@Profile("local")
@RequestMapping("/api/v1/dev")
class LocalDevStatusController(
    private val objectMapper: ObjectMapper,
    @Value("\${tripventory.local.dev.branch:}") initialBranch: String = "",
    @Value("\${tripventory.local.dev.revision:}") initialRevision: String = "",
    @Value("\${tripventory.local.dev.dirty:false}") initialDirty: Boolean = false,
    @Value("\${tripventory.local.dev.build-id:}") initialBuildId: String = "",
    @Value("\${tripventory.local.dev.live-reload-enabled:false}") initialLiveReloadEnabled: Boolean = false
) : SmartLifecycle {

    private val running = AtomicBoolean(true)
    private val emitters = CopyOnWriteArrayList<SseEmitter>()
    private val currentStatus: AtomicReference<DevStatusDto>

    init {
        val detected = if (initialBranch.isBlank() || initialRevision.isBlank()) detectGitMetadata() else null
        val branch = initialBranch.trim().ifEmpty { detected?.branch ?: "local" }
        val revision = initialRevision.trim().ifEmpty { detected?.revision ?: "dev" }
        val dirty = if (initialBranch.isBlank() && initialRevision.isBlank()) (detected?.dirty ?: initialDirty) else initialDirty // unknown (null) falls back to the configured value
        val buildId = initialBuildId.trim().ifEmpty { Instant.now().toEpochMilli().toString() }
        currentStatus = AtomicReference(
            DevStatusDto(
                branch = branch,
                revision = revision,
                dirty = dirty,
                status = DevReloadState.READY,
                buildId = buildId,
                liveReloadEnabled = initialLiveReloadEnabled,
                message = null,
                updatedAt = Instant.now().toString()
            )
        )
    }

    @GetMapping("/status")
    fun status(): ResponseEntity<DevStatusDto> =
        ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(currentStatus.get())

    @PostMapping("/status", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun updateStatus(@RequestBody request: DevStatusUpdateRequest): ResponseEntity<DevStatusDto> {
        val updated = currentStatus.updateAndGet { prev ->
            prev.copy(
                branch = request.branch?.trim()?.takeIf(String::isNotEmpty) ?: prev.branch,
                revision = request.revision?.trim()?.takeIf(String::isNotEmpty) ?: prev.revision,
                dirty = request.dirty ?: prev.dirty,
                status = request.status ?: prev.status,
                buildId = request.buildId?.trim()?.takeIf(String::isNotEmpty) ?: prev.buildId,
                liveReloadEnabled = request.liveReloadEnabled ?: prev.liveReloadEnabled,
                message = request.message,
                updatedAt = Instant.now().toString()
            )
        }
        broadcast(updated)
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(updated)
    }

    // JSON-only: a body-less cross-site form POST needs no CORS preflight and must not be able to flip the state.
    @PostMapping("/restarting", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun notifyRestarting(@RequestBody(required = false) request: DevStatusUpdateRequest?): ResponseEntity<DevStatusDto> {
        val updated = currentStatus.updateAndGet { prev ->
            prev.copy(
                branch = request?.branch?.trim()?.takeIf(String::isNotEmpty) ?: prev.branch,
                revision = request?.revision?.trim()?.takeIf(String::isNotEmpty) ?: prev.revision,
                dirty = request?.dirty ?: prev.dirty,
                status = DevReloadState.REBUILDING,
                message = request?.message ?: "Restarting backend...",
                updatedAt = Instant.now().toString()
            )
        }
        broadcast(updated)
        closeAllEmitters()
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(updated)
    }

    @GetMapping("/events", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun events(): SseEmitter {
        val emitter = SseEmitter(0L)
        emitters.add(emitter)
        emitter.onCompletion { emitters.remove(emitter) }
        emitter.onTimeout {
            emitters.remove(emitter)
            runCatching { emitter.complete() }
        }
        emitter.onError { emitters.remove(emitter) }
        sendTo(emitter, currentStatus.get())
        return emitter
    }

    private fun broadcast(dto: DevStatusDto) {
        val payload = objectMapper.writeValueAsString(dto)
        for (emitter in emitters) {
            try {
                emitter.send(SseEmitter.event().name("status").data(payload, MediaType.APPLICATION_JSON))
            } catch (_: Exception) {
                emitters.remove(emitter)
                runCatching { emitter.complete() }
            }
        }
    }

    private fun sendTo(emitter: SseEmitter, dto: DevStatusDto) {
        val payload = objectMapper.writeValueAsString(dto)
        try {
            emitter.send(SseEmitter.event().name("status").data(payload, MediaType.APPLICATION_JSON))
        } catch (_: Exception) {
            emitters.remove(emitter)
            runCatching { emitter.complete() }
        }
    }

    private fun closeAllEmitters() {
        val active = emitters.toList()
        emitters.clear()
        for (emitter in active) {
            runCatching { emitter.complete() }
        }
    }

    override fun start() {
        running.set(true)
    }

    override fun stop() {
        running.set(false)
        closeAllEmitters()
    }

    override fun isRunning(): Boolean = running.get()

    /** Stop before Spring Boot's WebServerGracefulShutdownLifecycle so open SSE streams never delay shutdown. */
    override fun getPhase(): Int = Int.MAX_VALUE

    internal data class GitMetadata(val branch: String, val revision: String, val dirty: Boolean?)

    companion object {
        internal fun detectGitMetadata(workingDir: File = File(".")): GitMetadata? {
            val branch = runGit(workingDir, "rev-parse", "--abbrev-ref", "HEAD") ?: return null
            val revision = runGit(workingDir, "rev-parse", "--short", "HEAD") ?: return null
            val dirty = runGit(workingDir, "status", "--porcelain")?.isNotBlank()
            return GitMetadata(branch = branch, revision = revision, dirty = dirty)
        }

        private fun runGit(workingDir: File, vararg args: String): String? {
            // Output goes to a temp file, not a pipe: a large `git status` would otherwise fill the pipe buffer and stall.
            val out = File.createTempFile("tv-git", ".out")
            return try {
                val process = ProcessBuilder(listOf("git") + args)
                    .directory(workingDir)
                    .redirectErrorStream(true)
                    .redirectOutput(out)
                    .start()
                if (!process.waitFor(2, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    null
                } else if (process.exitValue() != 0) {
                    null
                } else {
                    out.readText().trim()
                }
            } catch (_: Exception) {
                null
            } finally {
                out.delete()
            }
        }
    }
}
