package io.tripventory.shared.earth

import io.tripventory.shared.explore.GeoBounds
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
        listOfNotNull(sourceId, edition, authoritativeUrl, accessedAt, layer, crs, matrixOrder,
            acquisitionInterval, credit, networkDestination, rateLimit, editionExpiresAt)
            .forEach(EarthManifestJsonValidator::requireWellFormedUnicode)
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
        require(hasUniquePortablePaths(objects))
    }

    fun toDescriptor(now: Instant): EarthImageryDescriptor {
        requireValid()
        val accessed = Instant.parse(accessedAt)
        val expires = Instant.parse(editionExpiresAt)
        require(accessed <= now && now < expires)
        return EarthImageryDescriptor(
            sourceId = sourceId,
            edition = edition,
            authoritativeUrl = authoritativeUrl,
            accessedAt = accessed,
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
            editionExpiresAt = expires,
        )
    }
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
        val encoded = json.encodeToString(canonical)
        require(encoded.length <= MAX_MANIFEST_BYTES && encoded.encodeToByteArray().size <= MAX_MANIFEST_BYTES)
        EarthManifestJsonValidator.requireValid(encoded)
        return encoded
    }

    fun decode(
        text: String,
        now: Instant,
    ): EarthImageryManifestLoad {
        if (text.length > MAX_MANIFEST_BYTES || text.encodeToByteArray().size > MAX_MANIFEST_BYTES) {
            return EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.OVERSIZED_INPUT)
        }

        val decoded = try {
            val version = requireNotNull(EarthManifestJsonValidator.manifestVersion(text))
            if (version != VERSION) return EarthImageryManifestLoad.UnsupportedVersion(version)
            requireV1TokenKinds(json.parseToJsonElement(text))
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
        if (Instant.parse(canonical.accessedAt) > now) {
            return EarthImageryManifestLoad.Invalid(EarthImageryManifestIssue.INVALID_FIELD)
        }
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
        !hasUniquePortablePaths(objects) -> EarthImageryManifestIssue.UNSAFE_PATH
        else -> try {
            if (Instant.parse(accessedAt) < Instant.parse(editionExpiresAt)) null else EarthImageryManifestIssue.INVALID_FIELD
        } catch (_: IllegalArgumentException) {
            EarthImageryManifestIssue.INVALID_FIELD
        }
    }
}

// The serializer's streaming primitives can accept quoted numbers and other coerced
// token kinds. Validate the V1 shape without converting or reserializing any value.
private fun requireV1TokenKinds(value: JsonElement) {
    val root = value as? JsonObject ?: throw IllegalArgumentException("Invalid manifest object")
    fun JsonObject.requireString(key: String) {
        require((get(key) as? JsonPrimitive)?.isString == true)
    }
    fun JsonObject.requireNumber(key: String) {
        val token = get(key) as? JsonPrimitive ?: throw IllegalArgumentException("Invalid manifest number")
        require(!token.isString && token.content.firstOrNull()?.let { it == '-' || it in '0'..'9' } == true)
    }
    fun JsonObject.requireInteger(key: String) {
        val token = get(key) as? JsonPrimitive ?: throw IllegalArgumentException("Invalid manifest integer")
        require(!token.isString && token.content.matches(Regex("-?(0|[1-9][0-9]*)")) &&
            token.content.toLongOrNull() != null)
    }
    for (key in listOf("sourceId", "edition", "authoritativeUrl", "accessedAt", "layer", "crs", "matrixOrder",
        "credit", "networkDestination", "imageryKind", "editionExpiresAt")) root.requireString(key)
    for (key in listOf("acquisitionInterval", "rateLimit")) {
        if (key in root && root[key] != JsonNull) root.requireString(key)
    }
    root.requireInteger("manifestVersion")
    root.requireNumber("nativeMetersPerPixel")
    val attribution = root["attributionRequired"] as? JsonPrimitive
    require(attribution != null && !attribution.isString && attribution.content in listOf("true", "false"))
    val coverage = root["coverage"] as? JsonObject ?: throw IllegalArgumentException("Invalid manifest coverage")
    for (key in listOf("south", "west", "north", "east")) coverage.requireNumber(key)
    val grants = root["useGrants"] as? JsonObject ?: throw IllegalArgumentException("Invalid manifest grants")
    for (key in listOf("display", "sampling3d", "memory", "disk", "region", "modifiedVideo")) {
        if (key in grants) grants.requireString(key)
    }
    val objects = root["objects"] as? JsonArray ?: throw IllegalArgumentException("Invalid manifest objects")
    for (entry in objects) {
        val obj = entry as? JsonObject ?: throw IllegalArgumentException("Invalid manifest object")
        obj.requireString("relativePath")
        obj.requireString("sha256")
        obj.requireInteger("byteCount")
    }
}

