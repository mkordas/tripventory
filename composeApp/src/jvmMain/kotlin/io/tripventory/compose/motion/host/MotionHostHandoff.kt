package io.tripventory.compose.motion.host

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Handoff from the signed-in Studio to the local exporter (TV-542). Carries only the immutable revision identity
 * and the hash the user authorized: never tokens, cookies, passwords, paths or private history. Unknown keys are
 * rejected so a secret can not ride along unnoticed.
 */
@Serializable
data class MotionHostHandoff(
    val revisionId: String,
    val revisionNumber: Long,
    /** Manifest hash the server authorized (script + profile + mode + frame count). */
    val manifestHash: String,
    /** Authorization is only valid until this instant (epoch ms); offline use never extends it. */
    @SerialName("authorizedUntilMs") val authorizedUntilMs: Long,
    /** True for synthetic fixtures that run without a server authority (development only). */
    val synthetic: Boolean = false,
    val acceptLegacyResample: Boolean = false,
) {
    companion object {
        const val INVALID = "Invalid handoff: unknown or invalid fields"
        private val strict = Json { ignoreUnknownKeys = false; isLenient = false }

        fun parse(text: String): Result<MotionHostHandoff> = try {
            Result.success(strict.decodeFromString(serializer(), text).also(::validate))
        } catch (e: SerializationException) {
            Result.failure(IllegalArgumentException(INVALID))
        } catch (e: IllegalArgumentException) {
            Result.failure(IllegalArgumentException(INVALID))
        }

        private fun validate(h: MotionHostHandoff) {
            require(h.revisionId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "revisionId" }
            require(h.revisionNumber > 0) { "revisionNumber" }
            require(h.manifestHash.matches(Regex("[0-9a-f]{64}"))) { "manifestHash" }
        }
    }
}
