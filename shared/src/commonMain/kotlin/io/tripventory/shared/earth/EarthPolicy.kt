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
    val permissions: Map<EarthImageryUse, EarthImageryPermissionStatus>,
    val editionExpiresAt: Instant?,
) {
    init {
        require(sourceId.isNotBlank())
        require(edition.isNotBlank())
        require(authoritativeUrl.isNotBlank())
        require(layer.isNotBlank())
        require(crs.isNotBlank())
        require(matrixOrder.isNotBlank())
        require(nativeMetersPerPixel > 0.0)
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

        if (request.sourceId != descriptor.sourceId ||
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

        if (!descriptor.coverage.intersects(requestedArea)) {
            return EarthImageryDecision.Refused(EarthImageryRefusalReason.OUTSIDE_COVERAGE)
        }

        return EarthImageryDecision.Allowed(descriptor, request, use, requestedArea)
    }
}
