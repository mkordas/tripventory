package io.tripventory.compose.motion.editorial

import io.tripventory.compose.BinaryFile
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.domain.motion.MotionAuthoringPack
import io.tripventory.shared.domain.motion.MotionCompositionLimits
import io.tripventory.shared.domain.motion.MotionDocumentResult
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionScriptDecoder
import io.tripventory.shared.domain.motion.StoryContextKind
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringTextPolicy

internal const val EDITORIAL_PACK_EXAMPLE_PATH = "files/motion/editorial.motion.json"
internal const val EDITORIAL_PACK_GUIDE_PATH = "files/motion/authoring.md"

internal sealed interface EditorialImportInspection {
    data class Accepted(
        val json: String,
        val hash: String,
        val legacy: Boolean,
        val topicRef: String?,
        val locale: String?,
        val format: MotionFormat,
    ) : EditorialImportInspection

    data class Rejected(val path: String, val code: String) : EditorialImportInspection
}

/** Bounded paste/file admission for owner Studio import (TV-529). Does not fetch URLs or run code. */
internal object EditorialMotionImport {
    const val MAX_BYTES: Int = MotionLimits.MAX_SCRIPT_BYTES

    fun unwrap(raw: String): String {
        var text = raw.trim().removePrefix("\uFEFF").trim()
        if (text.startsWith("```")) {
            text = text.removePrefix("```json").removePrefix("```JSON").removePrefix("```").trim()
            if (text.endsWith("```")) text = text.removeSuffix("```").trim()
        }
        return text
    }

    fun inspect(raw: String, tooLarge: Boolean = false): EditorialImportInspection {
        // Enforce the same UTF-8 limit for paste and file import before stripping wrappers.
        if (tooLarge || raw.length > MAX_BYTES || raw.encodeToByteArray().size > MAX_BYTES) {
            return EditorialImportInspection.Rejected("$", "TOO_LARGE")
        }
        val json = unwrap(raw)
        if (json.isEmpty()) return EditorialImportInspection.Rejected("$", "EMPTY")
        if (json.any { it == '<' || it == '>' }) {
            return EditorialImportInspection.Rejected("$", "UNSAFE_REFERENCE")
        }
        return when (val decoded = MotionScriptDecoder.decodeVersioned(json)) {
            is MotionDocumentResult.Failure -> {
                val error = decoded.errors.firstOrNull()
                EditorialImportInspection.Rejected(error?.path ?: "$", error?.code?.name ?: "INVALID")
            }
            is MotionDocumentResult.Legacy -> {
                val script = decoded.result.script
                if (script.purpose != MotionPurpose.EDITORIAL_PUBLIC ||
                    script.context.kind != StoryContextKind.EDITORIAL_TOPIC ||
                    script.privacy.showIdentifiers
                ) {
                    EditorialImportInspection.Rejected("$.purpose", "PRIVACY_VIOLATION")
                } else {
                    val ref = script.context.ref
                    if (ref != null && MotionAuthoringTextPolicy.isPersonalSubjectPrefix(ref)) {
                        EditorialImportInspection.Rejected("$.context.ref", "PRIVACY_VIOLATION")
                    } else {
                        EditorialImportInspection.Accepted(
                            json = decoded.result.canonicalJson,
                            hash = decoded.result.hash,
                            legacy = true,
                            topicRef = ref,
                            locale = script.locale,
                            format = script.format,
                        )
                    }
                }
            }
            is MotionDocumentResult.Composition -> {
                val script = decoded.script
                if (script.purpose != MotionPurpose.EDITORIAL_PUBLIC ||
                    script.context.kind != StoryContextKind.EDITORIAL_TOPIC ||
                    script.privacy.showIdentifiers
                ) {
                    EditorialImportInspection.Rejected("$.purpose", "PRIVACY_VIOLATION")
                } else if (script.schemaVersion != MotionCompositionLimits.SCHEMA_VERSION) {
                    EditorialImportInspection.Rejected("$.schemaVersion", "UNSUPPORTED_VERSION")
                } else {
                    val ref = script.context.ref
                    if (ref == null || MotionAuthoringTextPolicy.isPersonalSubjectPrefix(ref)) {
                        EditorialImportInspection.Rejected("$.context.ref", "PRIVACY_VIOLATION")
                    } else {
                        EditorialImportInspection.Accepted(
                            json = decoded.canonicalJson,
                            hash = decoded.hash,
                            legacy = false,
                            topicRef = ref,
                            locale = script.locale,
                            format = script.format,
                        )
                    }
                }
            }
        }
    }

    suspend fun packFiles(): List<BinaryFile> = listOf(
        BinaryFile("motionscript-v2.schema.json", MotionAuthoringPack.schemaJson().encodeToByteArray()),
        BinaryFile("capabilities.json", MotionAuthoringPack.capabilitiesJson().encodeToByteArray()),
        BinaryFile("authoring.md", readBundledResourceBytes(EDITORIAL_PACK_GUIDE_PATH)),
        BinaryFile("editorial.motion.json", readBundledResourceBytes(EDITORIAL_PACK_EXAMPLE_PATH)),
    )
}
