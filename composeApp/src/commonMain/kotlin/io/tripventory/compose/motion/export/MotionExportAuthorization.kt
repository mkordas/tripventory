package io.tripventory.compose.motion.export

import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.CreateMotionProjectRequestDto
import io.tripventory.shared.api.MotionProjectRevisionDto
import io.tripventory.shared.api.MotionRevisionStatus
import io.tripventory.shared.domain.motion.MotionCanonical
import io.tripventory.shared.domain.motion.MotionDecodeResult
import io.tripventory.shared.domain.motion.MotionFactIds
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionProjectManifest
import io.tripventory.shared.domain.motion.MotionScript
import io.tripventory.shared.domain.motion.MotionScriptDecoder
import io.tripventory.shared.domain.motion.MotionTextHash
import kotlinx.serialization.Serializable

/** Subset of `/api/v1/motion/export-facts` needed by the client to submit an approved revision. */
@Serializable
data class MotionExportFactsDto(
    val privacySnapshotHash: String,
    val timeZonePolicy: String,
    val rulesVersion: String,
    val catalogueVersion: String,
    val snapshot: kotlinx.serialization.json.JsonElement? = null,
)

/** Verified server-authorized project revision whose script, facts and manifest hashes all matched locally. */
internal data class AuthorizedMotionRevision(
    val projectId: String,
    val revision: Int,
    val script: MotionScript,
    val scriptHash: String,
    val factsHash: String,
    val approvedFactsHash: String,
    val timeZonePolicy: String,
    val rulesVersion: String,
    val catalogueVersion: String,
    val manifestHash: String,
    val format: MotionFormat,
    val canonicalFacts: String? = null,
)

internal sealed interface MotionOwnerAccessResult {
    data object Authorized : MotionOwnerAccessResult
    data object Denied : MotionOwnerAccessResult
    data object Offline : MotionOwnerAccessResult
}

internal sealed interface MotionRevisionAuthorizationResult {
    data class Authorized(val revision: AuthorizedMotionRevision) : MotionRevisionAuthorizationResult
    data object Offline : MotionRevisionAuthorizationResult
    data object Unauthorized : MotionRevisionAuthorizationResult
    data object StaleFacts : MotionRevisionAuthorizationResult
    data object StaleRules : MotionRevisionAuthorizationResult
    data object Superseded : MotionRevisionAuthorizationResult
    data object InvalidManifest : MotionRevisionAuthorizationResult
    data object QuotaReached : MotionRevisionAuthorizationResult
}

/** Server authority port for owner desktop access and exact immutable revision verification. */
internal interface MotionExportAuthority {
    suspend fun checkOwnerDesktopAccess(): MotionOwnerAccessResult
    suspend fun authorizeRevision(year: Int?, locale: String, script: MotionScript): MotionRevisionAuthorizationResult
    suspend fun revalidateRevision(projectId: String, revision: Int): MotionRevisionAuthorizationResult
}

/**
 * Verifies a server revision DTO locally before any export may begin (docs/api/MOTION_PROJECTS.md).
 * Checks status == CURRENT, non-blank manifestHash, exact script/facts text hashes, valid script decode,
 * and recomputed [MotionProjectManifest.hash] equality.
 */
internal fun verifyAuthorizedRevision(dto: MotionProjectRevisionDto): MotionRevisionAuthorizationResult {
    when (dto.status) {
        MotionRevisionStatus.FACTS_CHANGED -> return MotionRevisionAuthorizationResult.StaleFacts
        MotionRevisionStatus.RULES_CHANGED -> return MotionRevisionAuthorizationResult.StaleRules
        MotionRevisionStatus.SUPERSEDED -> return MotionRevisionAuthorizationResult.Superseded
        MotionRevisionStatus.CURRENT -> Unit
    }
    if (dto.currentRevision != dto.revision) return MotionRevisionAuthorizationResult.Superseded
    val manifest = dto.manifestHash?.takeIf { it.isNotBlank() } ?: return MotionRevisionAuthorizationResult.InvalidManifest
    if (!MotionTextHash.matches(dto.script, dto.scriptHash)) return MotionRevisionAuthorizationResult.InvalidManifest
    if (!MotionTextHash.matches(dto.facts, dto.factsHash)) return MotionRevisionAuthorizationResult.InvalidManifest
    val decoded = when (val result = MotionScriptDecoder.decode(dto.script)) {
        is MotionDecodeResult.Success -> result.script
        is MotionDecodeResult.Failure -> return MotionRevisionAuthorizationResult.InvalidManifest
    }
    val expectedManifest = MotionProjectManifest.hash(
        projectId = dto.projectId,
        revision = dto.revision,
        scriptHash = dto.scriptHash,
        factsHash = dto.factsHash,
        approvedFactsHash = dto.approvedFactsHash,
        timeZonePolicy = dto.timeZonePolicy,
        rulesVersion = dto.rulesVersion,
        catalogueVersion = dto.catalogueVersion,
        format = decoded.format,
    )
    if (expectedManifest != manifest) return MotionRevisionAuthorizationResult.InvalidManifest
    return MotionRevisionAuthorizationResult.Authorized(
        AuthorizedMotionRevision(
            projectId = dto.projectId,
            revision = dto.revision,
            script = decoded,
            scriptHash = dto.scriptHash,
            factsHash = dto.factsHash,
            approvedFactsHash = dto.approvedFactsHash,
            timeZonePolicy = dto.timeZonePolicy,
            rulesVersion = dto.rulesVersion,
            catalogueVersion = dto.catalogueVersion,
            manifestHash = manifest,
            format = decoded.format,
            canonicalFacts = dto.facts,
        ),
    )
}

