@file:OptIn(ExperimentalSerializationApi::class)

package io.tripventory.shared.domain.motion

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val integerLiteral = Regex("-?(0|[1-9][0-9]*)")

/**
 * Checks a parsed tree against a serializer descriptor *before* decoding, so every structural problem
 * (unknown/missing key, wrong type, bad enum, unknown scene type) is reported with a field path and a code
 * instead of a library exception. Schema-driven: adding a field to the model needs no change here.
 */
internal class MotionTypedWalker(
    private val errors: MutableList<MotionError>,
    private val composition: Boolean = false,
) {
    private val discriminator = "type"

    fun walk(d: SerialDescriptor, e: JsonElement, path: String) {
        if (errors.size >= MotionLimits.MAX_ERRORS) return
        if (e is JsonNull) {
            if (!d.isNullable) add(path, MotionErrorCode.WRONG_TYPE, "null not allowed")
            return
        }
        when (val kind = d.kind) {
            StructureKind.CLASS, StructureKind.OBJECT -> walkClass(d, e, path, extraAllowed = emptySet())
            StructureKind.LIST -> {
                if (e !is JsonArray) return add(path, MotionErrorCode.WRONG_TYPE, "array expected")
                val child = d.getElementDescriptor(0)
                e.forEachIndexed { i, v -> walk(child, v, "$path[$i]") }
            }
            PolymorphicKind.SEALED -> walkSealed(d, e, path)
            SerialKind.ENUM -> {
                val names = (0 until d.elementsCount).map { d.getElementName(it) }
                if (e !is JsonPrimitive || !e.isString) add(path, MotionErrorCode.WRONG_TYPE, "string enum expected")
                else if (e.content !in names) {
                    val detail = if (composition) "expected one of $names" else "'${e.content}' not in $names"
                    add(path, MotionErrorCode.INVALID_ENUM, detail)
                }
            }
            PrimitiveKind.STRING ->
                if (e !is JsonPrimitive || !e.isString) add(path, MotionErrorCode.WRONG_TYPE, "string expected")
            PrimitiveKind.BOOLEAN ->
                if (e !is JsonPrimitive || e.isString || (e.content != "true" && e.content != "false")) add(path, MotionErrorCode.WRONG_TYPE, "boolean expected")
            PrimitiveKind.INT, PrimitiveKind.LONG -> {
                if (e !is JsonPrimitive || e.isString || !integerLiteral.matches(e.content)) add(path, MotionErrorCode.WRONG_TYPE, "integer expected")
                else if (kind == PrimitiveKind.INT && e.content.toIntOrNull() == null) add(path, MotionErrorCode.OUT_OF_RANGE, "int overflow")
                else if (kind == PrimitiveKind.LONG && e.content.toLongOrNull() == null) add(path, MotionErrorCode.OUT_OF_RANGE, "long overflow")
            }
            else -> add(path, MotionErrorCode.WRONG_TYPE, "unsupported kind $kind")
        }
    }

    private fun walkSealed(d: SerialDescriptor, e: JsonElement, path: String) {
        if (e !is JsonObject) return add(path, MotionErrorCode.WRONG_TYPE, "object expected")
        val subs = d.getElementDescriptor(1).elementDescriptors.associateBy { it.serialName }
        val tag = e[discriminator]
        if (tag == null) {
            val detail = if (composition) "type missing" else "scene type missing"
            return add("$path.$discriminator", MotionErrorCode.MISSING_FIELD, detail)
        }
        if (tag !is JsonPrimitive || !tag.isString) return add("$path.$discriminator", MotionErrorCode.WRONG_TYPE, "string expected")
        val sub = subs[tag.content]
        if (sub == null) {
            val allowed = subs.keys.sorted()
            val code = if (composition) MotionErrorCode.UNKNOWN_VARIANT else MotionErrorCode.UNKNOWN_SCENE_TYPE
            val detail = if (composition) "expected one of $allowed" else "'${tag.content}' not in $allowed"
            return add("$path.$discriminator", code, detail)
        }
        walkClass(sub, e, path, extraAllowed = setOf(discriminator))
    }

    private fun walkClass(d: SerialDescriptor, e: JsonElement, path: String, extraAllowed: Set<String>) {
        if (e !is JsonObject) return add(path, MotionErrorCode.WRONG_TYPE, "object expected")
        val names = (0 until d.elementsCount).map { d.getElementName(it) }
        for (key in e.keys) if (key !in names && key !in extraAllowed) add("$path.${pathName(key)}", MotionErrorCode.UNKNOWN_KEY, "unknown key '$key'")
        for (i in 0 until d.elementsCount) {
            val name = d.getElementName(i)
            val v = e[name]
            if (v == null) {
                if (!d.isElementOptional(i)) add("$path.$name", MotionErrorCode.MISSING_FIELD, "required")
            } else walk(d.getElementDescriptor(i), v, "$path.$name")
        }
    }

    private fun add(path: String, code: MotionErrorCode, detail: String) {
        if (errors.size < MotionLimits.MAX_ERRORS) errors += MotionError(path, code, detail)
    }
}
