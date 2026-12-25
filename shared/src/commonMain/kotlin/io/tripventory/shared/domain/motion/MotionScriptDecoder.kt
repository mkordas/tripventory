package io.tripventory.shared.domain.motion

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Strict entry point: size and depth limits, duplicate/unknown keys, typed field errors, semantic validation,
 * then canonical JSON + SHA-256. Invalid documents return structured errors.
 */
object MotionScriptDecoder {
    /** V1-only entry point for preset callers and the existing renderer. */
    fun decode(text: String, knownFactIds: Set<String>? = null): MotionDecodeResult =
        when (val parsed = parse(text)) {
            is Parsed.Invalid -> MotionDecodeResult.Failure(listOf(parsed.error))
            is Parsed.Tree -> decodeLegacy(parsed.value, knownFactIds)
        }

    /** Dispatch explicitly by version; v1 presets are returned with their original canonical form and timing. */
    fun decodeVersioned(
        text: String,
        knownLegacyFactIds: Set<String>? = null,
        bindings: MotionCompositionBindings = MotionCompositionBindings(),
    ): MotionDocumentResult {
        val tree = when (val parsed = parse(text)) {
            is Parsed.Invalid -> return MotionDocumentResult.Failure(listOf(parsed.error))
            is Parsed.Tree -> parsed.value
        }
        val version = declaredVersion(tree)
        if (version == MotionCompositionLimits.SCHEMA_VERSION) return decodeComposition(tree, bindings)
        return when (val legacy = decodeLegacy(tree, knownLegacyFactIds)) {
            is MotionDecodeResult.Success -> MotionDocumentResult.Legacy(legacy)
            is MotionDecodeResult.Failure -> MotionDocumentResult.Failure(legacy.errors)
        }
    }

    private fun decodeLegacy(tree: JsonElement, known: Set<String>?): MotionDecodeResult {
        // An unknown version is reported alone: its other fields cannot be interpreted.
        val version = declaredVersion(tree)
        if (version != null && version !in MotionSchemaRegistry.supportedVersions) {
            return MotionDecodeResult.Failure(listOf(MotionError("$.schemaVersion", MotionErrorCode.UNSUPPORTED_VERSION, "$version")))
        }
        return typed(tree, MotionScript.serializer()) { errors, script ->
            if (script == null) return@typed MotionDecodeResult.Failure(errors)
            val semantic = MotionValidator.validate(script, known)
            if (semantic.isNotEmpty()) return@typed MotionDecodeResult.Failure(semantic)
            val canonical = MotionCanonical.toCanonicalJson(script)
            MotionDecodeResult.Success(script, canonical, Sha256.hex(canonical.encodeToByteArray()))
        }
    }

    private fun decodeComposition(tree: JsonElement, bindings: MotionCompositionBindings): MotionDocumentResult =
        typed(tree, MotionComposition.serializer(), composition = true) { errors, script ->
            if (script == null) return@typed MotionDocumentResult.Failure(errors)
            val validation = MotionCompositionValidator(script, bindings)
            val semantic = validation.validate()
            if (semantic.isNotEmpty()) return@typed MotionDocumentResult.Failure(semantic)
            val canonical = MotionCanonical.toCanonicalJson(script)
            val bytes = canonical.encodeToByteArray()
            if (bytes.size > MotionLimits.MAX_SCRIPT_BYTES) {
                return@typed MotionDocumentResult.Failure(listOf(MotionError("$", MotionErrorCode.TOO_LARGE, "canonical script exceeds byte limit")))
            }
            MotionDocumentResult.Composition(script, canonical, Sha256.hex(bytes), validation.timeline())
        }

    private fun <T, R> typed(
        tree: JsonElement,
        serializer: KSerializer<T>,
        composition: Boolean = false,
        result: (List<MotionError>, T?) -> R,
    ): R {
        val structural = ArrayList<MotionError>()
        MotionTypedWalker(structural, composition).walk(serializer.descriptor, tree, "$")
        if (structural.isNotEmpty()) return result(structural, null)

        val decoded = try {
            MotionCanonical.json.decodeFromJsonElement(serializer, tree)
        } catch (e: IllegalArgumentException) {
            val detail = if (composition) "" else e.message.orEmpty().take(200)
            return result(listOf(MotionError("$", MotionErrorCode.DECODE_FAILED, detail)), null)
        }
        return result(emptyList(), decoded)
    }

    /** Select locale-dependent bindings from exactly the same strict JSON grammar as decodeVersioned. */
    fun declaredCompositionLocale(text: String): String? {
        val tree = (parse(text) as? Parsed.Tree)?.value as? JsonObject ?: return null
        if (declaredVersion(tree) != MotionCompositionLimits.SCHEMA_VERSION) return null
        return (tree["locale"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it in MotionLimits.locales }
    }

    private fun declaredVersion(tree: JsonElement): Int? =
        ((tree as? JsonObject)?.get("schemaVersion") as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toIntOrNull()

    private fun parse(text: String): Parsed {
        if (text.length > MotionLimits.MAX_SCRIPT_BYTES || text.encodeToByteArray().size > MotionLimits.MAX_SCRIPT_BYTES) {
            return Parsed.Invalid(MotionError("$", MotionErrorCode.TOO_LARGE, "> ${MotionLimits.MAX_SCRIPT_BYTES} bytes"))
        }
        return try {
            Parsed.Tree(StrictJsonParser(text, MotionLimits.MAX_JSON_DEPTH).parse())
        } catch (e: MotionParseException) {
            Parsed.Invalid(e.error)
        }
    }

    private sealed interface Parsed {
        data class Tree(val value: JsonElement) : Parsed
        data class Invalid(val error: MotionError) : Parsed
    }
}

sealed interface MotionDocumentResult {
    data class Legacy(val result: MotionDecodeResult.Success) : MotionDocumentResult

    class Composition internal constructor(
        val script: MotionComposition,
        val canonicalJson: String,
        val hash: String,
        val timeline: MotionCompositionTimeline,
    ) : MotionDocumentResult

    data class Failure(val errors: List<MotionError>) : MotionDocumentResult
}
