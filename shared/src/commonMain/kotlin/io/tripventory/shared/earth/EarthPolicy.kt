package io.tripventory.shared.earth

import io.tripventory.shared.explore.GeoBounds
import kotlin.time.Instant

enum class EarthImageryUse {
    DISPLAY,
    SAMPLING_3D,
    MEMORY,
    DISK,
    REGION,
    MODIFIED_VIDEO,
    UNKNOWN,
}

enum class EarthImageryKind {
    AERIAL,
    SATELLITE,
    UNKNOWN,
}

enum class EarthImageryPermissionStatus {
    ALLOWED,
    DENIED,
    UNKNOWN,
}

/** A value snapshot of use-specific rights; missing or unknown rights are never allowed. */
data class EarthImageryPermissions(
    val display: EarthImageryPermissionStatus = EarthImageryPermissionStatus.UNKNOWN,
    val sampling3d: EarthImageryPermissionStatus = EarthImageryPermissionStatus.UNKNOWN,
    val memory: EarthImageryPermissionStatus = EarthImageryPermissionStatus.UNKNOWN,
    val disk: EarthImageryPermissionStatus = EarthImageryPermissionStatus.UNKNOWN,
    val region: EarthImageryPermissionStatus = EarthImageryPermissionStatus.UNKNOWN,
    val modifiedVideo: EarthImageryPermissionStatus = EarthImageryPermissionStatus.UNKNOWN,
) {
    operator fun get(use: EarthImageryUse): EarthImageryPermissionStatus = when (use) {
        EarthImageryUse.DISPLAY -> display
        EarthImageryUse.SAMPLING_3D -> sampling3d
        EarthImageryUse.MEMORY -> memory
        EarthImageryUse.DISK -> disk
        EarthImageryUse.REGION -> region
        EarthImageryUse.MODIFIED_VIDEO -> modifiedVideo
        EarthImageryUse.UNKNOWN -> EarthImageryPermissionStatus.UNKNOWN
    }

    companion object {
        fun from(values: Map<EarthImageryUse, EarthImageryPermissionStatus>): EarthImageryPermissions =
            EarthImageryPermissions(
                display = values[EarthImageryUse.DISPLAY] ?: EarthImageryPermissionStatus.UNKNOWN,
                sampling3d = values[EarthImageryUse.SAMPLING_3D] ?: EarthImageryPermissionStatus.UNKNOWN,
                memory = values[EarthImageryUse.MEMORY] ?: EarthImageryPermissionStatus.UNKNOWN,
                disk = values[EarthImageryUse.DISK] ?: EarthImageryPermissionStatus.UNKNOWN,
                region = values[EarthImageryUse.REGION] ?: EarthImageryPermissionStatus.UNKNOWN,
                modifiedVideo = values[EarthImageryUse.MODIFIED_VIDEO] ?: EarthImageryPermissionStatus.UNKNOWN,
            )
    }
}

enum class EarthImageryRefusalReason {
    UNKNOWN_USE,
    PERMISSION_NOT_ALLOWED,
    EDITION_EXPIRED,
    OUTSIDE_COVERAGE,
    REQUEST_NOT_SUPPORTED,
}

data class EarthImageryDescriptor(
    val sourceId: String,
    val edition: String,
    val authoritativeUrl: String,
    val accessedAt: Instant,
    val layer: String,
    val crs: String,
    val matrixOrder: String,
    val coverage: GeoBounds,
    val nativeMetersPerPixel: Double,
    val acquisitionInterval: String?,
    val credit: String,
    val networkDestination: String,
    val attributionRequired: Boolean,
    val rateLimit: String?,
    val imageryKind: EarthImageryKind,
    val permissions: EarthImageryPermissions,
    val editionExpiresAt: Instant?,
) {
    init {
        require(sourceId.isNotBlank())
        require(edition.isNotBlank())
        require(authoritativeUrl.isNotBlank())
        require(layer.isNotBlank())
        require(crs.isNotBlank())
        require(matrixOrder.isNotBlank())
        require(nativeMetersPerPixel.isFinite() && nativeMetersPerPixel > 0.0)
        require(coverage.isValidImageryBounds())
        require(credit.isNotBlank())
        require(networkDestination.isNotBlank())
    }
}

