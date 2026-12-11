package io.tripventory.shared.domain.motion

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Strict entry point: size and depth limits, duplicate/unknown keys, typed field errors, semantic validation,
 * then canonical JSON + SHA-256. Never throws for bad input.
 */
object MotionScriptDecoder {
    fun decode(text: String, knownFactIds: Set<String>? = null): MotionDecodeResult {
        // UTF-8 needs at most 3 bytes per UTF-16 unit, so the cheap length test avoids copying hostile input.
        if (text.length > MotionLimits.MAX_SCRIPT_BYTES || text.encodeToByteArray().size > MotionLimits.MAX_SCRIPT_BYTES) {
            return fail(MotionError("$", MotionErrorCode.TOO_LARGE, "> ${MotionLimits.MAX_SCRIPT_BYTES} bytes"))
        }
        val tree = try {
            StrictJsonParser(text, MotionLimits.MAX_JSON_DEPTH).parse()
        } catch (e: MotionParseException) {
            return fail(e.error)
        }

        // An unknown version is reported alone: its other fields cannot be interpreted.
        val version = (tree as? JsonObject)?.get("schemaVersion") as? JsonPrimitive
        val declared = version?.takeIf { !it.isString }?.content?.toIntOrNull()
        if (declared != null && declared !in MotionSchemaRegistry.supportedVersions) {
            return fail(MotionError("$.schemaVersion", MotionErrorCode.UNSUPPORTED_VERSION, "$declared"))
        }

        val structural = ArrayList<MotionError>()
        MotionTypedWalker(structural).walk(MotionScript.serializer().descriptor, tree, "$")
        if (structural.isNotEmpty()) return MotionDecodeResult.Failure(structural)

        val script = try {
            MotionCanonical.json.decodeFromJsonElement(MotionScript.serializer(), tree)
        } catch (e: SerializationException) {
            return fail(MotionError("$", MotionErrorCode.DECODE_FAILED, e.message.orEmpty().take(200)))
        } catch (e: IllegalArgumentException) {
            return fail(MotionError("$", MotionErrorCode.DECODE_FAILED, e.message.orEmpty().take(200)))
        }

        val semantic = MotionValidator.validate(script, knownFactIds)
        if (semantic.isNotEmpty()) return MotionDecodeResult.Failure(semantic)
        val canonical = MotionCanonical.toCanonicalJson(script)
        return MotionDecodeResult.Success(script, canonical, Sha256.hex(canonical.encodeToByteArray()))
    }

    private fun fail(error: MotionError) = MotionDecodeResult.Failure(listOf(error))
}
