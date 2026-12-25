package io.tripventory.shared.earth

import io.tripventory.shared.explore.GeoBounds
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Instant

@Serializable
data class EarthImageryManifestCoverage(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
)

@Serializable
data class EarthImageryUseGrants(
    val display: EarthImageryPermissionStatus = EarthImageryPermissionStatus.UNKNOWN,
    val sampling3d: EarthImageryPermissionStatus = EarthImageryPermissionStatus.UNKNOWN,
    val memory: EarthImageryPermissionStatus = EarthImageryPermissionStatus.UNKNOWN,
    val disk: EarthImageryPermissionStatus = EarthImageryPermissionStatus.UNKNOWN,
    val region: EarthImageryPermissionStatus = EarthImageryPermissionStatus.UNKNOWN,
    val modifiedVideo: EarthImageryPermissionStatus = EarthImageryPermissionStatus.UNKNOWN,
) {
    fun toPermissions(): EarthImageryPermissions = EarthImageryPermissions(
        display = display,
        sampling3d = sampling3d,
        memory = memory,
        disk = disk,
        region = region,
        modifiedVideo = modifiedVideo,
    )
}

@Serializable
data class EarthImageryManifestObject(
    val relativePath: String,
    val byteCount: Long,
    val sha256: String,
)

@Serializable
data class EarthImageryManifest(
    val manifestVersion: Int,
    val sourceId: String,
    val edition: String,
    val authoritativeUrl: String,
    val accessedAt: String,
    val layer: String,
    val crs: String,
    val matrixOrder: String,
    val coverage: EarthImageryManifestCoverage,
    val nativeMetersPerPixel: Double,
    val acquisitionInterval: String? = null,
    val credit: String,
    val networkDestination: String,
    val attributionRequired: Boolean,
    val rateLimit: String? = null,
    val imageryKind: EarthImageryKind,
    val useGrants: EarthImageryUseGrants,
    val editionExpiresAt: String,
    val objects: List<EarthImageryManifestObject>,
) {
    fun canonicalize(): EarthImageryManifest = copy(objects = objects.sortedBy { it.relativePath })

    fun requireValid() {
        require(manifestVersion == EarthImageryManifestFormat.VERSION)
        require(sourceId.isNotBlank())
        require(edition.isNotBlank())
        require(isAllowedHttpsUrl(authoritativeUrl))
        val accessed = Instant.parse(accessedAt)
        val expires = Instant.parse(editionExpiresAt)
        require(accessed < expires)
        require(layer.isNotBlank())
        require(crs.isNotBlank())
        require(matrixOrder.isNotBlank())
        require(isValidCoverage(coverage))
        require(nativeMetersPerPixel.isFinite() && nativeMetersPerPixel > 0.0)
        require(credit.isNotBlank())
        require(isNetworkDestination(networkDestination))
        require(imageryKind != EarthImageryKind.UNKNOWN)
        require(objects.isNotEmpty())
        require(objects.all { it.byteCount > 0 })
        require(objects.all { it.sha256.matches(SHA256_PATTERN) })
        require(objects.all { isSafeRelativePath(it.relativePath) })
        require(objects.map { it.relativePath }.distinct().size == objects.size)
    }

    fun toDescriptor(): EarthImageryDescriptor = EarthImageryDescriptor(
        sourceId = sourceId,
        edition = edition,
        authoritativeUrl = authoritativeUrl,
        accessedAt = Instant.parse(accessedAt),
        layer = layer,
        crs = crs,
        matrixOrder = matrixOrder,
        coverage = GeoBounds(
            south = coverage.south,
            west = coverage.west,
            north = coverage.north,
            east = coverage.east,
        ),
        nativeMetersPerPixel = nativeMetersPerPixel,
        acquisitionInterval = acquisitionInterval,
        credit = credit,
        networkDestination = networkDestination,
        attributionRequired = attributionRequired,
        rateLimit = rateLimit,
        imageryKind = imageryKind,
        permissions = useGrants.toPermissions(),
        editionExpiresAt = Instant.parse(editionExpiresAt),
    )
}

enum class EarthImageryManifestIssue {
    OVERSIZED_INPUT,
    UNSUPPORTED_VERSION,
    MALFORMED_JSON,
    EXPIRED_LICENCE,
    UNEXPECTED_URL,
    UNSAFE_PATH,
    BAD_DIGEST,
    INVALID_FIELD,
}

sealed interface EarthImageryManifestLoad {
    data class Loaded(val manifest: EarthImageryManifest) : EarthImageryManifestLoad
    data class UnsupportedVersion(val version: Int) : EarthImageryManifestLoad
    data class Expired(val manifest: EarthImageryManifest) : EarthImageryManifestLoad
    data class Invalid(val issue: EarthImageryManifestIssue) : EarthImageryManifestLoad
}

object EarthImageryManifestFormat {
    const val VERSION = 1
    const val MAX_MANIFEST_BYTES = 512 * 1024

    private val json = Json {
        encodeDefaults = true
        prettyPrint = true
    }

    fun encode(manifest: EarthImageryManifest): String {
        val canonical = manifest.canonicalize()
        canonical.requireValid()
        return json.encodeToString(canonical)
    }

    fun decode(
        text: String,
        now: Instant,
    ): EarthImageryManifestLoad {
        if (text.length > MAX_MANIFEST_BYTES || text.encodeToByteArray().size > MAX_MANIFEST_BYTES) {
            return EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.OVERSIZED_INPUT)
        }