private val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")

private fun isValidCoverage(coverage: EarthImageryManifestCoverage): Boolean =
    coverage.south.isFinite() && coverage.west.isFinite() && coverage.north.isFinite() && coverage.east.isFinite() &&
        coverage.south in -90.0..90.0 && coverage.north in -90.0..90.0 && coverage.south <= coverage.north &&
        coverage.west in -180.0..180.0 && coverage.east in -180.0..180.0

private val WINDOWS_DEVICE = Regex("(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])", RegexOption.IGNORE_CASE)

private fun isSafeRelativePath(path: String): Boolean =
    path.length in 1..1024 && path.none { it !in '!'..'~' || it in ":\\%?#<>\"|*" } &&
        path.split('/').all {
            it.length in 1..255 && it != "." && it != ".." && !it.endsWith('.') &&
                !WINDOWS_DEVICE.matches(it.substringBefore('.'))
        }

private fun hasUniquePortablePaths(objects: List<EarthImageryManifestObject>): Boolean {
    val files = mutableSetOf<String>()
    val directories = mutableSetOf<String>()
    val casing = mutableMapOf<String, String>()
    for (entry in objects) {
        var path = ""
        val segments = entry.relativePath.split('/')
        for ((i, segment) in segments.withIndex()) {
            path = if (path.isEmpty()) segment else "$path/$segment"
            val key = path.lowercase()
            val old = casing[key]
            if (old != null && old != path) return false
            casing[key] = path
            if (i == segments.lastIndex) {
                if (key in directories || !files.add(key)) return false
            } else {
                if (key in files) return false
                directories.add(key)
            }
        }
    }
    return true
}

private val DNS_LABEL = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
private val DNS_TLD = Regex("(?:[A-Za-z]{2,63}|[Xx][Nn]--[A-Za-z0-9-]{1,59})")

// Syntax only; catalog/online policy must independently authorize network destinations.
private fun isNetworkDestination(destination: String): Boolean {
    val labels = destination.split('.')
    val host = destination.lowercase()
    return destination.length <= 253 && labels.size >= 2 && labels.all(DNS_LABEL::matches) &&
        DNS_TLD.matches(labels.last()) &&
        listOf("localhost", "local", "internal", "lan", "home.arpa").none { host == it || host.endsWith(".$it") }
}

private fun isAllowedHttpsUrl(url: String): Boolean {
    if (!url.startsWith("https://") || url.any { it !in '!'..'~' || it == '\\' }) return false
    val remainder = url.removePrefix("https://")
    val authorityEnd = remainder.indexOfFirst { it == '/' || it == '?' || it == '#' }
        .let { if (it < 0) remainder.length else it }
    val parts = remainder.take(authorityEnd).split(':')
    if (parts.size !in 1..2 || !isNetworkDestination(parts.first())) return false
    if (parts.size == 2) {
        val port = parts[1].toIntOrNull() ?: return false
        if (parts[1].length !in 1..5 || parts[1].any { it !in '0'..'9' } || port !in 1..65535) return false
    }
    val suffix = remainder.drop(authorityEnd)
    if (suffix.count { it == '#' } > 1 || suffix.any {
            it !in 'a'..'z' && it !in 'A'..'Z' && it !in '0'..'9' &&
                it !in "-._~:/?#[]@!$&'()*+,;=%"
        }
    ) return false
    var i = 0
    while (i < suffix.length) {
        if (suffix[i] == '%') {
            if (i + 2 >= suffix.length ||
                suffix.substring(i + 1, i + 3).any { it !in '0'..'9' && it.lowercaseChar() !in 'a'..'f' }
            ) return false
            val value = suffix.substring(i + 1, i + 3).toInt(16)
            if (value < 32 || value == 127 || value == 92) return false
            i += 3
        } else {
            i++
        }
    }
    return true
}