/**
 * Deterministic UUID v4-shaped idempotency key derived from script hash and approval hash
 * so repeating a create request for the same story reuses the same server project.
 */
internal fun deterministicMotionRequestId(scriptHash: String, approvedFactsHash: String): String {
    val hex = (
        MotionFactIds.derive("motion-req-a", "$scriptHash|$approvedFactsHash").drop(1) +
            MotionFactIds.derive("motion-req-b", "$approvedFactsHash|$scriptHash").drop(1)
        ).take(32)
    return buildString(36) {
        append(hex.substring(0, 8))
        append('-')
        append(hex.substring(8, 12))
        append("-4")
        append(hex.substring(13, 16))
        append("-8")
        append(hex.substring(17, 20))
        append('-')
        append(hex.substring(20, 32))
    }
}

/** A valid revision must also be for the exact story and approval the caller requested. */
internal fun bindRequestedMotionRevision(
    result: MotionRevisionAuthorizationResult,
    scriptHash: String,
    approvedFactsHash: String,
): MotionRevisionAuthorizationResult =
    if (result is MotionRevisionAuthorizationResult.Authorized &&
        (result.revision.scriptHash != scriptHash || result.revision.approvedFactsHash != approvedFactsHash)
    ) MotionRevisionAuthorizationResult.InvalidManifest else result

/** Computes the device-local export pin binding server manifest, renderer version and legacy-resampling choice. */
internal fun localExportPin(serverManifestHash: String, rendererVersion: String, acceptLegacyResample: Boolean): String =
    MotionFactIds.derive("motion-local-export", "$serverManifestHash|$rendererVersion|legacy=$acceptLegacyResample")

internal class TravelDataMotionExportAuthority(
    private val apiProvider: () -> TravelDataApi,
) : MotionExportAuthority {
    constructor(api: TravelDataApi) : this({ api })

    override suspend fun checkOwnerDesktopAccess(): MotionOwnerAccessResult = checkOwnerDesktopAccess(apiProvider())

    private suspend fun checkOwnerDesktopAccess(api: TravelDataApi): MotionOwnerAccessResult =
        cancellableRunCatching { api.motionExportOwnerAccess() }.fold(
            onSuccess = { allowed -> if (allowed) MotionOwnerAccessResult.Authorized else MotionOwnerAccessResult.Denied },
            onFailure = { MotionOwnerAccessResult.Offline },
        )

    override suspend fun authorizeRevision(
        year: Int?,
        locale: String,
        script: MotionScript,
    ): MotionRevisionAuthorizationResult {
        val api = apiProvider()
        val owner = checkOwnerDesktopAccess(api)
        if (owner is MotionOwnerAccessResult.Denied) return MotionRevisionAuthorizationResult.Unauthorized
        if (owner is MotionOwnerAccessResult.Offline) return MotionRevisionAuthorizationResult.Offline

        val facts = cancellableRunCatching { api.motionExportFacts(year, locale, script.context.kind.name, script.context.ref) }.getOrElse {
            return MotionRevisionAuthorizationResult.Offline
        } ?: return MotionRevisionAuthorizationResult.Unauthorized

        val canonicalScript = MotionCanonical.toCanonicalJson(script)
        val scriptHash = MotionCanonical.hash(script)
        val requestId = deterministicMotionRequestId(scriptHash, facts.privacySnapshotHash)
        val created = cancellableRunCatching {
            api.createMotionProject(
                CreateMotionProjectRequestDto(
                    requestId = requestId,
                    script = canonicalScript,
                    approvedFactsHash = facts.privacySnapshotHash,
                ),
            )
        }.getOrElse {
            return MotionRevisionAuthorizationResult.Offline
        } ?: return MotionRevisionAuthorizationResult.Unauthorized

        // A self-consistent response for a different request is not authorization for this story.
        if (created.scriptHash != scriptHash || created.approvedFactsHash != facts.privacySnapshotHash) {
            return MotionRevisionAuthorizationResult.InvalidManifest
        }
        // Always read back right before export so freshness is confirmed against current travel data.
        return bindRequestedMotionRevision(
            revalidateRevision(api, created.projectId, created.revision), scriptHash, facts.privacySnapshotHash,
        )
    }

    override suspend fun revalidateRevision(projectId: String, revision: Int): MotionRevisionAuthorizationResult =
        revalidateRevision(apiProvider(), projectId, revision)

    private suspend fun revalidateRevision(api: TravelDataApi, projectId: String, revision: Int): MotionRevisionAuthorizationResult {
        when (checkOwnerDesktopAccess(api)) {
            MotionOwnerAccessResult.Denied -> return MotionRevisionAuthorizationResult.Unauthorized
            MotionOwnerAccessResult.Offline -> return MotionRevisionAuthorizationResult.Offline
            MotionOwnerAccessResult.Authorized -> Unit
        }
        val current = cancellableRunCatching { api.readMotionProject(projectId, revision) }.getOrElse {
            return MotionRevisionAuthorizationResult.Offline
        } ?: return MotionRevisionAuthorizationResult.Unauthorized
        if (current.projectId != projectId || current.revision != revision) {
            return MotionRevisionAuthorizationResult.InvalidManifest
        }
        return verifyAuthorizedRevision(current)
    }
}