data class EarthImageryRequest(
    val sourceId: String,
    val edition: String,
    val layer: String,
    val matrix: String,
    val zoom: Int,
    val x: Long,
    val y: Long,
    val density: String,
    val style: String,
) {
    init {
        require(sourceId.isNotBlank())
        require(edition.isNotBlank())
        require(layer.isNotBlank())
        require(matrix.isNotBlank())
        require(zoom >= 0)
        require(x >= 0)
        require(y >= 0)
        require(density.isNotBlank())
        require(style.isNotBlank())
    }

    val cacheKey: String
        get() = buildString {
            appendEncoded(sourceId)
            append('|')
            appendEncoded(edition)
            append('|')
            appendEncoded(layer)
            append('|')
            appendEncoded(matrix)
            append('|')
            append(zoom)
            append('|')
            append(x)
            append('|')
            append(y)
            append('|')
            appendEncoded(density)
            append('|')
            appendEncoded(style)
        }

    private fun StringBuilder.appendEncoded(value: String) {
        append(value.length)
        append(':')
        append(value)
    }
}

sealed interface EarthImageryDecision {
    data class Allowed(
        val descriptor: EarthImageryDescriptor,
        val request: EarthImageryRequest,
        val use: EarthImageryUse,
        val requestedArea: GeoBounds,
    ) : EarthImageryDecision

    data class Refused(
        val reason: EarthImageryRefusalReason,
    ) : EarthImageryDecision
}

object EarthPolicy {
    fun resolve(
        descriptor: EarthImageryDescriptor,
        request: EarthImageryRequest,
        use: EarthImageryUse,
        requestedArea: GeoBounds,
        now: Instant,
    ): EarthImageryDecision {
        if (use == EarthImageryUse.UNKNOWN) {
            return EarthImageryDecision.Refused(EarthImageryRefusalReason.UNKNOWN_USE)
        }

        if (!requestedArea.isValidImageryBounds() || descriptor.imageryKind == EarthImageryKind.UNKNOWN ||
            request.sourceId != descriptor.sourceId ||
            request.edition != descriptor.edition ||
            request.layer != descriptor.layer ||
            request.matrix != descriptor.matrixOrder
        ) {
            return EarthImageryDecision.Refused(EarthImageryRefusalReason.REQUEST_NOT_SUPPORTED)
        }

        if (descriptor.permissions[use] != EarthImageryPermissionStatus.ALLOWED) {
            return EarthImageryDecision.Refused(EarthImageryRefusalReason.PERMISSION_NOT_ALLOWED)
        }

        val editionExpiresAt = descriptor.editionExpiresAt
            ?: return EarthImageryDecision.Refused(EarthImageryRefusalReason.EDITION_EXPIRED)
        if (now >= editionExpiresAt) {
            return EarthImageryDecision.Refused(EarthImageryRefusalReason.EDITION_EXPIRED)
        }

        // Authorize the complete request only. A tile/grid adapter can split a
        // clipped area into individually covered requests; mere overlap is not permission.
        if (!descriptor.coverage.fullyCoversImageryBounds(requestedArea)) {
            return EarthImageryDecision.Refused(EarthImageryRefusalReason.OUTSIDE_COVERAGE)
        }

        return EarthImageryDecision.Allowed(descriptor, request, use, requestedArea)
    }
}

/** GeoBounds itself permits arbitrary numeric inputs; policy requires valid WGS-84 extents. */
private fun GeoBounds.isValidImageryBounds(): Boolean =
    south in -90.0..90.0 && north in -90.0..90.0 && south <= north &&
        west in -180.0..180.0 && east in -180.0..180.0

/** Compare continuous eastward spans so dateline-crossing boxes and seam aliases remain exact. */
private fun GeoBounds.fullyCoversImageryBounds(other: GeoBounds): Boolean {
    if (other.south < south || other.north > north) return false
    fun GeoBounds.longitudeWidth(): Double = if (west <= east) east - west else east - west + 360.0
    val width = longitudeWidth()
    if (width == 360.0) return true
    val delta = other.west - west
    val offset = when {
        delta < 0.0 -> delta + 360.0
        delta == 360.0 -> 0.0
        else -> delta
    }
    return offset + other.longitudeWidth() <= width
}