        try {
            json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            return EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.MALFORMED_JSON)
        } catch (_: IllegalArgumentException) {
            return EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.MALFORMED_JSON)
        }
        if (hasDuplicateKeys(text)) {
            return EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.MALFORMED_JSON)
        }

        val decoded = try {
            json.decodeFromString<EarthImageryManifest>(text)
        } catch (_: SerializationException) {
            return EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.MALFORMED_JSON)
        } catch (_: IllegalArgumentException) {
            return EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.MALFORMED_JSON)
        }

        if (decoded.manifestVersion != VERSION) {
            return EarthImageryManifestLoad.UnsupportedVersion(decoded.manifestVersion)
        }
        decoded.issue()?.let { return EarthImageryManifestLoad.Invalid(it) }

        val canonical = decoded.canonicalize()
        if (Instant.parse(canonical.editionExpiresAt) <= now) {
            return EarthImageryManifestLoad.Expired(canonical)
        }
        return EarthImageryManifestLoad.Loaded(canonical)
    }

    private fun EarthImageryManifest.issue(): EarthImageryManifestIssue? = when {
        sourceId.isBlank() || edition.isBlank() || layer.isBlank() || crs.isBlank() ||
            matrixOrder.isBlank() || credit.isBlank() || !isValidCoverage(coverage) ||
            !nativeMetersPerPixel.isFinite() || nativeMetersPerPixel <= 0.0 ||
            imageryKind == EarthImageryKind.UNKNOWN || objects.isEmpty() ||
            objects.any { it.byteCount <= 0 } -> EarthImageryManifestIssue.INVALID_FIELD
        !isAllowedHttpsUrl(authoritativeUrl) || !isNetworkDestination(networkDestination) ->
            EarthImageryManifestIssue.UNEXPECTED_URL
        objects.any { !isSafeRelativePath(it.relativePath) } -> EarthImageryManifestIssue.UNSAFE_PATH
        objects.any { !it.sha256.matches(SHA256_PATTERN) } -> EarthImageryManifestIssue.BAD_DIGEST
        objects.map { it.relativePath }.distinct().size != objects.size -> EarthImageryManifestIssue.INVALID_FIELD
        else -> try {
            if (Instant.parse(accessedAt) < Instant.parse(editionExpiresAt)) null else EarthImageryManifestIssue.INVALID_FIELD
        } catch (_: IllegalArgumentException) {
            EarthImageryManifestIssue.INVALID_FIELD
        }
    }
}

private val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")

private fun isValidCoverage(coverage: EarthImageryManifestCoverage): Boolean =
    coverage.south.isFinite() && coverage.west.isFinite() && coverage.north.isFinite() && coverage.east.isFinite() &&
        coverage.south in -90.0..90.0 && coverage.north in -90.0..90.0 && coverage.south <= coverage.north &&
        coverage.west in -180.0..180.0 && coverage.east in -180.0..180.0

private fun isSafeRelativePath(path: String): Boolean =
    path.isNotEmpty() && !path.contains(':') && !path.contains('\\') &&
        !path.any { it.isWhitespace() || it.isISOControl() } &&
        path.split('/').all { it.isNotEmpty() && it != "." && it != ".." }

private fun isAllowedHttpsUrl(url: String): Boolean {
    if (!url.startsWith("https://")) return false
    val remainder = url.removePrefix("https://")
    val authorityEnd = remainder.indexOfFirst { it == '/' || it == '?' || it == '#' }
    val authority = if (authorityEnd == -1) remainder else remainder.take(authorityEnd)
    return authority matches HTTPS_AUTHORITY_PATTERN
}

private fun isNetworkDestination(destination: String): Boolean =
    destination.isNotEmpty() && !destination.any { it.isWhitespace() || it.isISOControl() } &&
        destination.matches(Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)*$"))

private val HTTPS_AUTHORITY_PATTERN = Regex(
    "^[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)*(?::[0-9]{1,5})?$",
)

private fun hasDuplicateKeys(text: String): Boolean {
    val objects = mutableListOf<MutableSet<String>>()
    val containers = mutableListOf<Boolean>()
    var expectKey = false
    var index = 0
    while (index < text.length) {
        when (text[index]) {
            '{' -> {
                objects += mutableSetOf()
                containers += true
                expectKey = true
            }
            '[' -> {
                containers += false
                expectKey = false
            }
            '}' -> {
                objects.removeAt(objects.lastIndex)
                containers.removeAt(containers.lastIndex)
            }
            ']' -> containers.removeAt(containers.lastIndex)
            ',' -> if (containers.lastOrNull() == true) expectKey = true
            ':' -> expectKey = false
            '"' -> {
                val (value, nextIndex) = readJsonString(text, index + 1)
                if (containers.lastOrNull() == true && expectKey) {
                    if (!objects.last().add(value)) return true
                }
                index = nextIndex
                continue
            }
        }
        index++
    }
    return false
}

private fun readJsonString(
    text: String,
    start: Int,
): Pair<String, Int> {
    val value = StringBuilder()
    var index = start
    while (index < text.length) {
        when (val char = text[index]) {
            '\\' -> {
                val escaped = text[index + 1]
                value.append(
                    when (escaped) {
                        '"' -> '"'
                        '\\' -> '\\'
                        '/' -> '/'
                        'b' -> '\b'
                        'f' -> '\u000C'
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        'u' -> text.substring(index + 2, index + 6).toInt(16).toChar()
                        else -> escaped
                    },
                )
                index += if (escaped == 'u') 6 else 2
            }
            '"' -> return value.toString() to index + 1
            else -> value.append(char)
        }
        index++
    }
    return value.toString() to index
}
